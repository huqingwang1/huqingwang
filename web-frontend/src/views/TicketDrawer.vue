<template>
  <!-- 右侧抽屉：从 AI 聊天区拉出，不遮断对话上下文 -->
  <el-drawer
    v-model="visible"
    direction="rtl"
    :size="drawerSize"
    :with-header="false"
    class="tk-drawer"
    @closed="onClosed"
  >
    <div class="tkd">
      <div class="tkd-head">
        <div>
          <div class="tkd-title">🎫 我的工单</div>
          <div class="tkd-sub">AI 无法处理的问题会转到这里，由客服跟进</div>
        </div>
        <div class="head-spacer" />
        <el-button class="ops-btn" size="small" :loading="loading" @click="load">
          <span v-if="!loading" class="ops-btn__icon">↻</span>刷新
        </el-button>
        <el-button class="tkd-close" size="small" text @click="visible = false">✕</el-button>
      </div>

      <!-- 筛选 -->
      <div class="tkd-filter">
        <span :class="['fk', { on: filter === 'active' }]" @click="filter = 'active'">
          进行中 {{ activeCount ||'' }}
        </span>
        <span :class="['fk', { on: filter === 'all' }]" @click="filter = 'all'">
          全部 {{ rows.length || '' }}
        </span>
      </div>

      <div class="tkd-body">
        <div v-if="shown.length === 0 && !loading" class="tkd-empty">
          <div class="tkd-empty-ico">🎫</div>
          <div>{{ filter === 'active' ? '当前没有进行中的工单' : '你还没有提交过工单' }}</div>
          <div class="tkd-empty-tip">在聊天里说「转人工」或提出赔偿、投诉等诉求即可提交</div>
        </div>

        <section v-for="t in shown" :key="t.id"
                 class="tk-card" :class="{ 'is-closed': t.status === 'CLOSED' }">
          <header class="tk-card-head" @click="toggleExpand(t)">
            <div class="tk-id">#{{ t.id }}</div>
            <div class="tk-title-line">{{ t.title }}</div>
            <div class="tk-tags">
              <span class="tag tag-type" :class="'ty-' + (t.type || 'OTHER')">{{ typeLabel(t.type) }}</span>
              <span class="tag tag-status" :class="'st-' + (t.status || 'OPEN')">{{ statusLabel(t.status) }}</span>
            </div>
          </header>

          <div v-if="expandedId !== t.id" class="tk-summary" @click="toggleExpand(t)">
            <span v-if="lastMessage(t)">
              💬 {{ lastMessage(t).senderType === 'AGENT' ? '客服' : '我' }}：{{ clip(lastMessage(t).content, 40) }}
            </span>
            <span v-else class="tk-summary-muted">{{ clip(t.content, 50) }}</span>
            <span class="tk-summary-time">{{ fmt(lastMessage(t)?.createdAt || t.createdAt) }}</span>
          </div>

          <div v-else class="tk-thread">
            <div class="tk-meta">
              <div class="tk-row"><span class="tk-k">关联单号</span><span class="tk-v">{{ t.orderNo || '—' }}</span></div>
              <div class="tk-row"><span class="tk-k">提交时间</span><span class="tk-v">{{ fmt(t.createdAt) }}</span></div>
            </div>

            <div class="tk-timeline">
              <div v-for="m in t.messages || []" :key="m.id"
                   class="tk-msg" :class="'tk-msg--' + (m.senderType === 'AGENT' ? 'agent' : 'user')">
                <div class="tk-msg-avatar">{{ m.senderType === 'AGENT' ? '👤' : '🙂' }}</div>
                <div class="tk-msg-bubble">
                  <div class="tk-msg-head">
                    <span class="tk-msg-name">
                      {{ m.senderType === 'AGENT' ? '客服' + (m.senderName ? ' ' + m.senderName : '') : '我' }}
                    </span>
                    <span class="tk-msg-time">{{ fmt(m.createdAt) }}</span>
                  </div>
                  <div class="tk-msg-text">{{ m.content }}</div>
                </div>
              </div>
            </div>

            <div v-if="t.status !== 'CLOSED'" class="tk-reply-box">
              <el-input v-model="replyMap[t.id]" type="textarea" :rows="2"
                        placeholder="补充说明或追问…" resize="none" />
              <div class="tk-reply-actions">
                <el-button class="logout-btn" size="small"
                           :loading="actingMap[t.id] === 'close'" @click="closeTicket(t)">结束工单</el-button>
                <el-button class="primary-btn" size="small"
                           :loading="actingMap[t.id] === 'reply'" @click="addMessage(t)">追加留言</el-button>
              </div>
            </div>
            <div v-else class="tk-closed-hint">工单已结束，如有新问题可重新提交</div>
          </div>
        </section>
      </div>
    </div>
  </el-drawer>
