#!/bin/bash
# ticket-service 上线部署脚本（与 svc.sh 配合使用）
# 前置：sftp 已上传 ticket-service.jar / user-service.jar / gateway.jar / admin-dist.tgz / web-dist.tgz / svc.sh 到 /home/ubuntu/logistics/
set -u
BASE=/home/ubuntu/logistics
cd "$BASE" || exit 1

echo "[deploy $(date +%T)] 1/5 替换前端 dist"
rm -rf admin-frontend/dist && mkdir -p admin-frontend/dist && tar xzf admin-dist.tgz -C admin-frontend/dist
rm -rf web-frontend/dist && mkdir -p web-frontend/dist && tar xzf web-dist.tgz -C web-frontend/dist
rm -f admin-dist.tgz web-dist.tgz

echo "[deploy $(date +%T)] 2/5 重启 user-service（含 AGENT 角色支持，H2 内存库将清空需重注册）"
bash svc.sh restart user-service

echo "[deploy $(date +%T)] 3/5 重启 gateway（新增 /api/tickets 路由）"
bash svc.sh restart gateway

echo "[deploy $(date +%T)] 4/5 启动 ticket-service（新服务）"
bash svc.sh start ticket-service

echo "[deploy $(date +%T)] 5/5 重启前端容器 logistics-web"
docker restart logistics-web

echo "[deploy $(date +%T)] DONE"
bash svc.sh status
