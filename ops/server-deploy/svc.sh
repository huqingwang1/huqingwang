#!/bin/bash
# ==========================================================
# 物流 AI 平台 — 服务端统一启停脚本
# 用法: ./svc.sh start <name> | stop <name> | restart <name>
#       ./svc.sh start-all | stop-all | status
#
# 重要约束（踩坑记录）：
#   云服务器（腾讯云 NAT）无法通过自己的公网 IP 回连自身，
#   安全组只放行 22 等少数端口，因此服务内部访问中间件
#   必须使用 127.0.0.1，绝不能用公网 IP 114.132.164.19。
# ==========================================================
set -u

BASE="$HOME/logistics"
JARS="$BASE/jars"
LOGS="$BASE/logs"
mkdir -p "$LOGS"

# —— 中间件地址：一律走本机回环 ——
NACOS="127.0.0.1:8848"
ROCKETMQ="127.0.0.1:9876"
REDIS_HOST="127.0.0.1"
REDIS_PORT="6379"

# 服务清单： name|port|xmx|metaspace
SERVICES="
user-service|8082|128m|112m
order-service|8083|128m|112m
logistics-service|8084|128m|112m
notification-service|8085|150m|120m
payment-service|8086|128m|112m
report-service|8087|128m|112m
ticket-service|8088|128m|112m
express-service|8081|128m|112m
gateway|8080|160m|128m
"

get_field() { echo "$SERVICES" | grep "^$1|" | cut -d'|' -f"$2"; }

start_one() {
  local name="$1"
  local port xmx meta
  port=$(get_field "$name" 2); xmx=$(get_field "$name" 3); meta=$(get_field "$name" 4)
  if [ -z "$port" ]; then echo "unknown service: $name"; return 1; fi
  if [ ! -f "$JARS/$name.jar" ]; then echo "[$name] jar missing"; return 1; fi

  if pgrep -f "$name.jar" >/dev/null 2>&1; then
    echo "[$name] already running"; return 0
  fi

  local args="--spring.cloud.nacos.discovery.server-addr=$NACOS \
--spring.cloud.nacos.config.server-addr=$NACOS \
--spring.cloud.nacos.config.import-check.enabled=false \
--rocketmq.name-server=$ROCKETMQ"
  # express-service 不接 Nacos，只需要 Redis
  if [ "$name" = "express-service" ]; then
    args="--spring.data.redis.host=$REDIS_HOST --spring.data.redis.port=$REDIS_PORT"
  fi

  echo "[$name] starting on :$port (Xmx=$xmx)"
  nohup java -Xms48m -Xmx"$xmx" -Xss256k -XX:MaxMetaspaceSize="$meta" \
    -XX:+UseSerialGC -XX:TieredStopAtLevel=1 \
    -Dspring.jmx.enabled=false -Dfile.encoding=UTF-8 \
    -DNACOS_ADDR="$NACOS" -DROCKETMQ_ADDR="$ROCKETMQ" \
    -jar "$JARS/$name.jar" $args \
    > "$LOGS/$name.log" 2>&1 &
  echo "[$name] pid=$!"
}

wait_port() {
  # 以「应用自身启动日志」判定就绪，而不是端口。
  # 只看端口会踩坑：若端口表配错或被别的服务占用，会瞬间误判 UP。
  local name="$1" port="$2" max="${3:-90}"
  local log="$LOGS/$name.log"
  local i
  for i in $(seq 1 "$max"); do
    if grep -q "Started .*Application in" "$log" 2>/dev/null; then
      echo "[$name] UP on :$port (${i}s)"; return 0
    fi
    if ! pgrep -f "$name.jar" >/dev/null 2>&1; then
      echo "[$name] PROCESS DIED — last errors:"
      grep -iE "APPLICATION FAILED|Caused by|ERROR" "$log" | tail -5
      return 1
    fi
    sleep 1
  done
  echo "[$name] TIMEOUT waiting :$port"; return 1
}

stop_one() {
  local name="$1"
  if ! pgrep -f "$name.jar" >/dev/null 2>&1; then
    echo "[$name] not running"; return 0
  fi
  # Spring Boot 优雅关闭要几秒，必须阻塞等到进程真正消失，
  # 否则紧接着的 start 会因 pgrep 命中残留进程而误判 "already running"
  pkill -f "$name.jar" 2>/dev/null
  local i
  for i in $(seq 1 20); do
    if ! pgrep -f "$name.jar" >/dev/null 2>&1; then
      echo "[$name] stopped (${i}s)"; return 0
    fi
    sleep 1
  done
  pkill -9 -f "$name.jar" 2>/dev/null
  sleep 1
  echo "[$name] force killed"
}

case "${1:-}" in
  start)   start_one "$2"; wait_port "$2" "$(get_field "$2" 2)" "${3:-90}" ;;
  stop)    stop_one "$2" ;;
  restart) stop_one "$2"; start_one "$2"; wait_port "$2" "$(get_field "$2" 2)" "${3:-90}" ;;
  start-all)
    for s in user-service express-service logistics-service order-service \
             notification-service payment-service report-service ticket-service gateway; do
      start_one "$s"; wait_port "$s" "$(get_field "$s" 2)" 120; sleep 2
    done ;;
  stop-all)
    for s in gateway ticket-service report-service payment-service notification-service \
             order-service logistics-service express-service user-service; do
      stop_one "$s"
    done ;;
  status)
    echo "=== processes ==="
    for s in user-service express-service logistics-service order-service \
             notification-service payment-service report-service ticket-service gateway; do
      if pgrep -f "$s.jar" >/dev/null 2>&1; then
        rss=$(ps -o rss= -p "$(pgrep -f "$s.jar" | head -1)" 2>/dev/null | tr -d ' ')
        printf "  %-22s UP    rss=%sM\n" "$s" "$((rss/1024))"
      else
        printf "  %-22s DOWN\n" "$s"
      fi
    done
    pgrep -f "uvicorn app.main" >/dev/null && echo "  ai-service             UP" || echo "  ai-service             DOWN"
    echo "=== ports ==="
    ss -lnt 2>/dev/null | awk 'NR>1{print $4}' | grep -oE '[0-9]+$' | sort -n | uniq | tr '\n' ' '; echo
    echo "=== memory ==="
    free -m | head -2
    ;;
  *) echo "usage: $0 {start|stop|restart} <name> | start-all | stop-all | status" ;;
esac
