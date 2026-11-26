<template>
  <div class="tickets">
    <!-- 统计概览 -->
    <div class="stats">
      <div class="stat" v-for="s in statCards" :key="s.key" :style="{ borderColor: s.color }">
        <div class="stat__num" :style="{ color: s.color }">{{ stats[s.key] }}</div>
        <div class="stat__label">{{ s.label }}</div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">工单处理</div>
          <div class="panel-sub">用户「转人工」提交的工单（ticket-service），支持筛选、认领、回复处理与关闭归档</div>
        </div>
        <div class="head-spacer" />
        <el-select v-model="f.status" size="small" placeholder="状态" clearable style="width: 116px" @change="reload">
          <el-option v-for="o in STATUS_OPTS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-select v-model="f.type" size="small" placeholder="类型" clearable style="width: 116px; margin-left:8px" @change="reload">
          <el-option v-for="o in TYPE_OPTS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-input v-model="f.keyword" size="small" placeholder="搜索标题/内容/用户/订单" clearable
                  style="width: 200px; margin-left:8px" @input="reload" />
        <el-button class="primary-btn" size="small" :loading="loading" @click="load" style="margin-left: 8px">刷 新</el-button>
      </div>

      <el-empty v-if="!loading && total === 0" :description="(f.keyword || f.status || f.type) ? '无匹配工单' : '暂无工单'" />
      <el-empty v-else-if="!loading && rows.length === 0" :description="(f.keyword || f.status || f.type) ? '本页无匹配工单' : '本页暂无数据'" />

      <div v-else class="tk-list">
        <div v-for="t in rows" :key="t.id" class="tk-card" @click="openDetail(t)">
          <div class="tk-head">
            <div class="tk-id mono">#{{ t.id }}</div>
            <el-tag size="small" effect="dark" :type="statusType(t.status)" round>{{ statusLabel(t.status) }}</el-tag>
            <el-tag size="small" effect="plain" :type="prioType(t.priority)" round style="margin-left:6px">{{ prioLabel(t.priority) }}</el-tag>
            <span class="tk-type">{{ typeLabel(t.type) }}</span>
          </div>
          <div class="tk-title">{{ t.title }}</div>
          <div class="tk-body">
            <div class="tk-col"><div class="tk-label">提交用户</div><div class="tk-val">{{ t.username || '—' }}</div></div>
            <div class="tk-col"><div class="tk-label">关联订单</div><div class="tk-val mono">{{ t.orderNo || '—' }}</div></div>
            <div class="tk-col tk-col--right"><div class="tk-label">受理客服</div><div class="tk-val">{{ t.agentName || '未分配' }}</div></div>
          </div>
          <div class="tk-foot">
            <span class="hint">{{ clip(t.content) }}</span>
            <span class="tk-arrow" aria-hidden="true">›</span>
          </div>
        </div>
      </div>

      <!-- 分页器 -->
      <div v-if="!loading && total > 0" class="tk-pager">
        <el-pagination
          background
          layout="total, sizes, prev, pager, next, jumper"
          :total="total"
          :page-size="size"
          :current-page="page"
          :page-sizes="[10, 20, 50, 100]"
          @current-change="onPageChange"
          @size-change="onSizeChange"
        />
      </div>
    </div>

    <!-- 工单详情抽屉 -->
    <el-drawer v-model="drawer" :size="600" direction="rtl" class="dark-drawer" :with-header="false">
      <div v-if="detail" class="d-content">
        <div class="d-head">
          <div class="d-title">🎫 工单 #{{ detail.id }}</div>
          <el-tag size="small" effect="dark" :type="statusType(detail.status)" round>{{ statusLabel(detail.status) }}</el-tag>
          <el-tag size="small" effect="plain" :type="prioType(detail.priority)" round style="margin-left:6px">{{ prioLabel(detail.priority) }}</el-tag>
        </div>

        <div class="d-block">
          <div class="d-block__label">基础信息</div>
          <div class="kv"><div class="kv__k">提交用户</div><div class="kv__v">{{ detail.username || '—' }} <span class="mono">(#{{ detail.userId }})</span></div></div>
          <div class="kv"><div class="kv__k">关联订单</div><div class="kv__v mono">{{ detail.orderNo || '—' }}</div></div>
          <div class="kv"><div class="kv__k">工单类型</div><div class="kv__v">{{ typeLabel(detail.type) }}</div></div>
          <div class="kv"><div class="kv__k">受理客服</div><div class="kv__v">{{ detail.agentName || '未分配' }}</div></div>
          <div class="kv"><div class="kv__k">创建时间</div><div class="kv__v mono">{{ formatTime(detail.createdAt) }}</div></div>
          <div class="kv"><div class="kv__k">更新时间</div><div class="kv__v mono">{{ formatTime(detail.updatedAt) }}</div></div>
        </div>

        <!-- 对话时间线 -->
        <div class="d-block">
          <div class="d-block__label">💬 对话记录</div>
          <div v-if="(detail.messages || []).length === 0" class="tk-no-msg">暂无对话记录</div>
          <div v-else class="tk-thread">
            <div v-for="m in detail.messages" :key="m.id" class="tk-msg" :class="'tk-msg--' + (m.senderType === 'AGENT' ? 'agent' : 'user')">
              <div class="tk-msg-head">
                <span class="tk-msg-name">{{ m.senderType === 'AGENT' ? '客服 ' + (m.senderName || '') : '用户 ' + (m.senderName || detail.username || '') }}</span>
                <span class="tk-msg-time">{{ formatTime(m.createdAt) }}</span>
              </div>
              <div class="tk-msg-text">{{ m.content }}</div>
            </div>
          </div>
        </div>

        <div class="d-block d-block--edit">
          <div class="d-block__label">⚙️ 处理操作</div>
          <div class="op-row">
            <el-button class="primary-btn" size="small" :loading="acting" :disabled="detail.status!=='OPEN'" @click="assign">
              {{ detail.status==='OPEN' ? '认领 / 分配给我' : detail.status==='CLOSED' ? '工单已关闭' : '已认领 / 已分配' }}
            </el-button>
            <el-button class="ops-btn" size="small" :loading="acting" :disabled="detail.status==='CLOSED'" @click="toggleReply">{{ showReply ? '收起回复' : '回复处理' }}</el-button>
            <el-button class="logout-btn" size="small" :loading="acting" :disabled="detail.status==='CLOSED'" @click="closeTicket">关闭工单</el-button>
          </div>
          <div v-if="showReply" class="rp-form">
            <el-input v-model="reply" size="small" type="textarea" :rows="3" placeholder="输入处理回复，会追加到对话时间线…" />
            <el-button class="primary-btn--alt" size="small" :loading="acting" @click="submitReply">提交处理</el-button>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api'

const STATUS = { OPEN: '待处理', ASSIGNED: '已分配', PROCESSING: '处理中', RESOLVED: '已解决', CLOSED: '已关闭' }
const STATUS_TYPE = { OPEN: 'danger', ASSIGNED: 'primary', PROCESSING: 'warning', RESOLVED: 'success', CLOSED: 'info' }
const TYPE = { CONSULT: '咨询', COMPLAINT: '投诉', EXCEPTION: '异常', OTHER: '其他' }
const PRIO = { LOW: '低', MEDIUM: '中', HIGH: '高', URGENT: '紧急' }
const PRIO_TYPE = { LOW: 'info', MEDIUM: '', HIGH: 'warning', URGENT: 'danger' }

const STATUS_OPTS = Object.keys(STATUS).map(k => ({ value: k, label: STATUS[k] }))
const TYPE_OPTS = Object.keys(TYPE).map(k => ({ value: k, label: TYPE[k] }))

const statCards = [
  { key: 'open', label: '待处理', color: '#f87171' },
  { key: 'assigned', label: '已分配', color: '#60a5fa' },
  { key: 'processing', label: '处理中', color: '#fbbf24' },
  { key: 'closed', label: '已关闭', color: '#94a3b8' },
  { key: 'total', label: '总计', color: '#a78bfa' },
]

const stats = reactive({ open: 0, assigned: 0, processing: 0, resolved: 0, closed: 0, total: 0 })
const rows = ref([])
const loading = ref(false)
const page = ref(1)
const size = ref(10)
const total = ref(0)
const f = reactive({ status: '', type: '', keyword: '' })
const drawer = ref(false)
const detail = ref(null)
const acting = ref(false)
const showReply = ref(false)
const reply = ref('')

const statusLabel = (s) => STATUS[s] || s || '—'
const statusType = (s) => STATUS_TYPE[s] || 'info'
const typeLabel = (s) => TYPE[s] || s || '—'
const prioLabel = (s) => PRIO[s] || s || '—'
const prioType = (s) => PRIO_TYPE[s] || 'info'
const clip = (c) => (!c ? '—' : (c.length > 60 ? c.slice(0, 60) + '…' : c))
function formatTime(t) {
  if (!t) return '—'
  const d = new Date(t)
  if (isNaN(d.getTime())) return String(t)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

async function loadStats() {
  try { const r = await adminApi.ticketStats(); Object.assign(stats, r.data || {}) } catch { /* 忽略 */ }
}
async function load() {
  loading.value = true
  try {
    const r = await adminApi.ticketList(
      f.status || undefined, f.type || undefined, f.keyword || undefined,
      page.value, size.value)
    rows.value = r.data?.items || []
    total.value = r.data?.total ?? rows.value.length
  } catch (e) {
    ElMessage.error('加载工单失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
}

/** 筛选条件变化：回到第 1 页重新加载 */
function reload() {
  page.value = 1
  load()
}

function onPageChange(p) {
  page.value = p
  load()
}
function onSizeChange(s) {
  size.value = s
  page.value = 1
  load()
}
async function openDetail(t) {
  detail.value = t
  showReply.value = false
  drawer.value = true
  try { const r = await adminApi.ticketDetail(t.id); detail.value = r.data || t } catch { /* 忽略 */ }
}
async function refreshDetail() {
  if (!detail.value) return
  try { const r = await adminApi.ticketDetail(detail.value.id); detail.value = r.data || detail.value } catch { /* 忽略 */ }
}
async function assign() {
  if (!detail.value) return
  if (detail.value.status !== 'OPEN') {
    ElMessage.warning('该工单' + (detail.value.status === 'CLOSED' ? '已关闭' : '已经被认领过了'))
    return
  }
  acting.value = true
  try {
    await adminApi.ticketAssign(detail.value.id)
    ElMessage.success('已认领工单')
    await refreshDetail(); await loadStats()
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  } finally { acting.value = false }
}
function toggleReply() { showReply.value = !showReply.value }
async function submitReply() {
  if (!detail.value) return
  if (!reply.value.trim()) { ElMessage.warning('请输入回复内容'); return }
  acting.value = true
  try {
    await adminApi.ticketProcess(detail.value.id, reply.value.trim())
    ElMessage.success('已提交处理')
    showReply.value = false; reply.value = ''
    await refreshDetail(); await loadStats()
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  } finally { acting.value = false }
}
async function closeTicket() {
  if (!detail.value) return
  acting.value = true
  try {
    await adminApi.ticketClose(detail.value.id)
    ElMessage.success('工单已关闭')
    await refreshDetail(); await loadStats()
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  } finally { acting.value = false }
}

onMounted(() => { load(); loadStats() })
</script>

<style scoped>
.stats { display: grid; grid-template-columns: repeat(5, 1fr); gap: 12px; margin-bottom: 16px; }
.stat { padding: 16px 18px; border-radius: 14px; background: rgba(15,23,42,0.45); border: 1px solid var(--line); border-left-width: 3px; }
.stat__num { font-size: 26px; font-weight: 800; letter-spacing: .5px; }
.stat__label { font-size: 12px; color: var(--text-3); margin-top: 4px; letter-spacing: 1px; }

.panel { background: rgba(15,23,42,0.45); border: 1px solid var(--line); border-radius: 16px; padding: 20px 22px; }
.panel-head { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; flex-wrap: wrap; }
.panel-title { font-size: 18px; font-weight: 700; color: #fff; letter-spacing: 1px; }
.panel-sub { font-size: 12px; color: var(--text-3); margin-top: 4px; }
.head-spacer { flex: 1; }
.tk-list { display: flex; flex-direction: column; gap: 12px; }
.tk-card { padding: 16px 18px; background: rgba(15,23,42,0.7); border: 1px solid rgba(56,189,248,0.12); border-radius: 12px; position: relative; overflow: hidden; cursor: pointer; transition: all .2s ease; }
.tk-card::before { content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px; background: linear-gradient(180deg, #38bdf8, #a78bfa); }
.tk-card:hover { background: rgba(15,23,42,0.95); border-color: rgba(56,189,248,0.35); transform: translateY(-1px); box-shadow: 0 8px 24px rgba(56,189,248,0.12); }
.tk-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
.tk-id { font-size: 14px; font-weight: 700; color: #fff; letter-spacing: .5px; }
.tk-type { font-size: 12px; color: var(--text-3); margin-left: auto; }
.tk-title { font-size: 15px; font-weight: 600; color: #fff; margin-bottom: 12px; }
.tk-body { display: flex; gap: 18px; flex-wrap: wrap; }
.tk-col { flex: 1; min-width: 120px; }
.tk-col--right { text-align: right; }
.tk-label { font-size: 11px; color: var(--text-3); letter-spacing: 1.5px; margin-bottom: 4px; }
.tk-val { font-size: 14px; color: var(--text); font-weight: 500; }
.tk-foot { display: flex; align-items: center; justify-content: space-between; margin-top: 12px; padding-top: 10px; border-top: 1px dashed rgba(56,189,248,0.15); }
.tk-foot .hint { font-size: 12px; color: var(--text-3); }
.tk-arrow { font-size: 20px; color: var(--text-3); transition: all .15s ease; }
.tk-card:hover .tk-arrow { transform: translateX(4px); color: var(--accent-1); }

/* 分页器 */
.tk-pager { display: flex; justify-content: center; margin-top: 18px; }
.tk-pager :deep(.el-pagination) {
  --el-pagination-bg-color: rgba(15,23,42,0.6);
  --el-pagination-text-color: var(--text-2);
  --el-pagination-button-color: var(--text-2);
  --el-pagination-button-bg-color: rgba(56,189,248,0.08);
  --el-pagination-button-disabled-color: var(--text-3);
  --el-pagination-button-disabled-bg-color: rgba(255,255,255,0.03);
  --el-pagination-hover-color: var(--accent-1);
}
.tk-pager :deep(.el-pagination .el-pager li.is-active) {
  background: linear-gradient(90deg, var(--accent-1), var(--accent-2));
  color: #fff; font-weight: 700; border-radius: 6px;
}
.tk-pager :deep(.el-pagination .el-pager li) {
  background: rgba(56,189,248,0.08); color: var(--text-2); border-radius: 6px;
}
.tk-pager :deep(.el-pagination .btn-prev),
.tk-pager :deep(.el-pagination .btn-next) {
  background: rgba(56,189,248,0.08); border-radius: 6px;
}
.tk-pager :deep(.el-pagination .el-pagination__total),
.tk-pager :deep(.el-pagination .el-pagination__jump) { color: var(--text-3); }

/* 抽屉内容（scoped 命中 el-drawer 默认插槽内元素） */
.d-content { padding: 18px 22px; color: var(--text); }
.d-head { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 16px; padding-bottom: 14px; border-bottom: 1px solid rgba(56,189,248,0.18); }
.d-title { font-size: 17px; font-weight: 700; color: #fff; letter-spacing: 1px; }
.d-block { margin-bottom: 14px; padding: 12px 14px; border-radius: 10px; background: rgba(15,23,42,0.6); border: 1px solid rgba(56,189,248,0.12); }
.d-block__label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 10px; text-transform: uppercase; }
.d-block--edit { background: rgba(56,189,248,0.04); border-color: rgba(56,189,248,0.22); }
.kv { display: flex; gap: 10px; padding: 5px 0; font-size: 13px; }
.kv__k { color: var(--text-3); width: 64px; letter-spacing: 1px; flex-shrink: 0; }
.kv__v { color: var(--text); flex: 1; word-break: break-all; }
.tk-content { font-size: 14px; color: var(--text); line-height: 1.7; white-space: pre-wrap; }
.tk-reply { font-size: 14px; color: #a5f3fc; line-height: 1.7; white-space: pre-wrap; border-left: 3px solid rgba(56,189,248,0.5); padding-left: 10px; }

.tk-thread { display: flex; flex-direction: column; gap: 12px; }
.tk-msg { padding: 10px 12px; border-radius: 10px; background: rgba(15,23,42,0.5); border: 1px solid rgba(56,189,248,0.1); }
.tk-msg--agent { background: rgba(129,140,248,0.08); border-color: rgba(129,140,248,0.2); }
.tk-msg--user { background: rgba(56,189,248,0.06); border-color: rgba(56,189,248,0.15); }
.tk-msg-head { display: flex; justify-content: space-between; gap: 10px; margin-bottom: 6px; }
.tk-msg-name { font-size: 12px; font-weight: 600; color: #7dd3fc; }
.tk-msg--agent .tk-msg-name { color: #a5b4fc; }
.tk-msg-time { font-size: 11px; color: var(--text-3); }
.tk-msg-text { font-size: 13px; color: var(--text); line-height: 1.6; white-space: pre-wrap; }
.tk-no-msg { font-size: 13px; color: var(--text-3); text-align: center; padding: 20px 0; }

.op-row { display: flex; gap: 10px; flex-wrap: wrap; margin-bottom: 10px; }
.rp-form { margin-top: 6px; padding-top: 12px; border-top: 1px dashed rgba(56,189,248,0.2); display: flex; flex-direction: column; gap: 10px; }
:deep(.el-drawer) { background: rgba(8,12,28,0.96) !important; }
:deep(.el-drawer__body) { padding: 0; }
</style>
