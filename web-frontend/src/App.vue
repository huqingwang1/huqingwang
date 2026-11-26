<template>
  <el-config-provider :locale="zhCn">
    <!-- ===================== 登录 / 注册 ===================== -->
    <div v-if="!token" class="auth-page">
      <!-- 动态背景：夜间路网 + 长曝光光轨（canvas 实时绘制，全站统一） -->
      <AtmosBg intensity="full" />

      <div class="auth-shell">
        <div class="brand-top">
          <div class="brand-mark">
            <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M12 3.2l7.2 4.1v9.4L12 20.8 4.8 16.7V7.3z" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round" />
              <path d="M12 8.4l3.3 1.9v3.5L12 15.7l-3.3-1.9v-3.5z" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round" />
            </svg>
          </div>
          <h1>物流 · AI 智能客服</h1>
          <p>智慧物流 · 智能客服平台</p>
        </div>

        <div class="cards-row">
          <!-- ============ 登录 ============ -->
          <section class="glass-card">
            <div class="card-emblem" aria-hidden="true">
              <svg viewBox="0 0 24 24" fill="none">
                <path d="M12 3.6l6.6 3.8v8.2L12 19.4 5.4 15.6V7.4z" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round" />
                <circle cx="12" cy="11.4" r="2.1" stroke="currentColor" stroke-width="1.1" />
              </svg>
            </div>
            <h2>账号登录</h2>
            <p class="card-sub">欢迎回来，请输入您的账号信息</p>

            <el-form
              ref="loginRef"
              :model="loginForm"
              :rules="rules"
              label-position="top"
              @submit.prevent
            >
              <el-form-item prop="username">
                <el-input v-model="loginForm.username" placeholder="请输入用户名" size="large">
                  <template #prefix>
                    <svg class="ip" viewBox="0 0 24 24" fill="none">
                      <circle cx="12" cy="8.6" r="3.4" stroke="currentColor" stroke-width="1.4" />
                      <path d="M5.6 19c.7-3.3 3.4-5.2 6.4-5.2s5.7 1.9 6.4 5.2" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
                    </svg>
                  </template>
                </el-input>
              </el-form-item>

              <el-form-item prop="password">
                <el-input v-model="loginForm.password" type="password" show-password
                          placeholder="请输入密码" size="large" @keyup.enter="doLogin">
                  <template #prefix>
                    <svg class="ip" viewBox="0 0 24 24" fill="none">
                      <rect x="5" y="10.4" width="14" height="9.4" rx="2.2" stroke="currentColor" stroke-width="1.4" />
                      <path d="M8.6 10.4V8a3.4 3.4 0 016.8 0v2.4" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
                    </svg>
                  </template>
                </el-input>
              </el-form-item>

              <el-form-item prop="captchaCode">
                <div class="cap-row">
                  <el-input v-model="loginForm.captchaCode" placeholder="验证码" size="large" maxlength="6"
                            @keyup.enter="doLogin">
                    <template #prefix>
                      <svg class="ip" viewBox="0 0 24 24" fill="none">
                        <path d="M4 12.5l5 5L20 6.5" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
                      </svg>
                    </template>
                  </el-input>
                  <img v-if="captchaImg" class="cap-img" :src="captchaImg" alt="验证码"
                       title="看不清？点击刷新" @click="refreshCaptcha" />
                  <div v-else class="cap-img cap-img--ph" title="点击加载" @click="refreshCaptcha">点击加载</div>
                </div>
              </el-form-item>

              <el-button class="primary-btn" :loading="loginLoading" @click="doLogin">
                {{ loginLoading ? '登录中…' : '登 录' }}
              </el-button>

              <div class="card-foot">
                普通用户请使用账号登录，
                <a @click="openRegister">还没有账号？立即注册</a>
              </div>
            </el-form>
          </section>

        </div>

        <div class="auth-footer">© 2026 物流 · AI 智能客服 · 演示环境</div>
      </div>
    </div>

    <!-- ===================== 系统主界面 ===================== -->
    <div v-else class="sys-shell">
      <div class="sys-grid" aria-hidden="true" />
      <!-- 动态背景：B 沉浸氛围版（低强度，全站内页统一；可视化大屏页提升为 full 光轨强度） -->
      <AtmosBg :intensity="tab === 'screen' ? 'full' : 'low'" />

      <header class="sys-header">
        <div class="sys-brand">
          <div class="sys-logo-icon"><span /></div>
          <div class="sys-logo">
            物流 <i>·</i> <span>AI 智能客服</span>
          </div>
        </div>
        <nav class="top-nav" role="tablist" aria-label="主导航">
          <button v-for="item in menu" :key="item.key" type="button"
                  role="tab" :aria-selected="tab === item.key"
                  :class="{ active: tab === item.key }"
                  @click="tab = item.key">
            <span class="label">{{ item.label }}</span>
            <span v-if="item.key === 'notify' && unread > 0" class="menu-badge">{{ unread > 99 ? '99+' : unread }}</span>
          </button>
        </nav>
        <!-- R3 · 账号区（评审红框）：多账号切换 -->
        <div class="sys-header-right">
          <el-dropdown trigger="click" @command="onAccountCommand">
            <div class="sys-user">
              <span class="avatar">{{ (me || 'U').charAt(0).toUpperCase() }}</span>
              <span class="name">{{ me || '用户' }}</span>
              <el-tag v-if="isAdmin" size="small" type="warning" effect="dark" round>管理员</el-tag>
              <span class="caret">▾</span>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item
                  v-for="a in accountsStore.list"
                  :key="a.username"
                  :command="{ type: 'switch', username: a.username }"
                  :class="{ 'is-active': a.username === accountsStore.active }"
                >
                  <span class="acc-name">{{ a.username }}</span>
                  <el-tag v-if="accountIsAdmin(a)" size="small" type="warning" effect="dark" round>管理员</el-tag>
                  <el-tag v-else size="small" type="info" effect="plain" round>普通</el-tag>
                  <el-tag v-if="a.username === accountsStore.active" size="small" type="success" effect="plain" round>当前</el-tag>
                  <span class="acc-remove" title="从本浏览器移除该账号（不登出服务端）" @click.stop="removeAccount(a.username)">✕</span>
                </el-dropdown-item>
                <el-dropdown-item command="add" divided>＋ 登录已有账号</el-dropdown-item>
                <el-dropdown-item command="register">✎ 注册新账号</el-dropdown-item>
                <el-dropdown-item command="logout" divided>⏻ 退出当前账号</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <div class="sys-body">

        <main class="sys-content">
        <!--
          这里刻意不用 mode="out-in"。
          out-in 必须等旧组件 leave 动画的 transitionend 事件触发后才插入新组件；
          一旦该事件没被派发（例如元素当帧不可见、样式被覆盖），Vue 会一直等下去，
          插槽里就只剩一个注释节点，整个内容区变空白，且**再切回任何菜单都救不回来**
          （实测：进 AI 客服正常，一点「快递查询」全站空白）。
          默认模式下新旧组件同时进出，不依赖 leave 完成，最稳。
        -->
        <transition name="fade-slide">
          <component :is="currentView" :key="tab + '-' + viewKey" />
        </transition>
        </main>
      </div>

      <!-- 底部信息条：信任标语 · 能力标识 · 版权（对齐参考图页脚版式） -->
      <footer class="sys-footer">
        <div class="footer-main">
          <span class="f-brand">可信物流 AI 平台</span>
          <span class="f-bar" />
          <span class="f-item"><i class="f-ring" />数据加密传输</span>
          <span class="f-bar" />
          <span class="f-item"><i class="f-ring" />权限分级管控</span>
          <span class="f-bar" />
          <span class="f-item"><i class="f-ring" />全链路可追溯</span>
          <span class="f-bar" />
          <span class="f-item"><i class="f-ring" />7×24 小时服务</span>
        </div>
        <div class="footer-meta">
          <span>© 2026 物流 · AI 智能客服</span>
          <span class="f-bar" />
          <span>数据实时同步</span>
        </div>
      </footer>
    </div>

    <!-- ============ 添加账号对话框（登录态下追加新账号） ============ -->
    <el-dialog
      v-model="addLoginVisible"
      title="添加账号"
      width="420px"
      :close-on-click-modal="false"
      append-to-body
    >
      <el-form
        ref="addLoginRef"
        :model="addLoginForm"
        :rules="rules"
        label-position="top"
        @submit.prevent
      >
        <el-form-item prop="username">
          <el-input v-model="addLoginForm.username" placeholder="用户名" size="large">
            <template #prefix><span class="ip">🔒</span></template>
          </el-input>
        </el-form-item>
        <el-form-item prop="password">
          <el-input v-model="addLoginForm.password" type="password" show-password
                    placeholder="密码" size="large" @keyup.enter="doAddAccount">
            <template #prefix><span class="ip">🔐</span></template>
          </el-input>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="addLoginVisible = false">取消</el-button>
        <el-button class="primary-btn" :loading="addLoginLoading" @click="doAddAccount">登录并添加</el-button>
      </template>
    </el-dialog>

    <!-- ============ 注册对话框（登录态下也可从账号菜单打开） ============ -->
    <el-dialog
      v-model="registerVisible"
      title="创建账号"
      width="420px"
      :close-on-click-modal="false"
      append-to-body
    >
      <el-form
        ref="registerRef"
        :model="registerForm"
        :rules="regRules"
        label-position="top"
        @submit.prevent
      >
        <el-form-item label="用户名" prop="username">
          <el-input v-model="registerForm.username" placeholder="4-20 位，字母开头" size="large" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input v-model="registerForm.password" type="password" show-password
                    placeholder="8-64 位，含至少 3 类字符" size="large" />
        </el-form-item>
        <el-form-item label="确认密码" prop="confirm">
          <el-input v-model="registerForm.confirm" type="password" show-password
                    placeholder="再次输入密码" size="large" @keyup.enter="doRegister" />
        </el-form-item>
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="registerForm.phone" placeholder="11 位手机号" size="large" maxlength="11" />
        </el-form-item>
        <el-form-item label="验证码" prop="captchaCode">
          <div class="cap-row">
            <el-input v-model="registerForm.captchaCode" placeholder="验证码" size="large" maxlength="6" />
            <img v-if="captchaImg" class="cap-img" :src="captchaImg" alt="验证码"
                 title="看不清？点击刷新" @click="refreshCaptcha" />
            <div v-else class="cap-img cap-img--ph" title="点击加载" @click="refreshCaptcha">点击加载</div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="registerVisible = false">取消</el-button>
        <el-button class="primary-btn" :loading="registerLoading" @click="doRegister">注册并登录</el-button>
      </template>
    </el-dialog>
  </el-config-provider>
