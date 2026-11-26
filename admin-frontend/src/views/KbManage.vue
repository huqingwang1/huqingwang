<template>
  <div class="kb">
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">知识库管理</div>
          <div class="panel-sub">维护 AI 客服的问答素材（RAG 检索源），修改后向量库自动重建</div>
        </div>
        <div class="head-spacer" />
        <el-input
          v-model="keyword"
          placeholder="搜索标题或内容…"
          clearable
          size="default"
          class="kb-search"
          :prefix-icon="Search"
        />
        <el-button class="primary-btn" size="small" @click="openAdd">+ 新增条目</el-button>
      </div>

      <!-- 批量操作栏：选中项 > 0 时显现 -->
      <transition name="batch-fade">
        <div v-if="selectedIds.length > 0" class="batch-bar">
          <el-checkbox
            :model-value="isAllSelected"
            :indeterminate="isIndeterminate"
            @update:model-value="toggleAll"
          />
          <span class="batch-tip">
            已选 <b>{{ selectedIds.length }}</b> / 共 {{ total }} 条
            <span v-if="selectedIds.length" class="batch-tip-sub">（跨页选中的项会保留）</span>
          </span>
          <div class="batch-spacer" />
          <el-button class="link-btn" text size="small" @click="selectedIds = []">取消选择</el-button>
          <el-button class="link-btn link-btn--danger" size="small" @click="batchDelete">
            🗑 批量删除（{{ selectedIds.length }}）
          </el-button>
        </div>
      </transition>

      <div v-if="loading" class="kb-skeleton">
        <div v-for="i in 3" :key="i" class="skel-card" />
      </div>

      <el-empty
        v-else-if="filteredRows.length === 0 && total === 0"
        description="暂无知识条目，点击右上角『+ 新增条目』开始构建"
      />
      <el-empty
        v-else-if="filteredRows.length === 0"
        :description="keyword ? `本页没有匹配「${keyword}」的知识条目` : '本页暂无数据'"
      />

      <div v-else class="kb-list">
        <div
          v-for="r in filteredRows"
          :key="r.id"
          class="kb-card"
          :class="{ 'kb-card--editing': editModeId === r.id, 'kb-card--selected': isSelected(r.id) }"
          @click="openEdit(r)"
        >
          <div class="oc-head">
            <div class="oc-id" @click.stop>
              <el-checkbox
                :model-value="isSelected(r.id)"
                @update:model-value="(v) => toggleOne(r.id, v)"
              />
              <span class="oc-tag">KB · {{ r.id?.slice(0, 8) }}</span>
              <span class="oc-title">{{ r.title }}</span>
            </div>
            <div class="oc-head-right" @click.stop>
              <el-tag size="small" effect="dark" type="success" round>已发布</el-tag>
              <el-button class="link-btn" text size="small" @click.stop="openEdit(r)">编辑</el-button>
              <el-button class="link-btn link-btn--danger" text size="small" @click.stop="removeOne(r)">删除</el-button>
            </div>
          </div>
          <div class="oc-body">
            <div class="oc-col oc-col--wide">
              <div class="oc-label">内 容</div>
              <div class="oc-val oc-text" v-html="highlightText(r.text, keyword)"></div>
            </div>
            <div class="oc-col">
              <div class="oc-label">更新时间</div>
              <div class="oc-val mono">{{ r.updatedAt || '—' }}</div>
              <div class="oc-addr">用于 RAG 检索</div>
            </div>
            <div class="oc-col oc-col--right">
              <div class="oc-label">字 数</div>
              <div class="oc-val">{{ r.text?.length || 0 }}</div>
              <div class="oc-addr">中文字符</div>
            </div>
          </div>
          <div class="oc-foot">
            <span class="foot-id mono">id: {{ r.id }}</span>
            <span class="hint">点击卡片可快速编辑 →</span>
          </div>
          <transition name="flash">
            <div v-if="recentCreatedId === r.id" class="flash-new">✨ 新增</div>
            <div v-else-if="recentUpdatedId === r.id" class="flash-upd">✏️ 已更新</div>
          </transition>
        </div>
      </div>

      <!-- 分页/统计 -->
      <div v-if="!loading && total > 0" class="kb-stats">
        共 <b>{{ total }}</b> 条 · 本页显示 <b>{{ filteredRows.length }}</b> 条 ·
        选中 <b>{{ selectedIds.length }}</b> 条
      </div>

      <!-- 分页器 -->
      <div v-if="!loading && total > 0" class="kb-pager">
        <el-pagination
          background
          layout="total, sizes, prev, pager, next, jumper"
          :total="total"
          :page-size="size"
          :current-page="page"
          :page-sizes="[5, 10, 20, 50]"
          @current-change="onPageChange"
          @size-change="onSizeChange"
        />
      </div>
    </div>

    <el-dialog
      v-model="dialog"
      :title="form.id ? '编辑知识条目' : '新增知识条目'"
      width="600px"
      align-center
      class="kb-dialog"
      @close="resetForm"
    >
      <el-form label-position="top">
        <el-form-item label="标题">
          <el-input
            v-model="form.title"
            placeholder="如：如何修改收件地址"
            maxlength="60"
            show-word-limit
            clearable
          />
        </el-form-item>
        <el-form-item label="内容">
          <el-input
            v-model="form.text"
            type="textarea"
            :rows="8"
            maxlength="800"
            show-word-limit
            placeholder="知识正文，将作为 RAG 检索与回答的依据"
          />
        </el-form-item>
        <div class="form-tip">
          <span v-if="form.id">修改后向量库会自动重建，AI 客服的检索立刻生效。</span>
          <span v-else>新增后向量库会自动重建，AI 客服可立即检索到该知识。</span>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button class="primary-btn" :loading="saving" @click="save">保 存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { adminApi } from '../api'

