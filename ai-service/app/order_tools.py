"""
AI 代下单：信息抽取 + 槽位管理 + 调用 order/payment 微服务。

设计要点
--------
1. **规则抽取而非 LLM**：项目当前 LLM_MOCK=True（无外部 Key），用正则 + 关键词
   抽取能立即跑通且不会抽错。后续接了 DeepSeek 只需替换 extract_slots()。

2. **会话级草稿**：多轮对话中用户会分次补充信息（「收件人叫张三」→「电话138…」），
   草稿按 session_id 暂存，缺字段就追问，补齐后才创建真实订单。

3. **不下单只报价**：抽取完先返回费用预估（fee），前端展示确认卡，
   用户确认后才真正调POST /orders —— 避免 AI 理解偏差直接产生脏订单。
"""
import re
import uuid
from datetime import datetime

import httpx

from app import memory
from app.config import settings

# ===== 槽位定义（顺序即追问顺序）=====
SLOTS = [
    ("receiverName", "收件人姓名"),
    ("receiverPhone", "收件人手机号"),
    ("receiverAddr", "收件人地址"),
    ("weight", "包裹重量(kg)"),
]

# 会话草稿：session_id -> {slot: value, ...}
_DRAFTS: dict = {}

# 内存草稿上限，防止长期运行内存膨胀
_MAX_DRAFTS = 500

# ===== 字段抽取正则 =====
# 手机号：宽松匹配「1 开头的 11 位数字」，第二位不限。
#   为什么不用 1[3-9]xxx：真实号段确实是 13x/15x/18x，但演示/测试常填
#   12345678912 这类假号，卡太严会让「AI 下单」演示不出来。
#   合法性由 valid_phone() 单独校验，只提示不阻断（前端补全卡也会标黄提示）。
RE_PHONE = re.compile(r"(?<!\d)(1\d{10})(?!\d)")
# 座机 / 其他联系方式
RE_LANDLINE = re.compile(r"(?<!\d)(0\d{2,3}-?\d{7,8})(?!\d)")
# 重量：2公斤 / 2kg / 2.5 千克 / 重 3 斤
RE_WEIGHT = re.compile(
    r"(?:^|[\s，,。的])"
    r"(?:重量|重| weighs)?\s*"
    r"(\d+(?:\.\d+)?)\s*"
    r"(公斤|千克|kg|KG|斤|g|克)"
    r"|(\d+(?:\.\d+)?)\s*(?:公斤|千克|kg|KG)"
)
# 姓名：常见句式「收件人是张三」「收件人张三」「寄给张三」「给张三寄」
# 允许 1-4 个汉字 / 字母 / 单个数字（演示时用户常直接填「1」「2」当占位）
RE_RECEIVER_NAME = re.compile(
    r"(?:收件人|收货人|寄给|送给|发给|给)\s*(?:是|叫|为)?\s*"
    r"([一-龥]{1,4}|[A-Za-z]{1,20}|\d{1,4})"
)
RE_SENDER_NAME = re.compile(
    r"(?:寄件人|发件人|寄件的是|我的名字是|我是)\s*(?:是|叫|为)?\s*"
    r"([一-龥]{1,4}|[A-Za-z]{1,20}|\d{1,4})"
)
# 地址：含「省/市/区/县/路/街/号/小区/栋/室」等特征，或明确跟在「地址是」后
RE_ADDR_HINT = re.compile(
    r"([一-龥]{0,8}(?:省|市|区|县|镇|乡)"
    r"[一-龥\d]{0,20}"
    r"(?:路|街|道|号|弄|巷|小区|花园|公寓|大厦|栋|单元|室|栋楼|号院)"
    r"[一-龥\d\-]{0,20})"
)
RE_ADDR_LABEL = re.compile(
    r"(?:地址|住址|收货地址|寄到)\s*(?:是|为|:|：)?\s*"
    # 非贪婪 + 遇到「重量/电话/件数」等就停，避免把后续无关内容吞进地址。
    # 长度下限放到 1：演示时用户可能直接填「地址 2」。
    r"([^，,。；;]{1,60}?)(?=[，,。；;]?(?:重量|电话|手机|联系|件数|备注|要求)|$|[。；;])"
)
# 短地址兜底：「地址2」「地址:2」——RE_ADDR_LABEL 要求前面有分隔符才稳命中，
# 用户写成「地址2」时用这个再试一次。
RE_ADDR_SHORT = re.compile(
    r"(?:收货地址|地址|住址)\s*(?:是|为|:|：)?\s*([一-龥A-Za-z\d]{1,30})"
)

