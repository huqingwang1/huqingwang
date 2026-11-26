"""
转人工客服（真建单 + 可追问进度）。

修复的用户问题（截图证据）：
    用户：转接人工客服
    AI ：👩‍💼 正在为您转接人工客服，已生成工单，请稍候。   ← 假话，根本没建单
    用户：转接了吗
    AI ：您好，我是物流 AI 智能客服……                    ← 追问又掉回欢迎语

两个问题：
1. agent 的 human 分支是**硬编码文案**，从未调用 ticket-service → 用户被误导。
2. human 没登记进会话记忆的待应答选项 → 用户追问「转接了吗」接不住。

本模块负责：
- 真正调 ticket-service `POST /tickets` 建单，返回**真实工单号**；
- 建单结果写进会话记忆（lastTicketId / lastTicketNo / 上下文摘要），供「转接了吗」类追问；
- 幂等：同一会话短时间重复转接不重复建单，返回已有工单；
- 失败兜底：ticket-service 不可用时如实告知失败原因 + 给替代路径，不假装成功。
"""
from __future__ import annotations

import re
from datetime import datetime, timezone

import httpx

from app import memory
from app.config import settings

# 工单类型：与 ticket-service 的 type 字段对齐（那边会 toUpperCase，无白名单校验）
TYPE_REFUND = "REFUND"
TYPE_LOGISTICS = "LOGISTICS"
TYPE_COMPLAINT = "COMPLAINT"
TYPE_OTHER = "OTHER"

# 类型 → 中文标签
TYPE_CN = {
    TYPE_REFUND: "退款/赔付",
    TYPE_LOGISTICS: "物流异常",
    TYPE_COMPLAINT: "投诉",
    TYPE_OTHER: "其他咨询",
}

# 同一会话重复转接的幂等窗口（秒）：窗口内重复「转人工」返回同一张工单，不重复建单
IDEMPOTENT_SECONDS = 180


def _headers(user_id) -> dict:
    return {
        "X-User-Id": str(user_id),
        "X-User-Name": str(user_id),
        "Content-Type": "application/json",
    }


def _post_ticket(user_id, payload: dict) -> dict:
    """调 ticket-service 建单，返回 {ok, data|message}。"""
    try:
        r = httpx.post(settings.ticket_service_url + "/tickets",
                       headers=_headers(user_id), json=payload, timeout=10.0)
        body = r.json()
    except Exception as ex:
        return {"ok": False, "message": f"工单服务暂时不可用（{ex.__class__.__name__}）"}
    if isinstance(body, dict) and body.get("code") == 200:
        return {"ok": True, "data": body.get("data") or {}}
    msg = (body.get("message") if isinstance(body, dict) else None) or "工单创建失败"
    return {"ok": False, "message": msg}


def _parse_ts(s):
    """解析记忆里的 ISO 时间戳，返回**带时区**的 datetime。

    ⚠️ 踩过的坑：原来用 datetime.utcnow() 存（UTC，无 tzinfo），这里用 _parse_ts
    按朴素时间解析，跟 datetime.now()（服务器本地时间 UTC+8）相减会得到**负 8 小时**，
    于是 `total_seconds() > IDEMPOTENT_SECONDS` 恒为真 → 幂等永远失效、重复建单。
    修法：存取统一用带时区的 datetime.now(timezone.utc)。
    """
    if not s:
        return None
    s = str(s).replace("Z", "").replace("T", " ").strip()
    for fmt in ("%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S"):
        try:
            return datetime.strptime(s[:26], fmt).replace(tzinfo=timezone.utc)
        except Exception:
            continue
    return None


def _guess_type(reason: str, last_intent: str | None) -> str:
    """按用户原话 + 上一轮意图猜工单类型。"""
    t = reason or ""
    if last_intent in ("refund", "refund_qa"):
        return TYPE_REFUND
    if last_intent == "diagnose":
        return TYPE_LOGISTICS
    # 赔付/索赔/维权一律归投诉类：这是 AI 无权裁决的事，必须让客服接手。
    # （关键词与 agent.ESCALATE_KW 对齐，避免「AI 判为要转人工、类型却猜成 OTHER」）
    if any(k in t for k in ["投诉", "举报", "态度差", "赔偿", "索赔", "赔付", "维权", "纠纷",
                            "315", "12315", "工商", "起诉", "律师", "给个说法", "讨个说法"]):
        return TYPE_COMPLAINT
    if any(k in t for k in ["退款", "退钱", "退运费", "理赔"]):
        return TYPE_REFUND
    if any(k in t for k in ["异常", "丢了", "丢了件", "遗失", "丢失", "破损", "损坏", "被偷",
                            "延误", "卡住", "派送", "错发", "空包", "少件"]):
        return TYPE_LOGISTICS
    return TYPE_OTHER


