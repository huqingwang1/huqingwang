import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import App from './App.vue'

/* ============================================================
   白屏自愈：动态 import chunk 加载失败 / Vue 挂载失败时，
   显示一个明确的报错弹层 + 「重新加载」按钮 + N 秒自动重试倒计时。
   弹层用纯 DOM 注入，不依赖 Vue / Element 是否已挂载。
   失败的资源 URL 会显示在弹层里，便于排查是哪个文件没拉到。
   ============================================================ */
const RETRY_SECONDS = 5 // 自动重试倒计时秒数，可调

function isChunkError(err) {
  const m = (err && (err.message || String(err))) || ''
  return /Loading (CSS|JS)? chunk .* failed/i.test(m) ||
         m.includes('Failed to fetch dynamically imported module') ||
         m.includes('Importing a module script failed')
}

// 从错误对象 / 事件里尽量提取出失败的脚本或样式 URL
function extractFailedUrl(err, ev) {
  try {
    if (ev && ev.target && (ev.target.tagName === 'SCRIPT' || ev.target.tagName === 'LINK')) {
      const u = ev.target.src || ev.target.href
      if (u) return u
    }
  } catch (e) {}
  const m = (err && (err.message || String(err))) || ''
  const m2 = (err && err.reason && (err.reason.message || String(err.reason))) || ''
  const full = m + ' ' + m2
  const urls = full.match(/https?:\/\/[^\s'"]+\.(?:js|css)/g)
  if (urls && urls.length) return urls[urls.length - 1]
  const u2 = full.match(/\(([^)]+\.(?:js|css))\)/)
  if (u2) return u2[1]
  return null
}

function truncateUrl(u, n = 80) {
  if (!u) return ''
  return u.length > n ? u.slice(0, n) + '…' : u
}

let _overlayShown = false
function showFatalOverlay(msg, url) {
  if (_overlayShown) return
  _overlayShown = true
  try { sessionStorage.removeItem('__chunk_reload') } catch (e) {}
  const urlLine = url
    ? `<div style="font-size:12px;line-height:1.6;color:#f87171;margin-bottom:18px;word-break:break-all;">失败资源：<br/>${truncateUrl(url, 80)}</div>`
    : ''
  const box = document.createElement('div')
  box.id = '__app_load_error'
  box.innerHTML = `
    <div style="position:fixed;inset:0;z-index:2147483647;display:flex;
      align-items:center;justify-content:center;
      background:rgba(15,23,42,0.82);backdrop-filter:blur(4px);
      font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'PingFang SC','Microsoft YaHei',sans-serif;">
      <div style="max-width:440px;width:88%;padding:28px 26px;border-radius:14px;
        background:#0f172a;color:#e2e8f0;box-shadow:0 20px 60px rgba(0,0,0,0.5);
        border:1px solid rgba(56,189,248,0.35);text-align:center;">
        <div style="font-size:34px;line-height:1;margin-bottom:14px;">⚠️</div>
        <div style="font-size:17px;font-weight:600;margin-bottom:8px;color:#f8fafc;">页面加载失败</div>
        <div style="font-size:13px;line-height:1.7;color:#94a3b8;margin-bottom:14px;">
          ${msg}<br/>通常是浏览器缓存了旧资源，或网络不稳定导致脚本未拉取完整。
        </div>
        ${urlLine}
        <button id="__app_reload_btn"
          style="cursor:pointer;font-size:15px;font-weight:600;letter-spacing:1px;
            padding:9px 28px;border:none;border-radius:9px;color:#fff;
            background:linear-gradient(120deg,#38bdf8,#a78bfa);
            box-shadow:0 6px 18px rgba(56,189,248,0.35);transition:transform .15s ease,filter .2s ease;">
          ${RETRY_SECONDS} 秒后自动重试
        </button>
        <div style="margin-top:12px;font-size:12px;color:#64748b;">或点击按钮立即重试</div>
      </div>
    </div>`
  document.body.appendChild(box)
  const btn = document.getElementById('__app_reload_btn')
  let timer = null
  const reload = () => {
    if (timer) { clearInterval(timer); timer = null }
    location.reload()
  }
  if (btn) {
    btn.addEventListener('click', reload)
    btn.addEventListener('mouseenter', () => { btn.style.filter = 'brightness(1.08)' })
    btn.addEventListener('mouseleave', () => { btn.style.filter = 'none' })
  }
  // N 秒倒计时，到点自动重试
  let left = RETRY_SECONDS
  timer = setInterval(() => {
    left -= 1
    if (left <= 0) { reload(); return }
    if (btn) btn.textContent = `${left} 秒后自动重试`
  }, 1000)
}

function onLoadError(err, ev) {
  if (isChunkError(err)) showFatalOverlay('部分脚本（JS/CSS）加载失败。', extractFailedUrl(err, ev))
}
window.addEventListener('error', (e) => {
  if (e && e.target && (e.target.tagName === 'SCRIPT' || e.target.tagName === 'LINK')) {
    const u = e.target.src || e.target.href
    showFatalOverlay('部分脚本（JS/CSS）加载失败。', u || null)
    return
  }
  if (isChunkError(e.message || e.error)) onLoadError(e.message || e.error, e)
}, true)
window.addEventListener('unhandledrejection', (e) => {
  if (isChunkError(e.reason)) onLoadError(e.reason, e)
})

// 挂载看门狗：10 秒内 #app 仍为空，说明 Vue 根本没渲染成功，弹层兜底
setTimeout(() => {
  const root = document.getElementById('app')
  if (root && root.childElementCount === 0 && !_overlayShown) {
    showFatalOverlay('页面未能完成初始化。', null)
  }
}, 10000)

/* ============================================================
   全局深色主题修正（必须放在 createApp 之前、EP CSS 之后）
   ------------------------------------------------------------
   背景：Element Plus 2.14 的 .el-input__wrapper 用的是【长属性】
     background-color: var(--el-input-bg-color, var(--el-fill-color-blank));
   而 --el-fill-color-blank 属于浅色调色板，默认就是纯白 #fff。
   于是深色页面里的输入框会是一片刺眼的白底 + 深色文字。

   为什么以前改不动：
     局部 scoped 样式写的是 background（简属性）+ !important，
     但 EP 那条是 background-color（长属性），层叠时简属性的
     background-color 分量与长属性 background-color 竞争，
     加上 !important 后行为不稳定 → 白底依旧。

   正解：直接覆盖 EP 的 CSS 变量。变量会继承到所有子组件，
     包括 el-input-number / el-select / el-date-picker 等内部输入框，
     一处改动全局生效，不必在每个 .vue 里重复写 !important。
   ============================================================ */
;(function applyDarkInputTheme() {
  const dark = {
    '--el-input-bg-color': 'rgba(255,255,255,0.04)',
    '--el-fill-color-blank': 'rgba(255,255,255,0.04)',
    '--el-fill-color-light': 'rgba(255,255,255,0.06)',
    '--el-input-border-color': 'rgba(255,255,255,0.14)',
    '--el-input-hover-border-color': 'rgba(255,255,255,0.24)',
    '--el-input-focus-border-color': 'rgba(56,189,248,0.65)',
    '--el-input-text-color': '#ffffff',
    '--el-input-placeholder-color': 'rgba(255,255,255,0.42)',
    '--el-disabled-bg-color': 'rgba(255,255,255,0.03)',
    '--el-disabled-text-color': 'rgba(255,255,255,0.32)',
    '--el-disabled-border-color': 'rgba(255,255,255,0.10)',
    // 数字输入框的增减按钮 / textarea 同源，一并改
    '--el-textarea-bg-color': 'rgba(255,255,255,0.04)',
    '--el-textarea-border-color': 'rgba(255,255,255,0.14)',
    '--el-textarea-hover-border-color': 'rgba(255,255,255,0.24)',
    '--el-textarea-focus-border-color': 'rgba(56,189,248,0.65)',
    '--el-textarea-text-color': '#ffffff',
    '--el-textarea-internal-bg-color': 'rgba(255,255,255,0.03)',
  }
  const apply = (el) => {
    for (const [k, v] of Object.entries(dark)) el.style.setProperty(k, v)
  }
  // <html> 兜底
  apply(document.documentElement)
  // EP 挂载后把变量搬到 body 上，覆盖 EP 自身在 body/html 上写的变量
  const app = createApp(App).use(ElementPlus)
  apply(document.body)
  requestAnimationFrame(() => apply(document.body))
  window.addEventListener('DOMContentLoaded', () => apply(document.body))
  app.mount('#app')
  apply(document.body)
})()
