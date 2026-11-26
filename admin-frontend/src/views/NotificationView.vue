<template>
  <div class="notes">
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">通知记录</div>
          <div class="panel-sub">异常件 AI 文案投递流水</div>
        </div>
        <div class="head-spacer" />
        <el-input
          v-model="search"
          class="search-input"
          size="small"
          placeholder="搜 运单号 / 收件人 / AI 文案 / 状态 / 通道"
          clearable
          @input="onSearchChange"
        >
          <template #prefix><span class="search-prefix">🔍</span></template>
        </el-input>
        <el-button
          class="ops-btn"
          :class="{ 'is-active': loading }"
          :loading="loading"
          size="small"
          style="margin-left: 8px"
          @click="load"
        >
          <span v-if="!loading" class="ops-btn__icon">↻</span>
          刷 新
        </el-button>
      </div>

      <div v-show="loading" class="list-loading">
        <div class="list-loading__box"><div class="spinner" />数据加载中…</div>
      </div>

      <el-empty v-show="!loading && total === 0" description="暂无通知" />
      <el-empty v-show="!loading && total > 0 && filteredNotes.length === 0" :description="search ? `本页没有匹配「${search}」的通知` : '本页暂无数据'" />

      <div v-show="!loading && filteredNotes.length > 0" class="note-list">
        <div v-for="n in filteredNotes" :key="n.id" class="note-card" :class="{ 'is-flash': flashingId === n.id }">
          <div class="oc-head">
            <div class="oc-no mono">{{ n.expressNo || '—' }}</div>
            <el-tag size="small" effect="dark"
                    :type="n.status === 'SENT' ? 'success' : 'warning'" round>
              {{ n.status }}
            </el-tag>
          </div>
          <div class="oc-body">
            <div class="oc-col">
              <div class="oc-label">收件人 / 通道</div>
              <div class="oc-val">
                {{ n.receiverName || '—' }}
                <el-tag size="small" effect="dark" type="primary" round style="margin-left: 6px">{{ n.channel }}</el-tag>
              </div>
              <div class="oc-addr">通知 ID #{{ n.id }}</div>
            </div>
            <div class="oc-col oc-col--wide">
              <div class="oc-label">AI 文案</div>
              <div class="oc-val oc-text">{{ n.content }}</div>
            </div>
            <div class="oc-col oc-col--right">
              <div class="oc-label">发送时间</div>
              <div class="oc-val mono">{{ formatTime(n.createdAt) }}</div>
              <div class="oc-addr">IN_APP · 系统生成</div>
            </div>
          </div>
          <div class="oc-foot">
            <el-button
              class="link-btn link-btn--press"
              text
              size="small"
              :loading="actions[`${n.id}-resend`]"
              :class="{ 'is-success': resendOkId === n.id }"
              @click="resendNote(n)"
            >
              <span class="link-btn__prefix">{{ resendOkId === n.id ? '✓ ' : '↻ ' }}</span>重发通知
            </el-button>
            <el-button
              class="link-btn link-btn--press"
              text
              size="small"
              @click="viewNote(n)"
            >
              <span class="link-btn__prefix">🔍 </span>查询通知
            </el-button>
            <el-button
              class="link-btn link-btn--press"
              text
              size="small"
              :loading="actions[`${n.id}-express`]"
              @click="viewExpress(n.expressNo)"
            >
              <span class="link-btn__prefix">📦 </span>查看运单
            </el-button>
          </div>
        </div>
      </div>

      <!-- 分页器 -->
      <div v-show="!loading && total > 0" class="note-pager">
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

    <!-- 通知详情抽屉 -->
    <el-drawer v-model="noteDrawer" :size="420" direction="rtl" class="dark-drawer"
                title="📄 通知详情" :with-header="false">
      <div v-if="activeNote" class="d-content">
        <div class="d-head">
          <div class="d-title">📄 通知详情</div>
          <div class="d-sub">通知 ID #{{ activeNote.id }}</div>
        </div>
        <div class="kv" v-for="row in noteKVs" :key="row.k">
          <div class="kv__k">{{ row.k }}</div>
          <div class="kv__v" :class="{ mono: row.mono }">{{ row.v }}</div>
        </div>
        <div class="d-block">
          <div class="d-block__label">AI 文案</div>
          <div class="d-block__val">{{ activeNote.content }}</div>
        </div>
      </div>
    </el-drawer>

    <!-- 运单轨迹抽屉 -->
    <el-drawer v-model="expDrawer" :size="460" direction="rtl" class="dark-drawer"
                title="📦 运单轨迹" :with-header="false">
      <div class="d-content">
        <div class="d-head">
          <div class="d-title">📦 运单轨迹</div>
          <div class="d-sub mono">{{ activeExpressNo }}</div>
        </div>
        <div v-if="expressLoading" class="d-loading">
          <div class="spinner" />加载中…
        </div>
        <div v-else-if="!expressTrace" class="d-empty">未能获取轨迹</div>
        <div v-else>
          <div class="kv"><div class="kv__k">承运商</div><div class="kv__v">{{ expressTrace.carrier }}</div></div>
          <div class="kv"><div class="kv__k">当前状态</div><div class="kv__v">{{ expressTrace.status }}</div></div>
          <div class="d-block">
            <div class="d-block__label">轨迹明细（{{ (expressTrace.trace || []).length }} 条）</div>
            <ul class="trace">
              <li v-for="(t, i) in expressTrace.trace || []" :key="i" class="trace__row">
                <span class="trace__dot" />
                <div class="trace__body">
                  <div class="trace__line">{{ t.text }}</div>
                  <div class="trace__time mono">{{ t.time }}</div>
                </div>
              </li>
            </ul>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, computed, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api'

