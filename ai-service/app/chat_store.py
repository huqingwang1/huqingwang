"""会话历史持久化：按 userId 划分，存 data/sessions.json。

设计：演示阶段够用 + 无外部依赖；如未来切 Redis，把 load/save/list/get/append 替换为 Redis 实现即可。
数据格式：
{
  "<userId>": {
    "<sessionId>": {
      "id": "...",
      "title": "...",
      "createdAt": "ISO-8601",
      "updatedAt": "ISO-8601",
      "messages": [ {"role":"user|ai","text":"..."} ]
    }
  }
}
"""
from __future__ import annotations

import json
import os
import threading
import uuid
from datetime import datetime
from pathlib import Path
from typing import List, Dict, Any


# 文件路径。优先读环境变量 CHAT_STORE_PATH，否则默认 ai-service/data/sessions.json。
_DEFAULT_PATH = Path(__file__).resolve().parent.parent / "data" / "sessions.json"

_lock = threading.RLock()


def _path() -> Path:
    p = os.environ.get("CHAT_STORE_PATH")
    return Path(p) if p else _DEFAULT_PATH


def _load_all() -> Dict[str, Dict[str, Dict[str, Any]]]:
    p = _path()
    if not p.exists():
        return {}
    try:
        with p.open("r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}


def _save_all(data: Dict[str, Dict[str, Dict[str, Any]]]) -> None:
    p = _path()
    p.parent.mkdir(parents=True, exist_ok=True)
    # 临时文件 + 原子替换，避免并发写入截断
    tmp = p.with_suffix(".json.tmp")
    with tmp.open("w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    os.replace(tmp, p)


def _now() -> str:
    return datetime.utcnow().isoformat() + "Z"


def list_sessions(user_id: str) -> List[Dict[str, Any]]:
    """返回该用户所有会话的摘要列表（倒序）。"""
    with _lock:
        all_data = _load_all()
        user_data = all_data.get(str(user_id), {})
        items = []
        for sid, sess in user_data.items():
            msgs = sess.get("messages", [])
            last = msgs[-1]["text"][:60] if msgs else ""
            items.append({
                "id": sid,
                "title": sess.get("title", "新会话"),
                "createdAt": sess.get("createdAt"),
                "updatedAt": sess.get("updatedAt"),
                "messageCount": len(msgs),
                "lastMessage": last,
            })
        items.sort(key=lambda x: x.get("updatedAt") or "", reverse=True)
        return items


def get_history(user_id: str, session_id: str) -> List[Dict[str, Any]]:
    """返回完整消息列表。"""
    with _lock:
        all_data = _load_all()
        user_data = all_data.get(str(user_id), {})
        sess = user_data.get(str(session_id))
        if not sess:
            return []
        return list(sess.get("messages", []))


def create_session(user_id: str, title: str | None = None) -> Dict[str, Any]:
    """创建新会话并返回会话对象（含消息列表）。"""
    with _lock:
        all_data = _load_all()
        user_data = all_data.setdefault(str(user_id), {})
        sid = str(uuid.uuid4())
        now = _now()
        sess = {
            "id": sid,
            "title": title or "新会话",
            "createdAt": now,
            "updatedAt": now,
            "messages": [],
        }
        user_data[sid] = sess
        _save_all(all_data)
        return sess


def append_message(user_id: str, session_id: str, role: str, text: str,
                   title_hint: str | None = None) -> None:
    """追加一条消息。会话不存在则自动创建（用于向后兼容旧版本调 /chat）。"""
    with _lock:
        all_data = _load_all()
        user_data = all_data.setdefault(str(user_id), {})
        sid = str(session_id) or "default"
        sess = user_data.get(sid)
        if sess is None:
            sess = {
                "id": sid,
                "title": (title_hint or "新会话")[:30],
                "createdAt": _now(),
                "updatedAt": _now(),
                "messages": [],
            }
            user_data[sid] = sess
        sess["messages"].append({"role": role, "text": text})
        # 第一条 user 消息作为会话标题
        if role == "user" and (title_hint or sess["title"] == "新会话") and len(sess["messages"]) <= 1:
            sess["title"] = (text or "新会话")[:30]
        sess["updatedAt"] = _now()
        _save_all(all_data)


def delete_session(user_id: str, session_id: str) -> bool:
    with _lock:
        all_data = _load_all()
        user_data = all_data.get(str(user_id), {})
        if str(session_id) in user_data:
            del user_data[str(session_id)]
            _save_all(all_data)
            return True
        return False


def rename_session(user_id: str, session_id: str, title: str) -> bool:
    with _lock:
        all_data = _load_all()
        user_data = all_data.get(str(user_id), {})
        sess = user_data.get(str(session_id))
        if sess is None:
            return False
        sess["title"] = title[:30]
        sess["updatedAt"] = _now()
        _save_all(all_data)
        return True
