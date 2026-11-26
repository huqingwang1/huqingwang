import json
import re

from app.config import settings
from app import tools
from app import order_tools
from app import refund_tools
from app import exception_tools
from app import update_tools
from app import quote_tools
from app import chase_tools
from app import handoff_tools
from app import order_remark_tools
from app import cancel_order_tools
from app import payment_query_tools
from app import order_facts
from app import memory
from app import context_compressor
from app.rag import rag as rag_store
from app.prompts import (
    build_system_prompt,
    TRACK_USER_TEMPLATE,
    QA_USER_TEMPLATE,
    EXCEPTION_SYSTEM,
    EXCEPTION_USER_TEMPLATE,
    IMAGE_REPLY,
)


def _refund_candidates(uid: str):
    """列出当前用户已支付待退款的订单（供 AI 让他选）。

    limit=20：list_user_orders 已按 id 倒序（最新在前），
    老账号订单多时 10 笔可能全是老单，漏掉刚下单的新单。
    """
    out = []
    for o in refund_tools.list_user_orders(uid, limit=20):
        p = refund_tools.get_payment(uid, o.get("orderNo"))
        if not p or p.get("status") != "PAID":
            continue
        out.append({
            "orderNo": o.get("orderNo"),
            "expressNo": o.get("expressNo"),
            "amount": p.get("amount"),
        })
    return out


# ===== 新功能意图关键词（集中管理，见 app/intents.py）=====
from app import intents
from app.intents import (
    DIAGNOSE_KW, UPDATE_KW, QUOTE_KW, CHASE_KW,
    TICKET_STATUS_KW, HUMAN_KW, ESCALATE_KW, _ESCALATE_EXEMPT,
)

# ===== 会话记忆：AI 提问后登记的可选项，供用户回「需要/好/可以」时路由 =====
# 说明：关键词要写成用户**可能回出来的词**，而不是 AI 提问里的原词，
#      否则「需要」这种纯承接词就只能落到第一个选项（已在 memory 里做兜底）。
PENDING_OPTIONS = {
    "track": [
        {"kw": ["提醒", "送达提醒", "设个提醒", "到货提醒", "提醒我"], "intent": "set_remind"},
        {"kw": ["转人工", "人工", "客服", "真人"], "intent": "human"},
    ],
    "diagnose": [
        {"kw": ["改地址", "改收件人", "改一下地址", "换个地址", "地址改"], "intent": "update_order"},
        {"kw": ["催", "催一下", "加急"], "intent": "chase"},
        {"kw": ["转人工", "人工", "客服", "真人"], "intent": "human"},
    ],
    "chase": [
        {"kw": ["催", "催一下", "催派", "加急"], "intent": "chase"},
        {"kw": ["转人工", "人工", "客服", "真人"], "intent": "human"},
    ],
    "quote": [
        {"kw": ["下单", "寄件", "寄一个", "帮我寄", "就这个", "要寄"], "intent": "order"},
        {"kw": ["转人工", "人工", "客服"], "intent": "human"},
    ],
    "order_blocked": [
        {"kw": ["转人工", "转接人工", "人工", "真人", "投诉"], "intent": "human"},
    ],
    "refund": [
        {"kw": ["转人工", "转接人工", "人工", "真人"], "intent": "human"},
    ],
    # 转人工成功后登记的追问选项（由 human 分支运行时动态写入，见 mock_reply）
    "human": [
        {"kw": ["工单", "进度", "转接了吗", "接了吗", "处理了", "有人", "好了吗", "进展"],
         "intent": "ticket_status"},
        {"kw": ["重新转", "再转", "重新提交"], "intent": "human"},
    ],
}


# ===== 业务写操作 / 资金相关意图集合 =====
# 这些意图必须走确定性分支（真实调接口或明确拒绝），绝不能让 LLM/RAG 自由生成"已完成"。
# 新增写操作意图时，必须同时：1) 在 detect_intent 里识别；2) 在 mock_reply 里实现或兜底。
ACTION_INTENTS = {
    "order", "order_confirm", "order_blocked", "mark_urgent", "cancel_order",
    "refund", "refund_qa", "payment_query", "update_order", "human", "ticket_status",
    "set_remind", "cancel_remind", "chase", "diagnose", "quote",
}


def is_escalate_intent(t: str) -> bool:
    """判断是否属于「AI 无权裁决、必须立刻转人工」的场景。

    典型：要求赔偿/索赔、包裹丢失破损、维权投诉到 315/工商/起诉、情绪激烈升级。

    豁免：句子里若只带「查/看看/记录/进度」这类**只读查询**词，
    说明用户只是想查记录而非索赔（如「帮我查一下丢件的进度」），
    走正常查询即可，不必打断。
    """
    if not t:
        return False
    hit = any(k in t for k in ESCALATE_KW)
    if not hit:
        return False
    # 「赔偿/损失」等词若同时出现只读查询动词，说明用户只是想查记录而非索赔
    #   （如「帮我查一下丢件的进度」），走正常查询即可，不必打断。
    has_query_word = any(k in t for k in _ESCALATE_EXEMPT)
    has_claim = any(k in t for k in ["赔", "必须", "要求", "给个说法", "讨个说法", "维权",
                                     "投诉", "举报", "起诉", "律师"])
    return not (has_query_word and not has_claim)


