<template>
  <div class="waybills">
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">运单管理</div>
          <div class="panel-sub">全部运单（logistics-service），支持搜索、查看详情与推进物流状态</div>
        </div>
        <div class="head-spacer" />
        <el-input v-model="search" size="small" placeholder="搜索运单号 / 订单号" clearable
                  style="width: 200px" @input="applyFilter" />
        <el-button class="primary-btn" size="small" :loading="loading" @click="load" style="margin-left: 8px">刷 新</el-button>
      </div>

      <div v-show="loading" class="list-loading">
        <div class="list-loading__box"><div class="spinner" />数据加载中…</div>
      </div>

      <el-empty v-show="!loading && rows.length === 0" :description="search ? '本页无匹配运单' : (total === 0 ? '暂无运单' : '本页暂无数据')" />

      <div v-show="!loading && rows.length > 0" class="wb-list">
        <div v-for="w in rows" :key="w.id" class="wb-card" @click="openDetail(w)">
          <div class="wb-head">
            <div class="wb-no mono">{{ w.expressNo }}</div>
            <div class="wb-head__tags">
              <el-tag v-if="w.urgent" size="small" effect="dark" type="danger" class="urgent-tag">加急</el-tag>
              <el-tag size="small" effect="dark" :type="statusType(w.status)" round>{{ statusLabel(w.status) }}</el-tag>
            </div>
          </div>
          <div class="wb-body">
            <div class="wb-col">
              <div class="wb-label">快递公司</div>
              <div class="wb-val">{{ w.company || '—' }}</div>
              <div class="wb-addr">关联订单 {{ w.orderNo || '—' }}</div>
            </div>
            <div class="wb-col">
              <div class="wb-label">收件人</div>
              <div class="wb-val">{{ w.receiverName || '—' }}</div>
              <div class="wb-addr">{{ maskPhone(w.receiverPhone) }}</div>
            </div>
            <div class="wb-col wb-col--right">
              <div class="wb-label">物品 / 重量</div>
              <div class="wb-val">{{ w.goodsDesc || '—' }} · {{ w.weight || 0 }} kg</div>
              <div class="wb-addr">{{ formatTime(w.createdAt) }}</div>
            </div>
          </div>
          <div class="wb-foot">
            <span class="hint remark" v-if="w.remark">📝 {{ w.remark }}</span>
            <span class="hint" v-if="!w.remark">点击卡片查看详情 / 推进状态 →</span>
            <span class="wb-arrow" aria-hidden="true">›</span>
          </div>
        </div>
      </div>

      <!-- 分页器 -->
      <div v-show="!loading && total > 0" class="wb-pager">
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

    <!-- 运单详情抽屉 -->
    <el-drawer v-model="drawer" :size="560" direction="rtl" class="dark-drawer" :with-header="false">
      <div v-if="detail" class="d-content">
        <div class="d-head">
          <div class="d-title">🚚 运单详情 <el-tag v-if="detail.urgent" size="small" effect="dark" type="danger" class="urgent-tag">加急件</el-tag></div>
          <div class="d-sub mono">{{ detail.expressNo }}</div>
          <el-tag size="small" effect="dark" :type="statusType(detail.status)" round style="margin-left: 8px">
            {{ statusLabel(detail.status) }}
          </el-tag>
        </div>

        <div class="d-block">
          <div class="d-block__label">基础信息</div>
          <div class="kv"><div class="kv__k">运单号</div>
            <div class="kv__v kv__v--row mono">
              {{ detail.expressNo }}
              <el-button class="link-btn" text size="small" @click="copyText(detail.expressNo, '运单号')">📋 复制</el-button>
            </div>
          </div>
          <div class="kv"><div class="kv__k">快递公司</div><div class="kv__v">{{ detail.company || '—' }}</div></div>
          <div class="kv"><div class="kv__k">关联订单</div><div class="kv__v mono">{{ detail.orderNo || '—' }}</div></div>
          <div class="kv"><div class="kv__k">运单 ID</div><div class="kv__v mono">#{{ detail.id }}</div></div>
          <div class="kv"><div class="kv__k">创建时间</div><div class="kv__v mono">{{ formatTime(detail.createdAt) }}</div></div>
          <div class="kv"><div class="kv__k">下单备注</div><div class="kv__v">{{ detail.remark || '—' }}</div></div>
        </div>

        <div class="d-block">
          <div class="d-block__label">收件信息</div>
          <div class="kv"><div class="kv__k">收件人</div><div class="kv__v">{{ detail.receiverName || '—' }}</div></div>
          <div class="kv"><div class="kv__k">联系电话</div><div class="kv__v mono">{{ detail.receiverPhone || '—' }}</div></div>
          <div class="kv"><div class="kv__k">收件地址</div><div class="kv__v">{{ detail.receiverAddr || '—' }}</div></div>
          <div class="kv"><div class="kv__k">物品 / 重量</div><div class="kv__v">{{ detail.goodsDesc || '—' }} · {{ detail.weight || 0 }} kg</div></div>
        </div>

        <!-- 物流轨迹 -->
        <div v-if="track.length > 0" class="d-block">
          <div class="d-block__label">📍 物流轨迹</div>
          <div class="timeline">
            <div v-for="(t, i) in track" :key="i" class="tl-item" :class="`tl-item--${t.status || 'info'}`">
              <span class="tl-dot" />
              <div class="tl-body">
                <div class="tl-time mono">{{ t.time || '' }}</div>
                <div class="tl-desc">{{ t.desc || t.content || '' }}</div>
              </div>
            </div>
          </div>
        </div>

        <!-- 状态操作 -->
        <div class="d-block d-block--edit">
          <div class="d-block__label">⚙️ 物流状态操作</div>
          <div class="op-row">
            <el-button class="primary-btn" size="small" :loading="acting" :disabled="!canAdvance"
                       @click="advance">
              {{ canAdvance ? '推进到「' + statusLabel(nextStatus) + '」' : '已是终态（已签收）' }}
            </el-button>
            <el-button class="ops-btn" size="small" :loading="acting" @click="toggleException">
              {{ showingEx ? '收起异常登记' : '标记为异常' }}
            </el-button>
          </div>

          <div v-if="showingEx" class="ex-form">
            <div class="form-row">
              <div class="form-label">异常类型</div>
              <el-select v-model="exForm.exceptionType" size="small" class="form-input" placeholder="选择异常类型">
                <el-option label="破损" value="破损" />
                <el-option label="丢件" value="丢件" />
                <el-option label="滞留" value="滞留" />
                <el-option label="退回" value="退回" />
                <el-option label="地址有误" value="地址有误" />
              </el-select>
            </div>
            <div class="form-row">
              <div class="form-label">异常说明</div>
              <el-input v-model="exForm.detail" size="small" type="textarea" :rows="2"
                        placeholder="补充说明（可选）" class="form-input" />
            </div>
            <el-button class="primary-btn--alt" size="small" :loading="acting" @click="markException">确认标记异常</el-button>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api'

