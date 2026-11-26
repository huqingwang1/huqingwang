"""
AI 代退款：意图识别 + 订单定位 + 退款资格预判 + 提交退款。

与下单模块（order_tools.py）同样的设计原则：
**AI 只收集信息 + 引导确认，绝不替用户做资金决策。**

三条硬性安全红线（不可绕过）
--------------------------------
1. **只能退本人订单**：任何时候都要用 X-User-Id 去order-service 查该订单，
   校验 order.userId == 当前用户，否则拒绝。对应 payment-service 的
   POST /pay/refund **没有订单归属校验**（只校验支付流水存在），
   这道防线只能由本模块补上。
2. **金额 >阈值 一律转人工**：AI 不自主决策大额资金。
3. **AI 不自行调用退款接口**：必须由前端确认卡按钮触发 /refund/confirm。

金额阈值：AUTO_REFUND_LIMIT = 50.0 元
退款分流（与 payment-service 的规则一致）：
   未送达(CREATED)        → 自助退款，直接 REFUNDED
   已送达/已揽收 及 大额  → 转「待审核」或人工
"""
import re
from datetime import datetime

import httpx

from app.config import settings

# AI 可自主处理退款的最大金额（元）。超过一律转人工。
AUTO_REFUND_LIMIT = 50.0

# 退款/订单意图正则与关键词统一集中在 app/intents.py 管理（避免散落、便于调措辞）。
# 注意：extract_express_no 仍用 group(0) 返回「带前缀的完整运单号」，与订单库 expressNo 存储一致。
from app.intents import (
    RE_REFUND_INTENT,
    RE_REFUND_QUESTION,
    RE_ORDER_NO,
    RE_EXPRESS_NO,
    RE_AMOUNT,
)

# 退款原因映射（关键词 → 标准原因，便于管理端统计）
REASON_MAP = {
    "不想要": "USER_CHANGED_MIND",
    "不买了": "USER_CHANGED_MIND",
    "不寄了": "USER_CHANGED_MIND",
    "地址写错": "WRONG_ADDRESS",
    "地址错了": "WRONG_ADDRESS",
    "地址不对": "WRONG_ADDRESS",
    "填错了": "WRONG_INFO",
    "填错": "WRONG_INFO",
    "太贵": "TOO_EXPENSIVE",
    "太慢了": "TOO_SLOW",
    "慢": "TOO_SLOW",
    "坏了": "DAMAGED",
    "破损": "DAMAGED",
    "丢了": "LOST",
    "遗失": "LOST",
    "没收到": "NOT_RECEIVED",
    "没派送": "NOT_DELIVERED",
}


def is_refund_intent(text: str) -> bool:
    return bool(RE_REFUND_INTENT.search(text or ""))


def is_refund_question(text: str) -> bool:
    """「能不能退款」是咨询，不是发起。"""
    return bool(RE_REFUND_QUESTION.search(text or ""))


def guess_reason(text: str):
    """从用户描述里猜退款原因（返回标准码+ 中文）。"""
    t = text or ""
    for kw, code in REASON_MAP.items():
        if kw in t:
            return code, kw
    return "OTHER", "未说明"


def extract_order_no(text: str):
    """从文本里抽订单号（ORD-xxx）。抽不到再试运单号（SFxxx）。"""
    m = RE_ORDER_NO.search(text or "")
    if m:
        return m.group(0)
    return None


def extract_express_no(text: str):
    """抽运单号（SF/YTO/ZTO… + 数字）。

    ⚠️ 必须支持运单号：用户手里通常只有快递面单上的运单号，
    不知道系统订单号。只认 ORD- 会导致用户「明明有订单却说没有」。
    """
    m = RE_EXPRESS_NO.search(text or "")
    return m.group(0) if m else None


def find_order_by_express(user_id, express_no: str):
    """按运单号在【当前用户自己的订单】里反查订单。

    实现方式：拉本人订单列表 → 逐个比对 expressNo。
    为什么不用 logistics-service 的 /waybills/{expressNo}：
    那接口不带用户维度，靠它反查等于允许越权（拿到别人的运单号就能查）。
    """
    if not express_no:
        return None
    for o in list_user_orders(user_id, limit=50):
        if str(o.get("expressNo") or "") == str(express_no):
            return o
    return None


def resolve_order(user_id, text: str = "", order_no: str = "", express_no: str = ""):
    """把用户给的任意标识（订单号 / 运单号 / 都没给）解析成本人的订单。

    返回 (order, note)；找不到时 order=None，note 说明原因。
    """
    order_no = (order_no or "").strip() or (extract_order_no(text) or "")
    express_no = (express_no or "").strip() or (extract_express_no(text) or "")

    if order_no:
        o = find_order_by_no(user_id, order_no)
        if o:
            return o, ""
        return None, f"没有在你的订单里找到订单号 {order_no}。请确认订单号是否正确。"

    if express_no:
        o = find_order_by_express(user_id, express_no)
        if o:
            return o, ""
        return None, (f"没有在你的订单里找到运单号 {express_no}。"
                      f"运单号对应不上时，可能是这笔订单不属于当前账号，"
                      f"或订单还没生成运单。请核对一下。")

    return None, ""


