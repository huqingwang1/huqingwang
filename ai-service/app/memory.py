"""
会话上下文记忆（Context Memory）。

解决的真实问题（用户截图证据）：
    用户：SF620674689325
    AI：📦 顺丰速运 快递 SF620674689325（运输中）… 需要我帮您设置送达提醒，或转接人工客服吗？
    用户：需要
    AI：您好，我是物流 AI 智能客服，可以帮您查快递…   ← 完全不记得上一轮

根因：chat_store 只把消息**存档**用于前端展示，detect_intent / mock_reply 每轮只看当前这句话，
      属于典型的「无状态机器人」。本模块补上三件事：

1. **指代消解（anaphora）**：用户说「它到哪了 / 这个快递 / 我的快递」，自动补上上一轮的运单号。
2. **承接应答（ellipsis）**：AI 上一句抛了选项（送达提醒 / 改地址 / 催单 / 转人工），
   用户回「需要 / 好 / 可以 / 行 / 是的」时，按上一句的选项决定走哪个分支。
3. **实体记忆**：记住最近一次聊到的运单号 / 订单号，新 intent 缺单号时自动继承。

存储：双层（由 MEMORY_BACKEND 控制）：
      - file（默认）：JSON 文件 data/memory.json，按 uid → sessionId 划分，重启不丢。
      - hybrid：file 仍为**真相之源**（先写），Redis（ai:memory:{uid}:{sid} per-key）
        作为共享缓存第二副本（后写）。缓存未命中/被 LRU 淘汰时从文件层恢复并回填；
        Redis 故障时自动降级为 file 模式，主流程不受影响（Cache-Aside 模式）。
      写入顺序刻意设计为「先文件后 Redis」：两步之间崩溃的最坏情况是缓存旧、文件新，
      读路径以文件为准天然自愈；反之则可能缓存有、文件无，淘汰后真丢。
      无需跨系统事务：两侧独立可用 + 最终一致即可满足记忆语义。
"""
from __future__ import annotations

import json
import os
import threading
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional

_DEFAULT_PATH = Path(__file__).resolve().parent.parent / "data" / "memory.json"
_lock = threading.RLock()

# 进程内缓存，避免每轮都读盘（2G 内存机器上 JSON 读写要尽量轻）
_cache: Optional[Dict[str, Dict[str, Dict[str, Any]]]] = None

# ⚠️ 必须在读取 MEMORY_BACKEND 之前把 .env 灌进 os.environ：
# main.py 第一行就 import agent（间接 import 本模块），远早于 config，
# 不能依赖 config 的 load_dotenv；且显式指定路径，不依赖进程 cwd。
try:
    from dotenv import load_dotenv
    load_dotenv(Path(__file__).resolve().parent.parent / ".env")
except Exception:
    pass  # 没装 python-dotenv 时退回默认 file 模式，功能不回退

# ---------------------------------------------------------------------------
# 存储后端：file（默认，零依赖） | hybrid（file + Redis 双写）
# ---------------------------------------------------------------------------
MEMORY_BACKEND = os.environ.get("MEMORY_BACKEND", "redis").strip().lower()
REDIS_HOST = os.environ.get("REDIS_HOST", "127.0.0.1")
REDIS_PORT = int(os.environ.get("REDIS_PORT", "6379"))
REDIS_DB = int(os.environ.get("REDIS_DB", "0"))
REDIS_PASSWORD = os.environ.get("REDIS_PASSWORD") or None
_MEM_REDIS_PREFIX = os.environ.get("MEMORY_REDIS_PREFIX", "ai:memory:")

_redis_client = None       # lazy 单例；None=未初始化或已降级
_redis_disabled = False    # import/连接失败后置 True，本进程不再重试