const SEQ = ['CREATED', 'COLLECTED', 'TRANSPORT', 'DISPATCH', 'SIGNED']
const STATUS_LABEL = {
  CREATED: '已创建', COLLECTED: '已揽收', TRANSPORT: '运输中',
  DISPATCH: '派送中', SIGNED: '已签收', EXCEPTION: '异常',
  CANCELLED: '已取消'
}
const STATUS_TYPE = {
  CREATED: 'info', COLLECTED: 'primary', TRANSPORT: '',
  DISPATCH: 'warning', SIGNED: 'success', EXCEPTION: 'danger',
  CANCELLED: 'info'
}

const all = ref([])
const rows = ref([])
const search = ref('')
const loading = ref(true)
const page = ref(1)
const size = ref(10)
const total = ref(0)
const drawer = ref(false)
const detail = ref(null)
const track = ref([])
const acting = ref(false)
const showingEx = ref(false)
const exForm = ref({ exceptionType: '破损', detail: '' })

const canAdvance = computed(() => {
  if (!detail.value) return false
  const i = SEQ.indexOf(detail.value.status)
  return i >= 0 && i < SEQ.length - 1
})
const nextStatus = computed(() => {
  if (!detail.value) return ''
  const i = SEQ.indexOf(detail.value.status)
  return i >= 0 && i < SEQ.length - 1 ? SEQ[i + 1] : ''
})

