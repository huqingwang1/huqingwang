<template>
  <div class="mtk">
    <div class="mtk-head">
      <div>
        <div class="mtk-title">我的工单</div>
        <div class="mtk-sub">查看你提交的工单，与客服继续沟通或结束工单</div>
      </div>
      <el-button class="ops-btn" :loading="loading" @click="load">
        <span v-if="!loading" class="ops-btn__icon">↻</span>刷新
      </el-button>
    </div>

    <!-- 列表（加载中淡出模糊） -->
    <div class="mtk-list" :class="{ 'is-loading': loading }">
      <div v-if="rows.length === 0 && !loading" class="mtk-empty">
        <div class="mtk-empty-ico">🎫</div>
        <div>你还没有提交过工单</div>
        <div class="mtk-empty-tip">在「AI 智能客服」中点击「转人工」即可提交</div>
      </div>

      <section v-for="t in rows" :key="t.id" class="tk-card" :class="{ 'is-closed': t.status === 'CLOSED' }">
        <header class="tk-card-head" @click="toggleExpand(t)">
          <div class="tk-id">#{{ t.id }}</div>
          <div class="tk-title-line">{{ t.title }}</div>
          <div class="tk-tags">
            <span class="tag tag-type" :class="'ty-' + (t.type || 'OTHER')">{{ typeLabel(t.type) }}</span>
            <span class="tag tag-status" :class="'st-' + (t.status || 'OPEN')">{{ statusLabel(t.status) }}</span>
          </div>
        </header>

        <!-- 折叠态摘要 -->
        <div v-if="expandedId !== t.id" class="tk-summary" @click="toggleExpand(t)">
          <span v-if="lastMessage(t)">💬 {{ lastMessage(t).senderType === 'AGENT' ? '客服' : '我' }}：{{ clip(lastMessage(t).content, 40) }}</span>
          <span v-else class="tk-summary-muted">{{ clip(t.content, 50) }}</span>
          <span class="tk-summary-time">{{ fmt(lastMessage(t)?.createdAt || t.createdAt) }}</span>
        </div>

        <!-- 展开态：完整时间线 -->
        <div v-else class="tk-thread">
          <div class="tk-meta">
            <div class="tk-row"><span class="tk-k">关联单号</span><span class="tk-v">{{ t.orderNo || '—' }}</span></div>
            <div class="tk-row"><span class="tk-k">提交时间</span><span class="tk-v">{{ fmt(t.createdAt) }}</span></div>
          </div>

          <div class="tk-timeline">
            <div v-for="(m, idx) in t.messages || []" :key="m.id" class="tk-msg" :class="'tk-msg--' + (m.senderType === 'AGENT' ? 'agent' : 'user')">
              <div class="tk-msg-avatar">{{ m.senderType === 'AGENT' ? '👤' : '🙂' }}</div>
              <div class="tk-msg-bubble">
                <div class="tk-msg-head">
                  <span class="tk-msg-name">{{ m.senderType === 'AGENT' ? '客服' + (m.senderName ? ' ' + m.senderName : '') : '我' }}</span>
                  <span class="tk-msg-time">{{ fmt(m.createdAt) }}</span>
                </div>
                <div class="tk-msg-text">{{ m.content }}</div>
              </div>
            </div>
          </div>

          <!-- 追加留言 / 结束工单 -->
          <div v-if="t.status !== 'CLOSED'" class="tk-reply-box">
            <el-input v-model="replyMap[t.id]" type="textarea" :rows="2" placeholder="补充说明或追问…" resize="none" />
            <div class="tk-reply-actions">
              <el-button class="logout-btn" size="small" :loading="actingMap[t.id] === 'close'" @click="closeTicket(t)">结束工单</el-button>
              <el-button class="primary-btn" size="small" :loading="actingMap[t.id] === 'reply'" @click="addMessage(t)">追加留言</el-button>
            </div>
          </div>
          <div v-else class="tk-closed-hint">工单已结束，如有新问题可重新提交</div>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const rows = ref([])