// ─── 数据 ──────────────────────────────────────────
const rows = ref([])
const loading = ref(false)
const keyword = ref('')
const selectedIds = ref([])
const page = ref(1)
const size = ref(10)
const total = ref(0)

// ─── 对话框 ────────────────────────────────────────
const dialog = ref(false)
const saving = ref(false)
const form = reactive({ id: '', title: '', text: '' })

// ─── 即时反馈（闪光提示） ────────────────────────────
const recentCreatedId = ref('')
const recentUpdatedId = ref('')
let flashTimer = null
function flash(kind, id) {
  if (flashTimer) clearTimeout(flashTimer)
  if (kind === 'new') {
    recentCreatedId.value = id
    recentUpdatedId.value = ''
  } else {
    recentUpdatedId.value = id
    recentCreatedId.value = ''
  }
  flashTimer = setTimeout(() => {
    recentCreatedId.value = ''
    recentUpdatedId.value = ''
  }, 2500)
}

// 临时高亮显示"刚刚编辑过的 id"
const editModeId = ref('')

// ─── 计算 ──────────────────────────────────────────
const filteredRows = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return rows.value
  return rows.value.filter((r) => {
    return (
      (r.title || '').toLowerCase().includes(kw) ||
      (r.text || '').toLowerCase().includes(kw)
    )
  })
})

const isAllSelected = computed(() => {
  const ids = filteredRows.value.map((r) => r.id)
  return ids.length > 0 && ids.every((id) => selectedIds.value.includes(id))
})
const isIndeterminate = computed(() => {
  const ids = filteredRows.value.map((r) => r.id)
  const c = ids.filter((id) => selectedIds.value.includes(id)).length
  return c > 0 && c < ids.length
})

