from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse
from pydantic import BaseModel

from app import agent
from app import kb as kb_store
from app.rag import rag
from app import chat_store
from app import memory
from app import tools          # /order/diagnose 等路由要用 extract_express_no，缺了会 NameError→500
from app import order_tools
from app import refund_tools
from app import exception_tools
from app import update_tools
from app import quote_tools
from app import chase_tools
from app import handoff_tools

import json
import re
import time

app = FastAPI(title="物流 AI 智能客服", version="0.1.0")


@app.exception_handler(RequestValidationError)
async def _validation_handler(request, exc: RequestValidationError):
    """把 FastAPI 默认的 422 英文校验错误翻译成可读中文。

    默认 422 响应形如 {"detail":[{"loc":["body","session_id"],"msg":"...","type":"..."}]}，
    前端 axios只会显示 "Request failed with status code 422"，用户和排查者都看不到原因。
    这里补一条人话日志（打印完整原始错误），并返回中文 message。
    """
    import logging
    logging.getLogger("ai-service").warning(
        "[422] %s %s body=%s err=%s",
        request.method, request.url.path,
        getattr(exc, "body", None), exc.errors(),
    )
    # 尝试指出是哪个字段
    fields = []
    for e in exc.errors():
        loc = e.get("loc") or []
        if loc and loc[0] == "body" and len(loc) > 1:
            fields.append(str(loc[1]))
    hint = ("字段 " + "、".join(fields) + " 类型不正确") if fields else "请求参数格式不正确"
    return JSONResponse(
        status_code=422,
        content={"ok": False, "code": 422, "message": f"请求参数有误（{hint}），请刷新页面重试。"},
    )


@app.on_event("startup")
def _build_rag():
    """启动时构建 RAG 向量库（调用通义千问 embeddings）。失败则降级为关键词检索。"""
    rag.build()


class ChatReq(BaseModel):
    message: str
    session_id: str = "default"


class ChatResp(BaseModel):
    session_id: str
    intent: str
    reply: str


class NotifyEvent(BaseModel):
    """物流状态变更事件（模拟 MQ 消息体）。完整链路由 Java 侧发 MQ 入队。"""
    express_no: str
    company: str = ""
    event_type: str = "EXCEPTION"
    exception_type: str = ""
    detail: str = ""
    occurred_at: str = ""
    user_name: str = ""
    contact: str = ""


class NotifyResp(BaseModel):
    express_no: str
    event_type: str
    notice: str


@app.get("/health")
def health():
    return {"status": "ok"}



def _user_id(x_user_id: str | None = Header(default=None, alias="X-User-Id")) -> str:
    """当前用户：取网关注入的 X-User-Id；理论上网关已拦截未登录请求，兜底为 anon。"""
    return str(x_user_id).strip() if x_user_id else "anon"



# ===== AI 代下单 =====

class OrderParseReq(BaseModel):
    """前端把这一轮对话文本丢过来，返回抽取结果 + 还缺什么。"""
    message: str
    session_id: str = "default"


class OrderConfirmReq(BaseModel):
    """用户点「确认下单」后调用，真正创建订单。"""
    session_id: str = "default"


class OrderResp(BaseModel):
    ok: bool = True
    # 抽取到的草稿（直接回显给前端渲染确认卡）
    draft: dict = {}
    # 还缺哪些字段（key + 中文label），前端据此显示补全输入框
    missing: list = []
    fee: float | None = None
    # 齐了就是True，前端据此把确认按钮置为可点
    ready: bool = False
    message: str = ""
    # 数据看着不对但还能下单时的提醒（如手机号不是真实号段），前端黄色条展示
    warning: str = ""
    # ---- 仅 confirm 成功后返回，用于触发前端支付 ----
    order_no: str | None = None
    express_no: str | None = None


