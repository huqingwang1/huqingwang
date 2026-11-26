<template>
  <div class="auth-page">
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
        <h1>物流管理平台</h1>
        <p>管理控制台 · 运营总览</p>
      </div>

      <section class="glass-card">
        <div class="card-emblem" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <path d="M12 3.6l6.6 3.8v8.2L12 19.4 5.4 15.6V7.4z" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round" />
            <circle cx="12" cy="11.4" r="2.1" stroke="currentColor" stroke-width="1.1" />
          </svg>
        </div>
        <h2>管理端登录</h2>
        <p class="card-sub">管理端独立登录 · 仅管理员角色可进入</p>

        <el-form ref="loginRef" :model="form" :rules="rules" label-position="top" @submit.prevent>
          <el-form-item prop="username">
            <el-input v-model="form.username" placeholder="请输入管理员账号" size="large">
              <template #prefix>
                <svg class="ip" viewBox="0 0 24 24" fill="none">
                  <circle cx="12" cy="8.6" r="3.4" stroke="currentColor" stroke-width="1.4" />
                  <path d="M5.6 19c.7-3.3 3.4-5.2 6.4-5.2s5.7 1.9 6.4 5.2" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
                </svg>
              </template>
            </el-input>
          </el-form-item>

          <el-form-item prop="password">
            <el-input v-model="form.password" type="password" show-password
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
              <el-input v-model="form.captchaCode" placeholder="验证码" size="large" maxlength="6"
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

          <el-button class="primary-btn" :loading="loading" @click="doLogin">
            {{ loading ? '登录中…' : '进入管理端' }}
          </el-button>

          <div class="card-foot">
            这是管理端入口，与用户端账户体系隔离。
          </div>
        </el-form>
      </section>

      <div class="auth-footer">© 2026 物流 · AI 智能客服 · 管理控制台</div>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api'
import { setAdminSession } from '../auth'
import AtmosBg from '../components/AtmosBg.vue'

const router = useRouter()
const route = useRoute()
const loginRef = ref(null)
const loading = ref(false)
const form = ref({ username: '', password: '', captchaCode: '' })

// ── 图形验证码 ──
const captchaId = ref('')
const captchaImg = ref('')
async function refreshCaptcha() {
  try {
    const r = await adminApi.captcha()
    captchaId.value = (r && r.data && r.data.id) || ''
    captchaImg.value = (r && r.data && r.data.image) || ''
  } catch (_) {
    captchaId.value = ''
    captchaImg.value = ''
  }
}
onMounted(refreshCaptcha)