async function load() {
  loading.value = true
  try {
    const resp = await adminApi.waybillList(page.value, size.value)
    all.value = resp.data?.items || []
    total.value = resp.data?.total ?? all.value.length
    applyFilter()
  } catch (e) {
    ElMessage.error('加载运单失败：' + (e.response?.data?.message || e.message))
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

function applyFilter() {
  const q = (search.value || '').trim().toLowerCase()
  rows.value = q
    ? all.value.filter(w =>
        (w.expressNo || '').toLowerCase().includes(q) ||
        (w.orderNo || '').toLowerCase().includes(q))
    : all.value
}

async function openDetail(w) {
  detail.value = w
  showingEx.value = false
  track.value = []
  drawer.value = true
  // 拉取最新详情 + 轨迹
  try {
    const resp = await adminApi.waybillDetail(w.expressNo)
    detail.value = resp.data || w
    const t = await adminApi.expressTrack(w.expressNo)
    const arr = Array.isArray(t) ? t : (t.data || [])
    track.value = arr
  } catch (e) {
    // 详情拉取失败不阻断抽屉
  }
}

async function advance() {
  if (!canAdvance.value) return
  acting.value = true
  try {
    await adminApi.waybillChangeStatus(detail.value.expressNo, nextStatus.value, '', '')
    ElMessage.success('已推进到「' + STATUS_LABEL[nextStatus.value] + '」')
    await refreshAfterAction()
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  } finally {
    acting.value = false
  }
}

async function markException() {
  if (!detail.value) return
  acting.value = true
  try {
    await adminApi.waybillChangeStatus(
      detail.value.expressNo, 'EXCEPTION', exForm.value.exceptionType, exForm.value.detail)
    ElMessage.success('已标记为异常：' + exForm.value.exceptionType)
    showingEx.value = false
    await refreshAfterAction()
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  } finally {
    acting.value = false
  }
}

function toggleException() { showingEx.value = !showingEx.value }

async function refreshAfterAction() {
  await load()
  if (detail.value) {
    const fresh = all.value.find(w => w.expressNo === detail.value.expressNo)
    if (fresh) detail.value = fresh
  }
}

function statusLabel(s) { return STATUS_LABEL[s] || s || '—' }
function statusType(s) { return STATUS_TYPE[s] || 'info' }
function maskPhone(p) {
  if (!p) return '—'
  return p.length === 11 ? p.replace(/(\d{3})\d{4}(\d{4})/, '$1****$2') : p
}
function formatTime(t) {
  if (!t) return '—'
  const d = new Date(t)
  if (isNaN(d.getTime())) return String(t)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}
async function copyText(text, label) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success((label || '内容') + '已复制')
  } catch {
    ElMessage.warning('复制失败，请手动复制')
  }
}

load()
</script>

