"""
③ 运费/时效预估比价：用户问「寄 2 公斤多少钱 / 多久到 / 比价」，给出
**普通件 vs 加急件** 的运费 + 预计时效，并给推荐。

- 运费复用 order_tools.quote_fee（直连 order-service /orders/estimate，带兜底公式）。
- 时效为演示用启发式（普通 3 天 / 加急次日达），不依赖外部时效接口。
- 纯查询，不创建订单；用户要下单走原有的 AI 代下单流程。
"""
from app import order_tools


def quote(message: str, uid) -> dict:
    """返回 {ok, weight, normal:{fee,etaDays,eta}, urgent:{...}, recommend, message}。"""
    w = order_tools._extract_weight(message) or 1.0
    normal_fee = order_tools.quote_fee(uid, w)
    # 加急系数：基础运费 ×1.5 + 5 元加急调度费（演示用，与下单逻辑解耦）
    urgent_fee = round(normal_fee * 1.5 + 5, 2)
    weight = round(w, 3)

    normal = {"fee": normal_fee, "etaDays": 3, "eta": "预计 3 天内送达（普通陆运）"}
    urgent = {"fee": urgent_fee, "etaDays": 1, "eta": "预计次日达（加急优先派送）"}

    # 重货（>3kg）或含"急/加急"关键词 → 推荐加急；否则推荐普通
    recommend = "urgent" if (weight > 3 or order_tools._is_urgent(message)) else "normal"

    lines = [
        f"📐 按 {weight} kg 估算：",
        f"· 普通件：¥{normal_fee}，{normal['eta']}",
        f"· 加急件：¥{urgent_fee}，{urgent['eta']}",
    ]
    if recommend == "urgent":
        lines.append("💡 这单较重或您要求加急，建议选加急件优先发出，避免压仓延误。")
    else:
        lines.append("💡 一般包裹选普通件性价比更高；急用再选加急件。")
    lines.append("需要我直接帮你下单吗？告诉我收件人、地址、电话即可。")
    return {
        "ok": True,
        "weight": weight,
        "normal": normal,
        "urgent": urgent,
        "recommend": recommend,
        "message": "\n".join(lines),
    }