const notes = ref([])
const search = ref('')
const page = ref(1)
const size = ref(10)
const total = ref(0)
/* 客户端搜索过滤 —— 当前页已加载的 notes 上做模糊匹配（运单号 / 收件人 / AI 文案 / 状态 / 通道） */
const filteredNotes = computed(() => {
  const q = search.value.trim().toLowerCase()
  if (!q) return notes.value
  return notes.value.filter(n =>
    String(n.expressNo || '').toLowerCase().includes(q) ||
    String(n.receiverName || '').toLowerCase().includes(q) ||
    String(n.content || '').toLowerCase().includes(q) ||
    String(n.status || '').toLowerCase().includes(q) ||
    String(n.channel || '').toLowerCase().includes(q) ||
    String(n.id || '').includes(q)
  )
})
function onSearchChange() { /* 仅触发 computed 重算；这里留 hook 以备 debounce 等扩展 */ }
const loading = ref(true)
/* 每条通知的「子动作」loading 状态：用 noteId-key 区分 */
const actions = reactive({})
/* 重发成功后短暂亮绿 */
const resendOkId = ref(null)
const flashingId = ref(null)

const noteDrawer = ref(false)
const activeNote = ref(null)
const expDrawer = ref(false)
const activeExpressNo = ref('')
const expressLoading = ref(false)
const expressTrace = ref(null)

const noteKVs = computed(() => {
  if (!activeNote.value) return []
  const n = activeNote.value
  return [
    { k: '运单号', v: n.expressNo || '—', mono: true },
    { k: '收件人', v: n.receiverName || '—' },
    { k: '通道',   v: n.channel || '—' },
    { k: '状态',   v: n.status || '—' },
    { k: '发送时间', v: formatTime(n.createdAt), mono: true }
  ]
})

function formatTime(t) {
  if (!t) return '—'
  try {
    const d = new Date(t)
    if (isNaN(d.getTime())) return String(t)
    const pad = (n) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
  } catch { return String(t) }
}

