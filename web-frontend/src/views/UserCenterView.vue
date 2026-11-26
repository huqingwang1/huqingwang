<template>
  <div class="uc">
    <div class="grid">
      <!-- 资料卡 -->
      <section class="card profile">
        <div class="card-head">
          <div class="card-title">个人资料</div>
          <div class="card-sub">账号信息一览</div>
        </div>
        <div class="profile-body">
          <div class="big-avatar">{{ (me.username || 'U').charAt(0).toUpperCase() }}</div>
          <div class="profile-meta">
            <div class="pm-row"><span class="pm-k">用户名</span><span class="pm-v">{{ me.username }}</span></div>
            <div class="pm-row"><span class="pm-k">角色</span>
              <span class="pm-v">
                <el-tag v-for="r in roleList" :key="r" size="small" effect="dark" round
                        :type="r === 'ADMIN' ? 'warning' : (r === 'AGENT' ? 'danger' : 'info')"
                        class="role-tag">{{ r }}</el-tag>
              </span>
            </div>
            <div class="pm-row"><span class="pm-k">手机号</span><span class="pm-v">{{ me.phone || '—' }}</span></div>
          </div>
        </div>

        <!-- 聚合统计 -->
        <div class="stats">
          <div class="stat stat-click" @click="gotoOrders">
            <div class="stat-n">{{ stats.orders }}</div>
            <div class="stat-l">我的订单 ›</div>
          </div>
          <div class="stat stat-click" @click="gotoTickets">
            <div class="stat-n">{{ stats.tickets }}</div>
            <div class="stat-l">我的工单 ›</div>
          </div>
          <div class="stat stat-click" @click="gotoNotifications">
            <div class="stat-n" :class="{ hot: stats.unread > 0 }">{{ stats.unread }}</div>
            <div class="stat-l">未读通知 ›</div>
          </div>
        </div>
      </section>

      <!-- 安全设置 -->
      <section class="card security">
        <div class="card-head">
          <div class="card-title">账号安全</div>
          <div class="card-sub">修改手机号 / 登录密码</div>
        </div>

        <el-form :model="form" label-position="top" class="sec-form">
          <el-form-item label="新手机号">
            <el-input v-model="form.phone" placeholder="1 开头，11 位" size="large" />
          </el-form-item>
          <el-form-item label="原密码（改密时必填）">
            <el-input v-model="form.oldPassword" type="password" show-password size="large" placeholder="不改密码可留空" />
          </el-form-item>
          <el-form-item label="新密码（8-64 位，含大小写/数字/符号至少 3 类）">
            <el-input v-model="form.newPassword" type="password" show-password size="large" placeholder="不改密码可留空" />
          </el-form-item>
          <div class="sec-actions">
            <el-button class="primary-btn save-btn" :loading="saving" @click="save">
              <span v-if="!saving" class="save-btn__icon">✓</span>
              {{ saving ? '保存中…' : '保 存 修 改' }}
            </el-button>
          </div>
        </el-form>
      </section>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const me = ref({ username: '', phone: '', roles: '' })
const stats = ref({ orders: 0, tickets: 0, unread: 0 })
const saving = ref(false)
const form = reactive({ phone: '', oldPassword: '', newPassword: '' })

const roleList = computed(() => {
  const r = me.value.roles
  if (!r) return []
  return Array.isArray(r) ? r : String(r).split(',')
})

async function loadMe() {
  try {
    const r = await api.me()
    me.value = r.data || me.value
  } catch (e) {
    ElMessage.error('获取资料失败：' + (e.response?.data?.message || e.message))
  }
}

async function loadStats() {
  try {
    const r = await api.myStats()
    if (r.data) stats.value = { orders: r.data.orders || 0, tickets: r.data.tickets || 0, unread: r.data.unread || 0 }
  } catch (_) {}
}

async function save() {
  // 至少改一项
  if (!form.phone.trim() && !form.newPassword.trim()) {
    ElMessage.warning('请填写要修改的手机号或密码')
    return
  }
  // 改密必须有原密码
  if (form.newPassword.trim() && !form.oldPassword.trim()) {
    ElMessage.warning('修改密码需先填写原密码')
    return
  }
  if (form.newPassword.trim()) {
    const v = form.newPassword.trim()
    if (v.length < 8 || v.length > 64) {
      ElMessage.warning('密码长度需 8-64 位')
      return
    }
    let kinds = 0
    if (/[a-z]/.test(v)) kinds++
    if (/[A-Z]/.test(v)) kinds++
    if (/\d/.test(v)) kinds++
    if (/[^a-zA-Z0-9]/.test(v)) kinds++
    if (kinds < 3) {
      ElMessage.warning('密码需含大小写字母、数字、特殊符号中至少 3 类')
      return
    }
    const weak = ['password','123456','12345678','123456789','qwerty','abc123','password1','111111','000000','admin123','root123','letmein','iloveyou','admin','welcome','passw0rd','qwerty123']
    if (weak.includes(v.toLowerCase())) {
      ElMessage.warning('该密码过于常见，请更换')
      return
    }
  }
  saving.value = true
  try {
    const payload = {}
    if (form.phone.trim()) payload.phone = form.phone.trim()
    if (form.oldPassword.trim()) payload.oldPassword = form.oldPassword.trim()
    if (form.newPassword.trim()) payload.newPassword = form.newPassword.trim()
    const r = await api.updateMe(payload)
    me.value = r.data || me.value
    if (r.data && r.data.phone) form.phone = ''
    form.oldPassword = ''
    form.newPassword = ''
    ElMessage.success('修改成功')
    await loadStats()
  } catch (e) {
    ElMessage.error('修改失败：' + (e.response?.data?.message || e.message))
  } finally {
    saving.value = false
  }
}