# 下单意图与拦截词统一集中在 app/intents.py 管理。
from app.intents import RE_ORDER_INTENT, RE_BLOCK

# ===== 下单备注 / 加急 =====
# 备注：用户说「备注：xxx」「要求 xxx」「留言 xxx」「说明 xxx」等，抽到下单备注字段。
#   截断在句末标点（。；！？）或换行，允许逗号，最长 200 字（落库再截 500）。
RE_REMARK = re.compile(
    r"(?:备注|留言|要求|说明|便签|附言|备忘|想说|要写|写一下)\s*[：:是]?\s*"
    r"([^。；;！!？?\n]{1,200})"
)
# 加急关键词：命中即把订单标记为加急（备注文本或整句含这些词都算）。
RE_URGENT = re.compile(
    r"加急|加急件|特急|急件|加急派送|尽快|优先派送|优先处理|优先|urgent|expedite|rush|"
    r"当日达|今天到|当天到|马上到|立刻|火速|紧急|急用"
)


def _is_urgent(text: str) -> bool:
    """整句是否含加急意图（备注里写了加急也算）。"""
    return bool(RE_URGENT.search(text or ""))


def _prune_drafts():
    """草稿过多时丢弃最早的，避免内存无限增长。"""
    if len(_DRAFTS) > _MAX_DRAFTS:
        # dict 保序，删掉最老的一批
        for k in list(_DRAFTS.keys())[: len(_DRAFTS) - _MAX_DRAFTS + 50]:
            _DRAFTS.pop(k, None)


def get_draft(session_id: str) -> dict:
    return _DRAFTS.setdefault(session_id or "default", {})


def peek_draft(session_id: str):
    """只读取已有草稿，不存在返回 None。**不要用它去创建草稿** ——
    detect_intent 每次都会调用，若那里用 get_draft 会凭空造出空 session。"""
    return _DRAFTS.get(session_id or "default")


def reset_draft(session_id: str):
    """用户放弃下单 / 重新开始时清空草稿。"""
    _DRAFTS.pop(session_id or "default", None)


def has_order_intent(text: str) -> bool:
    """判断这句话是否包含下单意图。"""
    return bool(RE_ORDER_INTENT.search(text or ""))


def is_blocked(text: str) -> bool:
    """代下单/理赔等超出范围或高风险的场景，一律拒绝。"""
    return bool(RE_BLOCK.search(text or ""))


def _clean_name(raw: str) -> str:
    """清掉粘连的助词，如「张三的」→「张三」。"""
    if not raw:
        return ""
    return re.sub(r"(?:的|了|吗|呢|吧|地址|电话|手机|收件人|寄件人)$", "", raw).strip()


def _clean_addr(raw: str) -> str:
    """地址清洗：去掉尾部标点与多余空格，截断在第一个「重量/电话/手机」等无关片段之前。

    ⚠️ 必要的截断：RE_ADDR_HINT 是贪婪匹配，「地址广东省深圳市…1号，重量2公斤」
    会把「，重量2公斤」一起吞进地址里，导致地址变成「…1号，重量2公斤」。
    """
    if not raw:
        return ""
    # 在「重量/重/电话/手机/件数」等片段处截断
    s = re.split(r"[,，;；。]?\s*(?:重量|电话|手机|联系电话|件数|备注|要求)\s*", raw)[0]
    s = s.strip().strip("。；;，,！!？? ")
    s = re.sub(r"\s+", "", s)
    return s[:120]


