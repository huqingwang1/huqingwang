"""
④ 超时主动催单提醒：列出用户「在途未签收」的订单，计算在途时长，判断是否超时，
给出催单建议；并提供「主动提醒」——用户发起任意对话时，若有超时在途订单则主动告知。

为什么不写独立调度线程 / MQ 消费者：
- 该平台 ai-service 仅新增 Python 逻辑 + 前端，不新增 Java 服务与接口（部署约定）。
- notification-service 没有对外「写通知」接口（通知由 MQ 消费产生），ai-service 无法直接落库通知。
- 因此「主动」通过**对话内主动提及**实现：用户一开口（问候 / 咨询 / 查件），若有过期在途单，
  回复末尾自动追加一句提醒，并在需要时引导「催一下 / 转人工」。这是同约束下最稳、可演示的方案。
"""
from datetime import datetime

from app import refund_tools

# 在途状态（订单维度，对应 order-service 的 IN_TRANSIT 白名单）
IN_TRANSIT = {"PAID", "WAYBILL_CREATED", "WAYBILL_PENDING"}
# 期望时效（天）：普通 3 天，加急 1 天
EXPECT_NORMAL = 3
EXPECT_URGENT = 1


def _parse_dt(s):
    if not s:
        return None
    s = (s or "").replace("T", " ").strip()
    for fmt in ("%Y-%m-%d %H:%M:%S", "%Y-%m-%dT%H:%M:%S"):
        try:
            return datetime.strptime(s[:19], fmt)
        except Exception:
            continue
    return None


def list_in_transit(uid) -> list:
    """返回当前用户所有在途未签收订单（含在途天数 / 是否超时），超时排前。"""
    orders = refund_tools.list_user_orders(uid, limit=50)
    out = []
    now = datetime.now()
    for o in (orders or []):
        if str(o.get("status")) not in IN_TRANSIT:
            continue
        created = _parse_dt(o.get("createdAt"))
        days = max(0, (now - created).days) if created else 0
        urgent = bool(o.get("urgent"))
        expect = EXPECT_URGENT if urgent else EXPECT_NORMAL
        out.append({
            "orderNo": o.get("orderNo"),
            "expressNo": o.get("expressNo"),
            "status": o.get("status"),
            "urgent": urgent,
            "receiverName": o.get("receiverName"),
            "days": days,
            "expect": expect,
            "overdue": days >= expect,
        })
    # 超时排前，其次按在途天数降序
    out.sort(key=lambda x: (not x["overdue"], -x["days"]))
    return out


def chase(uid, message: str = "") -> dict:
    """用户主动「催单」→ 列出在途单 + 超时提示。"""
    orders = list_in_transit(uid)
    overdue = [o for o in orders if o["overdue"]]
    if not orders:
        return {"ok": True, "orders": [], "overdue": [],
                "message": "📭 您当前没有在途的订单，无需催单～"}
    lines = ["📋 您有以下在途订单："]
    for o in orders:
        tag = "⏰ 已超时" if o["overdue"] else "🚚 运输中"
        lines.append(
            f"· {o['orderNo']}（运单 {o.get('expressNo') or '-'}，"
            f"收件人 {o.get('receiverName') or '-'}）：{tag} {o['days']} 天 / 期望 {o['expect']} 天"
        )
    if overdue:
        lines.append("\n⚠️ 标「已超时」的订单，建议立即转人工跟进或催派。")
        lines.append("需要我帮你对某个订单「催一下」或「转人工」吗？告诉我订单号即可。")
    else:
        lines.append("\n目前都还在正常时效内。如需提前催派，告诉我订单号即可。")
    return {"ok": True, "orders": orders, "overdue": overdue, "message": "\n".join(lines)}


def proactive_reminder(uid) -> str:
    """用户发起对话时主动检查：有超时在途订单则返回一句提醒，否则返回空串。"""
    orders = list_in_transit(uid)
    overdue = [o for o in orders if o["overdue"]]
    if not overdue:
        return ""
    n = len(overdue)
    first = overdue[0]
    return (
        f"\n\n🔔 顺便提醒：您有 {n} 笔订单已超出预计时效"
        f"（如 {first['orderNo']} 已 {first['days']} 天），"
        f"需要我帮您催一下或转人工处理吗？"
    )