# ============================ [REDIS-ONLY MODE · 3a] ============================
# 当前为「仅 Redis 存储」模式：JSON 文件持久化代码已注释（见 _load_all / _save_all 内
# [JSON-FALLBACK] 标记块）。Redis 是唯一真相源。
# 恢复文件存储（三步，无需大量改动）：
#   ① 取消注释 _load_all / _save_all 中的 [JSON-FALLBACK] 块；
#   ② 将下方 guard 改回 `if MEMORY_BACKEND != "hybrid" or _redis_disabled:` ；
#   ③ MEMORY_BACKEND 设回 file / hybrid。
# =============================================================================
def _get_redis():
    """REDIS-ONLY 模式下取 Redis 客户端；不可用时返回 None（主流程降级为空记忆）。"""
    global _redis_client, _redis_disabled
    if _redis_disabled:
        return None
    if _redis_client is not None:
        return _redis_client
    try:
        import redis  # 延迟导入：file 模式无需安装该包
        c = redis.Redis(host=REDIS_HOST, port=REDIS_PORT, db=REDIS_DB,
                        password=REDIS_PASSWORD, decode_responses=True,
                        socket_connect_timeout=2, socket_timeout=2)
        c.ping()
        _redis_client = c
    except Exception:
        _redis_disabled = True  # 包缺失/连不上：本进程静默降级（Redis 不可用则无持久化），不拖垮主流程
        _redis_client = None
    return _redis_client


def _rkey(uid: str, sid: str) -> str:
    return f"{_MEM_REDIS_PREFIX}{uid}:{sid}"


def _sync_all_to_redis(data: Dict[str, Dict[str, Dict[str, Any]]]) -> None:
    """把内存中的各会话同步到 Redis（per-key，pipeline 一次往返）。

    只同步「有内容的」会话（archive/turns/reminders 任一非空），
    空的占位 ctx 不进缓存，避免 key 数膨胀。
    """
    c = _get_redis()
    if c is None:
        return
    try:
        pipe = c.pipeline(transaction=False)
        n = 0
        for uid, sessions in (data or {}).items():
            for sid, ctx in (sessions or {}).items():
                if not ctx:
                    continue
                has_content = bool(ctx.get("archive") or ctx.get("turns") or ctx.get("reminders"))
                if not has_content:
                    continue
                pipe.set(_rkey(uid, sid), json.dumps(ctx, ensure_ascii=False))
                n += 1
        if n:
            pipe.execute()
    except Exception:
        pass  # 缓存写失败不影响主流程（文件层已落盘）


def _merge_from_redis(data: Dict[str, Dict[str, Dict[str, Any]]]) -> None:
    """把 Redis 中「文件层没有的会话」合并进来（Redis 只补缺，不覆盖文件）。"""
    c = _get_redis()
    if c is None:
        return
    try:
        for key in c.scan_iter(f"{_MEM_REDIS_PREFIX}*", count=100):
            rest = key[len(_MEM_REDIS_PREFIX):]
            if ":" not in rest:
                continue
            uid, sid = rest.split(":", 1)
            if data.get(uid, {}).get(sid):
                continue  # 文件层已有，以文件为准
            try:
                ctx = json.loads(c.get(key) or "null")
            except Exception:
                continue
            if isinstance(ctx, dict) and ctx:
                data.setdefault(uid, {})[sid] = ctx
    except Exception:
        pass


def _path() -> Path:
    p = os.environ.get("MEMORY_STORE_PATH")
    return Path(p) if p else _DEFAULT_PATH


def _load_all() -> Dict[str, Dict[str, Dict[str, Any]]]:
    global _cache
    if _cache is not None:
        return _cache
    # [JSON-FALLBACK] >>> 恢复文件存储时取消注释以下块
    # p = _path()
    # data: Dict[str, Dict[str, Dict[str, Any]]] = {}
    # if p.exists():
    #     try:
    #         with p.open("r", encoding="utf-8") as f:
    #             data = json.load(f)
    #     except Exception:
    #         data = {}
    # [JSON-FALLBACK] <<<
    data: Dict[str, Dict[str, Dict[str, Any]]] = {}
    if MEMORY_BACKEND in ("hybrid", "redis"):
        _merge_from_redis(data)
    _cache = data
    return _cache