def detect_intent(text: str, session_id: str = "default", uid: str = "anon"):
    t = (text or "").strip()

    # ===== 最高优先级：AI 无权裁决的场景，一律先转人工 =====
    # ⚠️ 必须放在**所有**意图判定之前（不只是 human 那段）。
    # 实测踩坑：「我的快递被偷了你们赔我三千」含「寄/发」类词被判成 order（追问收件人），
    #      「包裹破损了我要理赔」被判成 order_blocked（只是建议转人工，不真建单）。
    # 原因是 order / order_blocked 的判定排在后面，抢先把句子吃掉了。
    # 语义上也应该这样：涉及赔偿、责任、投诉升级，AI 本就没有任何裁决权，
    # 不该先尝试理解成别的业务再兜底。
    if is_escalate_intent(t):
        return "human"

    # 支付/退款【状态查询】优先于退款意图。
    # ⚠️ 顺序不能反：用户问「我的退款到账了吗 / 钱退了吗」，句子里含「退款」，
    #    若先判 refund 就会走「发起退款」流程——在已退款时得到
    #    「已经退过款了，无需重复申请」（答非所问），在仍 PAID 时更会重新弹退款确认卡。
    if payment_query_tools.is_payment_query(t):
        return "payment_query"

    # 退款意图优先级最高（用户说「退款」时不该被当成下单或查快递）。
    # ⚠️ 顺序：**先判咨询疑问，再判发起退款**。
    #   「能退吗 / 退得了吗 / 怎么退」这类纯疑问句本身不含「退款/退货」等发起词，
    #   若只在 is_refund_intent 命中后才检查 question，它们会漏下去掉进通用 qa（答非所问）。
    #   疑问优先也更安全：问"能不能退"绝不该被当成"发起退款"去弹确认卡。
    if refund_tools.is_refund_question(t):
        return "refund_qa"
    if refund_tools.is_refund_intent(t):
        return "refund"

    # 已有草稿 + 用户回「可以/好/确认」→ 视为下单确认。
    # 没有这一步的话，用户看到确认卡后回「可以」会落到 qa 分支得到一句废话。
    draft = order_tools.peek_draft(session_id or "default")
    if draft and not order_tools.missing_slots(draft):
        if t in ("可以", "好", "好的", "确认", "确定", "是的", "嗯", "行", "对",
                 "可以了", "确认下单", "下单", "就这样"):
            return "order_confirm"

    # ===== 会话记忆 ①：承接应答 =====
    # AI 上一句问了「需要设置送达提醒或转人工吗」，用户回「需要 / 好的 / 转人工」时，
    # 靠这里把上一句的选项接住 —— 否则会掉到 qa 分支得到一句无关的欢迎语。
    if t:
        pending_intent = memory.resolve_pending_reply(uid, session_id or "default", t)
        if pending_intent:
            return pending_intent

    # 显式的提醒开关（不走承接，直接命中关键词）
    if any(k in t for k in ["取消提醒", "关掉提醒", "别提醒", "不要提醒", "关闭提醒"]):
        return "cancel_remind"
    if any(k in t for k in ["送达提醒", "到货提醒", "设个提醒", "设置提醒", "提醒我一下", "开提醒"]):
        return "set_remind"

    # 取消订单：真实取消或明确拒绝，不让 LLM 编造"已取消"。
    # 触发条件：含取消/撤销/不要了等词、不是取消提醒、且能定位到订单/运单。
    if cancel_order_tools.is_cancel_intent(t):
        has_target = bool(
            refund_tools.extract_order_no(t)
            or refund_tools.extract_express_no(t)
            or memory.last_order_no(uid, session_id or "default")
            or memory.last_express_no(uid, session_id or "default")
        )
        if has_target:
            return "cancel_order"

    # ===== 会话记忆 ②：指代消解（必须放在 order 意图之前）=====
    # 用户说「它到哪了 / 我的快递 / 刚才那个 / 帮我看一下这个快递现在的进度」，
    # 本轮没带单号 → 若上一轮查过/下过单就续查那一单，避免被 has_order_intent 里的「快递」误判成下单。
    has_no = intents.has_express_no(t)
    if memory.has_anaphora(t) and memory.last_express_no(uid, session_id or "default"):
        if has_no or any(k in t for k in ["到哪", "查", "看一下", "看看", "帮我看", "查询",
                                            "轨迹", "进度", "状态", "情况", "怎么样", "咋样"]):
            return "track"

    # AI 代下单：优先级高于查快递（用户说「帮我寄个快递给张三」不该被当成咨询）
    # 但「寄件人是谁」这类纯查询不触发
    if order_tools.is_blocked(t):
        return "order_blocked"

    # ===== 新功能意图（优先级高于通用下单/查件，避免被「寄/快递」等词误判）=====
    # ① 异常诊断：明确要诊断/异常，且带单号或提及运单/快递
    if any(k in t for k in DIAGNOSE_KW) and (has_no or any(k in t for k in ["运单", "快递", "查"])):
        return "diagnose"
    # ② 智能改址改收件人
    if any(k in t for k in UPDATE_KW):
        return "update_order"
    # ③ 运费/时效预估比价
    if any(k in t for k in QUOTE_KW):
        return "quote"
    # ④ 超时催单提醒
    if any(k in t for k in CHASE_KW):
        return "chase"

    # 下单意图：必须含「寄/发/下/寄件/邮寄/托寄/寄给/送给/发个」等动作词，且不含明显查询词。
    # 用户说「帮我看一下这个快递现在的进度」含「快递」但不含下单动作词，
    # 这里的排除词再兜底一次，防止「快递」被误判。
    if order_tools.has_order_intent(t) and not any(k in t for k in intents.ORDER_EXCLUDE_KW):
        return "order"

    if any(k in t for k in ["图", "生成图片", "画", "写真", "生图", "宣传图"]):
        return "image"

    # ===== 转人工 / 工单进度（顺序很重要）=====
    # ① 先判「追问进度」：用户说「转接了吗 / 工单好了吗」时，是在查上一张工单，
    #    **不能**因为句子里有「人工/客服/工单」就又去建一张新单（会重复建单）。
    if any(k in t for k in TICKET_STATUS_KW):
        return "ticket_status"
    # ② AI 无权裁决的场景（赔偿/投诉/维权/情绪升级）→ 立刻转人工。
    #    放在所有意图之前：这类句子常含「寄/发/加急」等词，
    #    落到下游会被当成下单或加急备注（实测「快递被偷了赔我三千」→ 追问收件人）。
    if is_escalate_intent(t):
        return "human"
    # ③ 再说「我要转人工」：显式关键词才建单
    if any(k in t for k in HUMAN_KW):
        return "human"

    # ===== 新意图：给已有订单备注/加急（如「这个给我备注加急」） =====
    # 必须在 qa 之前接住；但不能在下单意图之前，否则「我要加急寄」会被误判。
    if order_remark_tools.is_mark_urgent_intent(t):
        has_order = bool(order_remark_tools.extract_order_no(t)
                         or memory.last_order_no(uid, session_id or "default"))
        if has_order or memory.has_anaphora(t):
            return "mark_urgent"

    # 查快递：识别出单号，或含明确查询动作词（含「快递/物流」，见 intents.TRACK_KW）；
    # 纯咨询句子（「什么快递公司 / 支持哪些」）由 CONSULT_EXCLUDE 排除，交 qa 兜底。
    if has_no or any(k in t for k in intents.TRACK_KW):
        if any(k in t for k in intents.CONSULT_EXCLUDE):  # 咨询类，交给 LLM 通用回答
            return "qa"
        return "track"
    return "qa"


