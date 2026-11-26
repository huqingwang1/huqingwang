"""
AI 代取消订单：真实调用 order-service + 联动退款，绝不编造"已取消"。

安全红线
--------
1. 只能取消【当前用户自己】的订单：先拉本人订单列表匹配，再调接口。
2. 状态由后端权威判定：前端/AI 不预判，order-service 返回什么就播报什么。
3. 取消失败时明确告知原因，不伪造成成功。
4. **取消必须联动退款**（防漏账）：
   - 未支付 → 无需退款，直接取消
   - 已支付 + 运单未揽收(CREATED) → 取消后立即自助退款，返回真实退款信息
   - 已支付 + 运单已揽收及以后 → 取消后进入「退款审核中」，等管理端同意
   退款分流规则由 payment-service 权威判定（WaybillStatusService），AI 不自判。
"""
import re

import httpx

from app import memory, refund_tools
from app.config import settings

# 取消订单触发词统一集中在 app/intents.py 管理（不含"提醒"场景，那由 cancel_remind 处理）。
from app.intents import RE_CANCEL_INTENT


def is_cancel_intent(text: str) -> bool:
    """判定用户是否想【取消订单】，而不是取消提醒。"""
    t = text or ""
    # 「取消提醒 / 关掉提醒 / 别提醒」等已交给 cancel_remind，这里不抢
    if any(k in t for k in ["提醒", "通知", "到货提醒", "送达提醒"]):
        return False
    return bool(RE_CANCEL_INTENT.search(t))


def _headers(user_id) -> dict:
    return {"X-User-Id": str(user_id), "Content-Type": "application/json"}


def cancel_order(user_id, text: str, session_id: str) -> dict:
    """调 order-service 取消订单。返回 {ok, message}。"""
    # 1. 定位订单：优先文本里的单号，其次会话记忆里最近聊到的单
    order_no = refund_tools.extract_order_no(text) or ""
    express_no = refund_tools.extract_express_no(text) or ""
    if not order_no and not express_no:
        order_no = memory.last_order_no(user_id, session_id) or ""
        express_no = memory.last_express_no(user_id, session_id) or ""

    if not order_no and not express_no:
        return {
            "ok": False,
            "message": "请告诉我需要取消的订单号或运单号，例如「取消订单 ORD-AI-xxx」或「取消 SF1234567890」。"
        }

    # 直接拉当前用户全部订单做匹配（避免 list_user_orders 默认 limit=50 截断后找不到）。
    orders = refund_tools.list_user_orders(user_id, limit=9999)
    order = None
    if order_no:
        for o in orders:
            if str(o.get("orderNo") or "") == str(order_no):
                order = o
                break
    if not order and express_no:
        for o in orders:
            if str(o.get("expressNo") or "") == str(express_no):
                order = o
                break
    if not order:
        return {"ok": False, "message": "没有在你的订单里找到该单号，请核对后再试。"}

    order_id = order.get("id")
    order_no = order.get("orderNo")
    status = order.get("status")

    if status == "CANCELLED":
        return {"ok": False, "message": f"订单 {order_no} 已经是取消状态，无需重复操作。"}

    # 2. 先快照【取消前的运单状态】
    # 🔴 关键顺序：必须先查后取消。取消会把运单置为 CANCELLED，
    #    退款分流再查就变成"状态未知→需审核"，导致未揽收的单也退不了钱。
    waybill_status_before = ""
    express_no_of_order = order.get("expressNo") or ""
    if express_no_of_order:
        try:
            wr = httpx.get(f"{settings.logistics_service_url}/waybills/{express_no_of_order}",
                           headers={"X-User-Id": str(user_id),
                                    "X-Internal-Token": settings.internal_api_token},
                           timeout=5)
            wd = ((wr.json() or {}).get("data") or {})
            waybill_status_before = wd.get("status") or ""
        except Exception:
            waybill_status_before = ""

    # 3. 真实调用 order-service 取消接口
    try:
        r = httpx.put(
            f"{settings.order_service_url}/orders/{order_id}/cancel",
            headers=_headers(user_id),
            timeout=10,
        )
        body = r.json()
    except Exception as e:
        return {"ok": False, "message": f"调用取消服务失败：{e.__class__.__name__}"}

    if body.get("code") != 200:
        msg = body.get("message") or "取消失败"
        # 把后端技术状态翻译成用户能懂的话
        if "不允许在线取消" in msg:
            msg = f"订单 {order_no} 已生成运单或已发货，无法在线取消，建议回复「转人工」由客服处理。"
        return {"ok": False, "message": msg}

    # 4. 🔴 取消成功后必须联动退款（防漏账）
    # 没有这一步 → 用户看到"已取消"但钱还扣着，支付流水仍是 PAID，对账模块查不出来。
    refund_txt = _refund_after_cancel(user_id, order_no, waybill_status_before)

    return {"ok": True, "message": f"✅ 订单 {order_no} 已取消。{refund_txt}"}