def extract_amount(text: str):
    m = RE_AMOUNT.search(text or "")
    if not m:
        return None
    try:
        return float(m.group(1))
    except ValueError:
        return None


def _headers(user_id) -> dict:
    return {"X-User-Id": str(user_id), "Content-Type": "application/json"}


def _get(url, user_id, **kw):
    """GET + 解包 {code,message,data}，返回 data 或 None。"""
    try:
        r = httpx.get(url, headers={"X-User-Id": str(user_id)}, timeout=8, **kw)
        body = r.json()
    except Exception:
        return None
    if body.get("code") == 200:
        return body.get("data")
    return None


def _post(url, user_id, **kw):
    try:
        r = httpx.post(url, headers=_headers(user_id), timeout=10, **kw)
        body = r.json()
    except Exception as ex:
        return {"ok": False, "message": f"服务调用失败：{ex.__class__.__name__}"}
    if body.get("code") == 200:
        return {"ok": True, "data": body.get("data")}
    return {"ok": False, "message": body.get("message") or "操作失败"}


def list_user_orders(user_id, limit: int = 10) -> list:
    """拉当前用户的订单（用于 AI 列出可退款项让用户选）。

    ⚠️ 后端 GET /orders 默认按创建正序返回（最旧在前）。
    之前直接 data[:limit] 截断，老账号的新订单永远进不了扫描窗口——
    表现为「明明刚下单且已支付，AI 却说没有可退的订单」。
    这里按 id 倒序（id 越大越新）后再截断，保证最近的订单优先参与判定。
    """
    data = _get(settings.order_service_url + "/orders", user_id)
    if not isinstance(data, list):
        return []
    try:
        data = sorted(data, key=lambda o: int(o.get("id") or 0), reverse=True)
    except (TypeError, ValueError):
        pass
    return data[:limit]


def get_order_detail(user_id, order_id) -> dict:
    """按订单 id 查详情（order-service 的 /orders/{id} 用的是 id 不是 orderNo）。"""
    d = _get(f"{settings.order_service_url}/orders/{order_id}", user_id)
    return d if isinstance(d, dict) else {}


def find_order_by_no(user_id, order_no: str):
    """按订单号在【当前用户自己的订单】里找。

    这是安全红线 1 的落地点：先取本人订单列表，再在列表里匹配，
    找不到就返回 None —— 绝不能直接拿 orderNo 去调退款接口。
    """
    orders = list_user_orders(user_id, limit=50)
    for o in orders:
        if str(o.get("orderNo")) == str(order_no):
            return o
    return None


def get_payment(user_id, order_no: str):
    """查支付流水。返回 None = 该订单未支付/无流水。"""
    state, payment = payment_lookup(user_id, order_no)
    return payment if state == "ok" else None


def payment_lookup(user_id, order_no: str):
    """查支付流水，并区分「确实没有记录（未支付）」和「查询失败」。

    返回 (state, payment)：state ∈ {"ok", "missing", "error"}。
    之前 get_payment 把 404（未支付，正常业务态）和服务异常都吞成 None，
    导致未支付订单被笼统提示「没有支付记录，无法退款」，
    用户不知道下一步该取消订单还是先去支付。
    """
    try:
        r = httpx.get(f"{settings.payment_service_url}/pay/{order_no}",
                      headers={"X-User-Id": str(user_id)}, timeout=8)
        body = r.json()
    except Exception:
        return "error", None
    if body.get("code") == 200:
        return "ok", body.get("data")
    if body.get("code") == 404:
        return "missing", None
    return "error", None


def refund_precheck(order_no: str):
    """问payment-service：该订单退款是否需要管理员审核（内部服务，不带身份）。"""
    try:
        r = httpx.get(f"{settings.payment_service_url}/pay/refund-precheck",
                      params={"orderNo": order_no}, timeout=8)
        body = r.json()
    except Exception:
        return None
    if body.get("code") == 200:
        return body.get("data")
    return None