def _register_pending(uid: str, session_id: str, intent: str, question: str) -> None:
    """AI 抛出选项后登记到记忆里，供下一轮承接。"""
    if not question:
        return
    opts = PENDING_OPTIONS.get(intent)
    if opts:
        memory.set_pending(uid, session_id or "default", question, opts)


def _track_facts_guard(uid: str, text: str, session_id: str = "default"):
    """查快递前的**事实闸门**：先做跨服务核对，必要时直接给结论并短路。

    返回值语义（三条路径共用，必须一致）：
      - ``None``：库里没有能覆盖轨迹播报的终态事实 → 调用方继续走 track_express 播报轨迹
      - ``str`` ：已拿到权威结论（含已退款/已取消/退款审核中/已支付/待支付/需转人工），直接返回给用户

    **为什么必须抽成共用函数（三条路径都要过）**
    ----------------------------------------------------
    本项目反复踩过的坑：同一意图有多条代码路径（``mock_reply`` / ``llm_reply`` / ``chat_stream``），
    改一处不够，前端默认走 ``/chat/stream``，结果「有的地方真、有的地方假」。
    这次同理：先改了 mock_reply 与 chat_stream，漏了 llm_reply，
    上线实测 AI 仍在把已退款的订单播报成「运输中」。故统一收口。

    **事故背景**
    ------------
    订单 ``ORD-AI-21b746e2ce0045cc9a62`` / 运单 ``SF710843395813`` 已管理端直接退款，
    ``t_payment.status=REFUNDED``，但 ``t_waybill.status`` 还停在 ``CREATED``。
    旧代码只查 logistics，看到 CREATED 就如实播报「还在运输途中」——
    AI 没说假话，它只是把**局部的真**当成了**整体的真**。
    """
    try:
        facts_res = order_facts.query(uid, text=text, session_id=session_id)
    except Exception as e:
        # 聚合器本身出错不能连带影响查件主流程，放行让旧逻辑兜底
        print(f"[track-facts] 聚合器异常，放行到轨迹查询: {e}")
        return None

    # 库里读不到完整事实 → 不猜，转人工（真调 ticket-service 建单）
    if facts_res.get("needHuman"):
        try:
            hd = refund_tools.human_handoff(uid, order_no=facts_res.get("orderNo") or "",
                                           reason_text=text)
        except Exception:
            hd = {"message": "👩‍💼 已为你转接人工客服，请稍候。"}
        return facts_res.get("message", "") + "\n" + hd.get("message", "")

    if not facts_res.get("ok"):
        # denied=True：用户报了单号但不属于他 —— 必须阻断，绝不能回落到裸查运单
        #   （裸 track_express 只按 expressNo 查 logistics，不校验归属 = 越权查他人轨迹）
        if facts_res.get("denied"):
            return facts_res.get("message", "没找到对应的订单，请核对单号。")
        # 不是 denied（如「请把单号发我」这类澄清），交给调用方自己处理
        return None

    verdict = facts_res.get("verdict") or {}
    # 只有「终态 / 已支付 / 待支付 / 在途 / 已下单」才继续播报轨迹；其余直接给聚合结论
    if verdict.get("level") not in ("terminal", "paid", "pending", "in_transit", "created"):
        return None

    memory.remember_track(uid, session_id,
                          express_no=facts_res.get("expressNo"),
                          order_no=facts_res.get("orderNo"))
    out = facts_res.get("message", "")

    # 三源矛盾：如实告知 + 真建工单给管理端（建单失败不影响给用户的事实播报）
    if verdict.get("inconsistent"):
        try:
            rpt = order_facts.report_inconsistency(
                uid, facts_res.get("orderNo"), verdict.get("conflicts"))
            if rpt.get("ok"):
                out += f"\n👩‍💼 已为你同步转人工客服（工单 #{rpt.get('ticketId')}），会尽快处理。"
        except Exception as e:
            print(f"[track-facts] 不一致工单创建失败: {e}")

    return out


def _do_order_creation(uid: str, session_id: str, text: str) -> dict:
    """统一执行真实下单：抽取槽位 → 补齐则调 order-service 创建真实订单。

    返回值：{ok, message, orderNo?, expressNo?, fee?, missing?}
    """
    draft = order_tools.get_draft(session_id or "default")
    order_tools.extract_slots(text, draft)
    order_tools._prune_drafts()
    missing = order_tools.missing_slots(draft)

    if missing:
        got = [lbl for k, lbl in order_tools.SLOTS if k not in [m[0] for m in missing]]
        lines = ["📦 好的，我来帮你下单！"]
        if got:
            lines.append("已记下：" + "、".join(got))
        lines.append("还需要：" + "、".join(lbl for _, lbl in missing))
        lines.append("（也可以直接一次性告诉我，比如：寄件人张三 13800138000，"
                     "收件人李四 13900139000，地址XX省XX市XX路1号，重量2公斤）")
        return {"ok": False, "message": "\n".join(lines), "missing": missing}

    # 槽位已齐：直接创建真实订单
    fee = order_tools.quote_fee(uid, draft.get("weight") or 1)
    res = order_tools.create_order(uid, draft, session_id=session_id)
    if not res.get("ok"):
        return {"ok": False, "message": "😔 " + res.get("message", "下单失败，请稍后再试")}

    # 下单成功：记住运单/订单号，方便用户下一句说「这个快递到哪了」能指代；然后清空草稿。
    memory.remember_track(uid, session_id,
                          express_no=res.get("expressNo"),
                          order_no=res.get("orderNo"),
                          company=res.get("company"))
    memory.remember_order(uid, session_id,
                          order_no=res.get("orderNo"),
                          order_id=res.get("orderId"))
    order_tools.reset_draft(session_id)

    msg = (f"🎉 下单成功！\n"
           f"· 订单号：{res['orderNo']}\n"
           f"· 运单号：{res['expressNo']}\n"
           f"· 快递公司：{res.get('company', 'SF')}\n"
           f"· 运费：¥{res['fee']}")
    if draft.get("urgent"):
        msg += "\n🚀 已标记为【加急件】，优先处理。"
    if draft.get("remark"):
        msg += f"\n📝 备注：{draft['remark']}"
    warn = order_tools.phone_warning(draft)
    if warn:
        msg += "\n" + warn
    return {"ok": True, "message": msg, **res}


