<template>
  <div class="order">
    <div class="panel">
      <div class="panel-head">
        <div class="panel-title">寄件下单</div>
        <div class="panel-sub">填好信息后点击提交，系统会自动估算运费并生成运单</div>
      </div>

      <el-form :model="f" label-position="top" class="form">
        <div class="grid">
          <div class="col">
            <div class="col-title">寄件人</div>
            <el-form-item label="姓名"><el-input v-model="f.senderName" /></el-form-item>
            <el-form-item label="电话">
              <el-input v-model="f.senderPhone" placeholder="1 开头，11 位" />
            </el-form-item>
            <el-form-item label="地址"><el-input v-model="f.senderAddr" /></el-form-item>
          </div>
          <div class="col">
            <div class="col-title">收件人</div>
            <el-form-item label="姓名"><el-input v-model="f.receiverName" /></el-form-item>
            <el-form-item label="电话">
              <el-input v-model="f.receiverPhone" placeholder="1 开头，11 位" />
            </el-form-item>
            <el-form-item label="地址"><el-input v-model="f.receiverAddr" /></el-form-item>
          </div>
        </div>

        <div class="grid two">
          <el-form-item label="物品描述"><el-input v-model="f.goodsDesc" /></el-form-item>
          <el-form-item label="重量 (kg)">
            <el-input-number v-model="f.weight" :min="0.1" :step="0.5" :precision="1" />
          </el-form-item>
        </div>

        <div class="actions">
          <el-button class="primary-btn" size="large" :loading="submitting"
                     @click="submit">提交下单</el-button>
        </div>
      </el-form>

      <transition name="fade-slide">
        <div v-if="result" class="result">
          <div class="result-title">
            {{ result.replayed ? '订单已存在（重复提交）' : '下单成功 ✓' }}
          </div>
          <div class="result-row">
            <span class="rlabel">订单号</span>
            <span class="rvalue mono">{{ result.orderNo }}</span>
          </div>
          <div class="result-row">
            <span class="rlabel">运单号</span>
            <span class="rvalue mono">{{ result.expressNo || '生成中' }}</span>
          </div>
          <div class="result-hint">前往「快递查询」页面，输入运单号可查看实时轨迹</div>
        </div>
      </transition>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const f = ref({
  senderName: '', senderPhone: '', senderAddr: '',
  receiverName: '', receiverPhone: '', receiverAddr: '',
  goodsDesc: '', weight: 1
})
const result = ref(null)
const orderNo = ref('')     // 天然幂等键：本次提交生成、重试复用，成功后重置
const submitting = ref(false)

function genOrderNo() {
  // 前端幂等键：天然去重；最大长度 ≤ DB order_no 列长度（64）
  if (window.crypto && window.crypto.randomUUID) return 'ORD-' + window.crypto.randomUUID()  // "ORD-"+UUID = 40 字符
  return ('ORD-' + Date.now() + '-' + Math.random().toString(16).slice(2)).slice(0, 50)
}