async function load() {
  loading.value = true
  try {
    const r = await adminApi.notifications(page.value, size.value)
    notes.value = r.data?.items || []
    total.value = r.data?.total ?? notes.value.length
  } catch (e) {
    ElMessage.error('加载通知失败：' + (e.response?.data?.message || e.message))
  } finally { loading.value = false }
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

async function resendNote(n) {
  const key = `${n.id}-resend`
  actions[key] = true
  try {
    const r = await adminApi.resendNotification(n.id)
    ElMessage.success(`已重发（通知 ID #${r.data?.id ?? '?'}，原 #${n.id}）`)
    resendOkId.value = n.id
    flashingId.value = n.id
    setTimeout(() => { resendOkId.value = null; flashingId.value = null }, 1200)
    await load()
  } catch (e) {
    ElMessage.error('重发失败：' + (e.response?.data?.message || e.message))
  } finally { actions[key] = false }
}

async function viewNote(n) {
  try {
    const r = await adminApi.notificationById(n.id)
    activeNote.value = r.data
    noteDrawer.value = true
  } catch (e) {
    ElMessage.error('查询通知失败：' + (e.response?.data?.message || e.message))
  }
}

async function viewExpress(no) {
  if (!no || no === '—') { ElMessage.warning('此通知无关联运单号'); return }
  activeExpressNo.value = no
  expressTrace.value = null
  expDrawer.value = true
  expressLoading.value = true
  /* express-service 返回原始 trace（无 Result 外壳），但走 /api/ 防跨域 */
  const key = `${no}-express`
  actions[key] = true
  try {
    const r = await adminApi.expressTrack(no)
    /* r 可能是 axios 解析后的对象，也可能是 stub string */
    expressTrace.value = (r && typeof r === 'object') ? r : { carrier: '—', status: '—', trace: [] }
  } catch (e) {
    expressTrace.value = null
    ElMessage.error('查看运单失败：' + (e.response?.data?.message || e.message))
  } finally {
    expressLoading.value = false
    actions[key] = false
  }
}

onMounted(load)
</script>

<style scoped>
.notes { padding: 4px; }
.note-list { display: flex; flex-direction: column; gap: 14px; }

.note-card {
  padding: 16px 18px;
  background: rgba(8,12,28,0.5);
  border: 1px solid rgba(56,189,248,0.1);
  border-radius: 12px;
  position: relative; overflow: hidden;
  transition: border-color .25s, transform .25s, box-shadow .25s, background .25s;
}
.note-card:hover { border-color: rgba(56,189,248,0.25); transform: translateY(-1px); }
.note-card::before {
  content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px;
  background: linear-gradient(180deg, var(--accent-1), var(--accent-2));
}
.note-card.is-flash {
  animation: noteFlash 1.2s ease-out;
}
@keyframes noteFlash {
  0%   { box-shadow: 0 0 0 0 rgba(52,211,153,0.55); border-color: rgba(52,211,153,0.6); }
  60%  { box-shadow: 0 0 0 18px rgba(52,211,153,0.0); border-color: rgba(52,211,153,0.3); }
  100% { box-shadow: 0 0 0 0 rgba(52,211,153,0.0); border-color: rgba(56,189,248,0.1); }
}

.oc-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.oc-no { color: #fff; font-weight: 600; letter-spacing: 1px; font-size: 15px; }
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }

.oc-body { display: grid; grid-template-columns: 1fr 2fr 1fr; gap: 16px; }
@media (max-width: 760px) { .oc-body { grid-template-columns: 1fr; } }
.oc-col--wide .oc-val { white-space: pre-wrap; word-break: break-word; }
.oc-col--right { text-align: right; }
.oc-label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 4px; text-transform: uppercase; }
.oc-val { color: #fff; font-size: 14px; font-weight: 500; }
.oc-val.oc-text { color: var(--text-2); font-weight: 400; line-height: 1.7; }
.oc-addr { color: var(--text-3); font-size: 12px; margin-top: 3px; word-break: break-all; }

.oc-foot {
  margin-top: 12px; padding-top: 10px;
  border-top: 1px dashed rgba(56,189,248,0.12);
  display: flex; justify-content: flex-end; gap: 14px;
}
.link-btn { color: var(--accent-1) !important; font-weight: 600; letter-spacing: 1px; }
.link-btn__prefix { opacity: 0.7; }

/* 列表加载占位 */
.list-loading { display: flex; align-items: center; justify-content: center; padding: 50px 0; }
.list-loading__box { display: inline-flex; align-items: center; gap: 10px; color: var(--text-2); font-size: 14px; }

/* —— 文字按钮按下/悬停动态 —— */
.link-btn--press { transition: transform .15s ease, color .2s ease, letter-spacing .2s ease; }
.link-btn--press:hover { transform: translateY(-1px); letter-spacing: 1.5px; }
.link-btn--press:active { transform: translateY(0) scale(0.94); }
.link-btn.is-success { color: #34d399 !important; }

/* —— 主操作按钮（"刷新"）渐变 + 按下动态 —— */
.ops-btn {
  background: linear-gradient(120deg, #38bdf8, #a78bfa) !important;
  border: 1px solid rgba(56,189,248,0.5) !important;
  color: #fff !important;
  font-weight: 600;
  letter-spacing: 2px;
  padding: 6px 18px;
  border-radius: 8px !important;
  box-shadow: 0 4px 14px rgba(56,189,248,0.25);
  transition: transform .15s ease, box-shadow .25s ease, filter .25s ease, letter-spacing .25s ease;
}
.ops-btn:hover {
  filter: brightness(1.08);
  box-shadow: 0 8px 24px rgba(167,139,250,0.4);
  letter-spacing: 3px;
}
.ops-btn:active {
  transform: scale(0.94);
  box-shadow: 0 2px 6px rgba(56,189,248,0.3) inset;
  filter: brightness(0.92);
}
.ops-btn.is-active { animation: btnPulse 1.1s ease-out; }
.ops-btn__icon { display: inline-block; margin-right: 4px; transition: transform .4s ease; }
.ops-btn:hover .ops-btn__icon { transform: rotate(180deg); }
@keyframes btnPulse {
  0%   { box-shadow: 0 0 0 0 rgba(56,189,248,0.55), 0 4px 14px rgba(56,189,248,0.25); }
  60%  { box-shadow: 0 0 0 14px rgba(56,189,248,0.0),  0 4px 14px rgba(56,189,248,0.25); }
  100% { box-shadow: 0 0 0 0 rgba(56,189,248,0.0),    0 4px 14px rgba(56,189,248,0.25); }
}

/* —— 抽屉样式 —— */
.d-content { padding: 18px 22px; color: var(--text); }
.d-head { margin-bottom: 16px; padding-bottom: 14px; border-bottom: 1px dashed rgba(56,189,248,0.15); }
.d-title { font-size: 17px; font-weight: 700; color: #fff; letter-spacing: 1px; }
.d-sub { margin-top: 4px; font-size: 12px; color: var(--text-3); }

.kv { display: flex; align-items: center; justify-content: space-between; padding: 10px 0; border-bottom: 1px dashed rgba(56,189,248,0.08); }
.kv__k { font-size: 11px; color: var(--text-3); letter-spacing: 2px; text-transform: uppercase; }
.kv__v { color: var(--text); font-size: 13px; max-width: 60%; text-align: right; word-break: break-all; }
.kv__v.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }

.d-block { margin-top: 14px; padding: 12px 14px; border-radius: 10px; background: rgba(15,23,42,0.6); border: 1px solid rgba(56,189,248,0.12); }
.d-block__label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 8px; }
.d-block__val { color: var(--text); line-height: 1.8; white-space: pre-wrap; word-break: break-word; }

.d-loading { padding: 40px 0; text-align: center; color: var(--text-2); }
.d-empty { padding: 40px 0; text-align: center; color: var(--text-3); }
.spinner {
  display: inline-block; width: 18px; height: 18px;
  border: 2px solid rgba(56,189,248,0.3); border-top-color: #38bdf8;
  border-radius: 50%; animation: spin .8s linear infinite;
  margin-right: 8px; vertical-align: middle;
}
@keyframes spin { to { transform: rotate(360deg); } }

.trace { list-style: none; margin: 0; padding: 0; }
.trace__row { display: flex; gap: 12px; padding: 10px 0; border-bottom: 1px dashed rgba(56,189,248,0.08); }
.trace__row:last-child { border-bottom: none; }
.trace__dot {
  flex: 0 0 8px; width: 8px; height: 8px; border-radius: 50%; margin-top: 6px;
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2));
  box-shadow: 0 0 0 3px rgba(56,189,248,0.15);
}
.trace__body { flex: 1; }
.trace__line { color: var(--text); font-size: 13px; line-height: 1.5; }
.trace__time { color: var(--text-3); font-size: 11px; margin-top: 3px; }

