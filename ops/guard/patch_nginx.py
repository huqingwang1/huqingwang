#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""在服务器 /home/ubuntu/logistics/nginx.conf 的 server 块内插入看门狗告警代理。
幂等：已存在 guard_status.json 则跳过。仅改服务器上的真文件，不碰仓库。"""
import os

NGINX = "/home/ubuntu/logistics/nginx.conf"

BLOCK = """
    # ---------- 资源看门狗告警（高并发熔断保护）----------
    location = /guard_status.json {
        proxy_pass http://127.0.0.1:9099;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        add_header Cache-Control "no-store" always;
        add_header Access-Control-Allow-Origin "*" always;
    }
    # 紧急止血：手动触发一次熔断（停压测+清缓存+亮告警）
    location = /guard/force {
        proxy_pass http://127.0.0.1:9099/force;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        add_header Cache-Control "no-store" always;
        add_header Access-Control-Allow-Origin "*" always;
    }
"""

def main():
    if not os.path.exists(NGINX):
        print("NGINX_CONF_MISSING", NGINX)
        return
    with open(NGINX) as f:
        s = f.read()
    if "guard_status.json" in s and "guard/force" in s:
        print("ALREADY_PATCHED")
        return
    # 若只缺 /guard/force，仅补该块（保留已有 status 块）
    if "guard/force" not in s:
        if "guard_status.json" in s:
            block2 = """
    # 紧急止血：手动触发一次熔断（停压测+清缓存+亮告警）
    location = /guard/force {
        proxy_pass http://127.0.0.1:9099/force;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        add_header Cache-Control "no-store" always;
        add_header Access-Control-Allow-Origin "*" always;
    }
"""
            idx = s.rfind("}")
            s = s[:idx] + block2 + s[idx:]
        else:
            idx = s.rfind("}")
            if idx == -1:
                print("NO_SERVER_CLOSE_BRACE")
                return
            s = s[:idx] + BLOCK + s[idx:]
        with open(NGINX, "w") as f:
            f.write(s)
        print("PATCHED")
    else:
        print("ALREADY_PATCHED")

if __name__ == "__main__":
    main()