</template>

<script setup>
import { ref, computed, nextTick, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from './api'
import ChatView from './views/ChatView.vue'
import TrackView from './views/TrackView.vue'
import OrderView from './views/OrderView.vue'
import OrdersView from './views/OrdersView.vue'
import UserCenterView from './views/UserCenterView.vue'
import NotificationView from './views/NotificationView.vue'
import BigScreenView from './views/BigScreenView.vue'
import AtmosBg from './components/AtmosBg.vue'
import zhCn from 'element-plus/es/locale/lang/zh-cn'


const token = ref(localStorage.getItem('token') || '')
const me = ref(localStorage.getItem('user') || '')

// ===== 多账号共存：同一浏览器内登录 / 切换多个用户端 =====
// 存储结构：localStorage['accounts'] = { active: username, list: [{ username, token }] }
// localStorage['token'] / ['user'] 始终作为「活动账号」的镜像，api.js 请求拦截器直接读它们，
// 因此后端、网关、ai-service 均无需改动——每个请求带的仍是正确账号的 JWT。
const accountsStore = ref({ active: '', list: [] })

function loadAccounts() {
  try {
    const raw = localStorage.getItem('accounts')
    if (raw) {
      const p = JSON.parse(raw)
      if (p && Array.isArray(p.list)) {
        accountsStore.value = {
          active: p.active || (p.list[0] && p.list[0].username) || '',
          list: p.list
        }
        return
      }
    }
  } catch (_) {}
  // 兼容旧版：仅存在单个 token（无 accounts 列表）时，把当前账号自动补进列表
  const t = localStorage.getItem('token')
  const u = localStorage.getItem('user') || ''
  if (t) {
    let uname = u
    if (!uname) {
      const sub = decodeJwtPayload(t).sub || decodeJwtPayload(t).username || ''
      uname = sub
    }
    if (uname) {
      accountsStore.value = { active: uname, list: [{ username: uname, token: t }] }
      saveAccounts()
    }
  }
}

function saveAccounts() {
  localStorage.setItem('accounts', JSON.stringify(accountsStore.value))
}

// 将活动账号同步到 token/user 镜像（供 api.js 鉴权使用）
function applyActiveAccount() {
  const cur = accountsStore.value.list.find(a => a.username === accountsStore.value.active)
  if (cur) {
    localStorage.setItem('token', cur.token)
    localStorage.setItem('user', cur.username)
    token.value = cur.token
    me.value = cur.username
  }
}

// 登录成功后写入账号列表（同名则更新 token 并置顶），并切换为活动账号
function storeAccountAfterLogin(username, jwt) {
  const list = accountsStore.value.list.filter(a => a.username !== username)
  list.unshift({ username, token: jwt })
  accountsStore.value.list = list
  accountsStore.value.active = username
  saveAccounts()
  applyActiveAccount()
}

// 切换账号：更新活动账号 + 镜像，强制重挂当前视图以清空上一账号的页面态
function switchAccount(username) {
  if (username === accountsStore.value.active) return
  accountsStore.value.active = username
  saveAccounts()
  applyActiveAccount()
  tab.value = 'screen'
  viewKey.value++
  window.dispatchEvent(new Event('app:switch-account'))
  ElMessage.success('已切换到账号：' + username)
}

// 判断某账号是否为管理员（解其自身 token 的 payload，仅用于 UI 标签）
function accountIsAdmin(a) {
  const p = decodeJwtPayload(a.token)
  const roles = p.roles || p.role || []
  return Array.isArray(roles) ? roles.includes('ADMIN') : String(roles).includes('ADMIN')
}

// 从本浏览器账号列表移除某账号（仅本地清理，不调服务端登出 / 不吊销 token）
function removeAccount(username) {
  const remaining = accountsStore.value.list.filter(a => a.username !== username)
  accountsStore.value.list = remaining
  if (accountsStore.value.active === username) {
    // 被移除的恰是当前活动账号：自动切到剩余第一个，否则清空回登录页
    if (remaining.length > 0) {
      accountsStore.value.active = remaining[0].username
      saveAccounts()
      applyActiveAccount()
      viewKey.value++ // 强制重挂，清空上一账号页面态
      ElMessage.success('已移除「' + username + '」，当前切到 ' + accountsStore.value.active)
    } else {
      accountsStore.value.active = ''
      saveAccounts()
      localStorage.removeItem('token')
      localStorage.removeItem('user')
      token.value = ''
      me.value = ''
      ElMessage.success('已移除「' + username + '」')
    }
  } else {
    saveAccounts()
    ElMessage.success('已移除「' + username + '」')
  }
}

function onAccountCommand(cmd) {
  if (cmd && typeof cmd === 'object' && cmd.type === 'switch') switchAccount(cmd.username)
  else if (cmd === 'add') openAddAccount()
  else if (cmd === 'register') openRegister()
  else if (cmd === 'logout') logout()
}

// 添加账号对话框（登录态下追加新账号，并切换到该账号）
const addLoginVisible = ref(false)
const addLoginLoading = ref(false)
const addLoginRef = ref(null)
const addLoginForm = ref({ username: '', password: '' })
function openAddAccount() {
  addLoginForm.value = { username: '', password: '' }
  addLoginVisible.value = true
  nextTick(() => { try { addLoginRef.value && addLoginRef.value.clearValidate() } catch (_) {} })
}
async function doAddAccount() {
  if (!(await validate(addLoginRef))) return
  addLoginLoading.value = true
  try {
    const username = addLoginForm.value.username.trim()
    const r = await api.login(username, addLoginForm.value.password)
    storeAccountAfterLogin(username, r.data)
    addLoginVisible.value = false
    tab.value = 'screen'
    viewKey.value++
    ElMessage.success('已添加并切换到账号：' + username)
  } catch (e) {
    const msg = e.response?.data?.message || e.message || '登录失败'
    ElMessage.error(msg)
  } finally {
    addLoginLoading.value = false
  }
}

// 解 JWT payload（不校验签名，仅用于 UI 决策；服务端依旧鉴权）
function decodeJwtPayload(jwt) {
  if (!jwt || typeof jwt !== 'string') return {}
  try {
    const part = jwt.split('.')[1]
    const b64 = part.replace(/-/g, '+').replace(/_/g, '/')
    const pad = b64 + '='.repeat((4 - (b64.length % 4)) % 4)
    return JSON.parse(atob(pad))
  } catch { return {} }
}

// 当前用户是否带 ADMIN 角色——用于账号下拉里的 ADMIN 标签
const isAdmin = computed(() => {
  const p = decodeJwtPayload(token.value)
  const roles = p.roles || p.role || []
  return Array.isArray(roles) ? roles.includes('ADMIN') : String(roles).includes('ADMIN')
})

const tab = ref('screen')
const viewKey = ref(0) // 切换账号时自增，强制重挂视图以清空上一账号的页面态
const loginLoading = ref(false)
const loginRef = ref(null)

const loginForm = ref({ username: '', password: '', captchaCode: '' })

// ── 图形验证码（登录 + 注册共用一张，点图即刷新）──
const captchaId = ref('')
const captchaImg = ref('')
async function refreshCaptcha() {
  try {
    const r = await api.captcha()
    captchaId.value = (r && r.data && r.data.id) || ''
    captchaImg.value = (r && r.data && r.data.image) || ''
  } catch (_) {
    captchaId.value = ''
    captchaImg.value = ''
  }
}

const views = { screen: BigScreenView, chat: ChatView, track: TrackView, order: OrderView, orders: OrdersView, me: UserCenterView, notify: NotificationView }
const currentView = computed(() => views[tab.value] || ChatView)

// 工单已收进 AI 客服页（ChatView 顶部状态条 + 抽屉），不再作为一级菜单。
// 后端 /tickets 接口与 Admin 端工单管理完全不受影响，只是用户端入口位置变了。
const menu = [
  { key: 'screen', label: '可视化大屏' },
  { key: 'chat',   label: 'AI 智能客服' },
  { key: 'track',  label: '快递查询' },
  { key: 'order',  label: '寄件下单' },
  { key: 'orders', label: '我的订单' },
  { key: 'me',     label: '个人中心' },
  { key: 'notify', label: '通知中心' }
]

// 通知未读红点：轮询 /notifications/my/unread-count
const unread = ref(0)
async function fetchUnread() {
  try {
    const r = await api.unreadCount()
    unread.value = (r.data && r.data.unread) || 0
  } catch (_) {}
}

// 后端校验规则（与 UserService 一致，#133 强口令）
function validPassword(v) {
  if (!v || v.length < 8 || v.length > 64) return '密码长度需 8-64 位'
  let kinds = 0
  if (/[a-z]/.test(v)) kinds++
  if (/[A-Z]/.test(v)) kinds++
  if (/\d/.test(v)) kinds++
  if (/[^a-zA-Z0-9]/.test(v)) kinds++
  if (kinds < 3) return '密码需含大小写字母、数字、特殊符号中至少 3 类'
  const weak = ['password','123456','12345678','123456789','qwerty','abc123','password1','111111','000000','admin123','root123','letmein','iloveyou','admin','welcome','passw0rd','qwerty123']
  if (weak.includes(v.toLowerCase())) return '该密码过于常见，请更换'
  return ''
}

// 后端校验规则（与 UserService 一致）
const rules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[a-zA-Z][a-zA-Z0-9_]{3,19}$/, message: '用户名需 4-20 位，字母开头，可含字母/数字/下划线', trigger: 'blur' }
  ],
  // 取图失败时不阻塞提交（服务端仍会校验）
  captchaCode: [
    { validator: (_r, v, cb) => {
      if (!captchaImg.value) return cb()
      if (!v || !v.trim()) return cb(new Error('请输入验证码'))
      cb()
    }, trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    {
      validator: (_r, val, cb) => {
        const msg = validPassword(val)
        if (msg) cb(new Error(msg))
        else cb()
      },
      trigger: 'blur'
    }
  ],
}