</template>

<script setup>
/**
 * 我的工单 —— 以抽屉形式挂在 AI 聊天页。
 *
 * 为什么从一级菜单挪进聊天页：工单是 AI 对话的**下游产物**，不是并列业务。
 * 用户点「转人工」时视线本来就在聊天区，让他切菜单去看工单是断裂的体验。
 * 但工单又必须能翻（历史 + 状态），所以做成抽屉而不是纯聊天气泡。
 */
import { ref, computed, watch, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 指定展开的工单 id（AI 回复里的「工单 #16」可点进来） */
  focusId: { type: Number, default: null },
})
const emit = defineEmits(['update:modelValue', 'changed'])

const visible = ref(props.modelValue)
watch(() => props.modelValue, v => {
  visible.value = v
  if (v) load()
})
watch(visible, v => emit('update:modelValue', v))

// 抽屉跟随视口宽度自适应，窄屏占满
const drawerSize = computed(() => (window.innerWidth < 820 ? '100%' : '460px'))

const rows = ref([])
const loading = ref(false)
const expandedId = ref(null)
const filter = ref('active')
const replyMap = ref({})
const actingMap = ref({})

const STATUS = { OPEN: '待处理', ASSIGNED: '已分配', PROCESSING: '处理中', RESOLVED: '已解决', CLOSED: '已关闭' }
const TYPE = { CONSULT: '咨询', COMPLAINT: '投诉', EXCEPTION: '异常', REFUND: '退款', LOGISTICS: '物流异常', OTHER: '其他' }
const DONE = ['RESOLVED', 'CLOSED']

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

const activeCount = computed(() => rows.value.filter(t => !DONE.includes(t.status)).length)
const shown = computed(() =>
  filter.value === 'active' ? rows.value.filter(t => !DONE.includes(t.status)) : rows.value)

function toggleExpand(t) {
  expandedId.value = expandedId.value === t.id ? null : t.id
}

async function load() {
  loading.value = true
  try {
    const r = await api.myTickets()
    rows.value = (r.data && Array.isArray(r.data)) ? r.data : (Array.isArray(r) ? r : [])
    // 指定聚焦某张工单（从 AI 回复点进来）时直接展开它
    if (props.focusId && rows.value.some(t => t.id === props.focusId)) {
      expandedId.value = props.focusId
      filter.value = 'all'
    } else if (expandedId.value === null) {
      const act = rows.value.find(t => t.status === 'PROCESSING' || t.status === 'ASSIGNED')
      if (act) expandedId.value = act.id
    }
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
    notifyChanged()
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
    notifyChanged()
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  } finally {
    actingMap.value = { ...actingMap.value, [t.id]: undefined }
  }
}

function onClosed() { emit('update:modelValue', false) }

// 抽屉内留言/关单后通知外部刷新角标
function notifyChanged() {
  emit('changed')
  window.dispatchEvent(new Event('app:ticket-changed'))
}

onBeforeUnmount(() => { visible.value = false })
defineExpose({ load })
</script>

