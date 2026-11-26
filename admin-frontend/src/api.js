import axios from 'axios'
import { resolveErrorMessage } from './errors'
import { getAdminToken, clearAdminSession } from './auth'

// ──────────────────────────────────────────────────────────────
// 管理端独立 API 实例：与用户端 api.js 互不引用、互不干扰。
// 请求头统一携带「管理端专用」 Bearer Token（admin-token）。
// ──────────────────────────────────────────────────────────────
const http = axios.create({ baseURL: '/api' })

http.interceptors.request.use((config) => {
  const token = getAdminToken()
  if (token) config.headers.Authorization = 'Bearer ' + token
  return config
})

http.interceptors.response.use(
  (res) => {
    const body = res.data
    if (body && typeof body === 'object' && 'code' in body && body.code !== 200) {
      const msg = resolveErrorMessage(body)
      const err = new Error(msg)
      err.response = { status: body.code, data: { ...body, message: msg } }
      return Promise.reject(err)
    }
    return body
  },
  (err) => {
    // 仅当管理端 token 失效时，清理「管理端」会话并跳回管理端登录页；
    // 绝不触碰用户端 token，保证两套鉴权体系隔离。
    if (err.response && err.response.status === 401) {
      clearAdminSession()
      if (!window.location.pathname.startsWith('/Admin/login')) {
        window.location.href = '/Admin/login'
      }
    }
    return Promise.reject(err)
  }
)

// 写操作幂等键（与用户端命名空间相同但走各自实例，互不影响）
function idemKey() {
  if (window.crypto && window.crypto.randomUUID) return window.crypto.randomUUID()
  return 'idem-' + Date.now() + '-' + Math.random().toString(16).slice(2)
}

