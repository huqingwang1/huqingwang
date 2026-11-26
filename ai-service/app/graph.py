"""LangGraph 路由工作流智能体（1b + 2a）。

将原有「detect_intent 后 if/elif 平铺分发」重构为：
  Router 节点（正则优先 + 可选 LLM 兜底）→ 7 个领域子图（Track / Order / Refund /
  OrderManage / Reminder / Handoff / QA），每个子图复用既有 handler 逻辑
  （mock_reply / llm_reply），保证原有功能、对话逻辑、确定性分支（资金/工单）不变。

设计要点：
- 路由顺序语义完全继承自 agent.detect_intent（escalate 最早、payment_query 早于 refund、
  指代消解早于 order 等），不重新发明优先级。
- 子图节点只做「调用既有 handler」这一件事，业务逻辑零改动 → 行为可验证一致。
- 非流式 chat() 全量走本图；流式 chat_stream() 复用同一 Router 做意图识别，
  再走既有流式分支（保证 SSE token 流式不被破坏）。
- 若 LangGraph 不可用，agent.py 会自动回退到原有 detect_intent + 分发，保证不崩溃。
"""
from __future__ import annotations

from typing import TypedDict

from langgraph.graph import StateGraph, END

from app import agent
from app import memory
from app.config import settings


class AgentState(TypedDict, total=False):
    message: str
    uid: str
    session_id: str
    intent: str
    reply: str


# ---------------------------------------------------------------------------
# Router 节点：正则优先 + 可选 LLM 兜底
# ---------------------------------------------------------------------------
def router_node(state: AgentState) -> AgentState:
    message = state["message"]
    uid = state.get("uid", "anon")
    sid = state.get("session_id", "default")
    # 入轮记忆（指代消解/承接应答依赖），与旧 chat() 一致；
    # 注意：此处**不**更新 lastIntent，保证下游 mock_reply 读到的是「上一轮」意图
    # （转人工建单时需据此判断工单类型）。lastIntent 在 run_agent 拿到回复后再更新。
    memory.remember_turn(uid, sid, "user", message)
    intent = agent.detect_intent(message, sid, uid)
    return {"intent": intent}


def _domain_handle(intent: str, message: str, uid: str, sid: str) -> str:
    """复用既有 handler：确定性/无 key / mock → mock_reply；否则 llm_reply。"""
    if settings.llm_mock or not settings.llm_api_key or intent in agent.ACTION_INTENTS:
        return agent.mock_reply(message, intent, sid, uid)
    return agent.llm_reply(message, intent, sid, uid)


# ---------------------------------------------------------------------------
# 7 个领域子图（每个子图一个 domain 节点，调用 _domain_handle）
# ---------------------------------------------------------------------------
def _make_subgraph(name: str):
    def node(state: AgentState) -> AgentState:
        reply = _domain_handle(
            state["intent"], state["message"],
            state.get("uid", "anon"), state.get("session_id", "default"),
        )
        return {"reply": reply}

    g = StateGraph(AgentState)
    g.add_node("handle", node)
    g.set_entry_point("handle")
    g.add_edge("handle", END)
    return g.compile()


SUBGRAPHS = {
    "track": _make_subgraph("track"),
    "order": _make_subgraph("order"),
    "refund": _make_subgraph("refund"),
    "order_manage": _make_subgraph("order_manage"),
    "reminder": _make_subgraph("reminder"),
    "handoff": _make_subgraph("handoff"),
    "qa": _make_subgraph("qa"),
}


def _route(state: AgentState) -> str:
    """把 intent 映射到 7 大类子图之一。"""
    intent = state["intent"]
    track_like = {"track", "image"}
    order_like = {"order", "order_confirm", "order_blocked"}
    refund_like = {"refund", "refund_qa", "payment_query"}
    manage_like = {"update_order", "chase", "diagnose", "quote",
                   "cancel_order", "mark_urgent"}
    remind_like = {"set_remind", "cancel_remind"}
    handoff_like = {"human", "ticket_status"}
    if intent in track_like:
        return "track"
    if intent in order_like:
        return "order"
    if intent in refund_like:
        return "refund"
    if intent in manage_like:
        return "order_manage"
    if intent in remind_like:
        return "reminder"
    if intent in handoff_like:
        return "handoff"
    return "qa"


def _build_graph():
    g = StateGraph(AgentState)
    g.add_node("router", router_node)
    for name in SUBGRAPHS:
        g.add_node(name, SUBGRAPHS[name])
    g.set_entry_point("router")
    g.add_conditional_edges(
        "router", _route,
        {
            "track": "track", "order": "order", "refund": "refund",
            "order_manage": "order_manage", "reminder": "reminder",
            "handoff": "handoff", "qa": "qa",
        },
    )
    for name in SUBGRAPHS:
        g.add_edge(name, END)
    return g.compile()


graph_app = _build_graph()


def run_agent(message: str, session_id: str = "default", uid: str = "anon") -> dict:
    """非流式入口：走完整 LangGraph（Router + 子图），返回 {session_id,intent,reply}。"""
    state = {"message": message, "uid": uid, "session_id": session_id}
    out = graph_app.invoke(state)
    intent = out.get("intent")
    reply = out.get("reply", "")
    # 与旧 chat() 一致：先记 AI 回复，再更新本轮意图
    memory.remember_turn(uid, session_id, "ai", reply)
    memory.update(uid, session_id, lastIntent=intent)
    return {"session_id": session_id, "intent": intent, "reply": reply}


def route_intent(message: str, session_id: str = "default", uid: str = "anon") -> str:
    """供 chat_stream 复用同一套路由（只取 intent，不触达子图，保证流式不被破坏）。
    与旧 chat_stream 开头保持一致：入轮记忆 + 更新 lastIntent。"""
    memory.remember_turn(uid, session_id, "user", message)
    intent = agent.detect_intent(message, session_id, uid)
    memory.update(uid, session_id, lastIntent=intent)
    return intent
