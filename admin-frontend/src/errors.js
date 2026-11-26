// 管理端统一的「错误码 → 中文提示」映射（与用户端 errors.js 互不影响）
// 后端统一返回结构 { code, message, data }，code===200 视为成功
export const ERROR_MESSAGES = {
  200: '操作成功',
  400: '请求参数有误，请检查后重试',
  401: '登录已失效或未登录，请重新登录',
  403: '权限不足，无法执行该操作',
  404: '请求的资源不存在',
  409: '数据冲突，请刷新后重试',
  429: '操作过于频繁，请勿重复提交',
  500: '服务器异常，请稍后重试'
}

// 解析后端返回体，优先返回语义化中文文案；若后端 message 提供更具体的说明则追加
export function resolveErrorMessage(body) {
  if (!body || typeof body !== 'object') return '未知错误'
  const code = body.code
  const base = ERROR_MESSAGES[code] || '操作失败'
  const detail = body.message
  if (detail && detail !== base) return `${base}（${detail}）`
  return base
}