async function validate(refObj) {
  if (!refObj.value) return false
  try { await refObj.value.validate(); return true }
  catch { return false }
}

async function doLogin() {
  if (!(await validate(loginRef))) return
  loginLoading.value = true
  try {
    const username = loginForm.value.username.trim()
    const r = await api.login(username, loginForm.value.password, captchaId.value, loginForm.value.captchaCode)
    storeAccountAfterLogin(username, r.data) // 维护 token/user 镜像 + 多账号列表
    ElMessage.success('登录成功，欢迎回来')
    tab.value = 'screen'
  } catch (e) {
    const msg = e.response?.data?.message || e.message || '登录失败'
    ElMessage.error(msg)
    // 验证码一次性：失败后换一张并清空输入
    await refreshCaptcha()
    loginForm.value.captchaCode = ''
  } finally {
    loginLoading.value = false
  }
}

// ============ 注册 ============
// 登录页原本是「登录 + 注册」双卡片，后来重构为单卡片登录时把注册入口一并删了，
// 但 api.register 接口一直在。这里补回注册入口：弹出对话框 -> 注册成功后端不返回 token
// -> 用新账号自动登录并进入系统。
const registerVisible = ref(false)
const registerLoading = ref(false)
const registerRef = ref(null)
const registerForm = ref({ username: '', password: '', confirm: '', phone: '', captchaCode: '' })

// 用户名/密码规则直接复用登录规则（regRules 在 setup 顶层、rules 之后定义，可安全引用）
const regRules = {
  username: rules.username,
  password: rules.password,
  confirm: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_r, val, cb) => {
        if (val !== registerForm.value.password) cb(new Error('两次输入的密码不一致'))
        else cb()
      },
      trigger: 'blur'
    }
  ],
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: /^1\d{10}$/, message: '请输入 11 位手机号（以 1 开头）', trigger: 'blur' }
  ],
  captchaCode: [
    { validator: (_r, v, cb) => {
      if (!captchaImg.value) return cb()
      if (!v || !v.trim()) return cb(new Error('请输入验证码'))
      cb()
    }, trigger: 'blur' }
  ],
}

function openRegister() {
  registerForm.value = { username: '', password: '', confirm: '', phone: '', captchaCode: '' }
  refreshCaptcha()
  registerVisible.value = true
  nextTick(() => { try { registerRef.value?.clearValidate() } catch (_) {} })
}

async function doRegister() {
  if (!(await validate(registerRef))) return
  registerLoading.value = true
  try {
    await api.register(registerForm.value.username.trim(), registerForm.value.password, registerForm.value.phone.trim(), captchaId.value, registerForm.value.captchaCode)
    ElMessage.success('注册成功，正在为您登录…')
    // 注册成功后端不返回 token；自动用新账号登录并进入系统
    loginForm.value.username = registerForm.value.username.trim()
    loginForm.value.password = registerForm.value.password
    loginForm.value.captchaCode = registerForm.value.captchaCode
    registerVisible.value = false
    await doLogin()
  } catch (e) {
    const msg = e.response?.data?.message || e.message || '注册失败'
    ElMessage.error(msg)
    await refreshCaptcha()
    registerForm.value.captchaCode = ''
  } finally {
    registerLoading.value = false
  }
}