def _guess_type_with_ctx(uid, session_id: str, reason: str, last_intent: str | None) -> str:
    """在 _guess_type 基础上，再看会话历史里最近聊过什么。

    场景：用户查了快递 → 说「转人工」，本轮文本没有任何线索，
    但历史里能看出他在查/诊断异常件 → 应归为 LOGISTICS 而不是 OTHER。
    """
    t = _guess_type(reason, last_intent)
    if t != TYPE_OTHER:
        return t
    for h in reversed(memory.history(uid, session_id, limit=4)):
        txt = h.get("text") or ""
        if h.get("role") != "user":
            continue
        if any(k in txt for k in ["退款", "退钱", "退运费", "赔付", "理赔"]):
            return TYPE_REFUND
        if any(k in txt for k in ["异常", "诊断", "丢了", "破损", "延误", "卡住", "为什么不", "怎么回事"]):
            return TYPE_LOGISTICS
    return t


def build_context(uid: str, session_id: str = "default") -> str:
    """拼一段「当前会话上下文」写进工单，让客服接手时知道用户在聊什么。"""
    lines = []
    last_no = memory.last_express_no(uid, session_id)
    last_ord = memory.last_order_no(uid, session_id)
    if last_no:
        lines.append(f"最近查询运单：{last_no}")
    if last_ord:
        lines.append(f"最近操作订单：{last_ord}")
    reminders = memory.list_reminders(uid, session_id) or []
    if reminders:
        lines.append("已登记送达提醒：" + "、".join(r.get("expressNo", "") for r in reminders[-3:]))
    hist = memory.history(uid, session_id, limit=4)
    if hist:
        lines.append("近期对话：")
        for h in hist:
            role = "用户" if h.get("role") == "user" else "AI"
            txt = (h.get("text") or "").replace("\n", " ")[:80]
            lines.append(f"  {role}：{txt}")
    return "\n".join(lines) if lines else "（无历史上下文）"


def get_my_tickets(uid, limit: int = 3) -> list:
    """查当前用户最近的工单（用于「转接了吗」查进度 / 失败时给替代路径）。"""
    try:
        r = httpx.get(settings.ticket_service_url + "/tickets/my",
                       headers=_headers(uid), timeout=8.0)
        body = r.json()
    except Exception:
        return []
    if isinstance(body, dict) and body.get("code") == 200:
        data = body.get("data") or []
        return data[:limit] if isinstance(data, list) else []
    return []


def _status_cn(s):
    return {"OPEN": "待处理", "PROCESSING": "处理中", "CLOSED": "已关闭",
            "RESOLVED": "已解决"}.get(str(s or "").upper(), str(s or "未知"))


def query_progress(uid: str, session_id: str = "default") -> dict:
    """用户追问「转接了吗 / 工单好了吗 / 有人处理了吗」→ 查真实工单状态。"""
    tickets = get_my_tickets(uid, limit=3)
    if not tickets:
        return {"ok": False, "have_ticket": False,
                "message": ("我这边暂时**查不到您名下有任何工单**——可能是刚才转接没有成功。"
                            "我可以现在重新为您转接，请回复「重新转人工」，或者告诉我您要解决的具体问题。")}
    lines = ["👀 您名下最近的工单如下："]
    for t in tickets:
        lines.append(f"· 工单 #{t.get('id')}（{TYPE_CN.get(t.get('type'), t.get('type'))}）"
                     f"状态：{_status_cn(t.get('status'))}"
                     + (f"，标题：{t.get('title')}" if t.get("title") else ""))
        if t.get("reply"):
            lines.append(f"  客服回复：{str(t['reply'])[:150]}")
    latest = tickets[0]
    open_flag = str(latest.get("status") or "").upper() in ("OPEN", "PROCESSING")
    if open_flag:
        lines.append(f"\n工单 #{latest.get('id')} 正在处理中，客服会尽快联系您。"
                     "处理进度也会通过站内通知推送给您。")
    else:
        lines.append(f"\n工单 #{latest.get('id')} 已 {_status_cn(latest.get('status'))}。"
                     + (f"客服回复：{str(latest.get('reply'))[:200]}" if latest.get("reply") else ""))
    return {"ok": True, "have_ticket": True, "tickets": tickets,
            "message": "\n".join(lines)}


def _recent_ticket(uid, session_id):
    """从记忆里取本会话刚建的工单（判幂等）。"""
    ctx = memory.get(uid, session_id)
    tid = ctx.get("lastTicketId")
    at = _parse_ts(ctx.get("lastTicketAt"))
    if not tid or not at:
        return None
    if (datetime.now(timezone.utc) - at).total_seconds() > IDEMPOTENT_SECONDS:
        return None
    try:
        return {"id": int(tid), "no": ctx.get("lastTicketNo"), "type": ctx.get("lastTicketType")}
    except Exception:
        return None