const rules = {
  username: [{ required: true, message: '请输入管理员账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
  // 取图失败时不阻塞提交（服务端仍会校验）
  captchaCode: [{ validator: (_r, v, cb) => {
    if (!captchaImg.value) return cb()
    if (!v || !v.trim()) return cb(new Error('请输入验证码'))
    cb()
  }, trigger: 'blur' }]
}

async function doLogin() {
  try { await loginRef.value.validate() } catch { return }
  loading.value = true
  try {
    const r = await adminApi.adminLogin(form.value.username.trim(), form.value.password, captchaId.value, form.value.captchaCode)
    setAdminSession(r.data, form.value.username.trim())
    ElMessage.success('登录成功')
    const redirect = route.query.redirect || '/dashboard'
    router.replace(redirect)
  } catch (e) {
    const msg = e.response?.data?.message || e.message || '登录失败'
    ElMessage.error(msg)
    // 验证码一次性，失败后必须换一张
    await refreshCaptcha()
    form.value.captchaCode = ''
  } finally {
    loading.value = false
  }
}

</script>

<style scoped>
.auth-page { position: relative; min-height: 100vh; display: flex; align-items: center; justify-content: center; overflow: hidden;
  background: radial-gradient(ellipse at top, #0c1230 0%, transparent 50%), radial-gradient(ellipse at bottom, #1a0e3a 0%, transparent 60%), var(--bg-0);
  padding: 40px 16px; }
/* B 沉浸氛围版动态背景由 AtmosBg 组件提供，原 aurora/grid/stars 已移除 */
.auth-shell { position: relative; z-index: 1; width: 100%; max-width: 460px; text-align: center; }
.brand-top { margin-bottom: 30px; }
.brand-top h1 {
  font-family: var(--font-display);
  font-size: 30px; font-weight: 600; letter-spacing: 9px; margin: 14px 0 8px; text-indent: 4px;
  background: linear-gradient(180deg, #ffffff 0%, #dce9ff 48%, #9db4dc 100%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
  filter: drop-shadow(0 0 26px rgba(120,180,255,0.28)); }
.brand-top p { font-size: 11px; color: var(--text-3); letter-spacing: 7px; margin: 0; text-indent: 3px; }
.brand-mark { width: 58px; height: 58px; margin: 0 auto; border-radius: 16px; display: grid; place-items: center;
  background: linear-gradient(140deg, rgba(40,70,130,0.55), rgba(14,22,44,0.75));
  border: 1px solid rgba(160,200,255,0.34);
  box-shadow: 0 0 30px rgba(56,189,248,0.24), inset 0 1px 0 rgba(255,255,255,0.18); }
.brand-mark svg { width: 30px; height: 30px; color: #9fd6ff; filter: drop-shadow(0 0 8px rgba(56,189,248,0.65)); }
.glass-card { position: relative; background: linear-gradient(160deg, rgba(26,38,64,0.82), rgba(11,17,34,0.78)); backdrop-filter: blur(22px) saturate(120%); -webkit-backdrop-filter: blur(22px) saturate(120%);
  border: 1px solid rgba(150,185,235,0.22); border-radius: 18px; padding: 36px 28px 28px; color: var(--text); text-align: center;
  box-shadow: 0 26px 64px rgba(0,0,0,0.58), 0 2px 0 rgba(255,255,255,0.07) inset, 0 0 0 1px rgba(255,255,255,0.03), inset 0 1px 0 rgba(255,255,255,0.12);
  transition: transform .3s ease, box-shadow .3s ease, border-color .3s ease; }
.glass-card::before { content: ''; position: absolute; inset: 0; border-radius: 18px; pointer-events: none;
  background: radial-gradient(460px 240px at 14% -10%, rgba(56,189,248,0.20), transparent 60%), radial-gradient(420px 220px at 100% 0%, rgba(99,102,241,0.16), transparent 60%); }
.glass-card:hover { transform: translateY(-6px); border-color: rgba(120,200,255,0.5);
  box-shadow: 0 40px 96px rgba(2,8,23,0.66), 0 0 0 1px rgba(56,189,248,0.28), 0 20px 60px rgba(56,189,248,0.18), inset 0 1px 0 rgba(255,255,255,0.16); }
.card-emblem { width: 54px; height: 54px; margin: -64px auto 18px; display: grid; place-items: center;
  background: linear-gradient(140deg, rgba(38,66,124,0.85), rgba(12,20,40,0.9));
  border: 1px solid rgba(170,210,255,0.42); transform: rotate(45deg); border-radius: 13px;
  box-shadow: 0 10px 30px rgba(2,8,23,0.7), 0 0 26px rgba(56,189,248,0.28), inset 0 1px 0 rgba(255,255,255,0.2); }
.card-emblem svg { width: 26px; height: 26px; color: #a8dcff; transform: rotate(-45deg);
  filter: drop-shadow(0 0 7px rgba(56,189,248,0.7)); }
.glass-card .el-input__prefix .ip, .glass-card .el-input__prefix-inner .ip {
  width: 15px; height: 15px; display: block; color: rgba(190,215,250,0.62); }
.glass-card h2 { font-size: 18px; font-weight: 600; letter-spacing: 3px; margin: 0 0 4px; color: #fff; }
.card-sub { font-size: 12px; color: var(--text-2); margin: 0 0 18px; }
.glass-card .el-form-item { margin-bottom: 14px; }
.glass-card .el-input__wrapper { background: rgba(255,255,255,0.06) !important; box-shadow: inset 0 0 0 1px rgba(255,255,255,0.12) !important; border-radius: 8px !important; padding: 4px 11px; }
.glass-card .el-input__wrapper.is-focus { box-shadow: inset 0 0 0 1px rgba(56,189,248,0.55), 0 0 0 3px rgba(56,189,248,0.15) !important; }
.glass-card .el-input__inner { color: #fff !important; }
.glass-card .el-input__inner::placeholder { color: rgba(255,255,255,0.4); }
.primary-btn { width: 100%; height: 44px; border-radius: 8px; font-size: 14px; letter-spacing: 4px; font-weight: 600;
  background: linear-gradient(120deg, #38bdf8, #6366f1) !important; border: 1px solid rgba(56,189,248,0.5) !important; color: #fff !important;
  box-shadow: 0 8px 20px rgba(56,189,248,0.38); transition: transform .2s ease, box-shadow .2s ease, filter .2s ease; }
.primary-btn:hover { transform: translateY(-2px); filter: brightness(1.1); box-shadow: 0 14px 34px rgba(56,189,248,0.55) !important; }
.card-foot { margin-top: 16px; font-size: 12px; color: var(--text-2); line-height: 1.8; }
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
.card-foot a { color: var(--accent-1); text-decoration: none; cursor: pointer; }
.card-foot a:hover { color: #fff; }
.auth-footer { margin-top: 32px; font-size: 12px; color: var(--text-3); letter-spacing: 2px; }
</style>