// ─── 列表加载（ai-service /kb 返回裸 {total,page,size,items}） ────────────
async function load() {
  loading.value = true
  try {
    const r = await adminApi.kbList(page.value, size.value)
    // 兼容旧后端返回裸数组的情况
    const items = Array.isArray(r) ? r : (r?.items || [])
    const t = Array.isArray(r) ? r.length : (r?.total ?? 0)
    rows.value = items
    total.value = t
  } catch (e) {
    ElMessage.error('加载知识库失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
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

// ─── 选中 ─────────────────────────────────────────
function isSelected(id) {
  return selectedIds.value.includes(id)
}
function toggleOne(id, v) {
  if (v) {
    if (!selectedIds.value.includes(id)) selectedIds.value.push(id)
  } else {
    selectedIds.value = selectedIds.value.filter((x) => x !== id)
  }
}
function toggleAll(v) {
  const ids = filteredRows.value.map((r) => r.id)
  if (v) {
    const merged = new Set([...selectedIds.value, ...ids])
    selectedIds.value = [...merged]
  } else {
    selectedIds.value = selectedIds.value.filter((id) => !ids.includes(id))
  }
}

// ─── 关键字高亮 ───────────────────────────────────
function highlightText(text, kw) {
  const escaped = String(text ?? '').replace(/[<>&"']/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', '"': '&quot;', "'": '&#39;' }[c]))
  const k = kw.trim()
  if (!k) return escaped
  // 同时对「中文」和「半角」做大小写不敏感替换；只标黄首个匹配（避免破坏长文本）
  const re = new RegExp(k.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'gi')
  return escaped.replace(re, (m) => `<mark class="hl">${m}</mark>`)
}

// ─── 弹窗 ─────────────────────────────────────────
function resetForm() {
  form.id = ''
  form.title = ''
  form.text = ''
}
function openAdd() {
  resetForm()
  dialog.value = true
}
function openEdit(row) {
  editModeId.value = row.id
  form.id = row.id || ''
  form.title = row.title || ''
  form.text = row.text || ''
  dialog.value = true
  setTimeout(() => (editModeId.value = ''), 800)
}

// ─── 保存：CRUD 即时更新 UI（不依赖 reload） ──────────────
async function save() {
  const title = form.title.trim()
  const text = form.text.trim()
  if (!title || !text) {
    ElMessage.warning('标题和内容都不能为空')
    return
  }
  saving.value = true
  try {
    if (form.id) {
      // ─── 更新 ───
      const updated = await adminApi.kbUpdate(form.id, title, text)
      const entry = (updated && updated.id) ? updated : { id: form.id, title, text, updatedAt: formatNow() }
      // 就地替换
      const idx = rows.value.findIndex((r) => r.id === form.id)
      if (idx >= 0) {
        rows.value.splice(idx, 1, entry)
      } else {
        rows.value.unshift(entry)
      }
      flash('upd', form.id)
      ElMessage.success(`已更新「${title}」`)
    } else {
      // ─── 新增 ───
      const created = await adminApi.kbCreate(title, text)
      const entry = created && created.id
        ? created
        : { id: genLocalId(), title, text, updatedAt: formatNow() }
      // 插到最前面
      rows.value.unshift(entry)
      total.value += 1
      flash('new', entry.id)
      ElMessage.success(`已新增「${title}」（向量库已重建）`)
    }
    dialog.value = false
  } catch (e) {
    const msg = e.response?.data?.detail || e.response?.data?.message || e.message
    ElMessage.error('保存失败：' + msg)
  } finally {
    saving.value = false
  }
}

// ─── 删除（单条） ────────────────────────────────
async function removeOne(row) {
  try {
    await ElMessageBox.confirm(
      `确认删除「${row.title}」？删除后向量库会自动重建。`,
      '删除确认',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (_) {
    return
  }
  await doDelete(row.id)
}

async function doDelete(id) {
  try {
    await adminApi.kbDelete(id)
    rows.value = rows.value.filter((r) => r.id !== id)
    selectedIds.value = selectedIds.value.filter((x) => x !== id)
    total.value = Math.max(0, total.value - 1)
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error('删除失败：' + (e.response?.data?.detail || e.response?.data?.message || e.message))
  }
}

// ─── 批量删除 ─────────────────────────────────────
async function batchDelete() {
  const ids = [...selectedIds.value]
  if (ids.length === 0) return
  try {
    await ElMessageBox.confirm(
      `即将删除 <b>${ids.length}</b> 条知识条目，该操作不可撤销。`,
      '批量删除确认',
      {
        confirmButtonText: `删除 ${ids.length} 条`,
        cancelButtonText: '取消',
        type: 'warning',
        dangerouslyUseHTMLString: true,
      }
    )
  } catch (_) {
    return
  }

  let ok = 0
  let fail = 0
  ElMessage.info(`开始批量删除 ${ids.length} 条…`)
  for (const id of ids) {
    try {
      await adminApi.kbDelete(id)
      ok++
      rows.value = rows.value.filter((r) => r.id !== id)
      selectedIds.value = selectedIds.value.filter((x) => x !== id)
    } catch (_) {
      fail++
    }
  }
  ElMessage[fail === 0 ? 'success' : 'warning'](
    fail === 0 ? `批量删除完成：${ok} 条` : `删除完成：成功 ${ok} 条，失败 ${fail} 条`
  )
}

// ─── 工具 ─────────────────────────────────────────
function genLocalId() {
  return 'tmp-' + Math.random().toString(16).slice(2, 10)
}
function formatNow() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

onMounted(load)

// 搜索关键词变化：回到第 1 页重新加载（搜索作用于当前页数据）
watch(keyword, () => {
  page.value = 1
  load()
})
</script>

<style scoped>
.kb { padding: 4px; }
.kb-search { width: 280px; margin-right: 12px; }

/* 批量操作栏 */
.batch-bar {
  display: flex; align-items: center; gap: 14px;
  margin: 14px 0;
  padding: 10px 14px;
  background: linear-gradient(90deg, rgba(56,189,248,0.10), rgba(168,85,247,0.10));
  border: 1px solid rgba(56,189,248,0.25);
  border-radius: 10px;
}
.batch-tip { font-size: 13px; color: var(--text-2); }
.batch-tip b { color: var(--accent-1); font-weight: 700; }
.batch-tip-sub { color: var(--text-3); font-size: 12px; margin-left: 4px; }
.batch-spacer { flex: 1; }
.batch-fade-enter-active, .batch-fade-leave-active { transition: opacity .2s, transform .2s; }
.batch-fade-enter-from, .batch-fade-leave-to { opacity: 0; transform: translateY(-4px); }

/* skeleton */
.kb-skeleton { display: flex; flex-direction: column; gap: 14px; }
.skel-card {
  height: 96px;
  border-radius: 12px;
  background: linear-gradient(90deg, rgba(255,255,255,0.03), rgba(56,189,248,0.06), rgba(255,255,255,0.03));
  background-size: 200% 100%;
  animation: skel 1.4s infinite;
}
@keyframes skel { 0% { background-position: 200% 0; } 100% { background-position: -200% 0; } }

/* 卡片 */
.kb-list { display: flex; flex-direction: column; gap: 14px; }
.kb-card {
  padding: 16px 18px;
  background: rgba(8,12,28,0.5);
  border: 1px solid rgba(56,189,248,0.1);
  border-radius: 12px;
  position: relative; overflow: hidden;
  cursor: pointer;
  transition: border-color .2s, transform .2s, background .2s, box-shadow .2s;
}
.kb-card:hover {
  border-color: rgba(56,189,248,0.35);
  transform: translateY(-2px);
  box-shadow: 0 8px 24px rgba(56,189,248,0.10);
}
.kb-card::before {
  content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px;
  background: linear-gradient(180deg, var(--accent-1), var(--accent-2));
  transition: width .2s;
}
.kb-card:hover::before { width: 5px; }
.kb-card--editing { animation: editingPulse 0.6s; }
.kb-card--selected { border-color: rgba(168,85,247,0.5); background: rgba(168,85,247,0.06); }
.kb-card--selected::before { background: linear-gradient(180deg, #a855f7, #ec4899); width: 5px; }
@keyframes editingPulse {
  0%   { box-shadow: 0 0 0 0 rgba(56,189,248,0.4); }
  70%  { box-shadow: 0 0 0 8px rgba(56,189,248,0); }
  100% { box-shadow: 0 0 0 0 rgba(56,189,248,0); }
}

.oc-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; gap: 10px; }
.oc-id { display: flex; align-items: center; gap: 10px; min-width: 0; flex: 1; }
.oc-head-right { display: flex; align-items: center; gap: 4px; }
:deep(.oc-id .el-checkbox) { padding: 4px 6px; }
.oc-tag {
  font-size: 11px; padding: 3px 8px; border-radius: 6px;
  background: rgba(56,189,248,0.12); color: var(--accent-1);
  border: 1px solid rgba(56,189,248,0.25); letter-spacing: 1px;
}
.oc-title { color: #fff; font-weight: 600; font-size: 15px; letter-spacing: 1px; }
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }

.oc-body { display: grid; grid-template-columns: 2fr 1fr 1fr; gap: 16px; }
@media (max-width: 760px) { .oc-body { grid-template-columns: 1fr; } }
.oc-col--wide .oc-val { white-space: pre-wrap; word-break: break-word; }
.oc-col--right { text-align: right; }
.oc-label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 4px; text-transform: uppercase; }
.oc-val { color: #fff; font-size: 14px; font-weight: 500; }
.oc-val.oc-text { color: var(--text-2); font-weight: 400; line-height: 1.7; max-height: 7em; overflow: hidden; display: -webkit-box; -webkit-line-clamp: 4; -webkit-box-orient: vertical; }
.oc-addr { color: var(--text-3); font-size: 12px; margin-top: 3px; }
:deep(.oc-text .hl) { background: rgba(250,204,21,0.32); color: #fde68a; padding: 0 2px; border-radius: 3px; }

.oc-foot {
  margin-top: 12px; padding-top: 10px;
  border-top: 1px dashed rgba(56,189,248,0.12);
  display: flex; justify-content: space-between; align-items: center; gap: 12px;
  font-size: 12px;
}
.foot-id { color: var(--text-3); }
.hint { color: var(--accent-1); opacity: 0.8; }

.flash-new, .flash-upd {
  position: absolute; top: 12px; right: 18px;
  padding: 4px 10px; border-radius: 12px;
  font-size: 12px; font-weight: 700;
  letter-spacing: 1px;
  pointer-events: none;
}
.flash-new { background: linear-gradient(90deg, #34d399, #10b981); color: #fff; box-shadow: 0 2px 12px rgba(16,185,129,0.5); }
.flash-upd { background: linear-gradient(90deg, #fbbf24, #f59e0b); color: #0c1326; box-shadow: 0 2px 12px rgba(245,158,11,0.5); }
.flash-enter-active { animation: flashin 0.4s ease-out; }
.flash-leave-active { animation: flashout 0.4s ease-in; }
@keyframes flashin { from { transform: scale(0.5); opacity: 0; } to { transform: scale(1); opacity: 1; } }
@keyframes flashout { from { opacity: 1; } to { opacity: 0; transform: scale(1.2); } }

.link-btn { color: var(--accent-1) !important; font-weight: 600; letter-spacing: 1px; }
.link-btn--danger { color: var(--danger) !important; }

/* 弹窗 */
.kb-dialog :deep(.el-dialog) { background: #0c1326; border: 1px solid rgba(56,189,248,0.2); border-radius: 14px; }
.kb-dialog :deep(.el-dialog__title) { color: #fff; }
.kb-dialog :deep(.el-form-item__label) { color: var(--text-2); }
.kb-dialog :deep(.el-input__wrapper), .kb-dialog :deep(.el-textarea__inner) {
  background: rgba(255,255,255,0.04) !important;
  box-shadow: inset 0 0 0 1px rgba(255,255,255,0.1) !important;
  color: #fff !important;
}
.form-tip {
  font-size: 12px; color: var(--text-3);
  padding: 6px 0 0;
  border-top: 1px dashed rgba(56,189,248,0.15);
  margin-top: -4px;
}

/* 底部统计 */
.kb-stats {
  margin-top: 18px; padding: 10px 14px;
  font-size: 12px; color: var(--text-3);
  background: rgba(8,12,28,0.4);
  border-radius: 8px; text-align: center;
}
.kb-stats b { color: var(--accent-1); }

/* 分页器 */
.kb-pager {
  display: flex; justify-content: center;
  margin-top: 16px;
}
.kb-pager :deep(.el-pagination) {
  --el-pagination-bg-color: rgba(8,12,28,0.6);
  --el-pagination-text-color: var(--text-2);
  --el-pagination-button-color: var(--text-2);
  --el-pagination-button-bg-color: rgba(56,189,248,0.08);
  --el-pagination-button-disabled-color: var(--text-3);
  --el-pagination-button-disabled-bg-color: rgba(255,255,255,0.03);
  --el-pagination-hover-color: var(--accent-1);
}
.kb-pager :deep(.el-pagination .el-pager li.is-active) {
  background: linear-gradient(90deg, var(--accent-1), var(--accent-2));
  color: #fff; font-weight: 700;
  border-radius: 6px;
}
.kb-pager :deep(.el-pagination .el-pager li) {
  background: rgba(56,189,248,0.08);
  color: var(--text-2);
  border-radius: 6px;
}
.kb-pager :deep(.el-pagination .btn-prev),
.kb-pager :deep(.el-pagination .btn-next) {
  background: rgba(56,189,248,0.08);
  border-radius: 6px;
}
.kb-pager :deep(.el-pagination .el-pagination__total),
.kb-pager :deep(.el-pagination .el-pagination__jump) {
  color: var(--text-3);
}
</style>
