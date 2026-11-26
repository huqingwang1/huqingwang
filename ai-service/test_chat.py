import urllib.request, json

BASE = "http://localhost:8000"

def post(msg, sid="u1"):
    body = json.dumps({"message": msg, "session_id": sid}).encode("utf-8")
    req = urllib.request.Request(
        f"{BASE}/chat", data=body,
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=40) as r:
        return json.loads(r.read().decode("utf-8"))

if __name__ == "__main__":
    print("=== TRACK (真实通义千问 + 轨迹兜底) ===")
    print(post("我的快递 SF1234567890 到哪了？"))
    print("\n=== QA ===")
    print(post("你们支持哪些快递公司？"))
    print("\n=== HUMAN ===")
    print(post("我要转人工"))