def _save_all(data: Dict[str, Dict[str, Dict[str, Any]]]) -> None:
    global _cache
    _cache = data
    # [JSON-FALLBACK] >>> 恢复文件存储时取消注释以下块
    # p = _path()
    # try:
    #     p.parent.mkdir(parents=True, exist_ok=True)
    #     tmp = p.with_suffix(".json.tmp")
    #     with tmp.open("w", encoding="utf-8") as f:
    #         json.dump(data, f, ensure_ascii=False, indent=2)
    #     os.replace(tmp, p)
    # except Exception:
    #     pass  # 记忆写失败不能影响主流程
    # [JSON-FALLBACK] <<<
    if MEMORY_BACKEND in ("hybrid", "redis"):
        _sync_all_to_redis(data)


def _now() -> str:
    return datetime.utcnow().isoformat() + "Z"


def _blank() -> Dict[str, Any]:
    return {
        "lastIntent": None,
        "lastExpressNo": None,
        "lastOrderNo": None,
        "lastOrderId": None,
        "lastCompany": None,
        "pending": None,     # {"question": str, "options": [{"kw": [...], "intent": "..."}]}
        "turns": [],         # 最近若干轮（上限 MAX_TURNS，供前端展示/旧 history()）
        "archive": [],       # 全量轮次（不截断，供上下文压缩 full_history() 消费）
        "reminders": [],     # 用户主动登记的送达提醒 [{"expressNo","at"}]
        "updatedAt": None,
    }


def get(uid: str, session_id: str = "default") -> Dict[str, Any]:
    """读取（并初始化）某用户某会话的上下文；不存在时返回空上下文。"""
    with _lock:
        all_data = _load_all()
        user_data = all_data.setdefault(str(uid), {})
        sid = str(session_id or "default")
        ctx = user_data.get(sid)
        if ctx is None:
            ctx = _blank()
            user_data[sid] = ctx
        # 兼容旧文件缺字段
        for k, v in _blank().items():
            ctx.setdefault(k, v)
        return ctx


def update(uid: str, session_id: str, **fields) -> Dict[str, Any]:
    """更新上下文字段（自动落盘）。

    ⚠️ 默认**跳过 None**：remember_track 只想改 expressNo 时不能把 orderNo 抹成 None。
       但「清空 pending」必须能写 None，所以用 _UNSET 之外显式传 pending=None 时
       需要 clear_pending()（它绕过这里直接改 ctx）。
    """
    with _lock:
        all_data = _load_all()
        user_data = all_data.setdefault(str(uid), {})
        sid = str(session_id or "default")
        ctx = user_data.get(sid) or _blank()
        for k, v in _blank().items():
            ctx.setdefault(k, v)
        for k, v in fields.items():
            if v is not None:
                ctx[k] = v
        ctx["updatedAt"] = _now()
        user_data[sid] = ctx
        _save_all(all_data)
        return ctx


def reset(uid: str, session_id: str = "default") -> None:
    with _lock:
        all_data = _load_all()
        all_data.get(str(uid), {}).pop(str(session_id or "default"), None)
        _save_all(all_data)
        if MEMORY_BACKEND in ("hybrid", "redis"):
            c = _get_redis()
            if c is not None:
                try:
                    c.delete(_rkey(str(uid), str(session_id or "default")))
                except Exception:
                    pass


# ---------------------------------------------------------------------------
# 轮次记录（供真实 LLM 带历史用）
# ---------------------------------------------------------------------------
MAX_TURNS = 8