/* 重写 Element Plus Drawer 内部默认浅色 */
:deep(.el-drawer) { background: rgba(8,12,28,0.96) !important; }
:deep(.el-drawer__body) { padding: 0; }

/* —— 通知搜索框 —— */
.search-input { width: 320px; }
.search-prefix { font-size: 13px; opacity: .8; }
:deep(.search-input .el-input__wrapper) {
  background: rgba(8,12,28,0.55) !important;
  box-shadow: 0 0 0 1px rgba(56,189,248,0.28) inset !important;
  border-radius: 8px !important;
}
:deep(.search-input .el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 1px rgba(56,189,248,0.6) inset, 0 0 0 4px rgba(56,189,248,0.12) !important;
}
:deep(.search-input .el-input__inner) { color: #e2e8f0 !important; font-size: 13px; }
:deep(.search-input .el-input__inner::placeholder) { color: rgba(148,163,184,0.7) !important; }
@media (max-width: 760px) { .search-input { width: 100%; margin-top: 8px; } }

/* 分页器 */
.note-pager { display: flex; justify-content: center; margin-top: 18px; }
.note-pager :deep(.el-pagination) {
  --el-pagination-bg-color: rgba(8,12,28,0.6);
  --el-pagination-text-color: var(--text-2);
  --el-pagination-button-color: var(--text-2);
  --el-pagination-button-bg-color: rgba(56,189,248,0.08);
  --el-pagination-button-disabled-color: var(--text-3);
  --el-pagination-button-disabled-bg-color: rgba(255,255,255,0.03);
  --el-pagination-hover-color: var(--accent-1);
}
.note-pager :deep(.el-pagination .el-pager li.is-active) {
  background: linear-gradient(90deg, var(--accent-1), var(--accent-2));
  color: #fff; font-weight: 700; border-radius: 6px;
}
.note-pager :deep(.el-pagination .el-pager li) {
  background: rgba(56,189,248,0.08); color: var(--text-2); border-radius: 6px;
}
.note-pager :deep(.el-pagination .btn-prev),
.note-pager :deep(.el-pagination .btn-next) {
  background: rgba(56,189,248,0.08); border-radius: 6px;
}
.note-pager :deep(.el-pagination .el-pagination__total),
.note-pager :deep(.el-pagination .el-pagination__jump) { color: var(--text-3); }
</style>