async function submit() {
  // 简单的本地校验
  if (!f.value.receiverName || !f.value.receiverPhone || !f.value.receiverAddr) {
    ElMessage.warning('请填写完整的收件人信息')
    return
  }
  if (!/^1\d{10}$/.test(f.value.receiverPhone)) {
    ElMessage.warning('收件人手机号需 1 开头 11 位')
    return
  }
  // 首次提交生成单号；失败重试复用同一单号，由服务端天然幂等去重
  if (!orderNo.value) orderNo.value = genOrderNo()
  submitting.value = true
  try {
    const r = await api.createOrder({ ...f.value, orderNo: orderNo.value })
    result.value = {
      orderNo: r.data?.orderNo,
      expressNo: r.data?.expressNo,
      replayed: !!r.data?.replayed
    }
    if (r.data?.replayed) {
      ElMessage.warning('检测到重复提交，已返回已有订单')
    } else {
      ElMessage.success('下单成功')
    }
    orderNo.value = ''   // 成功后重置，下一笔订单用新单号

    // ① 切到「我的订单」页；② 等订单列表刷新后自动打开支付抽屉，引导立即付运费
    const createdOrderNo = result.value.orderNo
    window.dispatchEvent(new Event('goto-orders'))
    await new Promise(r => setTimeout(r, 260))   // 等 App.vue 完成 tab 切换 + OrdersView 挂载
    window.dispatchEvent(new CustomEvent('pay-after-order', {
      detail: { orderNo: createdOrderNo }
    }))
  } catch (e) {
    ElMessage.error('下单失败：' + (e.response?.data?.message || e.message))
    // 失败不重置 orderNo：用户重试同一笔时复用单号，服务端幂等去重
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.order { padding: 4px; }
.panel {
  background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
  border: 1px solid rgba(56,189,248,0.15);
  border-radius: 14px;
  padding: 22px 24px;
  box-shadow: 0 18px 50px rgba(0,0,0,0.3);
}
.panel-head { margin-bottom: 18px; padding-bottom: 14px; border-bottom: 1px solid rgba(56,189,248,0.12); }
.panel-title { color: #fff; font-size: 16px; font-weight: 600; letter-spacing: 1px; }
.panel-sub   { color: var(--text-3); font-size: 12px; margin-top: 4px; }

.form .el-form-item { margin-bottom: 14px; }
.form :deep(.el-form-item__label) { color: var(--text-2) !important; font-size: 12px; letter-spacing: 1px; }

/* 输入框深色底由 main.js 的 applyDarkInputTheme() 统一改 EP 变量完成
   （EP 2.14 用 background-color 长属性 + --el-fill-color-blank 纯白，
     局部 background 简属性盖不住）。这里只做本页的圆角/聚焦/光标微调。 */
.form :deep(.el-input__wrapper) {
  border-radius: 8px !important;
  transition: box-shadow .18s, background-color .18s;
}
.form :deep(.el-input__wrapper:hover) {
  background-color: rgba(255, 255, 255, 0.07) !important;
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.24) !important;
}
.form :deep(.el-input__wrapper.is-focus),
.form :deep(.el-input__wrapper:focus-within) {
  background-color: rgba(255, 255, 255, 0.07) !important;
  box-shadow: inset 0 0 0 1px rgba(56, 189, 248, 0.65) !important;
}
.form :deep(.el-input__inner) {
  background: transparent !important;
  caret-color: #7dd3fc;
}
.form :deep(.el-input__inner:focus) { outline: none; }
/* Chrome 自动填充的黄色底*/
.form :deep(input:-webkit-autofill),
.form :deep(input:-webkit-autofill:hover),
.form :deep(input:-webkit-autofill:focus) {
  -webkit-text-fill-color: #fff !important;
  -webkit-box-shadow: 0 0 0 1000px rgba(255, 255, 255, 0.04) inset !important;
  caret-color: #7dd3fc !important;
  transition: background-color 9999s ease-in-out 0s;
}

.grid {
  display: grid; grid-template-columns: 1fr 1fr; gap: 24px;
  margin-bottom: 6px;
}
@media (max-width: 720px) { .grid { grid-template-columns: 1fr; } }
.col { padding: 16px; background: rgba(8,12,28,0.4); border-radius: 12px; border: 1px solid rgba(56,189,248,0.08); }
.col-title {
  font-size: 12px; letter-spacing: 3px; color: var(--accent-1);
  margin-bottom: 8px; padding-bottom: 6px; border-bottom: 1px dashed rgba(56,189,248,0.2);
}

.grid.two { grid-template-columns: 2fr 1fr; padding: 14px 16px; background: rgba(8,12,28,0.4); border-radius: 12px; border: 1px solid rgba(56,189,248,0.08); }

.actions { margin-top: 18px; text-align: right; }

.result {
  margin-top: 18px;
  padding: 18px 22px;
  background: linear-gradient(135deg, rgba(52,211,153,0.12), rgba(56,189,248,0.08));
  border: 1px solid rgba(52,211,153,0.35);
  border-radius: 12px;
}
.result-title { color: #34d399; font-weight: 700; letter-spacing: 2px; margin-bottom: 8px; }
.result-row {
  display: flex; align-items: center; gap: 12px;
}
.rlabel { color: var(--text-3); font-size: 12px; letter-spacing: 2px; }
.rvalue { color: #fff; font-weight: 600; font-size: 18px; }
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }
.result-hint { color: var(--text-3); font-size: 12px; margin-top: 8px; }

.fade-slide-enter-active, .fade-slide-leave-active { transition: opacity .25s, transform .25s; }
.fade-slide-enter-from { opacity: 0; transform: translateY(8px); }
.fade-slide-leave-to   { opacity: 0; transform: translateY(-8px); }
</style>
