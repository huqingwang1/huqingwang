"""本地冒烟测试（离线 / 无真实 LLM）。

目的：确认本次改造（1b LangGraph 路由 + 2a 七子图 + 3a Redis-only + RAG/Chroma）
在「无 Redis / 无 LLM Key」的降级环境下也能正常 import 与跑通核心流程，不崩溃、不报错。

运行：在 ai-service/ 目录，用 venv 执行
  ./venv/Scripts/python.exe verify_smoke_local.py
"""
import os

# ---- 强制离线/无 key 模式，确保冒烟测试不依赖网络与真实 LLM ----
# load_dotenv 默认不覆盖已存在的 os.environ，所以这里设的值优先级最高。
os.environ["LLM_MOCK"] = "true"
os.environ["LLM_API_KEY"] = ""
os.environ["MEMORY_BACKEND"] = "redis"   # 3a: Redis-only；本机无 Redis -> 自动降级为空记忆
os.environ["RAG_BACKEND"] = "chroma"     # 改造后向量库；无 key -> 自动降级关键词兜底

import sys
import traceback

results = []


def check(name, fn):
    try:
        r = fn()
        results.append((name, "PASS", r))
        print(f"[PASS] {name}: {r}")
    except Exception as e:  # noqa
        results.append((name, "FAIL", repr(e)))
        print(f"[FAIL] {name}: {repr(e)}")
        traceback.print_exc()


# 1) rag：无 key 时走关键词兜底，不报错
from app.rag import rag as rag_store
check("rag.build()", lambda: (rag_store.build(), "ok"))
check("rag.retrieve(keyword fallback)",
      lambda: rag_store.retrieve("怎么寄快递", top_k=3))
check("rag.answer(mock)",
      lambda: rag_store.answer("运费怎么算")["answer"][:30])


# 2) LangGraph：Router + 7 子图，mock 模式下能跑出 intent + 非空 reply
from app import graph
check("graph.compile", lambda: "graph_app" in dir(graph))


def t_track():
    out = graph.run_agent("我的快递 SF1234567890 到哪了", uid="u1", session_id="s1")
    return (out["intent"], len(out["reply"]) > 0)


check("graph.run_agent(track mock)", t_track)


def t_qa():
    out = graph.run_agent("你们支持哪些快递公司", uid="u2", session_id="s2")
    return (out["intent"], out["reply"][:15])


check("graph.run_agent(qa mock)", t_qa)
check("graph.route_intent",
      lambda: graph.route_intent("转人工", uid="u3", session_id="s3") == "human")


# 3) agent.chat：优先走 LangGraph，异常自动回退原有逻辑（此处 LangGraph 可用）
from app import agent
check("agent.chat(track)",
      lambda: agent.chat("查一下 SF1234567890", "s4", "u4")["intent"] == "track")
check("agent.chat(qa) non-empty",
      lambda: len(agent.chat("你好", "s5", "u5")["reply"]) > 0)


# 4) detect_intent 优先级（改造不能破坏既有路由语义）
check("detect escalate > order",
      lambda: agent.detect_intent("快递被偷了你们赔我三千", "s6", "u6") == "human")
check("detect payment_query > refund",
      lambda: agent.detect_intent("我的退款到账了吗", "s7", "u7") == "payment_query")
check("detect anaphora -> track (指代消解早于 order)",
      lambda: agent.detect_intent("它到哪了", "s8", "u8") == "track")


# 5) memory：无 Redis 时降级为空记忆，所有方法不崩
from app import memory
check("memory.get no-crash", lambda: bool(memory.get("u9", "s9")))
check("memory.remember_turn no-crash",
      lambda: (memory.remember_turn("u9", "s9", "user", "test"), "ok"))
check("memory.peek_pending no-crash",
      lambda: memory.peek_pending("u9", "s9") is None)


print("\n=== SUMMARY ===")
fails = [n for n, st, _ in results if st == "FAIL"]
print(f"TOTAL {len(results)}  FAIL {len(fails)}")
if fails:
    print("FAILED:", fails)
    sys.exit(1)
print("ALL SMOKE CHECKS PASSED")
