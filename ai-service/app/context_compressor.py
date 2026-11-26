"""上下文压缩：extractive（抽取式）全量压缩。

设计要点（对应需求）：无论对话条数是否达到上限都自动执行，
从全量历史中抽取「实体 / 状态 / 偏好」，去重折叠，保留关键信息，控制上下文长度。

为什么用抽取式而不是摘要式（abstractive）：
    物流场景里订单号 / 金额 / 状态是硬事实，让 LLM 做摘要容易把关键数字改错或丢掉。
    抽取式把事实固化成条目，最后写状态覆盖早写状态（同实体后写胜出 = 天然去重），
    既不丢关键信息，又大幅压短喂给 LLM 的上下文。
"""
from __future__ import annotations

import re
from typing import Dict, List

# ---- 实体识别 ----
ORDER_RE = re.compile(r"ORD-[A-Za-z0-9_-]+")
EXPRESS_RE = re.compile(r"(?<![\w])[A-Za-z]{2}\d{8,}(?![\w])")
PHONE_RE = re.compile(r"1\d{10}")
AMOUNT_RE = re.compile(r"(\d+(?:\.\d+)?)")

# 状态关键词 → 归一化文案（顺序即优先级：靠前的更"终态"，命中即覆盖）
STATUS_KW = [
    ("已退款", "已退款(REFUNDED)"),
    ("退款审核中", "退款审核中(AUDITING)"),
    ("退款", "退款中(REFUNDING)"),
    ("已支付", "已支付(PAID)"),
    ("支付成功", "已支付(PAID)"),
    ("待支付", "待支付(PENDING)"),
    ("已取消", "已取消(CANCELLED)"),
    ("已揽收", "已揽收(PICKED)"),
    ("运输中", "运输中(IN_TRANSIT)"),
    ("已签收", "已签收(SIGNED)"),
    ("已下单", "已下单(CREATED)"),
    ("下单成功", "已下单(CREATED)"),
    ("异常", "异常(EXCEPTION)"),
]

# 用户偏好 / 已办事项
PREF_KW = [
    ("送达提醒", "已开启送达提醒"),
    ("到货提醒", "已开启送达提醒"),
]


def _norm_status(text: str) -> str | None:
    """返回文本命中的最高优先级状态归一化文案（无则 None）。"""
    for kw, norm in STATUS_KW:
        if kw in text:
            return norm
    return None


def compress_context(history: List[Dict], budget: int = 900) -> str:
    """把全量历史压缩成一段抽取式摘要字符串。

    Args:
        history: 形如 [{"role": "user"/"assistant", "text": "...", "at": "..."}] 的列表
                 （来自 memory.full_history，已含全部轮次）。
        budget:  摘要最大字符数，超出时优先保留带状态的条目。
    Returns:
        摘要文本；空历史返回 ""。
    """
    if not history:
        return ""

    orders: Dict[str, Dict] = {}        # order_no -> {status, amount, expresses:set}
    expresses: Dict[str, Dict] = {}     # express_no -> {status, order}
    prefs: List[str] = []              # 偏好/已办条目（已去重）
    pref_seen = set()

    for turn in history:
        text = (turn.get("text") or "")
        if not text:
            continue
        # ---- 订单 ----
        for o in ORDER_RE.findall(text):
            orders.setdefault(o, {"status": None, "amount": None, "expresses": set()})
        # ---- 运单 ----
        for e in EXPRESS_RE.findall(text):
            expresses.setdefault(e, {"status": None, "order": None})
        # ---- 同轮内把订单与运单关联（"订单 X ... 运单 Y" 通常同一句）----
        turn_orders = ORDER_RE.findall(text)
        turn_expresses = EXPRESS_RE.findall(text)
        for o in turn_orders:
            for e in turn_expresses:
                if o in orders and e in expresses:
                    orders[o]["expresses"].add(e)
                    expresses[e]["order"] = o
        # ---- 状态（同实体后写覆盖前写 = 去重折叠）----
        st = _norm_status(text)
        if st:
            for o in turn_orders:
                orders[o]["status"] = st
            for e in turn_expresses:
                expresses[e]["status"] = st
        # ---- 运费金额（仅当本句含"运费"时认领，避免误抓无关数字）----
        if "运费" in text:
            m = AMOUNT_RE.search(text[text.find("运费"):])
            if m:
                amt = m.group(1)
                for o in turn_orders:
                    orders[o]["amount"] = amt
        # ---- 偏好 / 已办（按运单去重）----
        for kw, label in PREF_KW:
            if kw in text:
                anchor = turn_expresses[0] if turn_expresses else (turn_orders[0] if turn_orders else "")
                key = f"{label}:{anchor}"
                if key not in pref_seen:
                    pref_seen.add(key)
                    prefs.append(f"{label}" + (f"(运单 {anchor})" if anchor else ""))

    # ---- 组装事实行 ----
    fact_lines: List[str] = []
    for o, info in orders.items():
        line = f"订单 {o}：{info['status'] or '状态未知'}"
        if info["amount"]:
            line += f"，运费 ¥{info['amount']}"
        if info["expresses"]:
            line += f"，运单 { '/'.join(sorted(info['expresses'])) }"
        fact_lines.append(line)
    # 没挂到订单的孤立运单
    for e, info in expresses.items():
        if info["order"]:
            continue
        fact_lines.append(f"运单 {e}：{info['status'] or '状态未知'}")

    # ---- 预算控制：超出时优先保留带状态的条目 ----
    digest_parts: List[str] = []
    if fact_lines:
        digest_parts.append("【关键事实】")
        digest_parts.extend(fact_lines)
    if prefs:
        digest_parts.append("【用户偏好/已办】")
        digest_parts.extend(prefs)

    digest = "\n".join(digest_parts)
    if len(digest) > budget:
        # 先保证带状态的条目，再丢弃无状态的孤立行，直到预算内
        keep = [l for l in fact_lines if any(kw in l for _, kw in STATUS_KW)]
        rest = [l for l in fact_lines if l not in keep]
        while keep and rest and (len("\n".join(["【关键事实】"] + keep + rest)) > budget):
            rest.pop(0)
        rebuilt = ["【关键事实】"] + keep + rest
        if prefs:
            rebuilt += ["【用户偏好/已办】"] + prefs
        digest = "\n".join(rebuilt)
    return digest


def recent_turns(history: List[Dict], n: int = 2) -> List[Dict]:
    """取最近 n 轮原文（role/content），用于保留语气连贯性，不参与压缩。"""
    out = []
    for t in history[-n:]:
        text = t.get("text") or ""
        if text:
            out.append({"role": "user" if t.get("role") == "user" else "assistant", "content": text})
    return out
