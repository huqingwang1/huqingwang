"""异常件主动通知 /notify 联调脚本（直接打 localhost:8000，规避 curl 中文转义问题）。"""
import json
import os
import urllib.request

BASE = os.environ.get("AI_BASE", "http://localhost:8000")

events = [
    {
        "express_no": "SF1234567890", "company": "顺丰", "event_type": "EXCEPTION",
        "exception_type": "DELIVERY_FAILED", "detail": "收件人电话关机，两次派送未联系上",
        "occurred_at": "2026-08-10 00:05", "user_name": "张先生", "contact": "138****0000",
    },
    {
        "express_no": "YT9988776655", "company": "圆通", "event_type": "EXCEPTION",
        "exception_type": "ADDRESS_WRONG", "detail": "收件地址门牌号缺失，无法定位",
        "occurred_at": "2026-08-10 00:08", "user_name": "李女士", "contact": "139****1234",
    },
    {
        "express_no": "JD1122334455", "company": "京东", "event_type": "EXCEPTION",
        "exception_type": "WEATHER_DELAY", "detail": "受台风影响，干线运输延误",
        "occurred_at": "2026-08-10 00:10", "user_name": "王先生", "contact": "137****5678",
    },
    {
        "express_no": "ZTO5566778899", "company": "中通", "event_type": "EXCEPTION",
        "exception_type": "LOST", "detail": "分拣环节扫描遗漏，快件疑似遗失",
        "occurred_at": "2026-08-10 00:12", "user_name": "陈小姐", "contact": "135****9012",
    },
]


def post(path, body):
    req = urllib.request.Request(
        BASE + path,
        data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode("utf-8"))


if __name__ == "__main__":
    for ev in events:
        print(f"\n===== 异常事件 {ev['exception_type']} / {ev['company']} {ev['express_no']} =====")
        try:
            resp = post("/notify", ev)
            print("notice:", resp.get("notice"))
        except Exception as e:
            print("ERROR:", e)
