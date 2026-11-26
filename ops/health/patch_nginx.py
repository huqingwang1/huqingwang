#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""在服务器 /home/ubuntu/logistics/nginx.conf 的 server 块内插入健康聚合代理。
幂等：已存在 health_status.json 则跳过。仅改服务器上的真文件，不碰仓库。"""
import os

NGINX = "/home/ubuntu/logistics/nginx.conf"

BLOCK = """
    # ---------- 服务健康聚合（前端侧栏系统状态真实数据源）----------
    location = /health_status.json {
        proxy_pass http://127.0.0.1:9100/health;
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
    if "health_status.json" in s:
        print("ALREADY_PATCHED")
        return
    idx = s.rfind("}")
    if idx == -1:
        print("NO_SERVER_CLOSE_BRACE")
        return
    s = s[:idx] + BLOCK + s[idx:]
    with open(NGINX, "w") as f:
        f.write(s)
    print("PATCHED")

if __name__ == "__main__":
    main()