@app.post("/order/parse", response_model=OrderResp)
def order_parse(req: OrderParseReq, uid: str = Depends(_user_id)):
    """从对话里抽取下单信息，缺字段就返回 missing 让前端追问。

    不创建订单 —— 只报价，避免 AI 理解偏差产生脏单。
    """
    draft = order_tools.get_draft(req.session_id)
    order_tools.extract_slots(req.message, draft)
    order_tools._prune_drafts()

    missing = order_tools.missing_slots(draft)
    fee = None if missing else order_tools.quote_fee(uid, draft.get("weight") or 1)
    warn = order_tools.phone_warning(draft)

    if missing:
        msg = "好的，我已经记下："
        got = [lbl for k, lbl in order_tools.SLOTS if k not in [m[0] for m in missing]]
        if got:
            msg += "、".join(got) + "。还需要你告诉我"
        msg += "、".join(lbl for _, lbl in missing) + "。"
    else:
        msg = f"信息齐了！运费预估 ¥{fee}，确认后我马上帮你下单。"
        if warn:
            msg += "\n" + warn

    return OrderResp(ok=True, draft=dict(draft), missing=[{"key": k, "label": l} for k, l in missing],
                     fee=fee, ready=not missing, message=msg, warning=warn)


@app.post("/order/confirm", response_model=OrderResp)
def order_confirm(req: OrderConfirmReq, uid: str = Depends(_user_id)):
    """确认下单：调 order-service 创建真实订单，成功后清空草稿。"""
    draft = order_tools.get_draft(req.session_id)
    missing = order_tools.missing_slots(draft)
    if missing:
        return OrderResp(ok=False, draft=dict(draft),
                         missing=[{"key": k, "label": l} for k, l in missing],
                         ready=False,
                         message="信息还不完整，缺少：" + "、".join(l for _, l in missing))

    res = order_tools.create_order(uid, draft, session_id=req.session_id)
    if not res.get("ok"):
        return OrderResp(ok=False, draft=dict(draft), ready=True,
                         message=res.get("message") or "下单失败，请稍后再试")

    # 下单成功 → 清空草稿，避免下次对话误复用旧信息
    order_tools.reset_draft(req.session_id)

    fee = res.get("fee")
    tip = f"（该订单已重复提交，返回原单）" if res.get("replayed") else ""
    return OrderResp(
        ok=True, draft=dict(draft), missing=[], fee=fee, ready=True,
        message=f"下单成功！订单号 {res.get('orderNo')}，{res.get('company') or 'SF'}运单 {res.get('expressNo') or '生成中'}{tip}，应付运费 ¥{fee}。",
        order_no=res.get("orderNo"), express_no=res.get("expressNo"),
    )


@app.post("/order/reset")
def order_reset(session_id: str = "default"):
    """用户放弃下单，清空草稿重新开始。"""
    order_tools.reset_draft(session_id)
    return {"ok": True}


# ===== 新功能：① 异常件自动诊断 =====

class DiagnoseReq(BaseModel):
    message: str
    session_id: str = "default"


@app.post("/order/diagnose")
def order_diagnose(req: DiagnoseReq, uid: str = Depends(_user_id)):
    """诊断指定运单的异常情况（复用 track_express + 运单详情）。"""
    no = tools.extract_express_no(req.message)
    if not no:
        return {"ok": False,
                "message": "未识别到运单号，请告诉我需要诊断的运单号，例如 SF1234567890。"}
    return exception_tools.diagnose_express(no)


# ===== 新功能：② 智能改址改收件人 =====

class UpdatePrepareReq(BaseModel):
    message: str
    session_id: str = "default"


class UpdateConfirmReq(BaseModel):
    session_id: str = "default"


@app.post("/order/update/prepare", response_model=None)
def order_update_prepare(req: UpdatePrepareReq, uid: str = Depends(_user_id)):
    """抽出新收件信息并生成确认预览（不改单）。"""
    return update_tools.parse_update(uid, req.message, req.session_id)


