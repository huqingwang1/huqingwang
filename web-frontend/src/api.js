import axios from 'axios'
import { resolveErrorMessage } from './errors'

// 所有请求走 Gateway /api（已在 vite proxy 指向 8080）
const http = axios.create({ baseURL: '/api' })

// 请求拦截：注入 JWT
http.interceptors.request.use((config) => {
  const token = localStorage.getItem('token')
  if (token) config.headers.Authorization = 'Bearer ' + token
  return config
})

// 响应拦截：统一按 Result.code 判成功/失败（后端业务异常也返回 HTTP 200 + code!=200）
// 401 冷却：同一时刻最多触发一次 auth:logout，避免因 logout 接口自身 401 导致事件循环
let _logoutDispatching = false
http.interceptors.response.use(
  (res) => {
    const body = res.data
    // 后端统一结构 { code, message, data }，code===200 视为成功
    if (body && typeof body === 'object' && 'code' in body && body.code !== 200) {
      const msg = resolveErrorMessage(body)
      // 同时覆盖 err.message 与 response.data.message，保证各视图取到的是中文映射文案
      const err = new Error(msg)
      err.response = { status: body.code, data: { ...body, message: msg } }
      return Promise.reject(err)
    }
    return body
  },
  (err) => {
    if (err.response && err.response.status === 401) {
      localStorage.removeItem('token')
      localStorage.removeItem('user')
      // 只在 800ms 冷却窗口内 dispatch 一次，防止多个并发 401 反复触发 logout 接口造成死循环
      if (!_logoutDispatching) {
        _logoutDispatching = true
        window.dispatchEvent(new Event('auth:logout'))
        setTimeout(() => { _logoutDispatching = false }, 800)
      }
    }
    return Promise.reject(err)
  }
)

// 幂等键：写接口带上，弱网重复提交时后端去重（对应《两端分离架构设计》第 3/5 节）
function idemKey() {
  if (window.crypto && window.crypto.randomUUID) return window.crypto.randomUUID()
  return 'idem-' + Date.now() + '-' + Math.random().toString(16).slice(2)
}