// 防死亡循环：401 触发的 logout() 和用户主动点击的登出共享这一守卫；
// 同一时刻最多跑一次完整登出流程；只在本地仍有 token 时才调服务端接口。
let _loggingOut = false
async function logout() {
  if (_loggingOut) return
  _loggingOut = true
  try {
    if (localStorage.getItem('token')) {
      // 服务端吊销当前 token（#134）：best-effort，失败不抛、不阻塞本地清理
      try { await api.logout() } catch (_) {}
    }
  } finally {
    // 多账号：仅移除当前账号，其余账号保留；还有账号则自动切换到下一个
    const leaving = accountsStore.value.active
    const remaining = accountsStore.value.list.filter(a => a.username !== leaving)
    accountsStore.value.list = remaining
    if (remaining.length > 0) {
      accountsStore.value.active = remaining[0].username
      saveAccounts()
      applyActiveAccount()
      ElMessage.success('已退出「' + leaving + '」，自动切换到 ' + accountsStore.value.active)
    } else {
      accountsStore.value.active = ''
      saveAccounts()
      localStorage.removeItem('token')
      localStorage.removeItem('user')
      token.value = ''
      me.value = ''
    }
    tab.value = 'screen'
    setTimeout(() => { _loggingOut = false }, 800)
  }
}

// 我的订单页点击「查看物流轨迹」→ 跳到查件页并预填单号
function gotoTrack() {
  tab.value = 'track'
}

// 个人中心「我的工单」统计卡 → 工单已收进 AI 客服页，这里切过去并让其打开抽屉。
// 用自定义事件而不是改 tab：ChatView 挂载后需要再派发一次 open-tickets 才会拉出抽屉。
function gotoTickets() {
  tab.value = 'chat'
  nextTick(() => window.dispatchEvent(new Event('open-tickets')))
}

// 个人中心「我的订单」统计卡 → 跳到我的订单页
function gotoOrders() {
  tab.value = 'orders'
}

// 个人中心「未读通知」统计卡 → 跳到通知中心
function gotoNotify() {
  tab.value = 'notify'
}

// 通知中心的支付/退款通知 → 跳到 AI 对话，ChatView 会自动发出预置问题
function gotoRefund() {
  tab.value = 'chat'
}

onMounted(() => {
  tab.value = 'screen'
  refreshCaptcha()
  loadAccounts()
  window.addEventListener('auth:logout', logout)
  window.addEventListener('goto-track', gotoTrack)
  window.addEventListener('goto-tickets', gotoTickets)
  window.addEventListener('goto-orders', gotoOrders)
  window.addEventListener('goto-notify', gotoNotify)
  window.addEventListener('goto-refund', gotoRefund)
  // NotificationView 标记已读/全部已读成功后触发，立刻重拉未读数刷新侧栏角标
  window.addEventListener('app:refresh-unread', fetchUnread)
  fetchUnread()
  setInterval(fetchUnread, 30000)
})
</script>