const loading = ref(false)
const expandedId = ref(null)
const replyMap = ref({})
const actingMap = ref({})

const STATUS = {
  OPEN: '待处理',
  ASSIGNED: '已分配',
  PROCESSING: '处理中',
  RESOLVED: '已解决',
  CLOSED: '已关闭'
}
const TYPE = {
  CONSULT: '咨询',
  COMPLAINT: '投诉',
  EXCEPTION: '异常',
  OTHER: '其他'
}
function statusLabel(s) { return STATUS[s] || s || '未知' }
function typeLabel(t) { return TYPE[t] || t || '其他' }

function clip(v, len = 40) {
  if (!v) return '—'
  return v.length > len ? v.slice(0, len) + '…' : v
}

function fmt(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (isNaN(d)) return v
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function lastMessage(t) {
  const msgs = t.messages || []
  return msgs.length ? msgs[msgs.length - 1] : null
}

function toggleExpand(t) {
  expandedId.value = expandedId.value === t.id ? null : t.id
}

async function load() {
  loading.value = true
  try {
    const r = await api.myTickets()
    rows.value = (r.data && Array.isArray(r.data)) ? r.data : (Array.isArray(r) ? r : [])
    // 默认展开第一条正在处理中的工单
    const active = rows.value.find(t => t.status === 'PROCESSING' || t.status === 'ASSIGNED')
    if (active && expandedId.value === null) expandedId.value = active.id
  } catch (e) {
    ElMessage.error('加载工单失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
}

async function addMessage(t) {
  const content = (replyMap.value[t.id] || '').trim()
  if (!content) { ElMessage.warning('请输入留言内容'); return }
  actingMap.value = { ...actingMap.value, [t.id]: 'reply' }
  try {
    await api.ticketAddMessage(t.id, content)
    ElMessage.success('留言已发送')
    replyMap.value = { ...replyMap.value, [t.id]: '' }
    await load()
    expandedId.value = t.id
  } catch (e) {
    ElMessage.error('发送失败：' + (e.response?.data?.message || e.message))
  } finally {
    actingMap.value = { ...actingMap.value, [t.id]: undefined }
  }
}

async function closeTicket(t) {
  actingMap.value = { ...actingMap.value, [t.id]: 'close' }
  try {
    await api.ticketClose(t.id)
    ElMessage.success('工单已结束')
    await load()
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  } finally {
    actingMap.value = { ...actingMap.value, [t.id]: undefined }
  }
}

onMounted(load)
</script>

<style scoped>
.mtk { padding: 4px; max-width: 880px; margin: 0 auto; }
.mtk-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 18px; }
.mtk-title { color: #fff; font-size: 18px; font-weight: 600; letter-spacing: 1px; }
.mtk-sub { color: var(--text-3, #9aa6c0); font-size: 12px; margin-top: 4px; }

.mtk-list { display: flex; flex-direction: column; gap: 14px; transition: opacity .25s ease, filter .25s ease; }
.mtk-list.is-loading { opacity: .25; filter: blur(2.5px); pointer-events: none; }

.mtk-empty { text-align: center; color: var(--text-3, #9aa6c0); padding: 60px 20px; }
.mtk-empty-ico { font-size: 46px; margin-bottom: 12px; }
.mtk-empty-tip { font-size: 12px; margin-top: 8px; opacity: .8; }

.tk-card {
  background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
  border: 1px solid rgba(56,189,248,0.15);
  border-radius: 14px;
  padding: 16px 18px;
  box-shadow: 0 18px 50px rgba(0,0,0,0.3);
  transition: all .2s ease;
}
.tk-card.is-closed { opacity: .75; border-color: rgba(148,163,184,0.2); }
.tk-card-head { display: flex; align-items: center; gap: 12px; cursor: pointer; margin-bottom: 10px; }
.tk-id { color: #fff; font-size: 15px; font-weight: 700; letter-spacing: 1px; flex-shrink: 0; }
.tk-title-line { color: #e2e8f0; font-size: 14px; font-weight: 500; flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tk-tags { display: flex; gap: 8px; flex-shrink: 0; }
.tag { font-size: 12px; padding: 2px 10px; border-radius: 999px; border: 1px solid transparent; }

.tag-type { background: rgba(56,189,248,0.12); color: #7dd3fc; border-color: rgba(56,189,248,0.3); }
.ty-COMPLAINT { background: rgba(244,63,94,0.12); color: #fda4af; border-color: rgba(244,63,94,0.3); }
.ty-EXCEPTION { background: rgba(251,191,36,0.12); color: #fcd34d; border-color: rgba(251,191,36,0.3); }

.tag-status { background: rgba(148,163,184,0.14); color: #cbd5e1; border-color: rgba(148,163,184,0.3); }
.st-OPEN { background: rgba(56,189,248,0.14); color: #7dd3fc; border-color: rgba(56,189,248,0.4); }
.st-ASSIGNED { background: rgba(251,146,60,0.14); color: #fdba74; border-color: rgba(251,146,60,0.4); }
.st-PROCESSING { background: rgba(129,140,248,0.14); color: #a5b4fc; border-color: rgba(129,140,248,0.4); }
.st-RESOLVED { background: rgba(52,211,153,0.14); color: #6ee7b7; border-color: rgba(52,211,153,0.4); }
.st-CLOSED { background: rgba(148,163,184,0.12); color: #94a3b8; border-color: rgba(148,163,184,0.35); }

.tk-summary { display: flex; align-items: center; gap: 10px; font-size: 13px; color: #e2e8f0; cursor: pointer; padding: 6px 0; }
.tk-summary-muted { color: var(--text-3, #9aa6c0); }
.tk-summary-time { margin-left: auto; color: var(--text-3, #9aa6c0); font-size: 12px; }

.tk-thread { margin-top: 12px; padding-top: 12px; border-top: 1px dashed rgba(56,189,248,0.15); }
.tk-meta { display: flex; gap: 20px; margin-bottom: 14px; flex-wrap: wrap; }
.tk-row { display: flex; gap: 8px; font-size: 12px; }
.tk-k { color: var(--text-3, #9aa6c0); letter-spacing: 1px; }
.tk-v { color: #e2e8f0; }

.tk-timeline { display: flex; flex-direction: column; gap: 14px; margin-bottom: 18px; }
.tk-msg { display: flex; gap: 10px; }
.tk-msg--user { flex-direction: row-reverse; }
.tk-msg-avatar { width: 34px; height: 34px; border-radius: 50%; background: rgba(15,23,42,0.8); border: 1px solid rgba(56,189,248,0.15); display: flex; align-items: center; justify-content: center; font-size: 14px; flex-shrink: 0; }
.tk-msg-bubble { max-width: 78%; background: rgba(15,23,42,0.7); border: 1px solid rgba(56,189,248,0.12); border-radius: 12px; padding: 10px 12px; }
.tk-msg--user .tk-msg-bubble { background: rgba(56,189,248,0.1); border-color: rgba(56,189,248,0.25); }
.tk-msg--agent .tk-msg-bubble { background: rgba(129,140,248,0.1); border-color: rgba(129,140,248,0.25); }
.tk-msg-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 4px; }
.tk-msg-name { font-size: 12px; font-weight: 600; color: #7dd3fc; }
.tk-msg--agent .tk-msg-name { color: #a5b4fc; }
.tk-msg-time { font-size: 11px; color: var(--text-3, #9aa6c0); }
.tk-msg-text { font-size: 13px; color: #e2e8f0; line-height: 1.6; white-space: pre-wrap; }

.tk-reply-box { display: flex; flex-direction: column; gap: 10px; padding-top: 10px; border-top: 1px dashed rgba(56,189,248,0.2); }
.tk-reply-actions { display: flex; justify-content: flex-end; gap: 10px; }
.tk-closed-hint { text-align: center; color: var(--text-3, #9aa6c0); font-size: 12px; padding: 10px; background: rgba(148,163,184,0.06); border-radius: 8px; }
</style>