def build_refund_plan(user_id, order_no: str, reason_text: str = "",
                      express_no: str = "") -> dict:
    """生成退款方案（只读，不改数据）。前端确认卡据此渲染。

    order_no / express_no 传其一即可，都为空则从 reason_text 里抽。

    返回 {ok, order, payment, plan:{mode,amount,needAudit,hint,title}, message}
    mode: self_service（可自助）/ audit（转审核）/ manual（转人工）/ rejected（不能退）
    """
    order, note = resolve_order(user_id, text=reason_text,
                                order_no=order_no, express_no=express_no)
    if not order:
        return {"ok": False,
                "message": note or "没找到要退款的订单。请把订单号或运单号发我。"}
    order_no = order.get("orderNo")
    state, payment = payment_lookup(user_id, order_no)
    if state == "missing":
        # 未支付订单无款可退（业务上正确的拒绝），但要给用户可操作的出路：
        # 不想要了 → 取消订单；想要包裹 → 先去支付
        return {"ok": False,
                "message": (f"订单 {order_no} 还没有支付，暂时无款可退。"
                            f"不想要了可以直接取消订单（回复「取消 {order_no}」"
                            f"或在「我的订单」里操作）；想要包裹的话先完成支付。")}
    if state == "error" or not payment:
        return {"ok": False,
                "message": f"订单 {order_no} 的支付状态查询失败，请稍后再试。"}

    status = payment.get("status")
    if status == "REFUNDED":
        return {"ok": False, "message": f"订单 {order_no} 已经退过款了，无需重复申请。"}
    if status == "REFUNDING":
        return {"ok": False, "message": f"订单 {order_no} 的退款申请正在审核中，请耐心等待管理员处理。"}
    if status != "PAID":
        return {"ok": False,
                "message": f"订单 {order_no} 当前是「{status}」状态，只有已支付的订单才能退款。"}

    amount = float(payment.get("amount") or 0)
    pre = refund_precheck(order_no) or {}
    need_audit = bool(pre.get("needAudit"))
    waybill_status = pre.get("waybillStatus")
    hint = pre.get("hint") or ""

    code, cn = guess_reason(reason_text)

    # 分流：金额超限 或 已揽收 → 都不让 AI 自主处理
    if amount > AUTO_REFUND_LIMIT:
        mode = "manual"
        title = f"需转人工退款（金额 ¥{amount} 超过 AI 处理上限 ¥{AUTO_REFUND_LIMIT}）"
    elif need_audit:
        mode = "audit"
        title = "需管理员审核（快递已进入配送环节）"
    else:
        mode = "self_service"
        title = f"可自助退款 ¥{amount}"

    return {
        "ok": True,
        "order": {
            "orderNo": order.get("orderNo"),
            "expressNo": order.get("expressNo"),
            "receiverName": order.get("receiverName"),
            "weight": order.get("weight"),
        },
        "payment": {"amount": amount, "status": status,
                    "paidAt": payment.get("paidAt"),
                    "tradeNo": payment.get("tradeNo")},
        "plan": {
            "mode": mode,
            "amount": amount,
            "needAudit": need_audit,
            "waybillStatus": waybill_status,
            "reasonCode": code,
            "reasonCn": cn,
            "title": title,
            "hint": hint,
            "limit": AUTO_REFUND_LIMIT,
        },
        "message": "",
    }


def submit_refund(user_id, order_no: str, reason_text: str = "") -> dict:
    """用户点确认后真正提交退款。

    安全检查（不能省）：
      1. 再次校验订单归属
      2. 再次校验金额不超限（防止前端被篡改）
      3. 物流状态由后端权威判定，不信前端传入值
    """
    plan_res = build_refund_plan(user_id, order_no, reason_text)
    if not plan_res.get("ok"):
        return plan_res
    plan = plan_res["plan"]

    # 前端可绕过 UI 直接调，但这里仍按规则拦截
    if plan["mode"] == "manual":
        return {"ok": False,
                "message": f"该订单金额 ¥{plan['amount']} 超过 AI 处理上限 ¥{AUTO_REFUND_LIMIT}，"
                           f"已为你转接人工客服，请稍候。"}

    reason = f"{plan['reasonCn']}（AI代填，原因码 {plan['reasonCode']}）"
    if reason_text:
        reason = f"{plan['reasonCn']}: {reason_text[:200]}"

    res = _post(settings.payment_service_url + "/pay/refund", user_id,
                params={"orderNo": order_no, "reason": reason})
    if not res.get("ok"):
        return {"ok": False, "message": res.get("message") or "退款提交失败"}

    data = res.get("data") or {}
    new_status = data.get("status")
    if new_status == "REFUNDED":
        msg = (f"✅ 退款成功！¥{plan['amount']} 原路退回，"
               f"通常1-3 个工作日到账。")
    elif new_status == "REFUNDING":
        msg = (f"📨 退款申请已提交！订单 {order_no} 已进入配送环节，"
               f"按规则需要管理员审核通过后才会退款。预计 1-3 个工作日。")
    else:
        msg = f"退款已提交，当前状态：{new_status}"

    return {"ok": True, "status": new_status, "message": msg,
            "order_no": order_no, "amount": plan["amount"],
            "need_audit": new_status == "REFUNDING"}


def human_handoff(user_id, order_no: str = "", reason_text: str = "") -> dict:
    """转人工：生成工单（走 ticket-service 的用户端建单接口）。"""
    title = f"退款人工处理 {order_no}".strip()
    content = (f"用户通过 AI 客服申请退款。\n"
               f"订单号：{order_no or '未提供'}\n"
               f"用户说明：{reason_text[:300] or '未说明'}\n"
               f"需要客服人工核实并处理。")
    res = _post(settings.ticket_service_url + "/tickets", user_id,
                json={"type": "REFUND", "title": title[:50], "content": content[:500],
                      "orderNo": order_no or None})
    if res.get("ok"):
        data = res.get("data") or {}
        return {"ok": True, "ticketId": data.get("id"),
                "message": f"👩‍💼 已为你转接人工客服，工单 #{data.get('id')}，客服会尽快处理。"}
    return {"ok": False,
            "message": "转人工失败，你可以直接在「我的工单」里提交，或拨打客服热线。"}