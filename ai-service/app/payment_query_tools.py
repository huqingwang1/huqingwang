"""
支付 / 退款 **状态查询**（只读，不改任何数据）。

为什么必须单独一个意图
----------------------
原来用户问「我的退款到账了吗」「钱退了吗」，会落到 ``refund``（发起退款）意图，
于是 AI 拿build_refund_plan 去判资格，返回的是「已经退过款了，无需重复申请」
这类**申请侧**话术 —— 用户问的是「退没退、什么时候退」，答非所问，
更糟的是在 PAID 状态下会重新弹一张退款确认卡，像是在催他再退一次。

所以这里提供独立的查询能力：只读 payment-service 的真实流水，
把 ``status / amount / refundAmount / tradeNo / refundHandledAt`` 如实播报。

安全红线（与 refund_tools 一致，不打折）
----------------------------------------
1. **只能查本人订单**：先取当前用户的订单列表再匹配 orderNo，
   绝不直接拿用户报的 orderNo 去调 payment-service —— 那等于越权查他人资金。
2. **不经LLM 自由生成**：本模块产出的话术就是最终回复，
   走确定性分支（ACTION_INTENTS），LLM 不参与，避免编造「已退款」。
"""
import re

import httpx

from app.config import settings
from app import refund_tools

# ===== 意图关键词 =====
# 查询语境：句子里带这些词说明用户是「问状态」而不是「要发起退款」。
# ⚠️ 必须在 refund_tools.RE_REFUND_INTENT 之前判定，否则「退款到账了吗」
#    会因为含「退款」二字被当成发起退款。
RE_PAY_QUERY = re.compile(
    r"(退款.*(到账|到帐|退了吗|退了没|成功了吗|进度|状态|什么时候|多久|处理了|审核)"
    r"|(到账|到帐).*退款"
    r"|(退钱|退的|退的款|退回).*(了吗|了没|没|多少|什么时候|到哪|进度)"
    r"|(钱|运费).*(退|返还).*(了吗|了没|没)"
    r"|(查|看|查询|看看).*(支付|付款|退款|退钱).*(记录|状态|情况|流水|详情)"
    r"|(支付|付款).*(状态|记录|成功了吗|到账)"
    r"|(有没有|是否).*(退|退款|退钱)"
    r"|(退|退款).*(审核|被驳回|驳回了|通过了)"
    r")"
)

# 明确是「发起退款」的强动词，出现时即使含查询词也按退款意图处理
RE_REFUND_APPLY = re.compile(
    r"(我要|我想|申请|发起|帮我|给我|重新|再).{0,6}(退款|退钱|退单|退货)"
    r"|(退款|退钱|退单)\s*(申请|一下)"
)


def is_payment_query(text: str) -> bool:
    """判断是否「查询支付/退款状态」。申请退款（我要退款）不算。"""
    t = (text or "").strip()
    if not t:
        return False
    if RE_REFUND_APPLY.search(t):
        return False
    return bool(RE_PAY_QUERY.search(t))


# ===== 状态映射（只做展示，事实来源永远是后端返回的 status）=====

_STATUS_CN = {
    "PENDING": "待支付",
    "PAID": "已支付",
    "REFUNDING": "退款审核中",
    "REFUNDED": "已退款",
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


def query_payment_status(user_id, text: str = "", session_id: str = "default") -> dict:
    """查真实支付/退款状态。

    返回 {ok, message, orderNo?, payment?}：
      - ok=False 时 message 是面向用户的说明（未找到订单 / 未支付）
      - ok=True  时 message 已含全部真实字段，可直接作为回复
    """
    from app import memory

    order_no = (refund_tools.extract_order_no(text) or "").strip()
    express_no = (refund_tools.extract_express_no(text) or "").strip()
    # 会话记忆兜底：用户说「我的退款到账了吗」往往不带单号
    if not order_no and not express_no:
        order_no = memory.last_order_no(user_id, session_id or "default") or ""

    if not order_no and not express_no:
        # 没说单号也没记忆：列最近几笔，让用户选
        orders = refund_tools.list_user_orders(user_id, limit=5)
        if not orders:
            return {"ok": False, "message": "你目前还没有订单记录，暂时没有可查的支付或退款记录哦～"}
        lines = ["我查到你有这几笔订单，你想查哪一笔的支付/退款状态？"]
        for o in orders[:5]:
            lines.append(f"· 订单 {o.get('orderNo')}"
                         + (f"（运单 {o.get('expressNo')}）" if o.get("expressNo") else ""))
        lines.append("把订单号或运单号发我，我立刻帮你查真实状态。")
        return {"ok": False, "message": "\n".join(lines)}

    # ★ 安全红线：先在【本人订单】里匹配，匹配不到就拒绝，绝不直接查 payment-service
    order, note = refund_tools.resolve_order(user_id, text=text,
                                            order_no=order_no, express_no=express_no)
    if not order:
        return {"ok": False, "message": note or "没找到对应订单，请核对订单号或运单号。"}

    real_no = order.get("orderNo")
    pay = refund_tools.get_payment(user_id, real_no)
    if not pay:
        return {"ok": False,
                "message": f"订单 {real_no} 目前**还没有支付记录**，属于未支付状态，没有可退款项。"}

    status = (pay.get("status") or "").upper()
    amount = _yuan(pay.get("amount"))
    refund_amount = _yuan(pay.get("refundAmount") or pay.get("amount"))
    trade_no = pay.get("tradeNo") or "-"
    express = pay.get("expressNo") or order.get("expressNo") or "-"
    paid_at = _fmt_time(pay.get("paidAt"))
    handled_at = _fmt_time(pay.get("refundHandledAt"))
    applied_at = _fmt_time(pay.get("refundAppliedAt"))
    handler = pay.get("refundHandler") or "-"
    remark = pay.get("refundRemark") or ""
    reason = pay.get("refundReason") or ""

    head = f"订单 {real_no}（运单 {express}）的真实支付状态：\n"
    body = f"· 当前状态：**{_STATUS_CN.get(status, status)}**\n"

    if status == "REFUNDED":
        body += f"· 退款金额：¥{refund_amount}（已原路退回）\n"
        body += f"· 退款完成时间：{handled_at or '刚刚'}\n"
        if handler != "-":
            body += f"· 处理人：{handler}\n"
        body += "💰 钱已经退回原支付渠道，通常 1-3 个工作日到账，可留意一下银行卡/支付账户余额。"
    elif status == "REFUNDING":
        body += f"· 申请退款金额：¥{refund_amount}\n"
        body += f"· 申请时间：{applied_at or '-'}\n"
        body += "⏳ 你的退款申请还在**审核中**（快递已进入配送环节，按规则需管理员确认）。\n"
        body += "管理员审核通过后就会原路退回，通过与否会第一时间在「通知中心」通知你。"
    elif status == "PAID":
        body += f"· 实付金额：¥{amount}\n"
        body += f"· 支付流水号：{trade_no}\n"
        if paid_at:
            body += f"· 支付时间：{paid_at}\n"
        body += "这笔钱**尚未退款**。若包裹未揽收可直接申请退款；已揽收则需管理员审核。"
    else:  # PENDING
        body += f"· 待付金额：¥{amount}\n"
        body += "这笔订单还没有完成支付。如需支付请在「我的订单」里打开支付窗口。"

    if reason:
        body += f"\n· 退款原因：{reason}"
    if remark and status != "REFUNDED":
        body += f"\n· 审核备注：{remark}"

    tail = "\n以上状态来自支付系统实时流水，不是估算结果。"
    return {"ok": True, "message": head + body + tail,
            "orderNo": real_no, "payment": pay}