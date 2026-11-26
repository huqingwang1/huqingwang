// 统一错误码 → 前端中文提示文案。
// 与后端 common/ErrorCode 枚举一一对应（见《两端分离架构设计》第 5 节）。
// 后端 Result.code 即此处的键；后端 Result.message 为具体说明，会作为细节追加展示。
export const ERROR_MESSAGES = {
  200: '操作成功',
  400: '请求参数有误，请检查后重试',
  401: '登录已过期，请重新登录',
  403: '权限不足，无法执行该操作',
  404: '请求的内容不存在或已被删除',
  429: '操作太频繁，请稍后再试',
  500: '服务暂时不可用，请稍后重试',
}

// 把后端 Result（{code,message,data}）解析成对用户友好的中文文案。
// 规则：已知错误码优先用语义化文案；若后端带了更具体的说明，追加在括号里。
export function resolveErrorMessage(body) {
  if (!body || typeof body !== 'object') return '请求失败'
  const mapped = ERROR_MESSAGES[body.code]
  const backendMsg =
    body.message && String(body.message).trim() ? String(body.message).trim() : ''
  if (mapped) {
    if (backendMsg && backendMsg !== mapped) return `${mapped}（${backendMsg}）`
    return mapped
  }
  return backendMsg || '请求失败'
}