def _build_track_context(res: dict) -> str:
    """把快递轨迹整理成结构化文本，喂给 LLM 做口语化播报。"""
    lines = [
        f"快递公司：{res.get('company')}",
        f"单号：{res.get('expressNo')}",
        f"当前状态：{res.get('status')}",
    ]
    # 收件人 + 关联订单（提升播报可读性）
    if res.get("receiver"):
        lines.append(f"收件人：{res['receiver']}")
    if res.get("orderNo"):
        lines.append(f"关联订单：{res['orderNo']}")
    traces = res.get("traces", [])
    if traces:
        lines.append("轨迹（按时间倒序）：")
        for tr in traces:
            lines.append(f"  {tr.get('time')}  {tr.get('desc')}")
    if res.get("eta"):
        lines.append(f"预计送达：{res['eta']}")
    return "\n".join(lines)


def mock_reply(text: str, intent: str, session_id: str = "default", uid: str = "anon"):
    # ===== 支付/退款状态查询：只读 payment-service 真实流水，如实播报 =====
    # 走确定性分支：涉及资金的话术不能有幻觉，绝不能让 LLM 说「已退款」。
    if intent == "payment_query":
        res = payment_query_tools.query_payment_status(uid, text, session_id)
        return res.get("message", "暂时查不到支付状态，请稍后再试。")

    # ===== AI 代退款 =====
    if intent == "refund_qa":
        return ("退款规则我给你说清楚：\n"
                "· 快递**还没揽收** → 可以直接退，提交后立刻到账\n"
                "· 快递**已揽收/在途中** → 需要管理员审核通过后才会退\n"
                "· 金额超过 ¥50 → 转人工客服核实处理\n"
                "· 已退款 / 审核中的订单不能重复申请\n"
                "想退哪一笔？直接把订单号发我就行。")

    if intent == "refund":
        # 只收集信息 + 判定资格，真正的提交由前端确认卡触发（AI 不自动退钱）
        order_no = (refund_tools.extract_order_no(text) or "").strip()
        express_no = (refund_tools.extract_express_no(text) or "").strip()
        reason = text
        if not order_no and not express_no:
            # 指代消解：「帮我退一下这个订单」→ 继承上一轮记住的订单号
            # （与 payment_query「我的退款到账了吗」同一兜底策略，
            #   否则明明刚聊过这笔单，AI 却答非所问去列候选列表）
            last_no = (memory.last_order_no(uid, session_id or "default") or "").strip()
            if last_no:
                order_no = last_no
        if not order_no and not express_no:
            cands = _refund_candidates(uid)
            if not cands:
                return "我查了一下，你目前没有已支付待退款的订单哦～"
            lines = ["💰 你有下面这些订单可以退款，请告诉我订单号或运单号："]
            for c in cands[:6]:
                lines.append(f"· {c['orderNo']}（运费 ¥{c['amount']}，运单 {c.get('expressNo') or '-'}）")
            lines.append("直接回订单号或运单号就行，我帮你看能不能退。")
            return "\n".join(lines)
        res = refund_tools.build_refund_plan(uid, order_no, reason, express_no)
        if not res.get("ok"):
            return "😔 " + res.get("message", "查询失败")
        plan = res["plan"]
        #⚠️ 用【解析出的真实订单号】，不能用用户输入的原始 order_no ——
        #   用户可能给的是运单号（SFxxx）或空值，那样话术会变成「订单 ，运费…」
        real_no = (res.get("order") or {}).get("orderNo") or order_no or express_no
        head = f"订单 {real_no}，运费 ¥{plan['amount']}。"
        if plan["mode"] == "self_service":
            return head + "这笔可以直接退，确认卡片已生成，点里面的「确认退款」即可。"
        if plan["mode"] == "audit":
            return (head + f"但快递已进入配送环节（当前：{plan['waybillStatus']}），"
                           f"按规则需要管理员审核。确认卡片已生成，提交后进入审核队列。")
        return (head + f"金额超过我能自动处理的上限 ¥{plan['limit']}，"
                       f"这类大额退款我帮你转人工客服核实。")

    if intent == "track":
        # ★ 事实优先：先过订单事实聚合器（payment + order + logistics 三源核对），
        #   确认没有「已退款 / 已取消」这类终态后，才走下面的物流轨迹播报。
        g = _track_facts_guard(uid, text=text, session_id=session_id)
        if g is not None:
            return g
        # ===== 会话记忆 ③：缺单号时继承上一轮查过的运单 =====
        # ⚠️ 统一成一条路径：不管单号来自本句还是记忆，都用 no= 传进去。
        #    之前写成 if/else 两支，继承来的 last_no 走了 else 分支的 track_express(text=text)，
        #    而 text 里没有单号 → 又报「未识别到快递单号」，指代消解形同虚设。
        cur_no = tools.extract_express_no(text) or memory.last_express_no(uid, session_id or "default")
        res = tools.track_express(no=cur_no) if cur_no else tools.track_express(text=text)
        if res.get("ok"):
            # 记住这一单，后续「它到哪了」「我的快递」就能续查
            memory.remember_track(uid, session_id, express_no=res.get("expressNo"),
                                  order_no=res.get("orderNo"), company=res.get("company"))
        if not res.get("ok"):
            return res.get("message", "查询失败")
        # 若该运单已是异常状态，直接给出诊断（① 异常件自动诊断 的"顺手诊断"入口）
        if res.get("rawStatus") == "EXCEPTION":
            dg = exception_tools.diagnose_express(res.get("expressNo"))
            _register_pending(uid, session_id, "diagnose", "改地址")
            return dg.get("message", res.get("message", "查询失败"))
        traces = res.get("traces", [])
        lines = [f"📦 {res.get('company')} 快递 {res.get('expressNo')}（{res.get('status')}）"]
        for tr in traces:
            lines.append(f"  · {tr['time']} {tr['desc']}")
        if res.get("eta"):
            lines.append(f"⏰ {res['eta']}")
        # 已取消/无记录时不推荐用户设置提醒
        if res.get("rawStatus") == "CANCELLED":
            return "\n".join(lines)
        q = "需要我帮您设置送达提醒，或转接人工客服吗？"
        lines.append(q)
        # ★ 关键：登记「送达提醒 / 转人工」两个可选项，用户回「需要」就能接住
        _register_pending(uid, session_id, "track", q)
        return "\n".join(lines)

    # ===== 会话记忆：承接「需要设置送达提醒吗」→ 真正登记提醒 =====
    if intent == "set_remind":
        no = (tools.extract_express_no(text)
              or memory.last_express_no(uid, session_id or "default"))
        if not no:
            return ("好的，我可以为您登记送达提醒～\n"
                    "请把运单号发我（例如 SF1234567890），我立刻帮您加上，"
                    "一旦状态有变化我会第一时间通知您。")
        already = any(r.get("expressNo") == no for r in (memory.list_reminders(uid, session_id) or []))
        rs = memory.add_reminder(uid, session_id, no)
        memory.clear_pending(uid, session_id)
        if already:
            return (f"🔔 {no} 的送达提醒**已经帮您开着**了，无需重复设置。\n"
                    f"当前共 {len(rs)} 个提醒单号，包裹一动我就会通知您。\n"
                    f"（如需取消，回复「取消提醒 {no}」即可）")
        return (f"🔔 已为您登记送达提醒：{no}\n"
                f"当前共 {len(rs)} 个提醒单号。包裹一旦派送或签收，我会第一时间通知您。\n"
                f"（如需取消，回复「取消提醒 {no}」即可）")

    if intent == "cancel_remind":
        no = tools.extract_express_no(text) or memory.last_express_no(uid, session_id or "default")
        with memory._lock:
            ctx = memory.get(uid, session_id)
            rs = [r for r in (ctx.get("reminders") or [])
                  if r.get("expressNo") != no]
            removed = len(ctx.get("reminders") or []) - len(rs)
            memory.update(uid, session_id, reminders=rs)
        if removed:
            return f"✅ 已取消 {no} 的送达提醒。"
        return f"没有找到 {no or '该单号'} 的提醒记录，可能已经取消过了。"

    if intent == "image":
        return IMAGE_REPLY

    # ===== 转人工：真建单 + 返回真实工单号（原来只回一句硬编码「已生成工单」，是假话）=====
    if intent == "human":
        # ⚠️ 读取「上一轮」意图来判断工单类型，但此刻 memory.lastIntent 已被本轮覆盖，
        #    所以这里不能依赖它——改为看本轮文本 + 是否有退款/诊断类上下文。
        prev = memory.get(uid, session_id).get("lastIntent")
        # 若 lastIntent 已被本轮覆盖成 human，则退化为按文本猜（_guess_type 内部会再判断）
        res = handoff_tools.handoff(uid, text, session_id or "default",
                                    last_intent=prev if prev != "human" else None)
        if res.get("ok"):
            # 建单成功后登记可承接的追问：工单进度 / 重新转人工
            memory.set_pending(uid, session_id or "default", "转人工",
                               PENDING_OPTIONS["human"])
        else:
            # 失败也要能追问重试（选项词反过来，重试排第一）
            memory.set_pending(uid, session_id or "default", "转人工失败", [
                {"kw": ["重新转", "再转", "重试", "再来一次"], "intent": "human"},
                {"kw": ["工单", "进度", "转接了吗"], "intent": "ticket_status"},
            ])
        msg = res.get("message", "转接人工客服异常，请稍后再试。")
        # 补偿/索赔类：说清「为什么这次不给答案」，避免用户觉得 AI 在踢皮球。
        # 真实原因是 AI 无权判定责任与赔偿金额，这类事只能由人工裁决。
        if res.get("ok") and is_escalate_intent(text):
            msg += ("\n\n📌 说明一下：赔偿/赔付这类事我无法自行判定责任和金额，"
                    "必须由客服核实物流记录后与你协商处理，所以我没有让你重复描述一遍，"
                    "而是直接把情况转给了人工。")
        return msg

    # ===== 转人工后追问进度：查真实工单状态 =====
    if intent == "ticket_status":
        res = handoff_tools.query_progress(uid, session_id or "default")
        if res.get("ok"):
            memory.clear_pending(uid, session_id)
        else:
            memory.set_pending(uid, session_id or "default", "查不到工单", [
                {"kw": ["重新转", "再转", "重试", "转人工"], "intent": "human"},
            ])
        return res.get("message", "暂时查不到工单信息。")

    if intent == "order_blocked":
        q = "但如果是丢件理赔或退款争议，建议我帮你转接人工客服跟进，可以吗？"
        _register_pending(uid, session_id, "order_blocked", q)
        return (
            "抱歉，代下单、代付、理赔赔付这类操作我没办法直接办理。\n"
            "下单和支付我可以直接帮你做（告诉我收件人和地址即可），\n"
            + q
        )

    # ===== 给已有订单备注/加急 =====
    if intent == "mark_urgent":
        res = order_remark_tools.mark_urgent(uid, text, session_id)
        memory.clear_pending(uid, session_id)
        return res.get("message", "更新备注/加急失败")

    # ===== 取消订单：真实调用 order-service =====
    if intent == "cancel_order":
        res = cancel_order_tools.cancel_order(uid, text, session_id)
        memory.clear_pending(uid, session_id)
        return res.get("message", "取消订单失败")

    if intent == "order_confirm":
        # 用户说「可以/确认/帮我下单」等确认词：直接执行真实下单
        res = _do_order_creation(uid, session_id, text)
        return res.get("message")

    if intent == "order":
        # 用户表达下单意图：信息齐了直接创建真实订单，不齐才追问。
        # 之前这里只生成话术/确认卡，用户连催「帮我下单」也没真正创建订单，
        # 被投诉「只是口说没有真实业务」。
        res = _do_order_creation(uid, session_id, text)
        return res.get("message")

    # ===== 新功能：① 异常件自动诊断 =====
    if intent == "diagnose":
        # 缺单号时继承上一轮（用户可能说「诊断一下这个」）
        no = tools.extract_express_no(text) or memory.last_express_no(uid, session_id or "default")
        if not no:
            return ("🔍 好的，请告诉我需要诊断的运单号，例如「诊断 SF1234567890」，"
                    "或说「查一下我的异常件」我帮您定位。")
        dg = exception_tools.diagnose_express(no)
        _register_pending(uid, session_id, "diagnose", "改地址")
        return dg.get("message", "诊断失败，请稍后再试。")

    # ===== 新功能：② 智能改址改收件人（流式只给引导语，详情由前端确认卡渲染）=====
    if intent == "update_order":
        _register_pending(uid, session_id, "diagnose", "改地址")
        return "📝 收到，正在为您整理收件信息修改预览，请稍候…"

    # ===== 新功能：③ 运费/时效预估比价 =====
    if intent == "quote":
        _register_pending(uid, session_id, "quote", "下单")
        return "📐 已为您估算，运费与时效对比请见下方卡片 👇"

    # ===== 新功能：④ 超时主动催单提醒（用户主动催）=====
    if intent == "chase":
        res = chase_tools.chase(uid, text)
        _register_pending(uid, session_id, "chase", "催一下")
        return res.get("message", "暂无可催单的订单。")

    # ===== 兜底：业务意图必须真实办理；若漏实现，明确拒绝，绝不编造 =====
    if intent in ACTION_INTENTS:
        return "该操作我暂时无法直接办理，建议您通过「我的订单」页面操作，或回复「转人工」联系客服处理。"

    # ===== 会话记忆：默认 qa 不再是干巴巴的欢迎语，而是带上「我们正在聊什么」 =====
    rem = chase_tools.proactive_reminder(uid)
    tail = ""
    pend = memory.peek_pending(uid, session_id or "default")
    if pend and pend.get("question"):
        tail = f"\n\n（您刚才问的「{pend['question']}」我还在跟进，可以直接回复选项，比如「转人工」）"
    elif memory.last_express_no(uid, session_id or "default"):
        tail = (f"\n\n（我们刚才在聊运单 {memory.last_express_no(uid, session_id or 'default')}，"
                f"您可以直接说「它到哪了」「为什么还没到」）")
    return ("您好，我是物流 AI 智能客服，可以帮您查快递、查物流、下单寄件、处理异常件。"
            "请问需要什么帮助？" + rem + tail)


