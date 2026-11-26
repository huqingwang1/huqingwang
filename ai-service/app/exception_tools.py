"""
① 异常件自动诊断：识别异常件 → 诊断异常类型与原因 → 给出处理建议 → 引导转人工/改址。

设计：
- 复用 tools.track_express 拿到真实轨迹与状态。
- 若运单 rawStatus == EXCEPTION，或用户明确要"诊断/异常"，触发诊断。
- 直接再查一次 logistics-service 运单详情，拿结构化 exceptionType / exceptionDetail
  （track_express 不一定透传这两个字段），兜底从最新轨迹描述推断子类型。
- 不新增任何 Java 接口，纯 AI 逻辑 + 知识库映射。
"""
import re
import httpx

from app.config import settings

# 异常类型 → 中文标签（与 Java 侧 EXCEPTION_TYPE_CN 对齐，便于前端统一展示）
EXCEPTION_TYPE_CN = {
    "DELIVERY_FAILED": "派送失败",
    "ADDRESS_WRONG": "地址异常",
    "WEATHER_DELAY": "天气延误",
    "SIGN_FAILED": "签收异常",
    "LOST": "快件遗失",
    "RETURNED": "已退回",
    "EXCEPTION": "运输异常",
}

# 异常类型 → 处理建议（口语化，可直接给用户看）
EXCEPTION_ADVICE = {
    "DELIVERY_FAILED": (
        "通常是收件人不在、电话不通或地址不详导致派送失败。建议：\n"
        "① 核对收件人电话与地址是否准确；\n"
        "② 联系网点或快递员安排二次投递；\n"
        "③ 如需改派，可直接在这里说「把收件人改成…／地址改成…」，我帮你更新。"
    ),
    "ADDRESS_WRONG": (
        "收件地址无法识别或超出派送范围。建议：\n"
        "① 通过「智能改址」更新准确地址；\n"
        "② 或转人工客服协助改派。"
    ),
    "WEATHER_DELAY": (
        "受恶劣天气影响，运输出现延误。建议：耐心等待，通常天气好转后 24 小时内恢复派送；"
        "如急用可转人工协调优先处理。"
    ),
    "SIGN_FAILED": (
        "系统显示已签收但您未收到，或代签收产生纠纷。建议：\n"
        "① 先联系快递员核实；\n"
        "② 若确未收到，请转人工发起查件 / 理赔。"
    ),
    "LOST": (
        "系统判定快件可能遗失。建议：立即转人工，我们将发起丢件理赔流程，保障您的权益。"
    ),
    "RETURNED": (
        "包裹因拒收或无法投递已退回。建议：如需重新寄送，可改地址后再下单。"
    ),
    "EXCEPTION": (
        "包裹在运输环节出现异常。建议：先确认收件信息是否正确，如急用请转人工跟进。"
    ),
}

# 兜底：从轨迹描述里猜异常子类型（当运单未带回结构化 exceptionType 时）
_TRACE_HINTS = [
    (re.compile(r"派送失败|未联系上|拒收|无人签收|电话不通|联系不上"), "DELIVERY_FAILED"),
    (re.compile(r"地址|超区|无法识别|收件地址"), "ADDRESS_WRONG"),
    (re.compile(r"天气|暴雨|台风|大雪|大雾|延误|航班"), "WEATHER_DELAY"),
    (re.compile(r"签收|代签|已签"), "SIGN_FAILED"),
    (re.compile(r"遗失|丢失|找不到|丢件"), "LOST"),
    (re.compile(r"退回|退件|返件"), "RETURNED"),
]


def _infer_from_traces(traces):
    if not traces:
        return "EXCEPTION"
    for tr in reversed(traces):
        desc = tr.get("desc", "") if isinstance(tr, dict) else str(tr)
        for rx, et in _TRACE_HINTS:
            if rx.search(desc):
                return et
    return "EXCEPTION"


def diagnose_express(express_no: str) -> dict:
    """诊断单个运单的异常情况，返回结构化结果供前端渲染诊断卡。"""
    from app import tools

    res = tools.track_express(no=express_no)
    if not res.get("ok"):
        return {"ok": False, "message": res.get("message", "查询失败")}

    # 直接再查一次运单详情，拿结构化的 exceptionType / exceptionDetail
    exception_type = None
    exception_detail = None
    try:
        r = httpx.get(f"{settings.logistics_service_url}/waybills/{express_no}",
                      headers={"X-Internal-Token": settings.internal_api_token}, timeout=3.0)
        if r.status_code == 200:
            data = (r.json().get("data") or {})
            exception_type = data.get("exceptionType") or data.get("exception_type")
            exception_detail = (data.get("exceptionDetail") or data.get("exception_detail")
                               or data.get("detail") or data.get("exceptionInfo"))
    except Exception:
        pass

    raw = res.get("rawStatus")
    traces = res.get("traces", [])
    is_exc = (raw == "EXCEPTION")

    # 结构化异常类型优先；否则不是异常件就走正常结论
    if exception_type and exception_type in EXCEPTION_TYPE_CN:
        etype = exception_type
    elif is_exc:
        etype = _infer_from_traces(traces)
    else:
        etype = None

    if not is_exc and etype is None:
        return {
            "ok": True,
            "is_exception": False,
            "expressNo": res.get("expressNo"),
            "company": res.get("company"),
            "status": res.get("status"),
            "traces": traces,
            "message": (
                f"📦 {res.get('company')} {res.get('expressNo')} 当前状态「{res.get('status')}」，"
                f"未检测到异常。我们会持续帮您关注，一旦出现异常会主动通知您。"
            ),
        }

    etype = etype or "EXCEPTION"
    label = EXCEPTION_TYPE_CN.get(etype, etype)
    advice = EXCEPTION_ADVICE.get(etype, EXCEPTION_ADVICE["EXCEPTION"])
    detail = exception_detail or (traces[-1].get("desc") if traces else "物流系统标记为异常")
    msg = (
        f"⚠️ 运单 {res.get('expressNo')}（{res.get('company')}）诊断结果：\n"
        f"异常类型：{label}\n"
        f"详情：{detail}\n\n"
        f"处理建议：\n{advice}\n\n"
        f"如需我帮您改地址 / 收件人，或立即转人工处理，告诉我即可。"
    )
    return {
        "ok": True,
        "is_exception": True,
        "expressNo": res.get("expressNo"),
        "company": res.get("company"),
        "status": res.get("status"),
        "exceptionType": etype,
        "exceptionLabel": label,
        "detail": detail,
        "advice": advice,
        "traces": traces,
        "message": msg,
    }