def handoff(uid, reason: str = "", session_id: str = "default",
            last_intent: str | None = None) -> dict:
    """转人工：真建单 + 记忆承接追问。返回 {ok, ticketId, ticketNo, message, ...}。"""
    reason = (reason or "").strip()

    # ① 未登录 / 无效用户：uid 不是数字（如未带登录态时的 "anon"）无法调 ticket-service
    #    （那边 X-User-Id 要求 Long，传 "anon" 会 500）。先拦截给友好提示，不污染下游。
    try:
        int(str(uid))
    except (ValueError, TypeError):
        return {
            "ok": False, "ticketId": None,
            "message": ("😔 抱歉，转接人工需要先**登录账号**哦。\n\n"
                        "请先登录后再点「转人工」，或者改用：\n"
                        "· 直接拨打客服热线 95338\n"
                        "· 在「我的工单」页面手动提交一条"),
        }

    # ② 幂等：同一会话 3 分钟内重复转接 → 返回已有工单，不重复建单
    dup = _recent_ticket(uid, session_id)
    if dup:
        return {
            "ok": True, "ticketId": dup["id"], "ticketNo": dup.get("no"),
            "duplicated": True,
            "message": (f"👩‍💼 您的工单 **#{dup['id']}** 之前已经提交过了，"
                        f"我不重复创建，避免把客服弄糊涂～\n"
                        f"当前状态：待处理 / 处理中。\n"
                        f"您可以回复「工单进度」随时查进度，或再回复「重新转人工」新建一张。"),
        }

    ttype = _guess_type_with_ctx(uid, session_id, reason, last_intent)
    title_hint = {
        TYPE_REFUND: "人工退款/赔付处理",
        TYPE_LOGISTICS: "物流异常人工处理",
        TYPE_COMPLAINT: "用户投诉处理",
        TYPE_OTHER: "人工客服咨询",
    }.get(ttype, "人工客服咨询")

    order_no = memory.last_order_no(uid, session_id) or None
    content = (
        f"用户通过 AI 客服申请转人工。\n"
        f"工单类型：{TYPE_CN.get(ttype, ttype)}\n"
        f"关联订单：{order_no or '未指定'}\n"
        f"用户原话：{reason[:200] or '（未说明具体问题）'}\n"
        f"--- 会话上下文 ---\n{build_context(uid, session_id)[:800]}"
    )

    res = _post_ticket(uid, {
        "type": ttype,
        "priority": "HIGH" if ttype in (TYPE_COMPLAINT,) else "MEDIUM",
        "title": title_hint[:50],
        "content": content[:2000],
        "orderNo": order_no,
    })

    if not res.get("ok"):
        # ② 失败必须如实告知，不能再假装「已生成工单」
        return {
            "ok": False, "ticketId": None,
            "message": (f"😔 抱歉，转接**没有成功**：{res.get('message', '工单服务异常')}\n\n"
                        f"您可以改用下面任一方式，我马上帮您处理：\n"
                        f"· 回复「重新转人工」我再试一次\n"
                        f"· 直接拨打客服热线 95338\n"
                        f"· 在「我的工单」页面手动提交一条"),
        }

    t = res.get("data") or {}
    tid = t.get("id")
    # ③ 记忆：让「转接了吗」这类追问能接住
    with memory._lock:
        ctx = memory.get(uid, session_id)
        ctx["lastTicketId"] = tid
        ctx["lastTicketNo"] = t.get("orderNo")
        ctx["lastTicketType"] = t.get("type") or ttype
        ctx["lastTicketAt"] = datetime.now(timezone.utc).isoformat()
        all_data = memory._load_all()
        all_data[str(uid)][str(session_id or "default")] = ctx
        memory._save_all(all_data)

    label = TYPE_CN.get(t.get("type") or ttype, ttype)
    msg = (
        f"👩‍💼 **已成功转接人工客服**\n"
        f"· 工单号：**#{tid}**\n"
        f"· 工单类型：{label}\n"
        f"· 关联订单：{order_no or '未指定'}\n"
        f"· 当前状态：**待处理（OPEN）**\n\n"
        f"客服会在工作时间内尽快联系您，处理进度也会通过站内通知推送。\n"
        f"随时可以回复「工单进度」查最新状态。"
    )
    if res.get("data", {}).get("reply"):
        msg += f"\n\n客服已回复：{str(res['data']['reply'])[:200]}"
    return {"ok": True, "ticketId": tid, "ticketNo": t.get("orderNo"),
            "type": t.get("type") or ttype, "message": msg}