def _call_llm(messages: list) -> str:
    from openai import OpenAI

    client = OpenAI(base_url=settings.llm_base_url, api_key=settings.llm_api_key)
    resp = client.chat.completions.create(model=settings.llm_model, messages=messages)
    return resp.choices[0].message.content


def llm_reply(message: str, intent: str, session_id: str = "default", uid: str = "anon"):
    """真实 LLM（通义千问 / OpenAI 兼容）调用。

    设计：先由本地逻辑调用业务工具（查快递）拿到真实数据，
    再把数据作为上下文交给 LLM 做口语化播报，比 function calling 更稳、更好演示。

    ⚠️ 涉及资金的操作（退款/下单）**不走 LLM 自由生成**，
       统一由 mock_reply 的确定性分支处理 —— 资金话术不能有幻觉。
    """
    # 所有业务写操作 / 资金相关意图走确定性分支，不让 LLM 编造"已完成"。
    if intent in ACTION_INTENTS:
        return mock_reply(message, intent, session_id, uid)
    sys_prompt = build_system_prompt()

    # ===== 会话记忆（压缩版）：全量历史抽取摘要，去冗余保留关键信息 =====
    # 不再用 memory.history(limit=6) 硬截断——早期订单号/状态会被丢。
    # 改为全量读取后由 context_compressor 抽取实体/状态/偏好并折叠。
    raw = memory.full_history(uid, session_id)
    digest = context_compressor.compress_context(raw)
    if digest:
        sys_prompt = build_system_prompt(digest)
    history_msgs = [{"role": "user" if t.get("role") == "user" else "assistant",
                     "content": t.get("text", "")} for t in raw[-2:]]
    pend = memory.peek_pending(uid, session_id or "default")
    if pend and pend.get("question"):
        history_msgs.append({
            "role": "assistant",
            "content": pend["question"] + "（用户还没回答，请结合上下文理解他的简短回复）",
        })

    if intent == "track":
        # ★ 事实优先（第三处调用点，三条路径必须一致，见 _track_facts_guard 注释）
        g = _track_facts_guard(uid, text=message, session_id=session_id)
        if g is not None:
            return g
        # ===== 会话记忆：缺单号时继承上一轮查过的运单 =====
        cur_no = tools.extract_express_no(message) or memory.last_express_no(uid, session_id or "default")
        res = tools.track_express(no=cur_no) if cur_no else tools.track_express(text=message)
        if not res.get("ok"):
            return res.get("message", "查询失败")
        if res.get("ok"):
            memory.remember_track(uid, session_id, express_no=res.get("expressNo"),
                                  order_no=res.get("orderNo"), company=res.get("company"))
        # 异常运单 → 走诊断（①）
        if res.get("rawStatus") == "EXCEPTION":
            dg = exception_tools.diagnose_express(res.get("expressNo"))
            return dg.get("message", res.get("message", "查询失败"))
        ctx = _build_track_context(res)
        user_prompt = TRACK_USER_TEMPLATE.format(ctx=ctx, message=message)
        out = _call_llm([
            {"role": "system", "content": sys_prompt + "回答必须基于系统提供的真实数据，禁止编造订单状态。"},
            *history_msgs,
            {"role": "user", "content": user_prompt},
        ])
        _register_pending(uid, session_id, "track", "送达提醒")
        return out

    if intent == "human":
        # 同样交给 mock_reply 真建单，不让 LLM 编造工单号
        return mock_reply(message, intent, session_id, uid)

    if intent == "image":
        return IMAGE_REPLY

    # AI 代下单：信息齐了直接创建真实订单
    if intent == "order":
        res = _do_order_creation(uid, session_id, message)
        return res.get("message")

    if intent == "order_blocked":
        return (
            "抱歉，代下单、代付、理赔赔付这类操作我没办法直接办理。"
            "下单和支付我可以直接帮你做（告诉我收件人和地址即可），"
            "但如果是丢件理赔或退款争议，建议我帮你转接人工客服跟进，可以吗？"
        )

    if intent == "order_confirm":
        # 用户确认下单：直接创建真实订单
        res = _do_order_creation(uid, session_id, text)
        return res.get("message")

    # qa：RAG 检索增强 → 基于知识库上下文回答（并主动带出超时催单提醒 ④）
    if intent == "qa":
        res = rag_store.answer(message)
        return res["answer"] + chase_tools.proactive_reminder(uid)

    return _call_llm([
        {"role": "system", "content": sys_prompt},
        {"role": "user", "content": message},
    ])


