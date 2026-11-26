#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
物流平台 · 资源熔断看门狗 (guard.py)
====================================
常驻轻量守护：监控服务器内存/swap，一旦「高并发压测」把资源推到临界点，
就自动：① 停掉本地压测进程  ② 清理垃圾缓存(Redis 流量键 + page cache)
       ③ 通过 /guard_status.json 向前端告警，使主项目保持运行。

特点：
- 仅用 Python 标准库，几乎不占内存（常驻 RSS < 15MB）。
- 自带 127.0.0.1:9099 HTTP，nginx 已 proxy 为 /guard_status.json 供前端轮询。
- 以 systemd 用户服务运行（Restart=always），SSH 断开不受影响。
- 设计目标不是「防 OOM 万能药」，而是「在 2G 演示机上给高并发测试加一道保险」：
  到临界点先熔断压测+清缓存+告警，避免整台机器雪崩。

CLI:
  python3 guard.py            # 常驻运行（由 systemd 拉起）
  python3 guard.py --force    # 立即跑一次熔断（用于验证/手动止血），随后退出
  python3 guard.py --status   # 打印当前内存/swap 快照
"""

import os
import sys
import time
import json
import subprocess
import threading
import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# ------------------------- 配置 -------------------------
LOG = "/home/ubuntu/logistics/guard.log"
STATE_FILE = "/home/ubuntu/logistics/guard_status.json"
HTTP_HOST = "127.0.0.1"
HTTP_PORT = 9099

# 触发「临界保护」的判定（适配 2G 演示机：全栈跑起来 swap 常态即 95~100%，
# 所以绝不能用 swap 占比作阈值，否则会常态误报）。改用两个真正逼近 OOM 的信号：
CRIT_AVAIL_MB = 30      # 可用内存 < 30MB → 即将 OOM（硬地板）
CRIT_LOAD = 6.0         # 1 分钟负载 > 6（2 核机已严重 swap 颠簸/拥塞）
# 恢复判定的安全阈值（稳定一段时间后解除告警）
# 以「压测进程已停 + 不再临界」作为解除依据（因 swap 常态已满，不能靠 swap 绝对阈值）。
ALARM_CLEAR_SEC = 30     # 连续安全这么久才解除告警，避免抖动
INTERVAL = 5            # 监控轮询间隔（秒）
COOLDOWN = 60           # 两次熔断之间最小间隔（秒），防抖

# ------------------------- 运行时状态 -------------------------
state = {
    "active": False,
    "level": "ok",            # ok | warning | critical
    "ts": "",
    "message": "",
    "mem_available_mb": 0,
    "swap_used_mb": 0,
    "swap_total_mb": 0,
    "swap_used_pct": 0,
    "load1": 0.0,
    "triggered_at": None,
    "last_action": "",
}
state_lock = threading.Lock()
_last_protect = 0.0
_safe_since = None
FORCE = False

# ------------------------- 工具函数 -------------------------
def log(msg):
    ts = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    line = f"[{ts}] {msg}"
    try:
        with open(LOG, "a") as f:
            f.write(line + "\n")
    except Exception:
        pass
    print(line, flush=True)


def read_mem():
    """从 /proc/meminfo 读取内存可用量、swap 总量/已用/占比（MB）。"""
    info = {}
    try:
        with open("/proc/meminfo") as f:
            for line in f:
                parts = line.split()
                if len(parts) >= 2 and parts[0].endswith(":"):
                    try:
                        info[parts[0][:-1]] = int(parts[1])  # 单位 kB
                    except ValueError:
                        pass
    except Exception:
        pass
    avail = info.get("MemAvailable", 0) // 1024
    stotal = info.get("SwapTotal", 0) // 1024
    sfree = info.get("SwapFree", 0) // 1024
    sused = max(0, stotal - sfree)
    pct = round(sused / stotal * 100) if stotal else 0
    return avail, stotal, sused, pct


def read_load():
    """读取 1 分钟平均负载（/proc/loadavg 首字段）。"""
    try:
        with open("/proc/loadavg") as f:
            return float(f.read().split()[0])
    except Exception:
        return 0.0


def kill_stress():
    """终止本地高并发压测进程。精确匹配 locust 二进制并排除 shell/看门狗自身，
    避免误杀正在执行含 'locust' 字样的 SSH 命令。返回被 kill 的列表。"""
    killed = []
    for pid in find_stress_pids():
        try:
            os.kill(pid, 15)  # SIGTERM 优雅终止
            killed.append(str(pid))
        except Exception:
            pass
    return killed


def stress_running():
    """当前是否有本地高并发压测进程在跑（用于判定告警是否可解除）。"""
    return len(find_stress_pids()) > 0


# 需要排除的 shell/包装进程名：避免 pgrep -f 命中「命令行里恰好含 locust 字样的
# SSH 会话/Shell 包装器」而被误杀或误判。
_SHELL_COMMS = {"bash", "sh", "sshd", "ssh", "sudo", "systemd", "systemd-user"}


def _comm_of(pid):
    try:
        with open(f"/proc/{pid}/comm") as f:
            return f.read().strip()
    except Exception:
        return ""


def _cmdline_of(pid):
    try:
        with open(f"/proc/{pid}/cmdline", "rb") as f:
            return f.read().replace(b"\0", b" ").decode("utf-8", "replace")
    except Exception:
        return ""


def find_stress_pids():
    """返回应被熔断的压测进程 PID 列表（已排除看门狗自身与 shell 包装器）。"""
    found = set()
    # 1) 精确匹配 locust 二进制（最可靠，不会命中 SSH 命令字符串）
    try:
        out = subprocess.run(["pgrep", "-x", "locust"], capture_output=True, text=True, timeout=10)
        for p in out.stdout.split():
            if p.isdigit() and int(p) != os.getpid():
                found.add(int(p))
    except Exception:
        pass
    # 2) 关键字匹配（verify_traffic / locustfile / stress_test / ops/stress-test 等）
    #    但跳过 shell/包装进程与看门狗自身，避免误杀 SSH 会话
    for pat in ["verify_traffic", "ops/stress-test", "locustfile", "stress_test", "locust"]:
        try:
            out = subprocess.run(["pgrep", "-f", pat], capture_output=True, text=True, timeout=10)
            for p in out.stdout.split():
                if not p.isdigit():
                    continue
                pid = int(p)
                if pid == os.getpid():
                    continue
                if _comm_of(pid) in _SHELL_COMMS:
                    continue
                if "guard.py" in _cmdline_of(pid):
                    continue
                found.add(pid)
        except Exception:
            pass
    return list(found)


def flush_redis():
    """清空 Redis 专用流量库（db 2）。redis-cli 宿主缺失，改用 redis 容器内可执行。"""
    try:
        r = subprocess.run(
            ["sudo", "docker", "exec", "redis", "redis-cli", "-n", "2", "flushdb"],
            capture_output=True, text=True, timeout=15,
        )
        return (r.stdout.strip() or r.stderr.strip()) or "ok"
    except Exception as e:
        return f"redis flush err: {e}"


def drop_caches():
    """释放 page cache（需要 root，走免密 sudo）。"""
    try:
        r = subprocess.run(
            ["sudo", "sh", "-c", "echo 3 > /proc/sys/vm/drop_caches"],
            capture_output=True, text=True, timeout=15,
        )
        return "ok" if r.returncode == 0 else (r.stderr.strip() or "fail")
    except Exception as e:
        return f"drop_caches err: {e}"


def protect(reason):
    """执行一次熔断保护：停压测 + 清缓存 + 写告警状态。"""
    global _last_protect
    now = time.time()
    if (now - _last_protect) < COOLDOWN and not FORCE:
        return
    _last_protect = now
    log(f"PROTECT triggered: {reason}")
    killed = kill_stress()
    fr = flush_redis()
    dc = drop_caches()
    action = (f"已自动停止压测进程 {killed or '（无本地压测进程）'}，"
              f"并清理缓存：Redis流量键={fr}，page cache={dc}。")
    with state_lock:
        state["active"] = True
        state["level"] = "critical"
        state["ts"] = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
        state["triggered_at"] = state["ts"]
        state["message"] = "系统资源已到临界点：已自动停止高并发压测并清理缓存，主服务保持运行。"
        state["last_action"] = action
        write_state()
    log(f"PROTECT done: {action}")


def write_state():
    try:
        with open(STATE_FILE, "w") as f:
            json.dump(state, f, ensure_ascii=False, indent=2)
    except Exception:
        pass


def evaluate():
    """每轮监控：读内存/负载、判定临界/安全、必要时熔断或解除告警。"""
    global _safe_since
    avail, stotal, sused, pct = read_mem()
    load1 = read_load()
    with state_lock:
        state["mem_available_mb"] = avail
        state["swap_total_mb"] = stotal
        state["swap_used_mb"] = sused
        state["swap_used_pct"] = pct
        state["load1"] = load1

    # 临界判定：可用内存见底 或 负载飙升（swap 占比不作阈值，本机常态即 ~100%）
    critical = (avail < CRIT_AVAIL_MB) or (load1 > CRIT_LOAD)
    if critical:
        _safe_since = None
        with state_lock:
            if not state["active"]:
                state["active"] = True
                state["level"] = "critical"
                state["message"] = "系统资源已到临界点：已自动停止高并发压测并清理缓存，主服务保持运行。"
                state["ts"] = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
            write_state()
        protect(f"avail={avail}MB(<{CRIT_AVAIL_MB}) load1={load1}(>{CRIT_LOAD})")
    else:
        # 非临界：压测进程已停且系统不临界时，稳定一段时间后解除告警。
        # 注意：本机满载 swap 常态即 ~97%，不能靠 swap 绝对阈值解除，
        # 否则告警会永远挂起。以「压测进程已停 + 不临界」作为解除依据。
        if not stress_running():
            if _safe_since is None:
                _safe_since = time.time()
            elif (time.time() - _safe_since) > ALARM_CLEAR_SEC:
                with state_lock:
                    if state["active"]:
                        state["active"] = False
                        state["level"] = "ok"
                        state["message"] = "资源已恢复，系统运行正常。"
                        state["triggered_at"] = None
                        write_state()
                        log("Alarm cleared, system recovered.")
        else:
            _safe_since = None  # 压测还在跑（尚未到临界），暂不解除
        with state_lock:
            write_state()


# ------------------------- HTTP 暴露 -------------------------
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        with state_lock:
            body = json.dumps(state, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        # 紧急止血：在 daemon 进程内触发一次熔断（停压测+清缓存+亮告警）
        if self.path.split("?")[0] in ("/force", "/guard/force"):
            try:
                protect("manual force via HTTP")
            except Exception as e:
                log(f"force err: {e}")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(b'{"ok":true}')
        else:
            self.send_response(404)
            self.end_headers()

    def log_message(self, *a):
        pass


def run_http():
    server = ThreadingHTTPServer((HTTP_HOST, HTTP_PORT), Handler)
    server.serve_forever()


# ------------------------- 入口 -------------------------
def main():
    global FORCE
    if "--force" in sys.argv:
        FORCE = True
        log("FORCE mode: run one protect cycle then exit")
        avail, stotal, sused, pct = read_mem()
        load1 = read_load()
        protect(f"manual force (swap={sused}MB avail={avail}MB load1={load1})")
        return
    if "--status" in sys.argv:
        avail, stotal, sused, pct = read_mem()
        load1 = read_load()
        print(json.dumps({
            "mem_available_mb": avail,
            "swap_total_mb": stotal,
            "swap_used_mb": sused,
            "swap_used_pct": pct,
            "load1": load1,
        }, ensure_ascii=False, indent=2))
        return

    log("Guard started.")
    t = threading.Thread(target=run_http, daemon=True)
    t.start()
    while True:
        try:
            evaluate()
        except Exception as e:
            log(f"evaluate err: {e}")
        time.sleep(INTERVAL)


if __name__ == "__main__":
    main()