def remember_turn(uid: str, session_id: str, role: str, text: str) -> None:
    with _lock:
        ctx = get(uid, session_id)
        turns = ctx.get("turns") or []
        turns.append({"role": role, "text": (text or "")[:500], "at": _now()})
        ctx["turns"] = turns[-MAX_TURNS:]
        # 全量归档：供上下文压缩器消费，不随 turns 一起被截断
        archive = list(ctx.get("archive") or [])
        archive.append({"role": role, "text": (text or "")[:500], "at": _now()})
        ctx["archive"] = archive[-200:]   # 单会话上限 200 轮，足够且防无限膨胀
        ctx["updatedAt"] = _now()
        all_data = _load_all()
        all_data[str(uid)][str(session_id or "default")] = ctx
        _save_all(all_data)


def history(uid: str, session_id: str = "default", limit: int = 6) -> List[Dict[str, str]]:
    """返回最近若干轮消息（不含本轮），用于喂给真实 LLM 做多轮记忆。"""
    with _lock:
        ctx = get(uid, session_id)
        turns = list(ctx.get("turns") or [])
        return turns[-limit:]


def full_history(uid: str, session_id: str = "default") -> List[Dict[str, str]]:
    """返回某会话**全量**历史（不被 limit 截断），供上下文压缩使用。

    `history(limit=6)` 只取最近几轮，早期关键事实（首轮订单号、已开提醒）会被丢。
    这里读 archive（remember_turn 持续追加、上限 200），保证压缩器能看到完整对话。
    旧数据无 archive 时回退到 turns，保证兼容。
    """
    with _lock:
        ctx = get(uid, session_id)
        arc = ctx.get("archive") or []
        if arc:
            return list(arc)
        return list(ctx.get("turns") or [])


# ---------------------------------------------------------------------------
# 待应答选项（AI 上一句给了几个选择，用户回「需要」时按此路由）
# ---------------------------------------------------------------------------
def set_pending(uid: str, session_id: str, question: str,
                options: List[Dict[str, Any]]) -> None:
    """记录 AI 刚抛出的问题与可选项。

    options 形如：[{"kw": ["送达提醒", "提醒"], "intent": "set_remind"}, ...]
    """
    update(uid, session_id, pending={
        "question": (question or "")[:200],
        "options": options or [],
        "at": _now(),
    })


def peek_pending(uid: str, session_id: str = "default") -> Optional[Dict[str, Any]]:
    with _lock:
        p = get(uid, session_id).get("pending")
        return p if p and p.get("options") else None


def clear_pending(uid: str, session_id: str = "default") -> None:
    """清空待应答选项。

    ⚠️ 不能用 update(pending=None) —— update 会跳过 None 值，导致「清空」永远不生效，
       AI 会一直拿旧选项反复接话（实测踩过）。这里直接改 ctx 再落盘。
    """
    with _lock:
        all_data = _load_all()
        user_data = all_data.setdefault(str(uid), {})
        sid = str(session_id or "default")
        ctx = user_data.get(sid) or _blank()
        for k, v in _blank().items():
            ctx.setdefault(k, v)
        ctx["pending"] = None
        ctx["updatedAt"] = _now()
        user_data[sid] = ctx
        _save_all(all_data)


# 泛化的「肯定/承接」短回复——出现这些词且没有别的信息时，视为对上一句选项的应答
AFFIRM = {
    "需要", "要", "要要", "好的", "好", "好呀", "好吧", "可以", "可以的", "行", "行吧",
    "嗯", "嗯嗯", "嗯好", "是", "是的", "对", "对的", "没错", "确认", "确定", "当然",
    "please", "ok", "okay", "yes", "yep", "sure", "good", "fine",
    "帮我", "麻烦你", "麻烦", "拜托", "要要要", "安排", "整一个",
}


def _is_affirm_only(text: str) -> bool:
    t = (text or "").strip().lower().strip("。.!！?？~、,， ")
    if not t:
        return False
    if t in AFFIRM:
        return True
    # 「要」「需要」等 + 少量语气词/标点也算（如「要的呢」「好的谢谢」）
    core = t.replace("的", "").replace("呢", "").replace("啊", "").replace("呀", "").strip()
    return core in AFFIRM