# ---------------------------------------------------------------------------
# 流式输出（对应方案 A 流程「AI 流式」）：yield 文本片段
# ---------------------------------------------------------------------------

def _chunk_text(text: str, size: int = 2):
    """把一段文字切成小块，模拟流式输出（mock / 兜底场景用）。"""
    if not text:
        return
    for i in range(0, len(text), size):
        yield text[i:i + size]


def _stream_llm(messages: list):
    """真实 LLM 流式输出（OpenAI 兼容）。失败抛异常交给调用方降级。"""
    from openai import OpenAI
    client = OpenAI(base_url=settings.llm_base_url, api_key=settings.llm_api_key)
    # temperature 取低：track/qa 都基于真实数据（运单轨迹 / RAG 检索），
    # 低温度让播报更克制、更少"自由发挥"，降低幻觉风险。
    stream = client.chat.completions.create(
        model=settings.llm_model, messages=messages, stream=True, temperature=0.3
    )
    for part in stream:
        # ⚠️ DashScope 会在末尾发一个 choices:[] 的 usage 包，直接 [0] 会越界崩溃，
        # 导致真实流式刚出首 token 就中断。空 choices / 空 delta 一律跳过。
        if not part.choices:
            continue
        delta = part.choices[0].delta.content
        if delta:
            yield delta


