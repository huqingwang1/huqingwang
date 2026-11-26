"""
可选 MQ 消费端：直接订阅物流事件 -> 调本地 /notify 生成文案 -> 推送。

说明：
- 本项目「异常件主动通知」主链路是  RocketMQ(Java logistics-service)
    -> notification-service 消费 -> HTTP 调 AI /notify（见 notification-service）。
- 本脚本是**备选拓扑**：若把 MQ 换成 Kafka，可让 AI 服务自己消费事件，
  跳过 notification-service。仅作演示/可切换方案，非默认开启。

依赖（按需安装，沙箱未安装、不自动运行）：
    pip install kafka-python

运行：
    python mq_consumer.py
"""
import json
import os
import time
import urllib.request
from dotenv import load_dotenv

load_dotenv()

KAFKA_SERVERS = os.getenv("KAFKA_SERVERS", "127.0.0.1:9092")
TOPIC = os.getenv("MQ_TOPIC", "LOGISTICS_EVENT")
AI_BASE = os.getenv("AI_BASE_URL", "http://localhost:8000")


def call_notify(event: dict) -> str:
    payload = {
        "express_no": event.get("expressNo") or event.get("express_no"),
        "company": event.get("company") or "",
        "exception_type": event.get("exceptionType") or event.get("exception_type") or "",
        "detail": event.get("detail") or "",
        "user_name": event.get("userName") or event.get("user_name") or "",
    }
    req = urllib.request.Request(
        f"{AI_BASE}/notify",
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            data = json.loads(r.read().decode("utf-8"))
            return data.get("notice", "")
    except Exception as e:
        return f"[AI 文案生成失败] {e}"


def consume_with_kafka():
    from kafka import KafkaConsumer

    consumer = KafkaConsumer(
        TOPIC,
        bootstrap_servers=KAFKA_SERVERS.split(","),
        value_deserializer=lambda m: json.loads(m.decode("utf-8")),
        auto_offset_reset="latest",
        group_id="ai-notify-consumer",
    )
    print(f"[mq_consumer] 订阅 {TOPIC} @ {KAFKA_SERVERS} ...")
    for msg in consumer:
        event = msg.value
        # 仅处理异常/签收类需要触达用户的事件
        if event.get("status") in ("EXCEPTION", "SIGNED"):
            notice = call_notify(event)
            print(f"[notify] {event.get('expressNo')} -> {notice[:60]}...")


if __name__ == "__main__":
    try:
        consume_with_kafka()
    except ImportError:
        print("[mq_consumer] 未安装 kafka-python，已跳过（本脚本为可选拓扑，默认链路见 notification-service）。")
    except KeyboardInterrupt:
        print("\n[mq_consumer] 已停止。")
