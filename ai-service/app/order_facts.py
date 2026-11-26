"""
订单事实聚合器 —— AI 回答任何「某单什么情况」之前，必须先过这里。

为什么需要（一次真实事故）
----------------------------
用户订单 ORD-AI-21b746e2ce0045cc9a62 /运单 SF710843395813 已经**管理端直接退款**，
payment-service 里status = REFUNDED，但logistics-service 的运单 status 还是 CREATED。
AI 查快递只调 ``logistics-service /waybills/{no}``，看到 CREATED 就回答
「还在运输途中、正在准备出发」—— 用户明明已经退款，AI 却说还在送。

根因不是 AI 瞎编（它确实如实转述了它唯一查到的那份数据），
而是**事实源被割裂**：同一件事散在三个服务的库里，
旧代码只读其中一个，于是把「局部的真」当成了「整体的真」。

所以本模块的职责：**把所有事实源一次性收齐，按业务优先级合成唯一权威结论**。

设计原则（与项目铁律一致）
--------------------------
1. **只播报查到的字段**，不推断、不补全、不估算。
2. **优先级由业务决定，不由数据新旧决定**：
   钱退没退、货发不发，比包裹走到哪更重要。
   ``已退款 > 已取消 > 支付状态 > 订单状态 > 运单状态``
3. **发现三源矛盾 → 明确告知用户 + 自动建工单给管理端**，
   绝不挑一个"看起来合理"的糊弄过去。
4. **查不到 → 转人工**，不猜。转人工是真调 ticket-service 建单（见 ``refund_tools.human_handoff``），
   这里只负责判定"该不该转"。
"""
from __future__ import annotations

import concurrent.futures
import re

import httpx

from app.config import settings
from app import refund_tools

# ===== 状态中文 =====

PAY_CN = {
    "PENDING": "待支付",
    "PAID": "已支付",
    "REFUNDING": "退款审核中",
    "REFUNDED": "已退款",
    "FAILED": "支付失败",
}

WAYBILL_CN = {
    "CREATED": "已下单", "COLLECTED": "已揽收", "TRANSPORT": "运输中",
    "DISPATCH": "派送中", "SIGNED": "已签收", "EXCEPTION": "异常",
    "CANCELLED": "已取消",
}

# 运单到了这些状态，包裹已经在路上，"运输中"这类话术才有意义
IN_TRANSIT = {"COLLECTED", "TRANSPORT", "DISPATCH"}

# ===== 结论分类（决定播报口径） =====

# 终态优先级最高：钱退了 / 货不发了，这两条压倒一切
TERMINAL = {
    "REFUNDED": "该订单款项**已退款**，包裹不再发出。",
    "CANCELLED": "该订单**已取消**，包裹不再发出。",
}


def _fmt_time(s) -> str:
    if not s:
        return ""
    return str(s).replace("T", " ")[:19]


def _yuan(v) -> str:
    try:
        return f"{float(v):.2f}"
    except (TypeError, ValueError):
        return "-"


# ===== 三份事实的抓取 =====

def _fetch_payment(order_no: str) -> dict:
    """支付/退款流水（最权威的资金事实）。

    带 X-Internal-Token：P1-3 之后 GET /pay/{orderNo} 要求归属用户或管理员，
    AI 聚合事实时不代表单个用户身份，用内部令牌放行。
    """
    try:
        r = httpx.get(
            f"{settings.payment_service_url}/pay/{order_no}",
            headers={"X-Internal-Token": settings.internal_api_token},
            timeout=4.0,
        )
        if r.status_code != 200:
            return {"ok": False}
        payload = r.json()
        data = (payload.get("data") if isinstance(payload, dict) else None) or {}
        if not isinstance(data, dict) or not data.get("status"):
            return {"ok": False}
        return {"ok": True, **(data if isinstance(data, dict) else {})}
    except Exception:
        return {"ok": False}


