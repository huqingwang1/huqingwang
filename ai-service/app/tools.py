import re
import httpx
from datetime import datetime

from app.config import settings

# 状态 → 中文 + 标准化时间线（按时间正序，方便 ai 整理成倒序展示）
STATUS_FLOW = [
    ("CREATED",    "已下单"),
    ("COLLECTED",  "已揽收"),
    ("TRANSPORT",  "运输中"),
    ("DISPATCH",   "派送中"),
    ("SIGNED",     "已签收"),
    ("CANCELLED",  "已取消"),
]
STATUS_LABEL = {k: v for k, v in STATUS_FLOW}
COMPANY_LABEL = {
    "SF":  "顺丰速运",
    "YTO": "圆通速运",
    "ZTO": "中通快递",
    "STO": "申通快递",
    "YD":  "韵达速递",
    "JD":  "京东物流",
    "EMS": "中国邮政速递",
}


def _build_traces(status: str, created_at: str | None) -> list:
    """根据当前 status 合成完整轨迹（时间倒序）。"""
    now = datetime.now().strftime("%Y-%m-%d %H:%M")
    # 已取消：单独显示取消节点，不显示在途节点
    if status == "CANCELLED":
        return [{"time": now, "desc": "🚫 订单已取消，包裹不再发出"}]
    # 找当前位置
    idx = next((i for i, (k, _) in enumerate(STATUS_FLOW) if k == status), 0)
    if status == "EXCEPTION":
        # 异常件：只显示已走过的节点 + 一条异常
        idx = max(idx, 0)
        traces = [{"time": now, "desc": "⚠️ 包裹状态异常，请联系客服或转人工"}]
        for i in range(idx + 1):
            code, label = STATUS_FLOW[i]
            if i == 0 and created_at:
                traces.append({"time": _fmt_dt(created_at), "desc": f"📦 {label}"})
            elif i > 0:
                traces.append({"time": now, "desc": f"📦 {label}"})
        return traces
    # 正常件：列出所有经过的节点（含当前）
    traces = []
    for i in range(idx + 1):
        code, label = STATUS_FLOW[i]
        if i == 0 and created_at:
            traces.append({"time": _fmt_dt(created_at), "desc": f"📦 {label}"})
        else:
            traces.append({"time": now, "desc": f"📦 {label}"})
    traces.reverse()  # 倒序：最新在上
    return traces


def _fmt_dt(s: str) -> str:
    """格式化为 'YYYY-MM-DD HH:MM'。失败则原样返回。"""
    if not s:
        return ""
    s = s.replace("T", " ")
    # '2026-08-13 11:13:30' -> '2026-08-13 11:13'
    return s[:16]


def extract_express_no(text: str):
    if not text:
        return None
    m = re.search(r"[A-Za-z]{2}\d{8,}", text)
    return m.group(0).upper() if m else None


def track_express(no: str = "", text: str = ""):
    """查询快递轨迹：调 logistics-service（8084）的 /waybills/{expressNo}。

    历史遗留：曾调 express-service（8081 + MongoDB），已退役，禁调。
    """
    if not no and text:
        no = extract_express_no(text) or ""
    if not no:
        return {"ok": False, "message": "未识别到快递单号，请告诉我单号，例如 SF1234567890"}

    # 1) 真实物流服务（logistics-service 直连）
    #    带 X-Internal-Token：运单读接口已加归属校验，AI 代表客服身份查询，
    #    不属于任何单个用户身份，故用内部令牌放行。
    try:
        r = httpx.get(
            f"{settings.logistics_service_url}/waybills/{no}",
            headers={"X-Internal-Token": settings.internal_api_token},
            timeout=3.0,
        )
        if r.status_code == 200:
            payload = r.json()
            # 解包：后端是 {code, message, data:{...}}
            data = (payload.get("data") if isinstance(payload, dict) else None) or payload
            if not isinstance(data, dict) or not data.get("expressNo"):
                # 后端查不到该单号
                return {
                    "ok": True,
                    "expressNo": no,
                    "company": "未知",
                    "status": "暂无该运单记录",
                    "traces": [],
                    "eta": "",
                    "mock": False,
                }
            status = data.get("status") or "CREATED"
            company = data.get("company") or ""
            return {
                "ok": True,
                "expressNo": data.get("expressNo") or no,
                "company": COMPANY_LABEL.get(company, company or "快递"),
                "status": STATUS_LABEL.get(status, status),
                "rawStatus": status,
                "traces": _build_traces(status, data.get("createdAt")),
                "eta": (
                    "已取消，包裹不再发出" if status == "CANCELLED" else
                    "已签收" if status == "SIGNED" else
                    "包裹异常，建议联系客服" if status == "EXCEPTION" else
                    "运输中，请关注后续进展"
                ),
                "receiver": data.get("receiverName") or "",
                "orderNo": data.get("orderNo") or "",
                "mock": False,
            }
    except Exception as e:
        # 网关或服务不通时进入 fallback
        pass

    # 2) Fallback：内置演示数据（仅演示用）
    fallback = {
        "SF1234567890": {
            "expressNo": "SF1234567890", "company": "顺丰速运",
            "status": "在途", "eta": "预计 2026-08-10 18:00 前送达",
            "traces": [
                {"time": "2026-08-09 09:12", "desc": "【深圳】快件已揽收"},
                {"time": "2026-08-09 14:30", "desc": "【深圳转运中心】已发出"},
                {"time": "2026-08-09 21:05", "desc": "【杭州转运中心】已到达"},
                {"time": "2026-08-10 08:00", "desc": "【杭州西湖区】派送中，快递员 王师傅 138****0000"},
            ],
        },
    }
    trace = fallback.get(no)
    if not trace:
        return {
            "ok": True, "expressNo": no, "company": "未知",
            "status": "暂无该运单记录", "traces": [], "eta": "",
            "mock": True,
        }
    trace = dict(trace)
    trace["ok"] = True
    trace["mock"] = True
    return trace


def image_generate(prompt: str, style: str = "写实"):
    """调用用户提供的 AI 图像生成服务（写真/风格）。"""
    if not settings.img_api_key:
        return {"error": "未配置 IMG_API_KEY，无法调用图像生成"}
    try:
        r = httpx.post(
            f"{settings.img_base_url}/api/generate",
            headers={"Authorization": f"Bearer {settings.img_api_key}"},
            json={"prompt": prompt, "style": style},
            timeout=30.0,
        )
        return {"status_code": r.status_code, "body": r.text[:500]}
    except Exception as e:  # noqa
        return {"error": str(e)}