export const api = {
  // 图形验证码：返回 { id, image(data URI), expireSeconds }
  captcha: () => http.get('/auth/captcha'),
  login: (username, password, captchaId, captchaCode) =>
    http.post('/auth/login', { username, password, captchaId, captchaCode }),
  register: (username, password, phone, captchaId, captchaCode) =>
    http.post('/auth/register', { username, password, phone, captchaId, captchaCode }),

  // 服务端登出：将当前 token 的 jti 加入吊销黑名单（#134）
  logout: () =>
    http.post('/auth/logout'),

  chat: (message, sessionId) =>
    http.post('/ai/chat', { message, session_id: sessionId }),

  // 快递轨迹：express-service 已退役，改走 logistics-service /waybills/{no}/track
  track: (expressNo) =>
    http.get('/logistics/waybills/' + encodeURIComponent(expressNo) + '/track'),
  // 运单完整详情（收件人/商品/重量等，用于轨迹页补全包裹信息）
  waybillDetail: (expressNo) =>
    http.get('/logistics/waybills/' + encodeURIComponent(expressNo)),

  estimate: (weight) => http.get('/orders/estimate', { params: { weight } }),
  createOrder: (payload) =>
    http.post('/orders', payload, { headers: { 'Idempotency-Key': idemKey() } }),
  myOrders: () => http.get('/orders'),
  orderDetail: (id) => http.get('/orders/' + id),
  /** 用户端编辑：白名单 receiverName / receiverPhone / receiverAddr / note */
  updateOrder: (id, payload) =>
    http.put('/orders/' + id, payload, { headers: { 'Idempotency-Key': idemKey() } }),
  /** 用户端取消订单 */
  cancelOrder: (id) =>
    http.put('/orders/' + id + '/cancel', null, { headers: { 'Idempotency-Key': idemKey() } }),

  // 支付（运费预下单 / 发起支付 / 退款），均带幂等键
  // ⚠️ prepay/pay 一律接收【单个 payload 对象】，与后端 PrepayReq/PayReq 的字段一一对应。
  //不要写成位置参数 —— 调用方若误传对象，后端 String 字段会收到 JSON 对象并抛
  // "Cannot deserialize value of type java.lang.String from Object value"。
  prepay: (payload) =>
    http.post('/pay/prepay', payload,
      { headers: { 'Idempotency-Key': idemKey() } }),
  pay: (payload) =>
    http.post('/pay/pay', payload,
      { headers: { 'Idempotency-Key': idemKey() } }),
  // 查某订单的支付流水（无记录 = 未支付；后端对不存在返回 404/业务错误，调用方需 catch）
  payStatus: (orderNo) => http.get('/pay/' + encodeURIComponent(orderNo)),
  // 退款可行性预判：后端按快递是否送达返回 {needAudit, hint, waybillStatus}
  // needAudit=true → 已送达，需管理员审核；false → 在途，自助即时退款
  refundPrecheck: (orderNo) =>
    http.get('/pay/refund-precheck', { params: { orderNo } }),
  refund: (orderNo, reason) =>
    http.post('/pay/refund', null, { params: { orderNo, reason },
      headers: { 'Idempotency-Key': idemKey() } }),

  // 转人工：提交工单（userId / username 由网关注入，前端无需传）
  createTicket: (payload) =>
    http.post('/tickets', payload, { headers: { 'Idempotency-Key': idemKey() } }),
  // 用户端「我的工单」：拉取本人工单列表（含完整对话），userId 由网关注入
  myTickets: () => http.get('/tickets/my'),
  // 用户端追加留言 / 结束工单
  ticketMessages: (id) => http.get('/tickets/' + id + '/messages'),
  ticketAddMessage: (id, content) =>
    http.post('/tickets/' + id + '/messages', { content }, { headers: { 'Idempotency-Key': idemKey() } }),
  ticketClose: (id) =>
    http.post('/tickets/' + id + '/close-user', null, { headers: { 'Idempotency-Key': idemKey() } }),

  // ── 个人中心 ──
  // GET /user/me：当前用户资料（{code,data:UserInfo}）
  me: () => http.get('/user/me'),
  // PUT /user/me/update：改手机号 / 改密码（oldPassword + newPassword）
  updateMe: (payload) => http.put('/user/me/update', payload),
  // GET /user/me/stats：聚合统计（订单数 / 工单数 / 未读数）
  myStats: () => http.get('/user/me/stats'),

  // ── 通知中心（Java 接口，返回 {code,message,data}）──
  myNotifications: (limit = 50) => http.get('/notifications/my', { params: { limit } }),
  unreadCount: () => http.get('/notifications/my/unread-count'),
  markRead: (id) => http.put('/notifications/' + id + '/read'),
  markAllRead: () => http.put('/notifications/my/read-all'),

  // ── 会话历史（ai-service，返回裸 JSON）──
  listSessions: () => http.get('/ai/chat/sessions'),
  createSession: () => http.post('/ai/chat/sessions'),
  getSession: (sid) => http.get('/ai/chat/sessions/' + sid),
  deleteSession: (sid) => http.delete('/ai/chat/sessions/' + sid),

  // ── AI 代下单（ai-service，返回裸 JSON）──
  // parse: 从对话文本抽取收件信息，只报价不建单
  orderParse: (message, sessionId) =>
    http.post('/ai/order/parse', { message, session_id: sessionId }),
  // confirm: 用户点确认后真正创建订单
  orderConfirm: (sessionId) =>
    http.post('/ai/order/confirm', { session_id: sessionId }),
  orderReset: (sessionId) =>
    http.post('/ai/order/reset?session_id=' + encodeURIComponent(sessionId)),

  // ── 新功能 ① 异常件自动诊断 ──
  orderDiagnose: (message, sessionId) =>
    http.post('/ai/order/diagnose', { message, session_id: sessionId }),
  // ── 新功能 ② 智能改址改收件人 ──
  orderUpdatePrepare: (message, sessionId) =>
    http.post('/ai/order/update/prepare', { message, session_id: sessionId }),
  orderUpdateConfirm: (sessionId) =>
    http.post('/ai/order/update/confirm', { session_id: sessionId }),
  // ── 新功能 ③ 运费/时效预估比价 ──
  orderQuote: (message, sessionId) =>
    http.post('/ai/order/quote', { message, session_id: sessionId }),
  // ── 新功能 ④ 超时主动催单提醒 ──
  orderChase: (message, sessionId) =>
    http.post('/ai/order/chase', { message: message || '', session_id: sessionId }),

  // ── AI 代退款 ──
  // prepare: 生成退款方案（只读），返回 candidates（可选订单）或 plan（确认卡数据）
  // expressNo 必传：用户手里通常只有快递面单上的运单号
  refundPrepare: (orderNo, message, sessionId, expressNo = '') =>
    http.post('/ai/refund/prepare', {
      order_no: orderNo || '', express_no: expressNo || '',
      message: message || '', session_id: sessionId,
    }),
  // confirm: 用户点「确认退款」后真正提交
  refundConfirm: (orderNo, reason, sessionId) =>
    http.post('/ai/refund/confirm', {
      order_no: orderNo, reason: reason || '', session_id: sessionId,
    }),
  refundHandoff: (orderNo, reason, sessionId) =>
    http.post('/ai/refund/handoff', {
      order_no: orderNo, reason: reason || '', session_id: sessionId,
    }),
}

/**
 * SSE 流式对话。直接走 fetch（axios 不支持流式读取），解析 text/event-stream。
 * @returns AbortController 以便调用方「停止生成」
 * handlers: { onToken(text), onDone(), onError(err), onAbort() }
 */
export function chatStream(message, sessionId, handlers = {}) {
  const token = localStorage.getItem('token')
  const ctrl = new AbortController()
  ;(async () => {
    try {
      const resp = await fetch('/api/ai/chat/stream', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          ...(token ? { Authorization: 'Bearer ' + token } : {}),
        },
        body: JSON.stringify({ message, session_id: sessionId }),
        signal: ctrl.signal,
      })
      if (!resp.ok) {
        const txt = await resp.text().catch(() => '')
        handlers.onError && handlers.onError(new Error(txt || 'HTTP ' + resp.status))
        return
      }
      const reader = resp.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        let idx
        while ((idx = buffer.indexOf('\n\n')) !== -1) {
          const chunk = buffer.slice(0, idx)
          buffer = buffer.slice(idx + 2)
          const line = chunk.split('\n').find((l) => l.startsWith('data:'))
          if (!line) continue
          const payload = line.slice(5).trim()
          if (!payload) continue
          try {
            const obj = JSON.parse(payload)
            if (obj.type === 'token') handlers.onToken && handlers.onToken(obj.text)
            else if (obj.type === 'error') handlers.onError && handlers.onError(new Error(obj.text))
            else if (obj.type === 'done') handlers.onDone && handlers.onDone()
            else if (obj.type === 'order_created') handlers.onOrderCreated && handlers.onOrderCreated(obj)
            else if (obj.type === 'intent') handlers.onIntent && handlers.onIntent(obj.intent)
          } catch (_) { /* 忽略解析异常片段 */ }
        }
      }
      handlers.onDone && handlers.onDone()
    } catch (e) {
      if (e.name === 'AbortError') { handlers.onAbort && handlers.onAbort(); return }
      handlers.onError && handlers.onError(e)
    }
  })()
  return ctrl
}

export default http
