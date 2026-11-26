"""会话记忆离线单测（纯 memory 模块，不导入 config/pydantic，避免装依赖）。

只验证 memory.py 自身的正确性：承接应答 / 指代消解 / 提醒登记 / 轮次历史。
agent 层的路由验证在服务器上用真实 ai-service 跑（那里依赖齐全）。
"""
import importlib.util
import os
import sys
import tempfile

_tmp = tempfile.mkdtemp(prefix="memtest_")
os.environ["MEMORY_STORE_PATH"] = os.path.join(_tmp, "memory.json")

_here = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location("memory", os.path.join(_here, "app", "memory.py"))
memory = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(memory)

UID, SID = "42", "sess-mem-1"
OK, FAIL = 0, 0


def check(name, got, want):
    global OK, FAIL
    if got == want:
        OK += 1
        print(f"  PASS  {name}  ->  {got!r}")
    else:
        FAIL += 1
        print(f"  FAIL  {name}  ->  got={got!r} want={want!r}")


# ---- 与 agent.PENDING_OPTIONS 保持一致的副本（避免 import agent 拉 pydantic）
TRACK_OPTS = [
    {"kw": ["提醒", "送达提醒", "设个提醒", "到货提醒", "提醒我"], "intent": "set_remind"},
    {"kw": ["转人工", "人工", "客服", "真人"], "intent": "human"},
]
DIAG_OPTS = [
    {"kw": ["改地址", "改收件人", "改一下地址", "换个地址", "地址改"], "intent": "update_order"},
    {"kw": ["催", "催一下", "催派", "加急"], "intent": "chase"},
    {"kw": ["转人工", "人工", "客服", "真人"], "intent": "human"},
]

print("=== 1. 承接应答（用户回「需要/好的/可以」接住 AI 的提问）===")
memory.set_pending(UID, SID, "需要我帮您设置送达提醒，或转接人工客服吗？", TRACK_OPTS)
for word, want in [("需要", "set_remind"), ("好的", "set_remind"), ("可以", "set_remind"),
                   ("好", "set_remind"), ("行", "set_remind"), ("嗯", "set_remind"),
                   ("转人工", "human"), ("要提醒我一下", "set_remind"), ("ok", "set_remind")]:
    check(f"「{word}」-> {want}", memory.resolve_pending_reply(UID, SID, word), want)

print("\n=== 2. 无 pending 时不应误判 ===")
memory.reset(UID, "sess-empty")
check("空上下文下返回 None", memory.resolve_pending_reply(UID, "sess-empty", "需要"), None)

print("\n=== 3. pending 被匹配后仍可继续（不清空，直到显式 clear）===")
check("再次问「转人工」-> human", memory.resolve_pending_reply(UID, SID, "转人工"), "human")
memory.clear_pending(UID, SID)
check("clear 后返回 None", memory.resolve_pending_reply(UID, SID, "需要"), None)

print("\n=== 4. 运单/订单号记忆与指代消解 ===")
memory.remember_track(UID, SID, express_no="SF620674689325", order_no="ORD-123", company="顺丰速运")
check("记住运单号", memory.last_express_no(UID, SID), "SF620674689325")
check("记住订单号", memory.last_order_no(UID, SID), "ORD-123")
check("记住公司", memory.get(UID, SID)["lastCompany"], "顺丰速运")
check("「它到哪了」是指代", memory.has_anaphora("它到哪了"), True)
check("「我的快递」是指代", memory.has_anaphora("我的快递"), True)
check("「运费多少」不是指代", memory.has_anaphora("运费多少"), False)
# remember_track 传 None 不应覆盖已有值
memory.remember_track(UID, SID, express_no=None, order_no=None)
check("None 不覆盖旧运单号", memory.last_express_no(UID, SID), "SF620674689325")

print("\n=== 5. 提醒登记 / 去重 / 取消 ===")
rs = memory.add_reminder(UID, SID, "SF620674689325")
check("首次登记 1 条", len(rs), 1)
rs = memory.add_reminder(UID, SID, "SF620674689325")
check("重复登记仍 1 条", len(rs), 1)
rs = memory.add_reminder(UID, SID, "YT0123456789")
check("新增后 2 条", len(rs), 2)
check("list_reminders 数量", len(memory.list_reminders(UID, SID)), 2)

print("\n=== 6. diagnose 的选项路由 ===")
memory.set_pending(UID, "sess-dg", "如需改地址或转人工", DIAG_OPTS)
check("「把地址改成XX路5号」-> update_order",
      memory.resolve_pending_reply(UID, "sess-dg", "把地址改成XX路5号"), "update_order")
check("「催一下」-> chase", memory.resolve_pending_reply(UID, "sess-dg", "催一下"), "chase")
check("「需要」-> update_order（首个选项）",
      memory.resolve_pending_reply(UID, "sess-dg", "需要"), "update_order")

print("\n=== 7. 轮次历史（供真实 LLM 多轮记忆）===")
memory.reset(UID, "sess-hist")
memory.remember_turn(UID, "sess-hist", "user", "SF620674689325")
memory.remember_turn(UID, "sess-hist", "ai", "📦 顺丰速运 快递 SF620674689325（运输中）")
memory.remember_turn(UID, "sess-hist", "user", "需要")
h = memory.history(UID, "sess-hist")
check("历史 3 轮", len(h), 3)
check("轮次角色序列", [x["role"] for x in h], ["user", "ai", "user"])
check("history(limit=2) 只取最近 2 轮", len(memory.history(UID, "sess-hist", limit=2)), 2)
check("AI 轮内容正确", h[1]["text"][:1], "📦")

print("\n=== 8. 轮次上限（MAX_TURNS=8）===")
for i in range(15):
    memory.remember_turn(UID, "sess-hist", "user", f"msg{i}")
check("轮次被裁剪到 8", len(memory.get(UID, "sess-hist")["turns"]), memory.MAX_TURNS)

print("\n=== 9. 用户隔离 ===")
memory.remember_track("999", "sess-mem-1", express_no="JD000000001")
check("用户 42 不受用户 999 影响", memory.last_express_no(UID, SID), "SF620674689325")
check("用户 999 读到自己的", memory.last_express_no("999", SID), "JD000000001")

print(f"\n===== 结果：PASS {OK} / FAIL {FAIL} =====")
sys.exit(0 if FAIL == 0 else 1)