<style>
:root {
  /* 高级感重做（可见提质）：更深更富层次的近黑藏蓝底 + 收紧的青→靛签名色 */
  --bg-0: #04060f;
  --bg-1: #0a0f1d;
  --bg-2: #0f1830;
  /* 可见的中性冷灰描边（替代原来几乎不可见的淡蓝描边） */
  --line: rgba(130, 165, 225, 0.18);
  --line-strong: rgba(130, 165, 225, 0.34);
  --accent-1: #38bdf8;       /* sky */
  --accent-2: #6366f1;       /* indigo（更高级，替代 pastel violet） */
  --accent-3: #22d3ee;       /* cyan */
  --text:   #e8eefc;
  --text-2: #9fb0d0;
  --text-3: #6b7c9e;
  --danger: #f87171;
  /* 表面层级：比原版更可辨，让卡片真正"浮"在夜景上 */
  --surface-1: rgba(255,255,255,0.045);
  --surface-2: rgba(255,255,255,0.07);
  --surface-3: rgba(255,255,255,0.11);
  --line-neutral: rgba(165, 190, 230, 0.15);
  --line-neutral-strong: rgba(165, 190, 230, 0.24);
  /* 暖色数据强调（锚定 B 背景琥珀光轨） */
  --accent-warm: #f59e0b;
  --warm-2: #fbbf24;
  --mono: ui-monospace, "SFMono-Regular", "JetBrains Mono", Consolas, monospace;
  /* 衬线标题字族：对应参考图 AURORA / LIVE FREIGHT DASHBOARD 的衬线大字标题质感 */
  --font-display: Georgia, "Times New Roman", "Songti SC", "STSong", "Source Han Serif SC", "Noto Serif SC", "SimSun", serif;
  /* 统一签名渐变 */
  --grad-signature: linear-gradient(120deg, #38bdf8 0%, #6366f1 100%);
  --grad-brand: linear-gradient(115deg, #eaf2ff 0%, #38bdf8 52%, #818cf8 100%);
}
* { box-sizing: border-box; }
html, body { margin: 0; padding: 0; }
body {
  font-family: -apple-system, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif;
  background: var(--bg-0);
  color: var(--text);
  overflow-x: hidden;
}

/* ============================== 登录页背景 ============================== */
.auth-page {
  position: relative;
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  background:
    radial-gradient(ellipse at top, #0c1230 0%, transparent 50%),
    radial-gradient(ellipse at bottom, #1a0e3a 0%, transparent 60%),
    radial-gradient(120% 120% at 50% 38%, transparent 55%, rgba(0,0,0,0.55) 100%),
    var(--bg-0);
  padding: 40px 16px;
}




/* ============================== 登录卡片 ============================== */
.auth-shell { position: relative; z-index: 1; width: 100%; max-width: 460px; text-align: center; }

.brand-top { margin-bottom: 30px; }
.brand-top h1 {
  font-family: var(--font-display);
  font-size: 30px; font-weight: 600; letter-spacing: 9px;
  margin: 14px 0 8px; text-indent: 4px;
  background: linear-gradient(180deg, #ffffff 0%, #dce9ff 48%, #9db4dc 100%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
  filter: drop-shadow(0 0 26px rgba(120,180,255,0.28));
}
.brand-top p {
  font-size: 11px; color: var(--text-3); letter-spacing: 7px; margin: 0; text-indent: 3px;
}
.brand-mark {
  width: 58px; height: 58px; margin: 0 auto; border-radius: 16px;
  display: grid; place-items: center;
  background: linear-gradient(140deg, rgba(40,70,130,0.55), rgba(14,22,44,0.75));
  border: 1px solid rgba(160,200,255,0.34);
  box-shadow: 0 0 30px rgba(56,189,248,0.24), inset 0 1px 0 rgba(255,255,255,0.18);
}
.brand-mark svg { width: 30px; height: 30px; color: #9fd6ff; filter: drop-shadow(0 0 8px rgba(56,189,248,0.65)); }

.cards-row {
  display: flex;
  justify-content: center;
}
/* 已改为单卡片居中布局，原双列网格废弃 */

.glass-card {
  position: relative;
  width: 100%;
  background: linear-gradient(160deg, rgba(26,38,64,0.82), rgba(11,17,34,0.78));
  backdrop-filter: blur(22px) saturate(120%);
  -webkit-backdrop-filter: blur(22px) saturate(120%);
  border: 1px solid rgba(150, 185, 235, 0.22);
  border-radius: 18px;
  padding: 42px 28px 28px;
  color: var(--text);
  text-align: center;
  box-shadow:
    0 26px 64px rgba(0,0,0,0.58),
    0 2px 0 rgba(255,255,255,0.07) inset,
    0 0 0 1px rgba(255,255,255,0.03),
    inset 0 1px 0 rgba(255,255,255,0.12);
  transition: transform .3s ease, box-shadow .3s ease, border-color .3s ease;
}
/* 角部 accent 微光：让卡片浮在夜景上，而非平贴 */
.glass-card::before {
  content: '';
  position: absolute; inset: 0;
  border-radius: 18px;
  background:
    radial-gradient(460px 240px at 14% -10%, rgba(56,189,248,0.20), transparent 60%),
    radial-gradient(420px 220px at 100% 0%, rgba(99,102,241,0.16), transparent 60%);
  pointer-events: none;
}
.glass-card:hover {
  transform: translateY(-6px);
  border-color: rgba(120, 200, 255, 0.5);
  box-shadow:
    0 40px 96px rgba(2,8,23,0.66),
    0 0 0 1px rgba(56,189,248,0.28),
    0 20px 60px rgba(56,189,248,0.18),
    inset 0 1px 0 rgba(255,255,255,0.16);
}

/* 顶部徽标：纯几何描边，替代原 emoji 菱形 */
.card-emblem {
  position: absolute;
  top: -26px; left: 50%; transform: translateX(-50%) rotate(45deg);
  width: 54px; height: 54px;
  display: grid; place-items: center;
  background: linear-gradient(140deg, rgba(38,66,124,0.85), rgba(12,20,40,0.9));
  border: 1px solid rgba(170,210,255,0.42);
  border-radius: 13px;
  box-shadow: 0 10px 30px rgba(2,8,23,0.7), 0 0 26px rgba(56,189,248,0.28), inset 0 1px 0 rgba(255,255,255,0.2);
}
.card-emblem svg {
  width: 26px; height: 26px; color: #a8dcff;
  transform: rotate(-45deg);
  filter: drop-shadow(0 0 7px rgba(56,189,248,0.7));
}

.glass-card h2 {
  font-size: 18px; font-weight: 600; letter-spacing: 3px;
  margin: 0 0 4px; color: #fff;
}
.card-sub { font-size: 12px; color: var(--text-2); margin: 0 0 18px; }

/* 输入框：深色透明背景 */
.glass-card .el-form-item { margin-bottom: 14px; }
.glass-card .el-input__wrapper {
  background: rgba(255,255,255,0.06) !important;
  box-shadow: inset 0 0 0 1px rgba(255,255,255,0.12) !important;
  border-radius: 8px !important;
  padding: 4px 11px;
}
.glass-card .el-input__wrapper.is-focus {
  box-shadow: inset 0 0 0 1px rgba(56,189,248,0.55), 0 0 0 3px rgba(56,189,248,0.15) !important;
}
.glass-card .el-input__inner { color: #fff !important; }
.glass-card .el-input__inner::placeholder { color: rgba(255,255,255,0.4); }
.glass-card .el-input__prefix .ip,
.glass-card .el-input__prefix-inner .ip {
  width: 15px; height: 15px; display: block;
  color: rgba(190,215,250,0.62);
}

/* 登录/注册卡片按钮：只控制宽高布局，hover/active 由下方统一按钮交互接管 */
.auth-shell .glass-card .primary-btn {
  width: 100%; height: 44px; margin-top: 4px; border-radius: 8px;
  font-size: 14px; letter-spacing: 4px; font-weight: 600;
}
.auth-shell .glass-card .primary-btn--alt { background: linear-gradient(90deg, #ec4899, #f43f5e) !important; box-shadow: 0 8px 20px rgba(236,72,153,0.35); }

.card-foot {
  margin-top: 16px; font-size: 13px; color: var(--text-2);
}
.card-foot a {
  color: var(--accent-1); text-decoration: none; cursor: pointer;
  margin-left: 4px;
}
.card-foot a:hover { color: #fff; }

/* 验证码：输入框 + 图片并排 */
.cap-row { display: flex; align-items: center; gap: 10px; width: 100%; }
.cap-row .el-input { flex: 1; }
.cap-img {
  flex: 0 0 auto; width: 118px; height: 40px; border-radius: 8px;
  border: 1px solid rgba(160, 200, 255, 0.28); cursor: pointer; object-fit: cover;
  background: rgba(15, 24, 48, 0.9);
  transition: border-color .2s ease, box-shadow .2s ease;
}
.cap-img:hover { border-color: rgba(120, 200, 255, 0.6); box-shadow: 0 0 12px rgba(56, 189, 248, 0.3); }
.cap-img--ph { display: grid; place-items: center; font-size: 11px; color: #6b7c9e; letter-spacing: 1px; }

.auth-footer {
  margin-top: 32px;
  font-size: 12px; color: var(--text-3); letter-spacing: 2px;
}

/* ============================== 系统主界面 ============================== */
.sys-shell {
  min-height: 100vh;
  position: relative;
  display: flex; flex-direction: column;
  background:
    radial-gradient(ellipse at top, #0c1230 0%, transparent 60%),
    radial-gradient(ellipse at bottom right, #1a0e3a 0%, transparent 60%),
    radial-gradient(130% 130% at 50% 30%, transparent 58%, rgba(0,0,0,0.5) 100%),
    var(--bg-0);
  color: var(--text);
}
.sys-grid {
  position: absolute; inset: 0; pointer-events: none; opacity: 0.6;
  background-image:
    linear-gradient(rgba(56,189,248,0.05) 1px, transparent 1px),
    linear-gradient(90deg, rgba(56,189,248,0.05) 1px, transparent 1px);
  background-size: 48px 48px;
  mask-image: radial-gradient(ellipse at top, black 0%, transparent 80%);
}

/* header */
.sys-header {
  position: relative; z-index: 3;
  height: 72px; flex: 0 0 auto;
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 28px;
  background: linear-gradient(180deg, rgba(7,11,24,0.94), rgba(8,12,26,0.55));
  backdrop-filter: blur(16px) saturate(130%);
  -webkit-backdrop-filter: blur(16px) saturate(130%);
  border-bottom: 1px solid rgba(150,185,235,0.14);
  box-shadow: 0 10px 40px rgba(0,0,0,0.45);
}
.sys-header::after {
  content: ''; position: absolute; left: 0; right: 0; bottom: -1px; height: 1px;
  background: linear-gradient(90deg, transparent, rgba(56,189,248,0.55) 38%, rgba(99,102,241,0.5) 62%, transparent);
  opacity: 0.7;
}
.sys-brand { display: flex; align-items: center; gap: 13px; flex: 0 0 auto; }
.sys-logo-icon {
  width: 34px; height: 34px; display: grid; place-items: center;
  background: linear-gradient(135deg, rgba(56,189,248,0.18), rgba(99,102,241,0.16));
  border: 1px solid rgba(160,200,255,0.30); border-radius: 9px;
  box-shadow: 0 0 18px rgba(56,189,248,0.22), inset 0 1px 0 rgba(255,255,255,0.16);
}
.sys-logo-icon span {
  width: 10px; height: 10px; border-radius: 2px; transform: rotate(45deg);
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2));
  box-shadow: 0 0 10px rgba(56,189,248,0.85);
}
.sys-logo {
  font-family: var(--font-display);
  font-size: 17px; font-weight: 600; color: #f2f6ff;
  letter-spacing: 5px;
  text-shadow: 0 0 20px rgba(140,190,255,0.28);
}
.sys-logo i { font-style: normal; color: var(--text-3); margin: 0 1px; }
.sys-logo span {
  background: linear-gradient(115deg, #ffffff 0%, #a9d8ff 48%, #9fb3ff 100%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
}

/* 顶部选项卡：参考图版式 —— 纯文字 + 激活下划线，无容器描边 */
.top-nav {
  display: flex; align-items: center; gap: 4px;
  margin: 0 20px; padding: 0;
  border: 0; background: none;
  overflow-x: auto; scrollbar-width: none;
}
.top-nav::-webkit-scrollbar { display: none; }
.top-nav button {
  position: relative;
  display: flex; align-items: center; gap: 6px;
  padding: 10px 16px 12px;
  font-size: 13.5px; font-family: inherit; letter-spacing: 1.4px;
  color: var(--text-2); cursor: pointer; white-space: nowrap;
  background: none; border: 0; border-radius: 8px 8px 0 0;
  transition: color .22s ease, background .22s ease;
}
.top-nav button:hover { color: #fff; background: rgba(120,190,255,0.06); }
.top-nav button.active { color: #fff; font-weight: 600; }
.top-nav button::after {
  content: ''; position: absolute; left: 50%; bottom: 2px;
  width: 0; height: 2px; border-radius: 2px;
  background: linear-gradient(90deg, rgba(56,189,248,0.95), rgba(99,102,241,0.95));
  transform: translateX(-50%); opacity: 0;
  transition: width .28s cubic-bezier(.34,1.2,.64,1), opacity .22s ease;
}
.top-nav button.active::after {
  width: calc(100% - 26px); opacity: 1;
  box-shadow: 0 0 12px rgba(56,189,248,0.75);
}
.top-nav button .label { letter-spacing: 1.4px; }

.sys-header-right { display: flex; align-items: center; gap: 18px; }

.sys-user {
  display: flex; align-items: center; gap: 8px;
  padding: 4px 12px 4px 4px; border-radius: 999px;
  background: rgba(255,255,255,0.04);
  border: 1px solid var(--line);
}
.avatar {
  width: 28px; height: 28px; border-radius: 50%;
  display: grid; place-items: center;
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2));
  color: #fff; font-weight: 700; font-size: 13px;
}
.sys-user .name { font-size: 13px; color: var(--text); }
.sys-user { cursor: pointer; }
.sys-user .caret { font-size: 10px; color: var(--text-2); margin-left: 2px; }
.el-dropdown-menu .el-dropdown-menu__item.is-active {
  color: var(--accent-1); font-weight: 600; position: relative;
}
.el-dropdown-menu .el-dropdown-menu__item.is-active::before {
  content: ''; position: absolute; left: 0; top: 6px; bottom: 6px; width: 3px;
  border-radius: 2px; background: var(--accent-1);
}
.el-dropdown-menu .acc-name { flex: 1; }
.el-dropdown-menu .acc-remove {
  margin-left: 6px; font-size: 12px; color: var(--text-2);
  cursor: pointer; opacity: .5; transition: color .15s, opacity .15s;
}
.el-dropdown-menu .acc-remove:hover { color: #f87171; opacity: 1; }

.logout-btn { color: var(--text-2) !important; }
.logout-btn:hover { color: #fff !important; }


/* body */
.sys-body {
  position: relative; z-index: 1;
  flex: 1 1 auto; display: flex; min-height: 0;
}

/* side */
.menu-badge {
  margin-left: 6px;
  min-width: 18px; height: 18px; padding: 0 5px;
  display: inline-flex; align-items: center; justify-content: center;
  font-size: 11px; font-weight: 700; line-height: 1;
  color: #fff; background: #f87171; border-radius: 999px;
  box-shadow: 0 0 0 3px rgba(248,113,113,0.18);
}

/* content */
.sys-content {
  flex: 1; padding: 22px 26px 24px;
  overflow: auto;
}

/* ============ 底部信息条（对齐参考图页脚：标语 · 能力标识 · 版权） ============ */
.sys-footer {
  position: relative; z-index: 2; flex: 0 0 auto;
  display: flex; align-items: center; justify-content: space-between;
  gap: 20px; padding: 13px 28px;
  background: linear-gradient(0deg, rgba(6,9,20,0.95), rgba(8,12,26,0.58));
  border-top: 1px solid rgba(150,185,235,0.13);
  backdrop-filter: blur(14px); -webkit-backdrop-filter: blur(14px);
  font-size: 11.5px; color: var(--text-3); letter-spacing: 1.4px;
}
.sys-footer::before {
  content: ''; position: absolute; left: 0; right: 0; top: -1px; height: 1px;
  background: linear-gradient(90deg, transparent, rgba(56,189,248,0.42) 40%, rgba(99,102,241,0.34) 62%, transparent);
  opacity: 0.65;
}
.footer-main, .footer-meta { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; }
.f-brand {
  font-family: var(--font-display);
  font-size: 12.5px; color: #cfe0ff; letter-spacing: 3px;
  text-shadow: 0 0 16px rgba(120,180,255,0.25);
}
.f-item { display: inline-flex; align-items: center; gap: 7px; white-space: nowrap; }
.f-ring {
  width: 13px; height: 13px; border-radius: 50%;
  border: 1px solid rgba(150,190,240,0.42);
  position: relative; flex: 0 0 auto;
}
.f-ring::after {
  content: ''; position: absolute; inset: 3.5px; border-radius: 50%;
  background: rgba(120,200,255,0.75);
  box-shadow: 0 0 7px rgba(56,189,248,0.85);
}
.f-bar { width: 1px; height: 12px; background: rgba(150,185,235,0.22); flex: 0 0 auto; }
.footer-meta { color: var(--text-3); font-variant-numeric: tabular-nums; }

@media (max-width: 1100px) {
  .sys-footer { flex-direction: column; gap: 8px; align-items: flex-start; }
}

/* 页面切换动画 */
.fade-slide-enter-active, .fade-slide-leave-active {
  transition: opacity .25s ease, transform .25s ease;
}
.fade-slide-enter-from { opacity: 0; transform: translateY(8px); }
.fade-slide-leave-to   { opacity: 0; transform: translateY(-8px); }

/* Element Plus 内部组件在深色环境里的细微调整 */
.sys-shell .el-card {
  background: linear-gradient(160deg, rgba(20,30,52,0.66), rgba(10,16,32,0.6)) !important;
  border: 1px solid var(--line-neutral) !important;
  border-radius: 14px !important;
  box-shadow: 0 16px 40px rgba(0,0,0,0.42), inset 0 1px 0 rgba(255,255,255,0.07) !important;
  backdrop-filter: blur(10px);
  -webkit-backdrop-filter: blur(10px);
}
.sys-shell .el-input__wrapper {
  background: rgba(255,255,255,0.05) !important;
  border: 1px solid var(--line) !important;
  color: var(--text) !important;
}
.sys-shell .el-button { border-radius: 8px; }
.sys-shell .el-table { background: transparent; color: var(--text); }
.sys-shell .el-table tr { background: transparent !important; }
.sys-shell .el-table th.el-table__cell {
  background: rgba(15,23,42,0.55) !important;
  color: var(--text-2) !important;
  border-bottom: 1px solid var(--line) !important;
}
.sys-shell .el-table td.el-table__cell {
  border-bottom: 1px solid rgba(56,189,248,0.06) !important;
  color: var(--text);
}

/* ============================================================
   ★ Element Plus 弹层暗色皮肤（全局）
   ------------------------------------------------------------
   问题：el-dialog / el-drawer / ElMessageBox 等挂在 body 上，
        不在 .sys-shell 内，拿不到上面的深色覆盖 → 弹出纯白卡片，
        与本站深色天空蓝主题严重割裂（用户反馈：支付运费弹窗配色不符）。
   方案：全局覆写弹层的背景/边框/文字/按钮，统一到主题变量。
        放最后声明，靠同权重 + 后写覆盖 .el-dialog 的组件默认样式。
   ============================================================ */

/* --- 遮罩：压暗并带一点主题色倾向 --- */
.el-overlay {
  background-color: rgba(2, 6, 18, 0.72) !important;
  backdrop-filter: blur(3px);
}

/* --- 弹窗主体 --- */
.el-dialog {
  background: linear-gradient(160deg, var(--bg-2) 0%, var(--bg-1) 100%) !important;
  border: 1px solid var(--line-strong) !important;
  border-radius: 14px !important;
  box-shadow:
    0 18px 50px rgba(0, 0, 0, 0.55),
    0 0 0 1px rgba(56, 189, 248, 0.06),
    0 0 32px rgba(56, 189, 248, 0.10) !important;
}
/* 顶部细高光，呼应登录页的极光风格 */
.el-dialog::before {
  content: '';
  display: block;
  height: 2px;
  margin: -1px -1px 0;
  border-radius: 14px 14px 0 0;
  background: linear-gradient(90deg,
    transparent 0%, var(--accent-1) 35%, var(--accent-2) 65%, transparent 100%);
  opacity: 0.85;
}
.el-dialog__title {
  color: var(--text) !important;
  font-weight: 700;
  letter-spacing: .3px;
}
.el-dialog__header {
  border-bottom: 1px solid var(--line) !important;
  margin-right: 0;
  padding-bottom: 14px;
}
.el-dialog__body {
  color: var(--text) !important;
  padding-top: 18px;
}
.el-dialog__body p { color: var(--text) !important; }
.el-dialog__close {
  color: var(--text-3) !important;
}
.el-dialog__close:hover { color: var(--accent-1) !important; }
.el-dialog__footer {
  border-top: 1px solid var(--line) !important;
  padding-top: 14px;
}

/* --- 弹窗内的默认按钮也要暗色化 --- */
.el-dialog .el-button {
  background: rgba(255, 255, 255, 0.05) !important;
  border-color: var(--line) !important;
  color: var(--text) !important;
}
.el-dialog .el-button:hover {
  border-color: var(--line-strong) !important;
  background: rgba(56, 189, 248, 0.12) !important;
  color: var(--accent-1) !important;
}
.el-dialog .el-button.is-disabled,
.el-dialog .el-button.is-disabled:hover {
  background: rgba(255, 255, 255, 0.02) !important;
  border-color: rgba(56, 189, 248, 0.10) !important;
  color: var(--text-3) !important;
}

/* --- MessageBox / Confirm（同样挂 body）--- */
.el-message-box {
  background: linear-gradient(160deg, var(--bg-2) 0%, var(--bg-1) 100%) !important;
  border: 1px solid var(--line-strong) !important;
  border-radius: 14px !important;
  box-shadow: 0 18px 50px rgba(0, 0, 0, 0.55), 0 0 32px rgba(56, 189, 248, 0.10) !important;
}
.el-message-box__title { color: var(--text) !important; }
.el-message-box__content { color: var(--text-2) !important; }
.el-message-box__header { border-bottom: 1px solid var(--line) !important; padding-bottom: 12px; }
.el-message-box__footer { border-top: 1px solid var(--line) !important; padding-top: 12px; }

/* --- 轻提示 ElMessage / ElNotification --- */
.el-message {
  background: var(--bg-2) !important;
  border: 1px solid var(--line-strong) !important;
  color: var(--text) !important;
  box-shadow: 0 10px 30px rgba(0, 0, 0, 0.5) !important;
}
.el-message .el-message__content { color: var(--text) !important; }
.el-message--success { border-color: rgba(52, 211, 153, 0.45) !important; }
.el-message--error   { border-color: rgba(248, 113, 113, 0.5) !important; }
.el-message--warning { border-color: rgba(251, 191, 36, 0.45) !important; }
.el-notification {
  background: var(--bg-2) !important;
  border: 1px solid var(--line-strong) !important;
  color: var(--text) !important;
}
.el-notification__title { color: var(--text) !important; }
.el-notification__content { color: var(--text-2) !important; }

/* 空状态插图：默认插图偏浅，深色底上压暗降饱和，避免整页最亮的一块是"没数据" */
.el-empty__image svg, .el-empty__image img { opacity: .42; filter: grayscale(1) brightness(.92); }
.el-empty__description p { color: var(--text-3) !important; letter-spacing: 1px; }

/* ============================================================
   el-tag 深色化（两端统一）
   ------------------------------------------------------------
   Element Plus 浅色型 tag 的底色取 --el-color-*-light-9（近白），
   深色页面上会变成一排刺眼的白色药丸。只在 tag 元素上覆写
   --el-tag-* 变量，不碰 EP 全局调色板，语义色仍然可辨。
   ============================================================ */
.el-tag:not(.el-tag--dark) {
  --el-tag-bg-color: rgba(255,255,255,0.07);
  --el-tag-border-color: rgba(160,195,240,0.26);
  --el-tag-text-color: #cfe0ff;
}
.el-tag--primary:not(.el-tag--dark) {
  --el-tag-bg-color: rgba(56,189,248,0.14);
  --el-tag-border-color: rgba(56,189,248,0.38);
  --el-tag-text-color: #9dd4ff;
}
.el-tag--success:not(.el-tag--dark) {
  --el-tag-bg-color: rgba(52,211,153,0.14);
  --el-tag-border-color: rgba(52,211,153,0.38);
  --el-tag-text-color: #6ee7b7;
}
.el-tag--warning:not(.el-tag--dark) {
  --el-tag-bg-color: rgba(245,158,11,0.14);
  --el-tag-border-color: rgba(245,158,11,0.38);
  --el-tag-text-color: #fbbf24;
}
.el-tag--danger:not(.el-tag--dark),
.el-tag--error:not(.el-tag--dark) {
  --el-tag-bg-color: rgba(248,113,113,0.14);
  --el-tag-border-color: rgba(248,113,113,0.38);
  --el-tag-text-color: #fca5a5;
}
.el-tag--info:not(.el-tag--dark) {
  --el-tag-bg-color: rgba(148,163,184,0.14);
  --el-tag-border-color: rgba(148,163,184,0.34);
  --el-tag-text-color: #cbd5e1;
}

/* --- 抽屉（运单详情等）--- */
.el-drawer {
  background: linear-gradient(180deg, var(--bg-1) 0%, var(--bg-0) 100%) !important;
  border-left: 1px solid var(--line-strong) !important;
}
.el-drawer__header { color: var(--text) !important; margin-bottom: 0 !important; padding: 18px 20px; border-bottom: 1px solid var(--line) !important; }
.el-drawer__body { color: var(--text) !important; }
/* 大屏下钻抽屉：内容自带内边距与头部，抽屉壳只负责底色与圆角 */
.bs-drawer .el-drawer__body { padding: 0 !important; }
.bs-drawer .el-drawer__header { display: none !important; }
.bs-drawer {
  background: linear-gradient(180deg, rgba(12,20,40,0.96) 0%, rgba(7,11,24,0.97) 100%) !important;
  border-left: 1px solid rgba(150,190,240,0.22) !important;
  box-shadow: -30px 0 80px rgba(0,0,0,0.55) !important;
}

/* --- 弹层内的表单控件 --- */
.el-dialog .el-input__wrapper,
.el-dialog .el-textarea__inner {
  background: rgba(255, 255, 255, 0.04) !important;
  box-shadow: 0 0 0 1px var(--line) inset !important;
}
.el-dialog .el-input__inner,
.el-dialog .el-textarea__inner { color: var(--text) !important; }
.el-dialog .el-input__inner::placeholder,
.el-dialog .el-textarea__inner::placeholder { color: var(--text-3) !important; }
.el-dialog .el-input__wrapper.is-focus,
.el-dialog .el-textarea__inner:focus {
  box-shadow: 0 0 0 1px var(--accent-1) inset !important;
}

/* ============================================================
   ★ 跨端统一「蓝色主按钮」动态交互样式（用户端全覆盖）
   ------------------------------------------------------------
   蓝色底主操作按钮清单：
     .primary-btn  查询 / 提交下单 / 保存修改（订单抽屉·个人中心）/ 登录
     .ops-btn      我的订单「刷新」/ 通知中心「刷新」
     .new-btn      会话栏「新会话」
     .send-btn     对话区「发送」/ 转人工「提交工单」
     .el-button--primary / .is-primary   Element Plus 原生 primary

   交互规格：
     hover   → 适度放大 scale(1.07) + 上浮 2px + 亮度提升 + 蓝紫外发光
     active  → 按下瞬间 scale(0.92)，松手按回弹曲线即时弹回
     focus   → 不改变尺寸（★卡在小状态的根源修复，见下）
     loading → 双层蓝紫光圈持续扩散脉冲，尺寸保持不变

   ★ 历史 Bug 修复说明：
     旧版把 `:focus` 与 `:active` 合并成同一条 scale(0.94) 规则。
     浏览器中鼠标点击后 `:focus` 会一直保持，且它与 `:hover` 同特异性
     (0,2,0) 却写在 hover 规则之后 → 一点击，按钮就永久卡在"变小"状态，
     必须点页面别处触发重绘才恢复。现改为 `:focus:not(:hover)` 精准复位，
     既保证 hover 放大不被覆盖，又保证移开鼠标立刻恢复原尺寸。
   ============================================================ */
.el-button--primary,
.el-button.is-primary,
.primary-btn,
.ops-btn,
.new-btn,
.send-btn {
  background: linear-gradient(120deg, #38bdf8, #6366f1) !important;
  border: 1px solid rgba(56, 189, 248, 0.5) !important;
  color: #fff !important;
  font-weight: 600;
  letter-spacing: 2px;
  border-radius: 8px !important;
  box-shadow: 0 4px 14px rgba(56, 189, 248, 0.28);
  /* 回弹曲线：松手后带轻微过冲的即时回弹 */
  transition: transform .22s cubic-bezier(.34, 1.56, .64, 1),
              box-shadow .25s ease,
              filter .25s ease,
              letter-spacing .25s ease !important;
  will-change: transform;
}
/* 刷新按钮：小尺寸但需要字间距空间，单独给足内边距 */
.ops-btn,
.el-button.ops-btn { padding: 6px 16px !important; }

/* ── hover：适度放大 + 上浮 + 变亮 + 蓝紫外发光 ── */
.el-button--primary:hover,
.el-button.is-primary:hover,
.primary-btn:hover,
.ops-btn:hover,
.new-btn:hover,
.send-btn:hover {
  filter: brightness(1.1) saturate(1.06);
  box-shadow: 0 8px 22px rgba(139, 122, 246, 0.42);
  letter-spacing: 2.6px;
  transform: translateY(-2px) scale(1.07);
  color: #fff !important;
}

/* ── active：仅按下瞬间缩小，几乎零延迟；松手由 transition 回弹 ── */
.el-button--primary:active,
.el-button.is-primary:active,
.primary-btn:active,
.ops-btn:active,
.new-btn:active,
.send-btn:active {
  transform: scale(0.92);
  filter: brightness(0.94);
  box-shadow: 0 2px 8px rgba(56, 189, 248, 0.35) inset;
  transition-duration: .06s;
}

/* ── ★ focus 复位：只在「已聚焦但鼠标不在按钮上」时归零 ──
   这样 hover 放大不会被 focus 覆盖，而点击后移开鼠标能立刻恢复原尺寸，
   从根上消除"卡在小状态、要点别处才回弹"。 */
.el-button--primary:focus:not(:hover),
.el-button.is-primary:focus:not(:hover),
.primary-btn:focus:not(:hover),
.ops-btn:focus:not(:hover),
.new-btn:focus:not(:hover),
.send-btn:focus:not(:hover) {
  transform: none;
  filter: none;
  box-shadow: 0 4px 14px rgba(56, 189, 248, 0.28);
}
/* 键盘 Tab 导航时保留可见焦点环（无障碍），鼠标点击不显示 */
.el-button--primary:focus-visible,
.el-button.is-primary:focus-visible,
.primary-btn:focus-visible,
.ops-btn:focus-visible,
.new-btn:focus-visible,
.send-btn:focus-visible {
  outline: 2px solid rgba(56, 189, 248, 0.9);
  outline-offset: 3px;
}

/* 登录卡片内按钮：宽度布局 + 沿用统一动效 */
.auth-shell .glass-card .primary-btn {
  width: 100%; height: 44px; margin-top: 4px;
  letter-spacing: 4px !important;
  font-size: 14px; font-weight: 600;
}
/* 登录按钮 hover 只需轻微上浮，不做 1.15 放大（避免撑破卡片） */
.auth-shell .glass-card .primary-btn:hover {
  transform: translateY(-2px) scale(1.02);
  box-shadow: 0 14px 34px rgba(56, 189, 248, 0.5) !important;
}
/* 登录按钮 focus 同样不缩放 */
.auth-shell .glass-card .primary-btn:focus,
.auth-shell .glass-card .primary-btn:focus:not(:hover) {
  transform: none;
}

.el-button {
  transition: transform .22s cubic-bezier(.34, 1.56, .64, 1),
              background-color .25s ease,
              border-color .25s ease,
              color .25s ease,
              box-shadow .25s ease,
              filter .25s ease !important;
}
/* 非蓝色主按钮（取消/关闭等）：只做轻微缩放，不套蓝紫渐变 */
.el-button:not(.el-button--primary):not(.is-primary):not(.primary-btn):not(.ops-btn):not(.new-btn):not(.send-btn):hover {
  filter: brightness(1.08);
  transform: translateY(-1px) scale(1.05);
}
.el-button:not(.el-button--primary):not(.is-primary):not(.primary-btn):not(.ops-btn):not(.new-btn):not(.send-btn):active {
  transform: scale(0.94);
  transition-duration: .06s;
}
.el-button.is-text,
.el-button--text,
.link-btn,
.logout-btn {
  transition: transform .22s cubic-bezier(.34, 1.56, .64, 1),
              letter-spacing .2s ease,
              color .2s ease,
              box-shadow .25s ease,
              background-color .25s ease,
              filter .25s ease !important;
}
.el-button.is-text:hover,
.el-button--text:hover,
.link-btn:hover,
.logout-btn:hover {
  letter-spacing: 1.5px;
  transform: translateY(-1px);
}
.el-button.is-text:active,
.el-button--text:active,
.link-btn:active,
.logout-btn:active {
  transform: scale(0.94);
  transition-duration: .06s;
}

/* ── loading：双层蓝紫光圈持续扩散脉冲（宽度由内向外扩散两层） ── */
.el-button--primary.is-loading,
.el-button.is-primary.is-loading,
.primary-btn.is-loading,
.ops-btn.is-loading,
.new-btn.is-loading,
.send-btn.is-loading {
  /* loading 期间锁定尺寸，避免与 hover/active 的 transform 打架 */
  transform: none !important;
  filter: none !important;
  opacity: 1 !important;
  cursor: progress;
  pointer-events: none;
  animation: btnPulse 1.2s cubic-bezier(.4, 0, .6, 1) infinite !important;
}
@keyframes btnPulse {
  0% {
    box-shadow: 0 0 0 0 rgba(56, 189, 248, 0.65),
                0 0 0 0 rgba(167, 139, 250, 0.5),
                0 4px 14px rgba(56, 189, 248, 0.28);
  }
  70% {
    box-shadow: 0 0 0 16px rgba(56, 189, 248, 0),
                0 0 0 30px rgba(167, 139, 250, 0),
                0 4px 14px rgba(56, 189, 248, 0.28);
  }
  100% {
    box-shadow: 0 0 0 0 rgba(56, 189, 248, 0),
                0 0 0 0 rgba(167, 139, 250, 0),
                0 4px 14px rgba(56, 189, 248, 0.28);
  }
}
/* 加载中时图标持续旋转，明确"在动"而非卡死 */
.is-loading .ops-btn__icon { animation: spin .9s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }

/* 刷新按钮图标：hover 旋转 180° */
.ops-btn__icon {
  display: inline-block;
  margin-right: 4px;
  transition: transform .45s ease;
}
.ops-btn:hover .ops-btn__icon { transform: rotate(180deg); }

/* disabled：彻底静止，不参与任何缩放/脉冲动画 */
.el-button.is-disabled,
.el-button[disabled],
.primary-btn.is-disabled,
.primary-btn[disabled] {
  filter: grayscale(0.45);
  opacity: 0.5;
  cursor: not-allowed;
  transform: none !important;
  animation: none !important;
}
</style>