export const adminApi = {
  // 图形验证码：返回 { id, image(data URI), expireSeconds }
  captcha: () => http.get('/auth/captcha'),
  // 管理端独立登录入口（后端仅允许 ADMIN 角色登录）
  adminLogin: (username, password, captchaId, captchaCode) =>
    http.post('/admin/auth/login', { username, password, captchaId, captchaCode }),

  // 管理端登出：将当前 admin token 的 jti 加入吊销黑名单（#134）
  adminLogout: () =>
    http.post('/admin/auth/logout'),

  dashboard: () => http.get('/report/dashboard'),
  // 手动注入一次异常事件（演示用）— 让图表跳动 / 流水新增一条
  simulateException: () => http.post('/report/admin/exception/simulate', null, {
    headers: { 'Idempotency-Key': idemKey() },
  }),
  // 实时异常监控明细查询（管理端点击图表/色块进入）— 分页版
  exceptionByHourPage: (hourKey, page = 1, size = 10) =>
    http.get('/report/admin/exception/by-hour-page', { params: { hourKey, page, size } }),
  exceptionByTypePage: (label, page = 1, size = 10) =>
    http.get('/report/admin/exception/by-type-page', { params: { label, page, size } }),
  exceptionByLevelPage: (level, page = 1, size = 10) =>
    http.get('/report/admin/exception/by-level-page', { params: { level, page, size } }),
  exceptionRecentPage: (page = 1, size = 10) =>
    http.get('/report/admin/exception/recent-page', { params: { page, size } }),

  // —— 模拟数据管理：开关 / 速率 / 立即注入 / 清空缓存 ——
  simulatorStatus: () => http.get('/report/admin/simulator'),
  simulatorUpdate: (payload) =>
    http.put('/report/admin/simulator', payload, {
      headers: { 'Idempotency-Key': idemKey() },
    }),
  simulatorInject: (n = 1, type) => {
    const params = { n }
    if (type) params.type = type
    return http.post('/report/admin/simulator/inject', null, {
      params,
      headers: { 'Idempotency-Key': idemKey() },
    })
  },
  simulatorClearHistory: () =>
    http.delete('/report/admin/simulator/history', null, {
      headers: { 'Idempotency-Key': idemKey() },
    }),
  // —— 模拟数据分析：测试完一批数据后，分析这批模拟数据的分布/趋势/会话 ——
  simulatorAnalysis: () => http.get('/report/admin/simulator/analysis'),
  simulatorEvents: (page = 1, size = 20, type) => {
    const params = { page, size }
    if (type) params.type = type
    return http.get('/report/admin/simulator/events', { params })
  },
  // 真实业务流量实时指标（RocketMQ 真实订单事件 → Redis 计数，非模拟）
  trafficRealtime: () => http.get('/report/traffic/realtime'),
  notifications: (page = 1, size = 10) =>
    http.get('/notifications', { params: { page, size } }),
  notificationById: (id) => http.get('/notifications/by-id/' + id),
  resendNotification: (id) =>
    http.post('/notifications/' + id + '/resend', null, { headers: { 'Idempotency-Key': idemKey() } }),
  /* express-service（8081）已退役，轨迹查询统一转调 logistics-service 的运单详情接口，
   * 并返回兼容旧消费代码的结构：{ carrier, status, trace: [], data: [] } */
  expressTrack: async (no) => {
    const r = await http.get('/logistics/waybills/' + no)
    const d = (r && r.data) || {}
    const trace = d.createdAt
      ? [{
          time: d.createdAt,
          text: `运单已创建，当前状态：${d.status || '—'}`,
          desc: `运单已创建，当前状态：${d.status || '—'}`,
          context: `运单已创建，当前状态：${d.status || '—'}`
        }]
      : []
    return { carrier: d.company || '—', status: d.status || '—', trace, data: trace }
  },

  // 运单管理（logistics-service，网关 /api/logistics/** → StripPrefix=2）
  waybillList: (page = 1, size = 10) =>
    http.get('/logistics/waybills', { params: { page, size } }),
  waybillDetail: (expressNo) => http.get('/logistics/waybills/' + expressNo),
  waybillChangeStatus: (expressNo, status, exceptionType, detail) =>
    http.post('/logistics/waybills/' + expressNo + '/status', null, {
      params: { status, exceptionType, detail },
      headers: { 'Idempotency-Key': idemKey() },
    }),

  // 支付管理（payment-service，网关 /api/pay/** → StripPrefix=1）
  paymentList: (page = 1, size = 10) =>
    http.get('/pay', { params: { page, size } }),
  paymentReconcile: (date) => http.get('/pay/reconcile', { params: { date } }),

  // 漏账检测：找出「订单/运单已取消但支付仍是 PAID（钱没退）」的脏数据。
  // 正常取消会自动联动退款，这里命中即说明取消链路断了，需人工补退。
  paymentLeakAudit: () => http.get('/pay/leak-audit'),

  // 一键补退漏账（orderNo 传空则批量处理全部漏账）
  paymentFixLeaks: ({ orderNo = '', handler = '' } = {}) =>
    http.post('/pay/leak-audit/fix', null, {
      params: { orderNo, handler: handler || 'admin' },
      headers: { 'Idempotency-Key': idemKey() },
    }),
  // 管理员退款：走 force 接口跳过「是否送达」判断（管理员有最终裁量权）
  paymentRefund: (orderNo, reason = '', handler = '') =>
    http.post('/pay/refund/force', null, {
      params: { orderNo, reason, handler: handler || 'admin' },
      headers: { 'Idempotency-Key': idemKey() },
    }),

  // 审核用户提交的退款申请（快递已送达时用户只能提交申请，不能自助退款）
  // approve=true 同意（→REFUNDED） / false 驳回（回到 PAID）
  paymentAudit: (orderNo, approve, remark = '', handler = '') =>
    http.post('/pay/refund/audit', null, {
      params: { orderNo, approve, remark, handler: handler || 'admin' },
      headers: { 'Idempotency-Key': idemKey() },
    }),

  // 订单管理：分页返回全部订单（仅 ADMIN，可按状态筛选）。后端真实路径 = /orders/admin
  adminOrders: (page = 1, size = 10, status = null) =>
    http.get('/orders/admin', { params: { page, size, status } }),
  adminOrderDetail: (id) => http.get('/orders/admin/' + id),
  adminOrderUpdate: (id, payload) =>
    http.put('/orders/admin/' + id, payload, {
      headers: { 'Idempotency-Key': idemKey() },
    }),

  // 知识库管理（ai-service /kb，分页）
  kbList: (page = 1, size = 10) =>
    http.get('/ai/kb', { params: { page, size } }),
  kbCreate: (title, text) =>
    http.post('/ai/kb', { title, text }, { headers: { 'Idempotency-Key': idemKey() } }),
  kbUpdate: (id, title, text) =>
    http.put('/ai/kb/' + id, { title, text }, { headers: { 'Idempotency-Key': idemKey() } }),
  kbDelete: (id) =>
    http.delete('/ai/kb/' + id, { headers: { 'Idempotency-Key': idemKey() } }),

  // 工单管理（ticket-service，网关 /api/tickets/** → StripPrefix=1）
  ticketList: (status, type, keyword, page = 1, size = 10) =>
    http.get('/tickets', { params: { status, type, keyword, page, size } }),
  ticketStats: () => http.get('/tickets/stats'),
  ticketDetail: (id) => http.get('/tickets/' + id),
  ticketAssign: (id) =>
    http.post('/tickets/' + id + '/assign', null, { headers: { 'Idempotency-Key': idemKey() } }),
  ticketProcess: (id, reply) =>
    http.post('/tickets/' + id + '/process', { reply }, { headers: { 'Idempotency-Key': idemKey() } }),
  ticketClose: (id) =>
    http.post('/tickets/' + id + '/close', null, { headers: { 'Idempotency-Key': idemKey() } }),
}

export default http