def _fetch_waybill(express_no: str) -> dict:
    """运单状态（物流轨迹）。"""
    if not express_no:
        return {"ok": False}
    try:
        r = httpx.get(f"{settings.logistics_service_url}/waybills/{express_no}",
                      headers={"X-Internal-Token": settings.internal_api_token}, timeout=4.0)
        if r.status_code != 200:
            return {"ok": False}
        payload = r.json()
        data = (payload.get("data") if isinstance(payload, dict) else None) or {}
        if not isinstance(data, dict) or not data.get("expressNo"):
            return {"ok": False}
        return {"ok": True, **data}
    except Exception:
        return {"ok": False}


def _fetch_order(order_no: str) -> dict:
    """订单状态（内部接口，直连不经网关）。"""
    if not order_no:
        return {"ok": False}
    try:
        r = httpx.get(f"{settings.order_service_url}/orders/_status?orderNo={order_no}", timeout=4.0)
        if r.status_code != 200:
            return {"ok": False}
        payload = r.json()
        data = (payload.get("data") if isinstance(payload, dict) else None) or {}
        if not isinstance(data, dict) or not data.get("status"):
            return {"ok": False}
        return {"ok": True, **data}
    except Exception:
        return {"ok": False}


def gather(order_no: str = "", express_no: str = "") -> dict:
    """并行抓取三份事实。任一源失败不影响其他源，降级但不编造。"""
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        f_pay = pool.submit(_fetch_payment, order_no)
        f_wb = pool.submit(_fetch_waybill, express_no)
        f_od = pool.submit(_fetch_order, order_no)
        pay = f_pay.result()
        wb = f_wb.result()
        od = f_od.result()
    return {"payment": pay, "waybill": wb, "order": od}


# ===== 合成唯一权威结论 =====