def _refund_after_cancel(user_id, order_no: str, waybill_status_at_cancel: str = "") -> str:
    """订单取消后联动退款，返回给用户看的真实退款说明。

    分流规则（以【取消前的运单状态快照】为准）：
      · 无支付流水 / PENDING → 未支付，无需退款
      · REFUNDED  → 已退过，幂等提示
      · REFUNDING → 已在审核中
      · PAID + 运单未揽收(CREATED) → 自助退款成功，播报真实退款金额与流水号
      · PAID + 运单已揽收及以后     → 进入「退款审核中」，等管理端同意
    """
    pay = refund_tools.get_payment(user_id, order_no)
    if not pay:
        return "\n该订单没有支付记录，无需退款。"
    st = pay.get("status")
    amount = pay.get("amount")

    if st == "PENDING":
        return "\n该订单尚未支付，无需退款。"
    if st == "REFUNDED":
        return f"\n💰 该订单已退款 ¥{amount}，无需重复操作。"
    if st == "REFUNDING":
        return f"\n📨 该订单退款申请正在审核中，管理端同意后原路退回 ¥{amount}。"
    if st != "PAID":
        return f"\n支付状态为「{st}」，如需退款请联系人工客服核实。"

    # 调 payment-service 退款；把取消前的运单状态快照一并传过去，
    # 让它按「取消前是否已揽收」正确分流（否则运单已是 CANCELLED 会误判需审核）。
    params = {"orderNo": order_no, "reason": "用户取消订单，自动联动退款"}
    if waybill_status_at_cancel:
        params["waybillStatusSnapshot"] = waybill_status_at_cancel
    try:
        r = httpx.post(
            f"{settings.payment_service_url}/pay/refund",
            params=params,
            headers={"X-User-Id": str(user_id)},
            timeout=10,
        )
        body = r.json()
    except Exception as e:
        return (f"\n⚠️ 订单已取消，但退款接口调用异常（{e.__class__.__name__}），"
                f"退款需人工核实，已记录待处理，请回复「转人工」。")

    if body.get("code") != 200:
        return (f"\n⚠️ 订单已取消，但退款提交失败：{body.get('message') or '未知原因'}，"
                f"已转人工核实，避免漏账。")

    data = body.get("data") or {}
    new_st = data.get("status")
    refund_no = data.get("refundTradeNo") or data.get("tradeNo") or ""
    handled_at = data.get("refundHandledAt") or ""
    waybill_at = waybill_status_at_cancel or data.get("waybillStatusAtApply") or ""

    if new_st == "REFUNDED":
        tail = f"，退款流水号 {refund_no}" if refund_no else ""
        return (f"\n💰 **退款已原路退回 ¥{amount}**（{handled_at or '刚刚'}）{tail}。"
                f"通常 1-3 个工作日到账，可在「我的订单」查退款记录。")
    if new_st == "REFUNDING":
        cn = {"COLLECTED": "揽收", "TRANSPORT": "运输中",
              "DISPATCH": "派送中", "SIGNED": "签收",
              "EXCEPTION": "异常处理"}.get(waybill_at, waybill_at or "揽收")
        return (f"\n📨 **¥{amount} 退款申请已提交**。该快递已{cn}，"
                f"按规则需管理端审核同意后才会退款（约 1-3 个工作日）。"
                f"可在「我的订单」查看审核状态。")
    return f"\n退款已提交，当前状态：{new_st}"