onMounted(() => { loadMe(); loadStats() })

// 点击「我的工单」统计卡 → 跳转到我的工单页（App.vue 监听该事件切换 tab）
function gotoTickets() {
  window.dispatchEvent(new Event('goto-tickets'))
}

// 点击「我的订单」统计卡 → 跳转到我的订单页
function gotoOrders() {
  window.dispatchEvent(new Event('goto-orders'))
}

// 点击「未读通知」统计卡 → 跳转到通知中心
function gotoNotifications() {
  window.dispatchEvent(new Event('goto-notify'))
}
</script>

<style scoped>
.uc { padding: 4px; }
.grid { display: grid; grid-template-columns: 1fr 1fr; gap: 20px; }
@media (max-width: 900px) { .grid { grid-template-columns: 1fr; } }

.card {
  background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
  border: 1px solid rgba(56,189,248,0.15);
  border-radius: 14px;
  padding: 22px 24px;
  box-shadow: 0 18px 50px rgba(0,0,0,0.3);
}
.card-head { margin-bottom: 18px; padding-bottom: 14px; border-bottom: 1px solid rgba(56,189,248,0.12); }
.card-title { color: #fff; font-size: 16px; font-weight: 600; letter-spacing: 1px; }
.card-sub { color: var(--text-3); font-size: 12px; margin-top: 4px; }

.profile-body { display: flex; gap: 18px; align-items: center; }
.big-avatar {
  width: 64px; height: 64px; border-radius: 16px;
  display: grid; place-items: center;
  font-size: 28px; font-weight: 700; color: #fff;
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2));
  box-shadow: 0 0 20px rgba(56,189,248,0.35);
  flex-shrink: 0;
}
.profile-meta { flex: 1; min-width: 0; }
.pm-row { display: flex; align-items: center; gap: 12px; padding: 6px 0; }
.pm-k { color: var(--text-3); font-size: 12px; letter-spacing: 2px; width: 56px; }
.pm-v { color: #fff; font-size: 14px; }
.role-tag { margin-right: 6px; }

.stats {
  display: grid; grid-template-columns: repeat(3, 1fr); gap: 12px;
  margin-top: 20px; padding-top: 18px; border-top: 1px dashed rgba(56,189,248,0.2);
}
.stat { text-align: center; padding: 14px 8px; background: rgba(8,12,28,0.5); border-radius: 12px; border: 1px solid rgba(56,189,248,0.1); }
.stat-click { cursor: pointer; transition: transform .15s ease, border-color .2s ease, box-shadow .2s ease, background .2s ease; }
.stat-click:hover { transform: translateY(-2px); border-color: rgba(56,189,248,0.45); box-shadow: 0 8px 22px rgba(56,189,248,0.18); background: rgba(56,189,248,0.06); }
.stat-click:active { transform: translateY(0) scale(.97); }
.stat-n { color: #fff; font-size: 26px; font-weight: 700; }
.stat-n.hot { color: #f87171; }
.stat-l { color: var(--text-3); font-size: 12px; margin-top: 4px; letter-spacing: 1px; }
/* 可点击的卡片：标签提亮 + 悬停箭头 */
.stat-click .stat-l { transition: color .2s ease; }
.stat-click:hover .stat-l { color: var(--accent-1); }

.sec-form :deep(.el-form-item__label) { color: var(--text-2) !important; font-size: 12px; letter-spacing: 1px; }
.sec-form :deep(.el-input__wrapper) {
  background: rgba(255,255,255,0.04) !important;
  box-shadow: inset 0 0 0 1px rgba(255,255,255,0.1) !important;
  border-radius: 8px !important;
}
.sec-form :deep(.el-input__wrapper.is-focus) { box-shadow: inset 0 0 0 1px rgba(56,189,248,0.55) !important; }
.sec-form :deep(.el-input__inner) { color: #fff !important; }
.sec-actions { text-align: right; margin-top: 8px; }
/* 保存修改按钮：只收窄尺寸/内边距，颜色与 hover/loading 动效仍由 App.vue 全局接管 */
.sec-actions .save-btn {
  height: 32px;
  padding: 0 18px !important;
  font-size: 13px;
  letter-spacing: 2px;
}
.sec-actions .save-btn:hover {
  letter-spacing: 2.6px;
}
/* ✓ 图标保持静止，不跟随 ops-btn__icon 的 hover 旋转 */
.sec-actions .save-btn__icon {
  display: inline-block;
  margin-right: 4px;
}
</style>