def decide(facts: dict) -> dict:
    """按业务优先级合成结论。

    返回 {level, title, lines[], inconsistent, conflicts[]}
    level: terminal（已退款/已取消）| paid（已支付未退款）|
           in_transit（在途）| created（已下单）| pending（待支付）| unknown（查不到）
    """
    pay = facts.get("payment") or {}
    wb = facts.get("waybill") or {}
    od = facts.get("order") or {}

    pay_s = (pay.get("status") or "").upper()
    wb_s = (wb.get("status") or "").upper()
    od_s = (od.get("status") or "").upper()

    real_no = order_no_or(pay, wb, od)
    express = wb.get("expressNo") or pay.get("expressNo") or ""

    lines: list[str] = []
    conflicts: list[str] = []

    # --- 1) 最高优先级：已退款 / 已取消 ---
    if pay_s == "REFUNDED":
        lines.append(f"·款项状态：**已退款**（¥{_yuan(pay.get('refundAmount') or pay.get('amount'))} 已原路退回）")
        if pay.get("refundHandledAt"):
            lines.append(f"· 退款完成时间：{_fmt_time(pay.get('refundHandledAt'))}")
        if pay.get("refundHandler"):
            lines.append(f"· 处理人：{pay.get('refundHandler')}")
        lines.append("· 包裹状态：本次退款已终止配送，包裹不会继续发出。")
        # 一致性检查：钱退了但运单还在路上= 脏数据，必须报
        if wb_s and wb_s != "CANCELLED" and wb_s in IN_TRANSIT | {"CREATED"}:
            conflicts.append(
                f"支付状态为「已退款」，但运单状态仍为「{WAYBILL_CN.get(wb_s, wb_s)}」，两侧未同步")
        if od_s and od_s != "CANCELLED":
            conflicts.append(
                f"支付状态为「已退款」，但订单状态仍为「{od_s}」，两侧未同步")
        return {
            "level": "terminal", "code": "REFUNDED",
            "title": f"订单 {real_no}（运单 {express}）**已退款**",
            "lines": lines, "inconsistent": bool(conflicts),
            "conflicts": conflicts, "orderNo": real_no, "expressNo": express,
            "facts": facts,
        }

    # --- 2) 已取消 ---
    if od_s == "CANCELLED" or wb_s == "CANCELLED":
        if pay_s == "PAID":
            conflicts.append("订单/运单已取消，但支付状态仍为「已支付」，存在漏账风险")
        lines.append("· 订单状态：**已取消**")
        lines.append("· 包裹状态：不再发出")
        if pay_s == "PAID":
            lines.append(f"· 款项状态：仍为已支付（¥{_yuan(pay.get('amount'))}），退款处理中或需人工核实")
        return {
            "level": "terminal", "code": "CANCELLED",
            "title": f"订单 {real_no}（运单 {express}）**已取消**",
            "lines": lines, "inconsistent": bool(conflicts),
            "conflicts": conflicts, "orderNo": real_no, "expressNo": express,
            "facts": facts,
        }

    # --- 3) 退款审核中 ---
    if pay_s == "REFUNDING":
        lines.append("· 款项状态：**退款审核中**（快递已进入配送环节，按规则需管理员确认）")
        if pay.get("refundAppliedAt"):
            lines.append(f"· 申请时间：{_fmt_time(pay.get('refundAppliedAt'))}")
        lines.append("· 包裹状态：" + (f"{WAYBILL_CN.get(wb_s, wb_s)}" if wb_s else "-"))
        lines.append("管理员审核通过后原路退回，结果会在「通知中心」第一时间通知你。")
        return {
            "level": "terminal", "code": "REFUNDING",
            "title": f"订单 {real_no}（运单 {express}）退款**审核中**",
            "lines": lines, "inconsistent": False, "conflicts": [],
            "orderNo": real_no, "expressNo": express, "facts": facts,
        }

    # --- 4) 已支付但未退款 ---
    if pay_s == "PAID":
        lines.append(f"· 款项状态：**已支付**（¥{_yuan(pay.get('amount'))}，尚未退款）")
        if pay.get("paidAt"):
            lines.append(f"· 支付时间：{_fmt_time(pay.get('paidAt'))}")
        lines.append(f"· 包裹状态：{WAYBILL_CN.get(wb_s, wb_s) if wb_s else '未知'}")
        return {
            "level": "paid", "code": "PAID",
            "title": f"订单 {real_no}（运单 {express}）已支付，未退款",
            "lines": lines, "inconsistent": False, "conflicts": [],
            "orderNo": real_no, "expressNo": express, "facts": facts,
        }

    # --- 5) 待支付 ---
    if pay_s == "PENDING":
        lines.append(f"· 款项状态：**待支付**（¥{_yuan(pay.get('amount'))}）")
        lines.append("这笔订单还没完成支付。如需支付请在「我的订单」里打开支付窗口。")
        return {
            "level": "pending", "code": "PENDING",
            "title": f"订单 {real_no}（运单 {express}）待支付",
            "lines": lines, "inconsistent": False, "conflicts": [],
            "orderNo": real_no, "expressNo": express, "facts": facts,
        }

    # --- 6) payment 记录缺失/状态为空时的降级：按订单/运单状态兜底 ---
    # 场景：AI 代下单后未立即调用 prepay，payment-service 无记录，
    #       但 order-service 已生成运单。此时不能因 payment 查不到就转人工，
    #       应如实播报「已下单/在途」。归属校验已通过，不会越权。
    if wb_s in IN_TRANSIT:
        lines.append(f"· 订单状态：**已下单**")
        lines.append(f"· 包裹状态：**{WAYBILL_CN.get(wb_s, wb_s)}**")
        lines.append("· 款项状态：暂未查询到支付记录")
        return {
            "level": "in_transit", "code": wb_s,
            "title": f"订单 {real_no}（运单 {express}）{WAYBILL_CN.get(wb_s, wb_s)}",
            "lines": lines, "inconsistent": False, "conflicts": [],
            "orderNo": real_no, "expressNo": express, "facts": facts,
        }
    if wb_s == "CREATED" or od_s == "CREATED":
        lines.append(f"· 订单状态：**已下单**")
        lines.append(f"· 包裹状态：**已下单，等待揽收**")
        if not pay_s:
            lines.append("· 款项状态：暂未查询到支付记录")
        return {
            "level": "created", "code": "CREATED",
            "title": f"订单 {real_no}（运单 {express}）已下单",
            "lines": lines, "inconsistent": False, "conflicts": [],
            "orderNo": real_no, "expressNo": express, "facts": facts,
        }

    # --- 7) 库中查不到任何事实 → 交给上层转人工，绝不猜 ---
    return {
        "level": "unknown", "code": "UNKNOWN",
        "title": "", "lines": [], "inconsistent": False, "conflicts": [],
        "orderNo": real_no, "expressNo": express, "facts": facts,
    }