def _extract_weight(text: str):
    """抽重量并统一换算为 kg。"""
    m = RE_WEIGHT.search(text or "")
    if not m:
        return None
    kg_txt = next((g for g in m.groups() if g), None)
    unit = next((u for u in m.groups() if u and u in
                 ("公斤", "千克", "kg", "KG", "斤", "g", "克")), None)
    if kg_txt is None:
        return None
    try:
        val = float(kg_txt)
    except (TypeError, ValueError):
        return None
    unit = unit or "kg"
    if unit in ("斤",):
        val = round(val / 2, 3)
    elif unit in ("g", "克"):
        val = round(val / 1000, 3)
    if val <= 0:
        return None
    # 快递单件一般上限 50kg，超大件在演示里也按实际值算
    return round(val, 3)


def extract_slots(text: str, draft: dict) -> dict:
    """从用户这句话抽取槽位，合并进草稿。返回更新后的草稿。"""
    t = (text or "").strip()
    if not t:
        return draft

    # 手机号：如果是回应「手机号呢？」这类追问，整句可能就是纯号码
    m = RE_PHONE.search(t)
    if m:
        draft["receiverPhone"] = m.group(1)

    # 姓名：优先收件人，其次寄件人
    m = RE_RECEIVER_NAME.search(t)
    if m:
        name = _clean_name(m.group(1))
        # 长度门槛放到 1：演示时用户可能直接填「收件人 1」这种占位值
        if name:
            draft["receiverName"] = name
    m = RE_SENDER_NAME.search(t)
    if m:
        name = _clean_name(m.group(1))
        if name:
            draft["senderName"] = name

    # 地址：优先「地址是xxx」，否则抓带行政特征的长串
    m = RE_ADDR_LABEL.search(t)
    if m:
        addr = _clean_addr(m.group(1))
        if addr:
            draft["receiverAddr"] = addr
    else:
        for am in RE_ADDR_HINT.finditer(t):
            addr = _clean_addr(am.group(1))
            if len(addr) >= 6:
                draft["receiverAddr"] = addr
                break

    # 兜底：「地址 2」「地址是2」这类极短内容（演示占位）也要能抽到。
    # 放在上面之后：优先采纳规范地址，仅当它没抽到时才用短值兜底。
    if not draft.get("receiverAddr"):
        m = RE_ADDR_SHORT.search(t)
        if m:
            addr = _clean_addr(m.group(1))
            if addr:
                draft["receiverAddr"] = addr

    # 重量
    w = _extract_weight(t)
    if w is not None:
        draft["weight"] = w

    # 物品描述：「寄的是X」「X 公斤的苹果」
    m = re.search(r"(?:寄的是|装的是|内容是)\s*([^，,。；;\s]{1,20})", t)
    if m:
        draft["goodsDesc"] = m.group(1).strip()

    # 下单备注：用户说「备注：xxx / 要求 xxx / 留言 xxx」等，抽到备注字段。
    m = RE_REMARK.search(t)
    if m:
        remark = m.group(1).strip().strip("，,。；;！!？? ").strip()
        if remark:
            draft["remark"] = remark[:500]
            # 备注里若含加急词，顺手把订单标为加急（如「备注：加急，下午前送达」）
            if _is_urgent(remark):
                draft["urgent"] = True

    # 加急：整句含加急意图（即使没写「备注」也算，如「我要加急寄」）
    if _is_urgent(t):
        draft["urgent"] = True

    # 显式「重量3斤」已覆盖；若用户说「大概3公斤」也走上面正则
    return draft


def valid_phone(p: str) -> bool:
    """手机号是否合法（真实号段 13x/15x/18x）。仅用于前端提示，不阻断下单。"""
    return bool(p) and len(p) == 11 and p[0] == "1" and p[1] in "3456789" and p.isdigit()


def phone_warning(draft: dict) -> str:
    """草稿里手机号不合法时给一句提醒（不阻断，演示友好）。"""
    p = draft.get("receiverPhone")
    if p and not valid_phone(p):
        return f"⚠️ 手机号 {p} 看起来不是真实号段（应以 13x/15x/18x 开头），下单前请确认填对。"
    return ""