def chat_stream(message: str, session_id: str = "default", uid: str = "anon"):
    """流式聊天：yield 文本片段（按 intent 路由到真实 LLM 或 mock）。

    2a 增强：路由统一收口到 LangGraph 的 route_intent()（内部仍走 detect_intent，
    行为完全一致），让前端默认的流式路径也复用同一套路由；LangGraph 不可用时
    回退到原有 detect_intent + 记忆逻辑，保证不崩溃。
    """
    try:
        from app import graph
        # route_intent 内部已完成：remember_turn(user) + detect_intent + update(lastIntent)
        intent = graph.route_intent(message, session_id, uid)
    except Exception:
        # 任意异常（LangGraph 未装 / 抛错）→ 回退原有路由，保证不崩溃
        intent = detect_intent(message, session_id, uid)
        # 记录本轮用户消息，供下一轮做指代消解 / 承接应答（不记录 AI 回复，避免自引用）
        memory.remember_turn(uid, session_id, "user", message)
        # 记住本轮意图（转人工建单时要用上一轮意图判断工单类型）
        memory.update(uid, session_id, lastIntent=intent)

    # 把路由的权威意图作为结构化事件最先发给前端（main.py 转成 SSE type:"intent"）。
    # 前端渲染退款确认卡/候选列表以此为准，不再自己拿用户原文跑正则猜意图——
    # 此前前端 REFUND_RE 比后端 RE_REFUND_INTENT 窄（"退一下SF..."命中后端但
    # 不命中前端），出现 AI 说「确认卡片已生成」但卡片从未渲染的 drift。
    yield json.dumps({"__event__": "intent", "intent": intent}, ensure_ascii=False)

    # mock / 无 key：直接把模板文案切片输出
    if settings.llm_mock or not settings.llm_api_key:
        yield from _chunk_text(mock_reply(message, intent, session_id, uid))
        return

    try:
        # ===== 上下文压缩：无论对话条数都自动执行（见 context_compressor）=====
        # 全量读取 → 抽取实体/状态/偏好 → 去重折叠 → 预算控制，注入 system 与最近 2 轮。
        raw = memory.full_history(uid, session_id)
        digest = context_compressor.compress_context(raw)
        sys_stream = build_system_prompt(digest)
        history_msgs = [{"role": "user" if t.get("role") == "user" else "assistant",
                         "content": t.get("text", "")} for t in raw[-2:]]

        if intent == "track":
            # ⚠️ 与 mock_reply / llm_reply 的 track 分支共用 _track_facts_guard，
            #   保证三条路径（含前端默认的流式）判定完全一致。
            g = _track_facts_guard(uid, text=message, session_id=session_id)
            if g is not None:
                yield from _chunk_text(g)
                return
            cur_no = tools.extract_express_no(message) or memory.last_express_no(uid, session_id)
            res = tools.track_express(no=cur_no) if cur_no else tools.track_express(text=message)
            if not res.get("ok"):
                yield res.get("message", "查询失败")
                return
            memory.remember_track(uid, session_id, express_no=res.get("expressNo"),
                                  order_no=res.get("orderNo"), company=res.get("company"))
            if res.get("rawStatus") == "EXCEPTION":
                dg = exception_tools.diagnose_express(res.get("expressNo"))
                yield dg.get("message", "诊断失败")
                return
            user_prompt = TRACK_USER_TEMPLATE.format(
                ctx=_build_track_context(res), message=message)
            # 带压缩后的历史上下文，让 LLM 知道用户「需要」指的是什么
            yield from _stream_llm([
                {"role": "system", "content": sys_stream},
                *history_msgs,
                {"role": "user", "content": user_prompt},
            ])
        elif intent in ("human", "ticket_status"):
            # ⚠️ 转人工/查工单**不能交给 LLM 自由生成** —— LLM 只会说漂亮话，
            #    真实工单号必须由 handoff_tools 调 ticket-service 拿到。
            #    （前端默认走 /chat/stream 流式路径，所以这里必须同样处理，
            #      否则用户在界面上看到的仍是「已生成工单」这句假话。）
            yield from _chunk_text(mock_reply(message, intent, session_id, uid))
        elif intent == "mark_urgent":
            # 涉及订单写操作，走确定性分支，不让 LLM 编造结果
            yield from _chunk_text(mock_reply(message, intent, session_id, uid))
        elif intent in ("order", "order_confirm"):
            # 用户表达下单意图：缺字段追问，齐了直接创建真实订单并流式播报结果
            res = _do_order_creation(uid, session_id, message)
            if res.get("ok") and res.get("orderNo"):
                # 先发送一个结构化事件，让前端能在流式回复的同时自动弹出支付窗
                yield json.dumps({
                    "__event__": "order_created",
                    "orderNo": res.get("orderNo"),
                    "expressNo": res.get("expressNo"),
                    "fee": res.get("fee"),
                    "company": res.get("company"),
                }, ensure_ascii=False)
            yield from _chunk_text(res.get("message", ""))
        elif intent == "image":
            yield IMAGE_REPLY
        elif intent in ACTION_INTENTS:
            # ⚠️ 所有业务写操作 / 资金相关意图必须走确定性分支：要么真实调接口，要么明确拒绝。
            #    绝不能让 LLM/RAG 自由生成"已取消 / 已退款 / 已提交"等不可核验的话术。
            #    之前漏掉这一步 → 流式下全部掉进 else→qa（RAG 检索），导致退款/取消/诊断等
            #    "智能回复"在界面上消失或被幻觉替代。
            yield from _chunk_text(mock_reply(message, intent, session_id, uid))
        else:  # qa：RAG 检索增强 → 流式生成（检索结果作为上下文，逐 token 吐出）
            # ⚠️ 之前误用 rag_store.answer(message)：它在真实模式下会先做一次非流式
            #    _call_llm 全量生成（~15s），而本分支只用其 context、把生成的 answer 丢弃 ——
            #    既浪费一次 LLM 调用，又让流式首字卡 18s 才出。改为只 retrieve() 取 top-k 片段，
            #    真正的口语化生成交给下面的 _stream_llm 流式完成。
            ctx = rag_store.retrieve(message, top_k=3)
            ctx_text = "\n---\n".join(ctx)
            user_prompt = QA_USER_TEMPLATE.format(ctx_text=ctx_text, message=message)
            yield from _stream_llm([
                {"role": "system", "content": sys_stream},
                *history_msgs,
                {"role": "user", "content": user_prompt},
            ])
            # 超时催单提醒（保持原有体验）
            rem = chase_tools.proactive_reminder(uid)
            if rem:
                yield rem
    except Exception:
        # 流式失败 → 降级为模板文案，保证用户侧有输出（连接不挂死）
        yield "⚠️ 生成时遇到问题，已为您切换为兜底回答：" + mock_reply(message, intent, session_id, uid)


