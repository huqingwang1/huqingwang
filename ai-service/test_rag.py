"""RAG 知识库问答联调脚本（规避 curl 中文转义问题）。默认打 localhost:8000。"""
import json
import os
import urllib.request

BASE = os.environ.get("AI_BASE", "http://localhost:8000")

queries = [
    "你们支持哪些快递公司？",
    "快递一般几天能到？",
    "我的地址填错了能改吗？",
    "贵重物品丢了怎么赔？",
    "什么东西不能寄？",
    "现在外面下大雨，我的件会不会延误？",  # 知识库无直接匹配，应走兜底/转人工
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
    for q in queries:
        print(f"\n===== Q: {q} =====")
        try:
            resp = post("/rag", {"query": q})
            print("answer:", resp.get("answer"))
            print("context(top):", (resp.get("context") or ["(无)"])[0][:60], "...")
        except Exception as e:
            print("ERROR:", e)