def missing_slots(draft: dict) -> list:
    """返回缺失槽位的 (key, 中文名) 列表。"""
    out = []
    for key, label in SLOTS:
        v = draft.get(key)
        if v is None or (isinstance(v, str) and not v.strip()):
            out.append((key, label))
    return out


def _headers(user_id) -> dict:
    """直连 Java 微服务会绕过 Gateway，必须自己带 X-User-Id。"""
    return {"X-User-Id": str(user_id), "Content-Type": "application/json"}


def quote_fee(user_id, weight) -> float:
    """问order-service 要运费预估。"""
    url = settings.order_service_url + "/orders/estimate"
    try:
        r = httpx.get(url, params={"weight": weight}, headers={"X-User-Id": str(user_id)}, timeout=6)
        body = r.json()
        if body.get("code") == 200:
            return float(body.get("data"))
    except Exception:
        pass
    # 兜底：与 order-service 的计费公式保持一致（首重1kg 8元，每增1kg 2元，最低8元）
    try:
        w = float(weight or 1)
    except (TypeError, ValueError):
        w = 1.0
    extra = max(0, w - 1)
    return round(8 + extra * 2, 2)


def create_order(user_id, draft: dict, order_no: str = None,
                 session_id: str = None) -> dict:
    """调 order-service 创建订单，返回 {ok, orderNo, expressNo, fee, orderId}。"""
    order_no = order_no or ("ORD-AI-" + uuid.uuid4().hex[:20])
    payload = {
        "orderNo": order_no,
        "senderName": draft.get("senderName") or draft.get("receiverName") or "",
        "senderPhone": draft.get("senderPhone") or draft.get("receiverPhone") or "",
        "senderAddr": draft.get("senderAddr") or draft.get("receiverAddr") or "",
        "receiverName": draft.get("receiverName") or "",
        "receiverPhone": draft.get("receiverPhone") or "",
        "receiverAddr": draft.get("receiverAddr") or "",
        "goodsDesc": draft.get("goodsDesc") or "包裹",
        "weight": draft.get("weight") or 1,
        # 下单备注与加急标记：透传给 order-service（空备注传空串，urgent 显式布尔）
        "remark": draft.get("remark") or "",
        "urgent": bool(draft.get("urgent")),
    }
    try:
        r = httpx.post(settings.order_service_url + "/orders",
                       json=payload, headers=_headers(user_id), timeout=10)
        body = r.json()
    except Exception as e:
        return {"ok": False, "message": f"调用下单服务失败：{e.__class__.__name__}"}

    if body.get("code") != 200:
        return {"ok": False, "message": body.get("message") or "下单失败"}

    data = body.get("data") or {}
    # 下单成功后记住订单号/id，后续「这个给我备注加急」能找得到目标
    memory.remember_order(user_id, session_id or "default",
                          order_no=data.get("orderNo"),
                          order_id=data.get("id"))
    return {
        "ok": True,
        "orderNo": data.get("orderNo"),
        "expressNo": data.get("expressNo"),
        "company": data.get("company"),
        "orderId": data.get("id"),
        "replayed": data.get("replayed", False),
        "fee": quote_fee(user_id, payload["weight"]),
    }


def prepay(user_id, order_no: str, amount: float) -> dict:
    """调 payment-service 预下单，拿到待支付流水。"""
    payload = {"orderNo": order_no, "expressNo": "", "amount": amount, "channel": "MOCK"}
    try:
        r = httpx.post(settings.payment_service_url + "/pay/prepay",
                       json=payload, headers=_headers(user_id), timeout=10)
        body = r.json()
    except Exception as e:
        return {"ok": False, "message": f"调用支付服务失败：{e.__class__.__name__}"}
    if body.get("code") != 200:
        return {"ok": False, "message": body.get("message") or "预下单失败"}
    return {"ok": True, "payment": body.get("data")}