def order_no_or(pay: dict, wb: dict, od: dict) -> str:
    return (pay.get("orderNo") or wb.get("orderNo") or od.get("orderNo") or "-")


# ===== 对外主入口 =====

def query(user_id, text: str = "", session_id: str = "default") -> dict:
    """AI 回答订单相关问题前的统一入口。

    返回：
      {ok: True,  message, orderNo, expressNo, level}
      {ok: False, message, needHuman: True, orderNo}← 库中查不到，转人工
    """
    from app import memory

    order_no = (refund_tools.extract_order_no(text) or "").strip()
    express_no = (refund_tools.extract_express_no(text) or "").strip()
    if not order_no and not express_no:
        order_no = memory.last_order_no(user_id, session_id or "default") or ""
    if not order_no and not express_no:
        express_no = memory.last_express_no(user_id, session_id or "default") or ""

    if not order_no and not express_no:
        return {"ok": False, "needHuman": False,
                "message": "请把订单号或运单号发我（例如 SF1234567890），我立刻帮你查真实状态。"}

    # ★ 安全红线：先在【本人订单】里匹配，绝不拿用户乱报的单号直接查三个库
    order, note = refund_tools.resolve_order(user_id, text=text,
                                            order_no=order_no, express_no=express_no)
    if not order:
        # 关键：**带了单号但匹配不到本人订单**，必须阻断，绝不能回落到裸查运单。
        #   旧 track_express 只按 expressNo 查 logistics，不校验归属 ——
        #   任何人报别人的单号都能查到别人的物流轨迹（越权）。
        #   注意与「用户压根没给单号」区分：那是澄清场景，可以放行让上层提示要单号。
        user_gave_no = bool(order_no or express_no)
        return {"ok": False, "needHuman": False, "denied": user_gave_no,
                "message": note or "没在你的订单里找到这个单号，请核对一下订单号或运单号。"}

    real_order_no = order.get("orderNo") or order_no
    real_express_no = order.get("expressNo") or express_no

    facts = gather(real_order_no, real_express_no)
    verdict = decide(facts)

    # 库里有这个订单，但三份事实全查不到（服务异常/数据缺失）→ 转人工，不猜
    if verdict["level"] == "unknown":
        return {"ok": False, "needHuman": True, "orderNo": real_order_no,
                "expressNo": real_express_no,
                "message": (f"订单 {real_order_no} 我暂时没能从系统中读取到完整的运单与资金记录，"
                            f"为了不给你错误的信息，我已转接人工客服帮你核实。")}

    lines = [verdict["title"]]
    lines += verdict["lines"]

    # 三源矛盾：明确告知 + 触发转人工，绝不挑一个糊弄
    if verdict["inconsistent"]:
        lines.append("")
        lines.append("⚠️ 我发现系统里这条记录的状态对不上：")
        for c in verdict["conflicts"]:
            lines.append(f"· {c}")
        lines.append("以**款项状态**为准。我已把这个数据不一致的问题转给人工客服处理。")

    tail = "以上均来自系统实时记录，不是估算结果。"
    return {"ok": True, "message": "\n".join(lines) + "\n" + tail,
            "orderNo": real_order_no, "expressNo": real_express_no,
            "level": verdict["level"], "verdict": verdict}


def report_inconsistency(user_id, order_no: str, conflicts) -> dict:
    """把「数据不一致」建成工单给管理端。调用方应 try/except 兜底。"""
    content = (f"AI 客服在回答用户订单状态时，发现跨服务数据不一致。\n"
               f"订单号：{order_no or '未提供'}\n"
               f"不一致点：\n" + "\n".join(f"· {c}" for c in (conflicts or ["(未提供)"])))
    res = httpx.post(
        settings.ticket_service_url + "/tickets",
        headers={"X-User-Id": str(user_id)},
        json={"type": "OTHER", "title": f"数据不一致 {order_no}"[:50],
              "content": content[:500], "orderNo": order_no or None},
        timeout=10.0,
    )
    if res.status_code == 200:
        payload = res.json()
        data = (payload.get("data") if isinstance(payload, dict) else None) or {}
        return {"ok": True, "ticketId": data.get("id")}
    return {"ok": False}
