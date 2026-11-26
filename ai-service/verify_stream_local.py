"""流式路径 LangGraph 路由收口 + 不崩溃冒烟测试（离线、无需 Redis / LLM key）。

验证目标：
1. chat_stream() 已通过 graph.route_intent() 收口路由，且 route_intent 与
   原有 detect_intent 行为完全一致（同一套正则优先级语义）。
2. chat_stream() 对各类意图都能完整迭代（yield 消费完毕）、输出非空，不抛未捕获异常。
"""
import sys
import os

sys.path.insert(0, os.path.dirname(__file__))

from app.config import settings
from app import agent, graph

# 强制 mock，保证离线也能走完（无真实 LLM 调用）
settings.llm_mock = True

CASES = [
    ("我的快递到哪了", "track"),
    ("我要寄一个快递到北京", "order"),
    ("我要退款", "refund"),
    ("怎么寄快递", "qa"),
    ("转人工", "human"),
    ("这个快递到哪了", "track"),  # 指代消解：依赖上一轮 track
]


def test_route_consistency():
    print("=== 1) route_intent vs detect_intent 一致性 ===")
    fails = 0
    for msg, expect in CASES:
        r = graph.route_intent(msg, "s_route", "u_route")
        d = agent.detect_intent(msg, "s_route", "u_route")
        ok = (r == d == expect)
        if not ok:
            fails += 1
        print(f"  {'OK ' if ok else 'XX '} msg={msg!r:24} route={r:12} detect={d:12} expect={expect}")
    return fails


def test_stream_iteration():
    print("=== 2) chat_stream 完整迭代（不崩 / 输出非空）===")
    fails = 0
    for msg, _ in CASES:
        try:
            chunks = list(agent.chat_stream(msg, "s_stream", "u_stream"))
            full = "".join(chunks)
            ok = len(full) > 0
            if not ok:
                fails += 1
            print(f"  {'OK ' if ok else 'XX '} msg={msg!r:24} chunks={len(chunks):3} len={len(full):4} first15={full[:15]!r}")
        except Exception as e:  # noqa
            fails += 1
            print(f"  XX  msg={msg!r} RAISED {type(e).__name__}: {e}")
    return fails


if __name__ == "__main__":
    f1 = test_route_consistency()
    f2 = test_stream_iteration()
    total = f1 + f2
    print(f"\n=== 结果：失败 {total} 项 / 共 {len(CASES) * 2} 项 ===")
    sys.exit(1 if total else 0)
