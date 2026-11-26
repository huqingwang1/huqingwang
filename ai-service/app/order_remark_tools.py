"""
AI 客服「给订单备注/加急」工具。

用户下单后常说：
    "这个给我备注加急"
    "备注：下午前送达"
    "刚才那单帮我加急"

实现：
1. 从文本抽取订单号（ORD-AI-xxx），抽不到就用记忆里的 lastOrderNo。
2. 从文本抽取备注内容（"备注：xxx"）。
3. 判断文本是否含加急意图（加急/急件/urgent 等）。
4. 调 order-service PUT /orders/remark 真实更新订单。
"""
import re

import httpx

from app import memory
from app import order_tools
from app.config import settings

# 订单号：目前 AI 下单固定前缀 ORD-AI- + 20 位 hex
RE_ORDER_NO = re.compile(r"(ORD-AI-[a-f0-9]{20}|ORD-[A-Za-z0-9-]+)")

# 加急判定复用 order_tools 的正则
_is_urgent = order_tools._is_urgent

# 备注内容抽取复用 order_tools 的正则
_RE_REMARK = order_tools.RE_REMARK


def _headers(user_id) -> dict:
    return {"X-User-Id": str(user_id), "Content-Type": "application/json"}


def extract_order_no(text: str) -> str | None:
    m = RE_ORDER_NO.search(text or "")
    return m.group(1) if m else None


def is_mark_urgent_intent(text: str) -> bool:
    """是否命中「给订单备注/加急」意图。"""
    t = (text or "").strip()
    # 关键词：备注/加急/留言/说明/要求/急件/urgent
    kw = ["备注", "加急", "留言", "说明", "要求", "急件", "urgent", "expedite", "rush"]
    return any(k in t for k in kw)


def _extract_remark(text: str) -> str | None:
    """抽备注文本（如「备注：下午前送达」→ 下午前送达）。"""
    m = _RE_REMARK.search(text or "")
    if m:
        return m.group(1).strip().strip("，,。；;！!？? ").strip()[:500]
    return None


def mark_urgent(user_id: str, text: str, session_id: str = "default") -> dict:
    """
    返回 {ok, message, orderNo, urgent, remark}。
    找不到订单号时会提示用户把订单号发过来。
    """
    order_no = extract_order_no(text) or memory.last_order_no(user_id, session_id or "default")
    if not order_no:
        return {
            "ok": False,
            "message": ("请把需要备注/加急的订单号发我，例如「ORD-AI-xxxxxxxxxxxxxxxxxxxx 备注加急」，"
                        "或者先告诉我「刚才那个订单给我备注加急」也可以。"),
        }

    remark = _extract_remark(text)
    urgent = _is_urgent(text)

    payload = {"orderNo": order_no}
    if remark is not None:
        payload["remark"] = remark
    # 只要用户说了加急，就显式置 true；没提加急但给了备注，不改动 urgent
    if urgent:
        payload["urgent"] = True

    try:
        r = httpx.put(settings.order_service_url + "/orders/remark",
                      json=payload, headers=_headers(user_id), timeout=10)
        body = r.json()
    except Exception as e:
        return {"ok": False, "message": f"调用订单服务失败：{e.__class__.__name__}"}

    if body.get("code") != 200:
        return {"ok": False, "message": body.get("message") or "更新备注/加急失败"}

    data = body.get("data") or {}
    updated_remark = data.get("remark") or ""
    updated_urgent = bool(data.get("urgent"))

    parts = []
    if updated_urgent:
        parts.append(f"订单 {order_no} 已标记为【加急件】")
    else:
        parts.append(f"订单 {order_no} 已更新")
    if updated_remark:
        parts.append(f"备注：{updated_remark}")
    if not updated_urgent and not updated_remark:
        parts.append("未变更加急/备注内容")

    return {
        "ok": True,
        "message": "，".join(parts) + "。",
        "orderNo": order_no,
        "urgent": updated_urgent,
        "remark": updated_remark,
    }
