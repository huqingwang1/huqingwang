// ⚠️ 管理端鉴权状态 —— 与用户端「完全隔离」
// 用户端用 localStorage['token'] / localStorage['user']
// 管理端用 localStorage['admin-token'] / localStorage['admin-user']
// 两套键名互不相同、互不读取，因此用户端登录态无法进入管理端，反之亦然。

const ADMIN_TOKEN_KEY = 'admin-token'
const ADMIN_USER_KEY = 'admin-user'

export function isAdminLoggedIn() {
  return !!localStorage.getItem(ADMIN_TOKEN_KEY)
}

export function getAdminToken() {
  return localStorage.getItem(ADMIN_TOKEN_KEY) || ''
}

export function getAdminUser() {
  return localStorage.getItem(ADMIN_USER_KEY) || ''
}

export function setAdminSession(token, username) {
  localStorage.setItem(ADMIN_TOKEN_KEY, token)
  localStorage.setItem(ADMIN_USER_KEY, username || '')
}

// 仅清除管理端会话，绝不触碰用户端 token
export function clearAdminSession() {
  localStorage.removeItem(ADMIN_TOKEN_KEY)
  localStorage.removeItem(ADMIN_USER_KEY)
}

/**
 * 解析「管理端」JWT 中的角色（无需 secret，仅 base64url 解码 payload）。
 * 用于前端按角色（ADMIN / AGENT）过滤菜单与路由守卫。
 */
export function getAdminRoles() {
  const t = getAdminToken()
  if (!t) return []
  try {
    const b64 = t.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const payload = JSON.parse(atob(b64))
    return String(payload.roles || '')
      .split(',')
      .map(s => s.trim())
      .filter(Boolean)
  } catch {
    return []
  }
}