def resolve_pending_reply(uid: str, session_id: str, text: str) -> Optional[str]:
    """把用户的承接式短回复解析成 intent；解析不出来返回 None。

    规则：
    - 文本命中某个选项的关键词（如「转人工」「改地址」）→ 该选项的 intent
    - 纯肯定短回复（「需要」「好的」「可以」）→ 第一个选项的 intent
    - 同时命中多个 → 取关键词最长（最具体）的那个
    """
    p = peek_pending(uid, session_id)
    if not p:
        return None
    t = (text or "").strip().lower()
    if not t:
        return None

    best_intent, best_len = None, 0
    for opt in p.get("options") or []:
        for kw in opt.get("kw") or []:
            k = str(kw).lower()
            if k and k in t and len(k) > best_len:
                best_intent, best_len = opt.get("intent"), len(k)
    if best_intent:
        return best_intent

    # 用户可能只回了选项里的关键词短语（如「提醒我一下」「催一下」），上面已覆盖；
    # 纯肯定 → 走第一个选项
    if _is_affirm_only(t):
        first = (p.get("options") or [{}])[0]
        return first.get("intent")
    return None


# ---------------------------------------------------------------------------
# 运单 / 订单号记忆（供新 intent 缺单号时继承）
# ---------------------------------------------------------------------------
def last_express_no(uid: str, session_id: str = "default") -> Optional[str]:
    with _lock:
        return get(uid, session_id).get("lastExpressNo")


def last_order_no(uid: str, session_id: str = "default") -> Optional[str]:
    with _lock:
        return get(uid, session_id).get("lastOrderNo")


def last_order_id(uid: str, session_id: str = "default") -> Optional[int]:
    with _lock:
        return get(uid, session_id).get("lastOrderId")


def remember_track(uid: str, session_id: str, express_no=None, order_no=None,
                   company=None) -> None:
    """记住刚查过的运单（只覆盖非空值）。"""
    with _lock:
        ctx = get(uid, session_id)
        update(uid, session_id,
               lastExpressNo=express_no or ctx.get("lastExpressNo"),
               lastOrderNo=order_no or ctx.get("lastOrderNo"),
               lastCompany=company or ctx.get("lastCompany"))


def remember_order(uid: str, session_id: str, order_no=None, order_id=None) -> None:
    """下单成功后记住订单号/id，后续「这个给我备注加急」能找得到目标。"""
    with _lock:
        ctx = get(uid, session_id)
        update(uid, session_id,
               lastOrderNo=order_no or ctx.get("lastOrderNo"),
               lastOrderId=order_id or ctx.get("lastOrderId"))


# 指代词：出现这些词且本轮没有单号 → 说明用户在指代上一轮的快递/订单
ANAPHORA = [
    "它", "他", "这个", "那个", "这单", "那单", "这票", "那票", "这件", "那件",
    "我的快递", "我的包裹", "我的运单", "我的订单", "这单快递", "那个快递", "这个快递",
    "刚才", "刚刚", "刚刚那个", "刚才那个", "上次", "上一单", "还到哪", "到哪了", "到哪",
]


def has_anaphora(text: str) -> bool:
    t = text or ""
    return any(k in t for k in ANAPHORA)


# ---------------------------------------------------------------------------
# 送达提醒登记（AI 问「需要设置送达提醒吗」→ 用户回「需要」→ 真的记下来）
# ---------------------------------------------------------------------------
def add_reminder(uid: str, session_id: str, express_no: str) -> List[Dict[str, Any]]:
    with _lock:
        ctx = get(uid, session_id)
        rs = list(ctx.get("reminders") or [])
        if not any(r.get("expressNo") == express_no for r in rs):
            rs.append({"expressNo": express_no, "at": _now()})
        update(uid, session_id, reminders=rs[-20:])
        return rs


def list_reminders(uid: str, session_id: str = "default") -> List[Dict[str, Any]]:
    with _lock:
        return list(get(uid, session_id).get("reminders") or [])