def chat(message: str, session_id: str = "default", uid: str = "anon"):
    # 1b/2a：优先走 LangGraph（Router + 7 子图）；任何异常自动回退到原有逻辑，保证不崩溃。
    try:
        from app import graph
        return graph.run_agent(message, session_id, uid)
    except Exception:
        pass
    # ===== 以下为原有逻辑（回退路径）=====
    intent = detect_intent(message, session_id, uid)
    # ★ 记忆：进入本轮前先把用户消息记下来（指代消解 + 承接应答都依赖它）
    memory.remember_turn(uid, session_id, "user", message)
    if settings.llm_mock or not settings.llm_api_key:
        reply = mock_reply(message, intent, session_id, uid)
    else:
        reply = llm_reply(message, intent, session_id, uid)
    memory.remember_turn(uid, session_id, "ai", reply)
    memory.update(uid, session_id, lastIntent=intent)
    return {"session_id": session_id, "intent": intent, "reply": reply}


# ---------------------------------------------------------------------------
# 异常件主动通知（对应方案 A 流程设计第 4 条 / 阶段二 MQ 链路的「AI 文案生成」段）
# ---------------------------------------------------------------------------

EXCEPTION_TYPE_CN = {
    "DELIVERY_FAILED": "派送失败",
    "ADDRESS_WRONG": "地址异常",
    "WEATHER_DELAY": "天气延误",
    "SIGN_FAILED": "签收异常",
    "LOST": "快件遗失",
    "RETURNED": "已退回",
}


def _build_exception_context(event: dict) -> str:
    etype = EXCEPTION_TYPE_CN.get(event.get("exception_type"), event.get("exception_type") or "异常")
    lines = [
        f"快递公司：{event.get('company') or '未知'}",
        f"单号：{event.get('express_no')}",
        f"异常类型：{etype}",
        f"异常详情：{event.get('detail') or '无'}",
        f"发生时间：{event.get('occurred_at') or '未知'}",
        f"收件人：{event.get('user_name') or '客户'}（{event.get('contact') or '联系方式未知'}）",
    ]
    return "\n".join(lines)


def mock_exception_notice(event: dict) -> str:
    no = event.get("express_no") or ""
    tail = no[-4:] if len(no) >= 4 else no
    company = event.get("company") or "快递"
    etype = EXCEPTION_TYPE_CN.get(event.get("exception_type"), event.get("exception_type") or "异常")
    detail = event.get("detail") or ""
    return (
        f"⚠️ 您好，您尾号 {tail} 的{company}包裹出现「{etype}」：{detail}。"
        f"我们已为您加急处理，预计 2 小时内反馈进展。如需帮助请回复「转人工」。"
    )


def llm_exception_notice(event: dict) -> str:
    ctx = _build_exception_context(event)
    user_prompt = EXCEPTION_USER_TEMPLATE.format(ctx=ctx)
    return _call_llm([
        {"role": "system", "content": EXCEPTION_SYSTEM},
        {"role": "user", "content": user_prompt},
    ])


def generate_exception_notice(event: dict) -> str:
    """异常件主动通知：把物流状态变更事件，生成给用户看的 AI 文案。

    完整链路（阶段二 Java 侧）：物流状态变更 → 发 MQ → 本服务消费 → 调此函数
    生成文案 → 推送渠道（短信/站内信）→ 用户可续聊。当前先把「生成文案」这段
    做成可演示闭环，调用方（如 test_notify.py）模拟事件入参即可。
    """
    try:
        if settings.llm_mock or not settings.llm_api_key:
            return mock_exception_notice(event)
        return llm_exception_notice(event)
    except Exception:
        # LLM 调用失败时降级为模板文案，保证通知必达
        return mock_exception_notice(event)
