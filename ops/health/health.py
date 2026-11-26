#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
物流平台 · 服务健康聚合 (health.py)
====================================
供前端侧栏「系统状态」真实展示：把原来写死的绿点换成真实探测结果。

特点：
- 仅用 Python 标准库，常驻 RSS < 15MB（与 guard.py 同思路）。
- 自带 127.0.0.1:9100 HTTP，经 nginx proxy 为 /health_status.json 供前端轮询。
- 每次请求返回 5s 内缓存的快照；探测并发执行，单点故障不拖慢整体。
- 以 systemd 用户服务运行（Restart=always），SSH 断开不受影响。

探测对象：
- 中间件：Nacos(8848 http) / RocketMQ NameSrv(9876 tcp) / Redis(6379 tcp) / MariaDB(3306 tcp)
- 微服务：gateway8080 user8082 order8083 logistics8084 notification8085
          payment8086 report8087 ticket8088 ai8000（均 tcp 探测 127.0.0.1）

CLI:
  python3 health.py            # 常驻运行（由 systemd 拉起）
  python3 health.py --once     # 打印一次快照后退出（调试用）
"""

import json
import socket
import sys
import threading
import time
import datetime
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.request import urlopen

HTTP_HOST = "127.0.0.1"
HTTP_PORT = 9100
CACHE_TTL = 5.0          # 快照缓存秒数（前端 5s 轮询，与 guard 一致）
PROBE_TIMEOUT = 1.2      # 单点探测超时（秒）

MIDDLEWARE = [
    ("nacos",  "Nacos",    "http", 8848),
    ("rmq",    "RocketMQ", "tcp",  9876),
    ("redis",  "Redis",    "tcp",  6379),
    ("mariadb","MariaDB",  "tcp",  3306),
]
SERVICES = [
    ("gateway",      "网关",     8080),
    ("user",         "用户服务", 8082),
    ("order",        "订单服务", 8083),
    ("logistics",    "运单服务", 8084),
    ("notification", "通知服务", 8085),
    ("payment",      "支付服务", 8086),
    ("report",       "报表服务", 8087),
    ("ticket",       "工单服务", 8088),
    ("ai",           "AI 服务",  8000),
]


def tcp_ok(port, timeout=PROBE_TIMEOUT):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=timeout):
            return True
    except OSError:
        return False


def http_ok(port, path="/nacos/", timeout=PROBE_TIMEOUT):
    """Nacos 控制台可达即可；http 异常（含慢启动 5xx/超时）退回端口探测。"""
    try:
        with urlopen(f"http://127.0.0.1:{port}{path}", timeout=timeout) as r:
            return 200 <= r.status < 500
    except Exception:
        return tcp_ok(port)


_cache = {"ts": 0.0, "data": None}
_lock = threading.Lock()


def _probe_mw(item):
    key, name, kind, port = item
    ok = http_ok(port) if kind == "http" else tcp_ok(port)
    return {"key": key, "name": name, "ok": ok}


def _probe_svc(item):
    key, name, port = item
    return {"key": key, "name": name, "ok": tcp_ok(port)}


def snapshot():
    with _lock:
        if _cache["data"] is not None and time.time() - _cache["ts"] < CACHE_TTL:
            return _cache["data"]

    with ThreadPoolExecutor(max_workers=8) as ex:
        mw = list(ex.map(_probe_mw, MIDDLEWARE))
        svc = list(ex.map(_probe_svc, SERVICES))

    online = sum(1 for s in svc if s["ok"])
    mw_down = [m["name"] for m in mw if not m["ok"]]
    svc_down = [s["name"] for s in svc if not s["ok"]]
    data = {
        "updated_at": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "all_ok": (not mw_down) and online == len(SERVICES),
        "middleware": mw,
        "services": svc,
        "online": online,
        "total": len(SERVICES),
        "down": mw_down + svc_down,
    }
    with _lock:
        _cache["ts"] = time.time()
        _cache["data"] = data
    return data


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.rstrip("/") in ("/health", ""):
            body = json.dumps(snapshot(), ensure_ascii=False).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        else:
            self.send_response(404)
            self.end_headers()

    def log_message(self, *args):  # 静音访问日志
        pass


if __name__ == "__main__":
    if "--once" in sys.argv:
        print(json.dumps(snapshot(), ensure_ascii=False, indent=2))
        sys.exit(0)
    print(f"health.py listening on {HTTP_HOST}:{HTTP_PORT}", flush=True)
    ThreadingHTTPServer((HTTP_HOST, HTTP_PORT), Handler).serve_forever()