<style scoped>
.tkd { display: flex; flex-direction: column; height: 100%; }
.tkd-head { display: flex; align-items: center; gap: 10px; padding-bottom: 14px; border-bottom: 1px solid rgba(56,189,248,0.14); }
.tkd-title { color: #fff; font-size: 17px; font-weight: 600; letter-spacing: 1px; }
.tkd-sub { color: var(--text-3, #9aa6c0); font-size: 12px; margin-top: 4px; }
.head-spacer { flex: 1; }
.tkd-close { color: var(--text-3, #9aa6c0) !important; font-size: 16px; }

.tkd-filter { display: flex; gap: 8px; padding: 12px 0; }
.fk { font-size: 12.5px; padding: 4px 12px; border-radius: 999px; cursor: pointer; color: var(--text-3, #9aa6c0);
      background: rgba(148,163,184,0.08); border: 1px solid transparent; transition: all .18s ease; }
.fk.on { background: rgba(56,189,248,0.14); color: #7dd3fc; border-color: rgba(56,189,248,0.35); }

.tkd-body { flex: 1; overflow-y: auto; padding-bottom: 20px; }

.tkd-empty { text-align: center; color: var(--text-3, #9aa6c0); padding: 60px 20px; }
.tkd-empty-ico { font-size: 42px; margin-bottom: 12px; }
.tkd-empty-tip { font-size: 12px; margin-top: 8px; opacity: .8; line-height: 1.7; }

.tk-card { background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
           border: 1px solid rgba(56,189,248,0.15); border-radius: 14px; padding: 14px 15px; margin-bottom: 12px; }
.tk-card.is-closed { opacity: .72; border-color: rgba(148,163,184,0.2); }
.tk-card-head { display: flex; align-items: center; gap: 10px; cursor: pointer; margin-bottom: 8px; }
.tk-id { color: #fff; font-size: 15px; font-weight: 700; letter-spacing: 1px; flex-shrink: 0; }
.tk-title-line { color: #e2e8f0; font-size: 13.5px; font-weight: 500; flex: 1; min-width: 0;
                 overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tk-tags { display: flex; gap: 6px; flex-shrink: 0; }
.tag { font-size: 11px; padding: 2px 8px; border-radius: 999px; border: 1px solid transparent; }

.tag-type { background: rgba(56,189,248,0.12); color: #7dd3fc; border-color: rgba(56,189,248,0.3); }
.ty-COMPLAINT { background: rgba(244,63,94,0.12); color: #fda4af; border-color: rgba(244,63,94,0.3); }
.ty-EXCEPTION { background: rgba(251,191,36,0.12); color: #fcd34d; border-color: rgba(251,191,36,0.3); }
.ty-REFUND { background: rgba(52,211,153,0.12); color: #6ee7b7; border-color: rgba(52,211,153,0.3); }

.tag-status { background: rgba(148,163,184,0.14); color: #cbd5e1; border-color: rgba(148,163,184,0.3); }
.st-OPEN { background: rgba(56,189,248,0.14); color: #7dd3fc; border-color: rgba(56,189,248,0.4); }
.st-ASSIGNED { background: rgba(251,146,60,0.14); color: #fdba74; border-color: rgba(251,146,60,0.4); }
.st-PROCESSING { background: rgba(129,140,248,0.14); color: #a5b4fc; border-color: rgba(129,140,248,0.4); }
.st-RESOLVED { background: rgba(52,211,153,0.14); color: #6ee7b7; border-color: rgba(52,211,153,0.4); }
.st-CLOSED { background: rgba(148,163,184,0.12); color: #94a3b8; border-color: rgba(148,163,184,0.35); }

.tk-summary { display: flex; align-items: center; gap: 10px; font-size: 12.5px; color: #e2e8f0;
              cursor: pointer; padding: 5px 0; }
.tk-summary-muted { color: var(--text-3, #9aa6c0); }
.tk-summary-time { margin-left: auto; color: var(--text-3, #9aa6c0); font-size: 12px; flex-shrink: 0; }

.tk-thread { margin-top: 10px; padding-top: 10px; border-top: 1px dashed rgba(56,189,248,0.15); }
.tk-meta { display: flex; gap: 18px; margin-bottom: 12px; flex-wrap: wrap; }
.tk-row { display: flex; gap: 8px; font-size: 12px; }
.tk-k { color: var(--text-3, #9aa6c0); letter-spacing: 1px; }
.tk-v { color: #e2e8f0; }

.tk-timeline { display: flex; flex-direction: column; gap: 12px; margin-bottom: 16px; }
.tk-msg { display: flex; gap: 9px; }
.tk-msg--user { flex-direction: row-reverse; }
.tk-msg-avatar { width: 30px; height: 30px; border-radius: 50%; background: rgba(15,23,42,0.8);
                 border: 1px solid rgba(56,189,248,0.15); display: flex; align-items: center;
                 justify-content: center; font-size: 13px; flex-shrink: 0; }
.tk-msg-bubble { max-width: 80%; background: rgba(15,23,42,0.7); border: 1px solid rgba(56,189,248,0.12);
                 border-radius: 12px; padding: 9px 11px; }
.tk-msg--user .tk-msg-bubble { background: rgba(56,189,248,0.1); border-color: rgba(56,189,248,0.25); }
.tk-msg--agent .tk-msg-bubble { background: rgba(129,140,248,0.1); border-color: rgba(129,140,248,0.25); }
.tk-msg-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 4px; }
.tk-msg-name { font-size: 12px; font-weight: 600; color: #7dd3fc; }
.tk-msg--agent .tk-msg-name { color: #a5b4fc; }
.tk-msg-time { font-size: 11px; color: var(--text-3, #9aa6c0); }
.tk-msg-text { font-size: 13px; color: #e2e8f0; line-height: 1.6; white-space: pre-wrap; }

.tk-reply-box { display: flex; flex-direction: column; gap: 10px; padding-top: 10px;
                border-top: 1px dashed rgba(56,189,248,0.2); }
.tk-reply-actions { display: flex; justify-content: flex-end; gap: 10px; }
.tk-closed-hint { text-align: center; color: var(--text-3, #9aa6c0); font-size: 12px; padding: 10px;
                  background: rgba(148,163,184,0.06); border-radius: 8px; }
</style>
