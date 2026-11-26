"""
② 智能改址改收件人：从用户话术里抽取「订单/运单 + 新收件人/电话/地址」，
经确认卡后再调用 order-service PUT /orders/{id}（白名单 receiverName/Phone/Addr）。

安全：
- 复用 refund_tools.resolve_order 做**归属校验**：只能改本人的订单，否则拒绝。
- 只走 order-service 的 userUpdate 白名单字段，绝不动价格/运单号等敏感字段。
- AI 不擅自改单：必须先渲染确认卡，用户点「确认修改」才真正调用接口。
"""
import re
import httpx

from app.config import settings
from app import refund_tools

# 新收件人姓名：「收件人改成 张三」「收件人改为 李四」
RE_NEW_NAME = re.compile(
    r"(?:收件人|收货人|收件方)(?:改成|改为|换[成]?|更新为|改到|设为|是)\s*"
    r"([一-龥]{1,4}|[A-Za-z]{1,20})"
)
# 新电话：「电话改成 138…」「手机号改为 …」
RE_NEW_PHONE = re.compile(
    r"(?:电话|手机|手机号|联系[电方]?话?)(?:改成|改为|换[成]?|更新为|设为|是)\s*(1\d{10})"
)
# 新地址：「地址改成 xxx」「改寄到 xxx」
RE_NEW_ADDR = re.compile(
    r"(?:地址|收货地址|寄[到送]?地址?)(?:改成|改为|换[成]?|更新为|设为|改到|改寄到|是)\s*"
    r"([^，,。；;！!？?\n]{4,60})"
)

# 会话级草稿：session_id -> {order_id, preview}
_UPDATE_DRAFTS: dict = {}


def _headers(uid) -> dict:
    return {"X-User-Id": str(uid), "Content-Type": "application/json"}


def _clean_addr(raw: str) -> str:
    if not raw:
        return ""
    s = raw.strip().strip("。；;，,！!？? ")
    s = re.sub(r"\s+", "", s)
    return s[:120]


def parse_update(uid, text: str, session_id: str) -> dict:
    """抽取订单 + 新收件信息，返回预览卡数据（不直接改单）。"""
    # 0) 会话记忆联动：用户刚查过某个运单，紧接着说「把收件人改成张三」时不必重复报单号
    #    ⚠️ tools 在函数内 import：tools 侧不依赖本模块，函数内 import 可避免模块级循环导入
    from app import memory, tools
    if not tools.extract_express_no(text) and not re.search(r"ORD[-_]?[A-Za-z0-9-]{4,40}", text or ""):
        last_no = memory.last_express_no(uid, session_id or "default")
        if last_no:
            text = f"{text} {last_no}"

    # 1) 定位订单（订单号 / 运单号 / 都没给则从 message 抽），含归属校验
    order, note = refund_tools.resolve_order(uid, text=text)
    if not order:
        return {"ok": False, "need_order": True,
                "message": note or "没找到要修改的订单。请告诉我订单号或运单号，"
                                     "例如「把 SF1234567890 的收件人改成张三」。"}

    # 仅允许在「可编辑状态」的订单改收件信息（与 order-service USER_EDITABLE_STATUS 对齐）
    if str(order.get("status")) not in ("CREATED", "PAID", "WAYBILL_PENDING", "WAYBILL_CREATED"):
        return {"ok": False, "need_order": True,
                "message": f"当前订单状态为「{order.get('status')}」，已不可在线修改收件信息，"
                           f"如需变更请转人工处理。"}

    # 2) 抽新值
    m = RE_NEW_NAME.search(text)
    new_name = m.group(1) if m else None
    m = RE_NEW_PHONE.search(text)
    new_phone = m.group(1) if m else None
    m = RE_NEW_ADDR.search(text)
    new_addr = _clean_addr(m.group(1)) if m else None

    if not (new_name or new_phone or new_addr):
        return {"ok": False, "need_fields": True,
                "order": _order_summary(order),
                "message": "可以～请告诉我新的收件人姓名 / 电话 / 地址（至少一项），"
                           "例如「收件人改成张三，地址改成 XX 市 XX 路 1 号」。"}

    preview = {
        "orderNo": order.get("orderNo"),
        "expressNo": order.get("expressNo"),
        "status": order.get("status"),
        "current": {
            "receiverName": order.get("receiverName"),
            "receiverPhone": order.get("receiverPhone"),
            "receiverAddr": order.get("receiverAddr"),
        },
        "next": {
            "receiverName": new_name or order.get("receiverName"),
            "receiverPhone": new_phone or order.get("receiverPhone"),
            "receiverAddr": new_addr or order.get("receiverAddr"),
        },
        "changed": {
            "receiverName": new_name,
            "receiverPhone": new_phone,
            "receiverAddr": new_addr,
        },
    }
    _UPDATE_DRAFTS[session_id or "default"] = {"order_id": order.get("id"), "preview": preview}
    return {"ok": True, "preview": preview,
            "message": "已为你整理好修改预览，请确认后点「确认修改」即可生效。"}


def _order_summary(o: dict) -> dict:
    return {"orderNo": o.get("orderNo"), "expressNo": o.get("expressNo"),
            "status": o.get("status"),
            "receiverName": o.get("receiverName"),
            "receiverAddr": o.get("receiverAddr")}


def confirm_update(uid, session_id: str) -> dict:
    """用户点「确认修改」→ 真正调用 order-service PUT /orders/{id}。"""
    draft = _UPDATE_DRAFTS.get(session_id or "default")
    if not draft:
        return {"ok": False, "message": "没有待确认的改址请求，请先告诉我新的收件信息。"}
    order_id = draft["order_id"]
    nextv = draft["preview"]["next"]
    payload = {
        "receiverName": nextv["receiverName"],
        "receiverPhone": nextv["receiverPhone"],
        "receiverAddr": nextv["receiverAddr"],
    }
    try:
        r = httpx.put(f"{settings.order_service_url}/orders/{order_id}",
                      json=payload, headers=_headers(uid), timeout=10)
        body = r.json()
    except Exception as e:
        return {"ok": False, "message": f"调用订单服务失败：{e.__class__.__name__}"}
    if body.get("code") != 200:
        return {"ok": False, "message": body.get("message") or "修改失败（请稍后重试）"}
    _UPDATE_DRAFTS.pop(session_id or "default", None)
    data = body.get("data") or {}
    return {"ok": True, "order": data,
            "message": f"✅ 修改成功！订单 {data.get('orderNo')} 的收件信息已更新。"}