@app.post("/order/update/confirm", response_model=None)
def order_update_confirm(req: UpdateConfirmReq, uid: str = Depends(_user_id)):
    """用户点「确认修改」后真正调用 order-service 改单。"""
    return update_tools.confirm_update(uid, req.session_id)


# ===== 新功能：③ 运费/时效预估比价 =====

class QuoteReq(BaseModel):
    message: str
    session_id: str = "default"


@app.post("/order/quote", response_model=None)
def order_quote(req: QuoteReq, uid: str = Depends(_user_id)):
    """按用户说的重量/时效需求，返回普通件 vs 加急件比价。"""
    return quote_tools.quote(req.message, uid)


# ===== 新功能：④ 超时主动催单提醒 =====

class ChaseReq(BaseModel):
    message: str = ""
    session_id: str = "default"


@app.post("/order/chase", response_model=None)
def order_chase(req: ChaseReq, uid: str = Depends(_user_id)):
    """列出在途订单 + 超时提示（用户主动催单）。"""
    return chase_tools.chase(uid, req.message)


# ===== 转人工客服（真建单 + 查进度）=====

class HandoffReq(BaseModel):
    message: str = ""
    session_id: str = "default"


class TicketQueryReq(BaseModel):
    session_id: str = "default"


@app.post("/handoff", response_model=None)
def handoff(req: HandoffReq, uid: str = Depends(_user_id)):
    """转人工：真调 ticket-service 建单，返回**真实工单号**；失败如实返回原因。"""
    prev = memory.get(uid, req.session_id).get("lastIntent")
    return handoff_tools.handoff(uid, req.message, req.session_id,
                                 last_intent=prev if prev != "human" else None)


@app.post("/handoff/status", response_model=None)
def handoff_status(req: TicketQueryReq, uid: str = Depends(_user_id)):
    """查我名下最近的工单及状态（对应 AI 追问「转接了吗」）。"""
    return handoff_tools.query_progress(uid, req.session_id)


# ===== AI 代退款 =====

class RefundPrepareReq(BaseModel):
    """让 AI 准备退款方案。
    order_no 与 express_no 传其一即可（用户手里通常只有运单号），
    都为空则从 message 里自动识别；仍无标识则返回 candidates 供用户选。
    """
    order_no: str = ""
    express_no: str = ""
    message: str = ""
    session_id: str = "default"


class RefundConfirmReq(BaseModel):
    # ⚠️ session_id 必须有默认值：前端漏传/传错类型（如传了 Ref 对象）时，
    #    若声明成必填则整个接口返回 422，前端只看到英文报错无从排查。
    order_no: str = ""
    reason: str = ""
    session_id: str = "default"


class RefundResp(BaseModel):
    ok: bool = True
    # 可退款项列表（order_no 为空时返回，供用户挑）
    candidates: list = []
    # 退款方案（确认卡数据源）
    order: dict = {}
    payment: dict = {}
    plan: dict = {}
    # 待确认的订单号：前端「确认退款」按钮要带回去
    pending_order_no: str | None = None
    message: str = ""