<style scoped>
.panel { background: rgba(15,23,42,0.45); border: 1px solid var(--line); border-radius: 16px; padding: 20px 22px; }
.panel-head { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; flex-wrap: wrap; }
.panel-title { font-size: 18px; font-weight: 700; color: #fff; letter-spacing: 1px; }
.panel-sub { font-size: 12px; color: var(--text-3); margin-top: 4px; }
.head-spacer { flex: 1; }
.wb-list { display: flex; flex-direction: column; gap: 12px; }
.wb-card { padding: 16px 18px; background: rgba(15,23,42,0.7); border: 1px solid rgba(56,189,248,0.12); border-radius: 12px; position: relative; overflow: hidden; cursor: pointer; transition: all .2s ease; }
.wb-card::before { content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px; background: linear-gradient(180deg, #38bdf8, #a78bfa); }
.wb-card:hover { background: rgba(15,23,42,0.95); border-color: rgba(56,189,248,0.35); transform: translateY(-1px); box-shadow: 0 8px 24px rgba(56,189,248,0.12); }
.wb-head { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; }
.wb-head__tags { display: inline-flex; align-items: center; gap: 6px; }
.wb-no { font-size: 15px; font-weight: 700; color: #fff; letter-spacing: .5px; }
.urgent-tag { animation: urgentPulse 1.2s ease-in-out infinite; }
@keyframes urgentPulse {
  0%, 100% { box-shadow: 0 0 0 0 rgba(244,63,94,0.55); }
  50% { box-shadow: 0 0 0 4px rgba(244,63,94,0); }
}
.hint.remark { color: #fda4af; max-width: 70%; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.wb-body { display: flex; gap: 18px; flex-wrap: wrap; }
.wb-col { flex: 1; min-width: 140px; }
.wb-col--right { text-align: right; }
.wb-label { font-size: 11px; color: var(--text-3); letter-spacing: 1.5px; margin-bottom: 4px; }
.wb-val { font-size: 14px; color: var(--text); font-weight: 500; }
.wb-addr { font-size: 11px; color: var(--text-3); margin-top: 4px; }
.wb-foot { display: flex; align-items: center; justify-content: space-between; margin-top: 12px; padding-top: 10px; border-top: 1px dashed rgba(56,189,248,0.15); }
.wb-foot .hint { font-size: 12px; color: var(--text-3); }
.wb-arrow { font-size: 20px; color: var(--text-3); transition: all .15s ease; }
.wb-card:hover .wb-arrow { transform: translateX(4px); color: var(--accent-1); }

/* 分页器 */
.wb-pager { display: flex; justify-content: center; margin-top: 18px; }
.wb-pager :deep(.el-pagination) {
  --el-pagination-bg-color: rgba(15,23,42,0.6);
  --el-pagination-text-color: var(--text-2);
  --el-pagination-button-color: var(--text-2);
  --el-pagination-button-bg-color: rgba(56,189,248,0.08);
  --el-pagination-button-disabled-color: var(--text-3);
  --el-pagination-button-disabled-bg-color: rgba(255,255,255,0.03);
  --el-pagination-hover-color: var(--accent-1);
}
.wb-pager :deep(.el-pagination .el-pager li.is-active) {
  background: linear-gradient(90deg, var(--accent-1), var(--accent-2));
  color: #fff; font-weight: 700; border-radius: 6px;
}
.wb-pager :deep(.el-pagination .el-pager li) {
  background: rgba(56,189,248,0.08); color: var(--text-2); border-radius: 6px;
}
.wb-pager :deep(.el-pagination .btn-prev),
.wb-pager :deep(.el-pagination .btn-next) {
  background: rgba(56,189,248,0.08); border-radius: 6px;
}
.wb-pager :deep(.el-pagination .el-pagination__total),
.wb-pager :deep(.el-pagination .el-pagination__jump) { color: var(--text-3); }

/* 列表加载占位 */
.list-loading { display: flex; align-items: center; justify-content: center; padding: 50px 0; }
.list-loading__box { display: inline-flex; align-items: center; gap: 10px; color: var(--text-2); font-size: 14px; }
.spinner {
  display: inline-block; width: 18px; height: 18px;
  border: 2px solid rgba(56,189,248,0.3); border-top-color: #38bdf8;
  border-radius: 50%; animation: spin .8s linear infinite;
  margin-right: 8px; vertical-align: middle;
}
@keyframes spin { to { transform: rotate(360deg); } }

/* 抽屉内容（模板内元素，scoped 生效） */
.d-content { padding: 18px 22px; color: var(--text); }
.d-head { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 16px; padding-bottom: 14px; border-bottom: 1px solid rgba(56,189,248,0.18); }
.d-title { font-size: 17px; font-weight: 700; color: #fff; letter-spacing: 1px; }
.d-sub { font-size: 13px; color: var(--text-3); }
.d-block { margin-bottom: 14px; padding: 12px 14px; border-radius: 10px; background: rgba(15,23,42,0.6); border: 1px solid rgba(56,189,248,0.12); }
.d-block__label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 10px; text-transform: uppercase; }
.d-block--edit { background: rgba(56,189,248,0.04); border-color: rgba(56,189,248,0.22); }
.kv { display: flex; gap: 10px; padding: 5px 0; font-size: 13px; }
.kv__k { color: var(--text-3); width: 64px; letter-spacing: 1px; flex-shrink: 0; }
.kv__v { color: var(--text); flex: 1; word-break: break-all; }
.kv__v--row { display: flex; align-items: center; gap: 8px; }
.timeline { display: flex; flex-direction: column; gap: 0; }
.tl-item { position: relative; padding: 0 0 14px 20px; border-left: 2px solid rgba(56,189,248,0.25); }
.tl-item::before { content: ''; position: absolute; left: -6px; top: 2px; width: 10px; height: 10px; border-radius: 50%; background: var(--accent-1); box-shadow: 0 0 8px var(--accent-1); }
.tl-item--exception::before { background: #f87171; box-shadow: 0 0 8px #f87171; }
.tl-item--signed::before { background: #34d399; box-shadow: 0 0 8px #34d399; }
.tl-time { font-size: 12px; color: var(--text-3); }
.tl-desc { font-size: 13px; color: var(--text); margin-top: 2px; }
.op-row { display: flex; gap: 10px; flex-wrap: wrap; margin-bottom: 10px; }
.ex-form { margin-top: 6px; padding-top: 12px; border-top: 1px dashed rgba(56,189,248,0.2); }
.form-row { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; }
.form-label { width: 72px; font-size: 13px; color: var(--text-2); flex-shrink: 0; }
.form-input { flex: 1; }
:deep(.el-drawer__body) { padding: 0; }
</style>