@app.post("/refund/prepare", response_model=RefundResp)
def refund_prepare(req: RefundPrepareReq, uid: str = Depends(_user_id)):
    """生成退款方案（只读，不动钱）。前端渲染确认卡，用户点了才真退。"""
    order_no = (req.order_no or "").strip()
    express_no = (req.express_no or "").strip()

    # 用户可能给订单号，也可能给运单号（快递面单上的号），两种都认
    if not order_no and not express_no:
        order_no = refund_tools.extract_order_no(req.message) or ""
        express_no = refund_tools.extract_express_no(req.message) or ""

    # 指代消解：用户说「退一下这个订单」但没带单号 → 继承上一轮记住的订单号
    # （与 /chat 的 refund 分支、payment_query 的兜底策略保持一致，改要全改）
    if not order_no and not express_no:
        last_no = (memory.last_order_no(uid, req.session_id or "default") or "").strip()
        if last_no:
            order_no = last_no

    # 订单号和运单号都没给 → 列出本人可退款的订单让他选
    if not order_no and not express_no:
        cands = []
        for o in refund_tools.list_user_orders(uid, limit=20):
            p = refund_tools.get_payment(uid, o.get("orderNo"))
            if not p or p.get("status") != "PAID":
                continue
            cands.append({
                "orderNo": o.get("orderNo"),
                "expressNo": o.get("expressNo"),
                "receiverName": o.get("receiverName"),
                "amount": p.get("amount"),
                "paidAt": p.get("paidAt"),
            })
        if not cands:
            return RefundResp(ok=True, candidates=[],
                              message="我查了一下，你目前没有已支付待退款的订单哦～")
        return RefundResp(ok=True, candidates=cands,
                          message=f"你有 {len(cands)} 笔已支付的订单可以退款，请选择要退哪一笔：")

    res = refund_tools.build_refund_plan(uid, order_no, req.message, express_no)
    if not res.get("ok"):
        return RefundResp(ok=False, message=res.get("message"))

    plan = res["plan"]
    real_no = (res.get("order") or {}).get("orderNo") or order_no
    if plan["mode"] == "manual":
        msg = (f"订单 {order_no} 金额 ¥{plan['amount']}，超过我能自动处理的上限 "
               f"¥{plan['limit']}，这类大额退款需要人工核实。")
        return RefundResp(ok=True, order=res["order"], payment=res["payment"], plan=plan,
                          pending_order_no=real_no, message=msg)
    if plan["mode"] == "audit":
        msg = (f"这笔订单 ¥{plan['amount']}，但快递已经进入配送环节"
               f"（当前状态：{plan['waybillStatus']}）。")
        return RefundResp(ok=True, order=res["order"], payment=res["payment"], plan=plan,
                          pending_order_no=real_no, message=msg)
    msg = f"这笔订单 ¥{plan['amount']} 可以直接退，确认后我马上帮你提交。"
    return RefundResp(ok=True, order=res["order"], payment=res["payment"], plan=plan,
                      pending_order_no=real_no, message=msg)


@app.post("/refund/confirm", response_model=RefundResp)
def refund_confirm(req: RefundConfirmReq, uid: str = Depends(_user_id)):
    """用户点「确认退款」→ 真正提交。大额/已揽转会自动转人工工单。"""
    if not (req.order_no or "").strip():
        # 前端漏传 order_no 时给出可读提示，而不是让下游返回含糊的"没找到订单"
        return RefundResp(ok=False,
                          message="缺少订单号，无法提交退款。请关闭退款卡片，重新告诉我订单号或运单号。")
    res = refund_tools.submit_refund(uid, req.order_no, req.reason)
    if res.get("ok"):
        return RefundResp(ok=True, message=res.get("message"),
                          order={"orderNo": res.get("order_no")},
                          payment={"amount": res.get("amount")})

    # 提交失败且属于「需人工」→ 自动建工单转人工
    msg = res.get("message") or "退款失败"
    if "超过 AI 处理上限" in msg:
        ho = refund_tools.human_handoff(uid, req.order_no, req.reason)
        return RefundResp(ok=False, message=msg + (ho.get("message") or ""))
    return RefundResp(ok=False, message=msg)


@app.post("/refund/handoff")
def refund_handoff(req: RefundConfirmReq, uid: str = Depends(_user_id)):
    """显式转人工退款工单。"""
    res = refund_tools.human_handoff(uid, req.order_no, req.reason)
    return RefundResp(ok=bool(res.get("ok")), message=res.get("message"))

@app.post("/chat", response_model=ChatResp)
def chat(req: ChatReq, uid: str = Depends(_user_id)):
    """非流式聊天（保留兼容）。同时写入会话历史，便于在「会话历史」里回看。"""
    res = agent.chat(req.message, req.session_id, uid)
    chat_store.append_message(uid, req.session_id, "user", req.message)
    chat_store.append_message(uid, req.session_id, "ai", res["reply"])
    return ChatResp(session_id=req.session_id, intent=res["intent"], reply=res["reply"])


@app.post("/chat/stream")
def chat_stream(req: ChatReq, uid: str = Depends(_user_id)):
    """SSE 流式聊天：text/event-stream，data 为 JSON 片段（type: token/error/done）。"""
    chat_store.append_message(uid, req.session_id, "user", req.message)

    def _event(obj: dict) -> str:
        return "data: " + json.dumps(obj, ensure_ascii=False) + "\n\n"

    def gen():
        buf = []
        _last = time.time()
        MIN_GAP = 0.03
        try:
            for tok in agent.chat_stream(req.message, req.session_id, uid):
                # 识别 agent 抛出的内部结构化事件（如下单成功），转成 SSE 事件
                # 不把它当作文本 token 加入聊天记录
                if tok.startswith('{"__event__":'):
                    try:
                        ev = json.loads(tok)
                        if ev.get("__event__") == "order_created":
                            yield _event({
                                "type": "order_created",
                                "orderNo": ev.get("orderNo"),
                                "expressNo": ev.get("expressNo"),
                                "fee": ev.get("fee"),
                                "company": ev.get("company"),
                            })
                            continue
                        if ev.get("__event__") == "intent":
                            # 路由的权威意图：前端据此渲染退款确认卡/候选列表等结构化卡片
                            yield _event({"type": "intent", "intent": ev.get("intent")})
                            continue
                    except Exception:
                        pass
                buf.append(tok)
                _now = time.time()
                _wait = MIN_GAP - (_now - _last)
                if _wait > 0:
                    time.sleep(_wait)
                _last = time.time()
                yield _event({"type": "token", "text": tok})
        except Exception as e:  # 兜底：任何异常都给出提示，避免连接挂死
            err = "⚠️ 客服暂时开小差：" + str(e)
            buf.append(err)
            yield _event({"type": "error", "text": err})
        finally:
            full_ai = "".join(buf)
            chat_store.append_message(uid, req.session_id, "ai", full_ai)
            # 把 AI 回复也写进 memory.archive：流式路径下 agent.chat_stream 只记了用户轮，
            # 不记 AI 轮会导致压缩摘要看不到 AI 自己说出的订单号/状态（非流式 chat() 会记）。
            # archive 供 context_compressor 消费，是上下文压缩生效的关键。
            if full_ai.strip():
                memory.remember_turn(uid, req.session_id, "ai", full_ai)
            yield _event({"type": "done"})

    return StreamingResponse(
        gen(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
            "Connection": "keep-alive",
        },
    )


# ---------------------------------------------------------------------------
# 会话历史（按用户隔离）：前端「会话历史」栏使用
# ---------------------------------------------------------------------------

@app.post("/chat/sessions")
def create_session(uid: str = Depends(_user_id)):
    return chat_store.create_session(uid)


@app.get("/chat/sessions")
def list_sessions(uid: str = Depends(_user_id)):
    return chat_store.list_sessions(uid)


@app.get("/chat/sessions/{sid}")
def get_session(sid: str, uid: str = Depends(_user_id)):
    return {"id": sid, "messages": chat_store.get_history(uid, sid)}


@app.delete("/chat/sessions/{sid}")
def delete_session(sid: str, uid: str = Depends(_user_id)):
    ok = chat_store.delete_session(uid, sid)
    # 会话没了，上下文记忆也必须一起清掉，否则下次新建会话会串味
    memory.reset(uid, sid)
    return {"ok": ok}


# ---------------------------------------------------------------------------
# 会话上下文记忆（调试/可视化用）：让「AI 有没有记忆」可被直接验证
# ---------------------------------------------------------------------------

@app.get("/chat/context")
def get_context(session_id: str = "default", uid: str = Depends(_user_id)):
    """返回该会话的上下文记忆：最近运单/订单、待应答选项、提醒列表、最近轮次。"""
    ctx = memory.get(uid, session_id)
    return {
        "lastIntent": ctx.get("lastIntent"),
        "lastExpressNo": ctx.get("lastExpressNo"),
        "lastOrderNo": ctx.get("lastOrderNo"),
        "lastCompany": ctx.get("lastCompany"),
        "pending": ctx.get("pending"),
        "reminders": ctx.get("reminders"),
        "turnCount": len(ctx.get("turns") or []),
        "turns": (ctx.get("turns") or [])[-6:],
    }


@app.post("/chat/context/reset")
def reset_context(req: ChatReq, uid: str = Depends(_user_id)):
    """手动清空某会话的上下文记忆（「重新开始对话」按钮用）。"""
    memory.reset(uid, req.session_id)
    return {"ok": True}


@app.post("/notify", response_model=NotifyResp)
def notify(event: NotifyEvent):
    """异常件主动通知：接收物流状态变更事件，生成 AI 文案（阶段二 MQ 消费端）。"""
    payload = event.model_dump() if hasattr(event, "model_dump") else event.dict()
    notice = agent.generate_exception_notice(payload)
    return NotifyResp(express_no=event.express_no, event_type=event.event_type, notice=notice)


class RagReq(BaseModel):
    query: str


class RagResp(BaseModel):
    answer: str
    context: list


@app.post("/rag", response_model=RagResp)
def rag_qa(req: RagReq):
    """RAG 知识库问答（对应方案 A 流程第 5 条）。检索知识库 + 通义千问生成答案。"""
    res = rag.answer(req.query)
    return RagResp(answer=res["answer"], context=res["context"])


# ---------------------------------------------------------------------------
# 知识库管理（对应方案 A 流程第 5 条「知识库可维护」）。变更后重建向量库。
# ---------------------------------------------------------------------------
class KbItem(BaseModel):
    title: str
    text: str


class KbPatch(BaseModel):
    title: str | None = None
    text: str | None = None


def _require_admin(roles: str = Header(default=None, alias="X-User-Roles")):
    """知识库写操作仅管理员可调用：校验网关注入的 X-User-Roles 含 ADMIN。

    等价于 Java 侧的 @AdminOnly；读取 X-User-Roles 头（与《两端分离架构设计》一致）。
    """
    roles_list = [r.strip().upper() for r in (roles or "").split(",")]
    if "ADMIN" not in roles_list:
        raise HTTPException(status_code=403, detail="无权限：需要管理员角色")


@app.get("/kb")
def kb_list(page: int = 1, size: int = 10):
    """列出知识条目（读接口，登录即可）。支持分页：page/size 均为 1 基。

    返回 { total, page, size, items }，便于前端 el-pagination 直接使用。
    """
    all_items = kb_store.load()
    total = len(all_items)
    p = max(1, page)
    s = max(1, min(200, size))
    from_idx = max(0, (p - 1) * s)
    to_idx = min(total, from_idx + s)
    items = all_items[from_idx:to_idx]
    return {"total": total, "page": p, "size": s, "items": items}


@app.post("/kb", status_code=201)
def kb_add(item: KbItem, _: None = Depends(_require_admin)):
    entry = kb_store.add(item.title, item.text)
    rag.reload()
    return entry


@app.put("/kb/{kid}")
def kb_update(kid: str, patch: KbPatch, _: None = Depends(_require_admin)):
    entry = kb_store.update(kid, title=patch.title, text=patch.text)
    if not entry:
        raise HTTPException(status_code=404, detail="知识条目不存在")
    rag.reload()
    return entry


@app.delete("/kb/{kid}")
def kb_delete(kid: str, _: None = Depends(_require_admin)):
    if not kb_store.delete(kid):
        raise HTTPException(status_code=404, detail="知识条目不存在")
    rag.reload()
    return {"ok": True}
