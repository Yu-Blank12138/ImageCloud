<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import PageHeader from '../components/PageHeader.vue'
import PageSizeSelect from '../components/PageSizeSelect.vue'
import { getActiveSession } from '../auth/session'
import { useAutoDismiss } from '../utils/autoDismiss'
import {
  createCoupon,
  deleteCoupon,
  fetchCoupons,
  lastCouponPage,
  updateCoupon,
  type AdminCoupon,
  type CouponPayload,
  type CouponScope,
  type CouponStatus,
  type CouponType,
  type CouponValidType,
} from '../admin/coupons'

const STATUS_LABELS: Record<CouponStatus, string> = { DRAFT: '草稿', ACTIVE: '生效中', DISABLED: '已停用' }
const TYPE_LABELS: Record<CouponType, string> = { AMOUNT: '满减券', DISCOUNT: '折扣券' }
const SCOPE_LABELS: Record<CouponScope, string> = { ALL: '通用', CAPACITY_PACK: '空间扩容', VIP: 'VIP 会员' }

const coupons = ref<AdminCoupon[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(true)
const saving = ref(false)
const deleting = ref(false)
const errorText = ref('')
const message = ref('')
// 普通操作提示展示 2 秒后自动消失，错误信息保留在页面顶部。
useAutoDismiss(message)
const filters = reactive({
  code: '',
  name: '',
  couponType: '',
  applyScope: '',
  status: '',
  createdFrom: '',
  createdTo: '',
})
const deleteTarget = ref<AdminCoupon | null>(null)
// 启用与停用属于对外发放状态的变更，统一走确认弹窗，避免误触。
const statusTarget = ref<AdminCoupon | null>(null)
const statusChanging = ref(false)
const editor = ref<{ mode: 'create' | 'edit'; id: string | null } | null>(null)
const formError = ref('')
// 筛选条件默认收起，避免在列表上方长期占用一整行空间。
const filterOpen = ref(false)
const filterWrap = ref<HTMLElement | null>(null)
let controller: AbortController | null = null

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))

// 已生效的条件数量，收起筛选面板后仍能提示列表被筛选过。
const activeFilterCount = computed(() => {
  let count = 0
  if (filters.code.trim()) count += 1
  if (filters.name.trim()) count += 1
  if (filters.couponType) count += 1
  if (filters.applyScope) count += 1
  if (filters.status) count += 1
  if (filters.createdFrom) count += 1
  if (filters.createdTo) count += 1
  return count
})

function toggleFilters() {
  filterOpen.value = !filterOpen.value
}

/** 点击筛选区域之外时收起面板，避免遮挡列表操作。 */
function onDocumentPointerDown(event: PointerEvent) {
  if (!filterOpen.value) return
  if (filterWrap.value?.contains(event.target as Node)) return
  filterOpen.value = false
}

// 表单草稿：金额按元填写，提交前统一换算为分；-1 表示不限的字段保留原始输入。
const form = reactive({
  code: '',
  name: '',
  description: '',
  couponType: 'AMOUNT' as CouponType,
  amountYuan: '',
  percent: '',
  maxDiscountYuan: '',
  minOrderYuan: '0',
  applyScope: 'ALL' as CouponScope,
  totalCount: '100',
  perUserLimit: '1',
  validType: 'FIXED' as CouponValidType,
  validFrom: '',
  validTo: '',
  validDays: '30',
  status: 'DRAFT' as CouponStatus,
})

// 左侧券面预览：随表单实时变化，让管理员在提交前看到用户视角的券面。
const faceText = computed(() => {
  if (form.couponType === 'AMOUNT') {
    const cents = parseYuan(form.amountYuan)
    return cents && cents > 0 ? `¥${formatMoney(cents)}` : '¥ --'
  }
  const percent = Number(form.percent)
  return validPercent(percent) ? discountLabel(percent) : '-- 折'
})

const thresholdText = computed(() => {
  const cents = parseYuan(form.minOrderYuan)
  if (cents === null) return '门槛填写有误'
  return cents === 0 ? '无门槛' : `满 ¥${formatMoney(cents)} 可用`
})

const validityText = computed(() => {
  if (form.validType === 'FIXED') {
    if (!form.validFrom && !form.validTo) return '待选择起止日期'
    return `${form.validFrom || '开始'} 至 ${form.validTo || '结束'}`
  }
  const days = Number(form.validDays)
  return Number.isInteger(days) && days > 0 ? `领取后 ${days} 天有效` : '待填写有效天数'
})

function token() {
  return getActiveSession()?.accessToken ?? ''
}

/** 把分格式化为两位小数的元，便于金额列对齐。 */
function formatMoney(cents: number) {
  return (cents / 100).toFixed(2)
}

/** 把元输入解析为分，非法输入返回 null。 */
function parseYuan(text: string) {
  const value = text.trim()
  if (!value || !/^\d+(\.\d{1,2})?$/.test(value)) return null
  return Math.round(Number(value) * 100)
}

/** 折扣百分比是否在 1–99 的合法闭集内。 */
function validPercent(percent: number) {
  return Number.isInteger(percent) && percent >= 1 && percent <= 99
}

/** 把折扣百分比显示为「8 折 / 8.5 折」。 */
function discountLabel(percent: number | null) {
  if (percent === null) return '—'
  const value = percent / 10
  return Number.isInteger(value) ? `${value} 折` : `${value.toFixed(1)} 折`
}

/** 列表中的优惠规则摘要。 */
function ruleText(coupon: AdminCoupon) {
  if (coupon.couponType === 'AMOUNT') {
    return `减 ¥${formatMoney(coupon.discountAmountCents ?? 0)}`
  }
  const base = discountLabel(coupon.discountPercent)
  return coupon.maxDiscountCents ? `${base} · 封顶 ¥${formatMoney(coupon.maxDiscountCents)}` : base
}

/** 列表中的门槛摘要。 */
function thresholdOf(coupon: AdminCoupon) {
  return coupon.minOrderCents === 0 ? '无门槛' : `满 ¥${formatMoney(coupon.minOrderCents)}`
}

/** 列表中的有效期摘要。 */
function validityOf(coupon: AdminCoupon) {
  if (coupon.validType === 'FIXED') {
    return `${coupon.validFrom ?? '—'} 至 ${coupon.validTo ?? '—'}`
  }
  return `领取后 ${coupon.validDays ?? '—'} 天`
}

/** 固定区间券是否已过有效期结束日，仅用于列表提示。 */
function isExpired(coupon: AdminCoupon) {
  if (coupon.validType !== 'FIXED' || !coupon.validTo) return false
  const now = new Date()
  const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
  return coupon.validTo < today
}

/** 发放进度条宽度，不限量时返回 null 表示不绘制。 */
function issuedPercent(coupon: AdminCoupon) {
  if (coupon.totalCount < 0) return null
  if (coupon.totalCount === 0) return 100
  return Math.min(100, Math.round((coupon.issuedCount / coupon.totalCount) * 100))
}

/** 把后端返回的本地日期时间压成「日期 时:分」。 */
function timeText(value: string | null) {
  return value ? value.replace('T', ' ').slice(0, 16) : '—'
}

/** 组装查询条件，日期区间补齐当天的首尾时刻。 */
function queryFilters() {
  return {
    code: filters.code.trim() || undefined,
    name: filters.name.trim() || undefined,
    couponType: filters.couponType || undefined,
    applyScope: filters.applyScope || undefined,
    status: filters.status || undefined,
    createdAtStart: filters.createdFrom ? `${filters.createdFrom}T00:00:00` : undefined,
    createdAtEnd: filters.createdTo ? `${filters.createdTo}T23:59:59` : undefined,
  }
}

/** 加载指定页，当前页因删除越界时自动回到最后一个合法页。 */
async function loadPage(target: number) {
  const signal = controller?.signal
  if (!signal) return
  let result = await fetchCoupons(target, pageSize.value, queryFilters(), token(), signal)
  while (result.page > lastCouponPage(result)) {
    const last = lastCouponPage(result)
    result = await fetchCoupons(last, result.pageSize, queryFilters(), token(), signal)
  }
  coupons.value = result.records
  total.value = result.total
  page.value = result.page
  pageSize.value = result.pageSize
}

/** 首次加载与刷新：重建取消令牌后读取当前页。 */
async function loadAll() {
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  errorText.value = ''
  try {
    await loadPage(page.value)
  } catch (cause) {
    if ((cause as Error).name !== 'AbortError') errorText.value = (cause as Error).message
  } finally {
    loading.value = false
  }
}

/** 应用筛选并回到第一页，同时收起筛选面板。 */
async function applyFilters() {
  filterOpen.value = false
  page.value = 1
  loading.value = true
  errorText.value = ''
  try {
    await loadPage(1)
  } catch (cause) {
    if ((cause as Error).name !== 'AbortError') errorText.value = (cause as Error).message
  } finally {
    loading.value = false
  }
}

/** 重置只清空筛选条件，不触发查询，避免重复请求。 */
function resetFilters() {
  Object.assign(filters, { code: '', name: '', couponType: '', applyScope: '', status: '', createdFrom: '', createdTo: '' })
}

/** 翻页。 */
async function changePage(next: number) {
  if (next < 1 || next > totalPages.value) return
  loading.value = true
  try {
    await loadPage(next)
  } catch (cause) {
    errorText.value = (cause as Error).message
  } finally {
    loading.value = false
  }
}

/** 打开新建或编辑弹窗，编辑时把现有值填入草稿。 */
function openEditor(coupon?: AdminCoupon) {
  formError.value = ''
  if (!coupon) {
    editor.value = { mode: 'create', id: null }
    Object.assign(form, {
      code: '',
      name: '',
      description: '',
      couponType: 'AMOUNT' as CouponType,
      amountYuan: '',
      percent: '',
      maxDiscountYuan: '',
      minOrderYuan: '0',
      applyScope: 'ALL' as CouponScope,
      totalCount: '100',
      perUserLimit: '1',
      validType: 'FIXED' as CouponValidType,
      validFrom: '',
      validTo: '',
      validDays: '30',
      status: 'DRAFT' as CouponStatus,
    })
    return
  }
  editor.value = { mode: 'edit', id: coupon.id }
  Object.assign(form, {
    code: coupon.code,
    name: coupon.name,
    description: coupon.description ?? '',
    couponType: coupon.couponType,
    amountYuan: coupon.discountAmountCents === null ? '' : formatMoney(coupon.discountAmountCents),
    percent: coupon.discountPercent === null ? '' : String(coupon.discountPercent),
    maxDiscountYuan: coupon.maxDiscountCents === null ? '' : formatMoney(coupon.maxDiscountCents),
    minOrderYuan: formatMoney(coupon.minOrderCents),
    applyScope: coupon.applyScope,
    totalCount: String(coupon.totalCount),
    perUserLimit: String(coupon.perUserLimit),
    validType: coupon.validType,
    validFrom: coupon.validFrom ?? '',
    validTo: coupon.validTo ?? '',
    validDays: coupon.validDays === null ? '30' : String(coupon.validDays),
    status: coupon.status,
  })
}

/** 保存期间禁止关闭弹窗，避免请求结果无处落点。 */
function closeEditor() {
  if (saving.value) return
  editor.value = null
}

/**
 * 校验草稿并组装请求体，非法输入返回 null 并写入弹窗内错误提示。
 */
function buildPayload(): CouponPayload | null {
  const fail = (text: string) => {
    formError.value = text
    return null
  }
  const name = form.name.trim()
  if (!name) return fail('请填写优惠券名称。')
  if (name.length > 32) return fail('优惠券名称不能超过 32 个字符。')
  if (form.description.length > 128) return fail('使用说明不能超过 128 个字符。')

  const code = form.code.trim()
  if (editor.value?.mode === 'create') {
    if (!code) return fail('请填写券码。')
    if (code.length > 32) return fail('券码不能超过 32 个字符。')
    if (!/^[A-Za-z0-9_-]+$/.test(code)) return fail('券码只能包含字母、数字、下划线与短横线。')
  }

  const minOrderCents = parseYuan(form.minOrderYuan)
  if (minOrderCents === null || minOrderCents < 0) return fail('使用门槛请填写不小于 0 的金额，最多两位小数。')

  const totalCount = Number(form.totalCount)
  if (!Number.isInteger(totalCount) || totalCount === 0 || totalCount < -1) {
    return fail('发行总量请填写大于 0 的整数，或填 -1 表示不限量。')
  }
  const perUserLimit = Number(form.perUserLimit)
  if (!Number.isInteger(perUserLimit) || perUserLimit === 0 || perUserLimit < -1) {
    return fail('每人限领请填写大于 0 的整数，或填 -1 表示不限制。')
  }

  const payload: CouponPayload = {
    name,
    description: form.description.trim(),
    couponType: form.couponType,
    minOrderCents,
    applyScope: form.applyScope,
    totalCount,
    perUserLimit,
    validType: form.validType,
    status: form.status,
  }

  if (form.couponType === 'AMOUNT') {
    const amount = parseYuan(form.amountYuan)
    if (amount === null || amount <= 0) return fail('满减券请填写大于 0 的减免金额。')
    payload.discountAmountCents = amount
  } else {
    const percent = Number(form.percent)
    if (!validPercent(percent)) return fail('折扣百分比请填写 1 到 99 的整数，80 表示 8 折。')
    payload.discountPercent = percent
    if (form.maxDiscountYuan.trim()) {
      const max = parseYuan(form.maxDiscountYuan)
      if (max === null || max <= 0) return fail('折扣封顶请填写大于 0 的金额，或留空表示不封顶。')
      payload.maxDiscountCents = max
    }
  }

  if (form.validType === 'FIXED') {
    if (!form.validFrom || !form.validTo) return fail('固定有效期需要同时选择开始与结束日期。')
    if (form.validFrom > form.validTo) return fail('有效期开始日期不能晚于结束日期。')
    payload.validFrom = form.validFrom
    payload.validTo = form.validTo
  } else {
    const days = Number(form.validDays)
    if (!Number.isInteger(days) || days < 1) return fail('领取后有效天数请填写大于等于 1 的整数。')
    payload.validDays = days
  }

  if (editor.value?.mode === 'create') payload.code = code
  return payload
}

/** 提交新建或编辑。 */
async function submitEditor() {
  if (saving.value || !editor.value) return
  formError.value = ''
  const payload = buildPayload()
  if (!payload) return
  const mode = editor.value.mode
  const id = editor.value.id
  saving.value = true
  try {
    if (mode === 'create') {
      await createCoupon(payload, token(), new AbortController().signal)
      message.value = '优惠券已发布。'
    } else if (id) {
      // 修改接口从请求体读取目标 ID，省略未修改的字段即保持原值。
      await updateCoupon({ ...payload, id }, token(), new AbortController().signal)
      message.value = '优惠券已更新。'
    }
    editor.value = null
    if (mode === 'create') page.value = 1
    loading.value = true
    await loadPage(page.value)
  } catch (cause) {
    formError.value = (cause as Error).message
  } finally {
    saving.value = false
    loading.value = false
  }
}

/** 点击启用或停用只打开确认弹窗，不直接改变发放状态。 */
function toggleStatus(coupon: AdminCoupon) {
  statusTarget.value = coupon
}

/** 提交期间禁止关闭确认弹窗，避免请求结果无处落点。 */
function closeStatusDialog() {
  if (statusChanging.value) return
  statusTarget.value = null
}

/** 确认启用或停用模板，停用后不再发放，已领取的券不受影响。 */
async function confirmToggleStatus() {
  if (!statusTarget.value || statusChanging.value) return
  const target = statusTarget.value
  const next: CouponStatus = target.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  statusChanging.value = true
  try {
    await updateCoupon({ id: target.id, status: next }, token(), new AbortController().signal)
    statusTarget.value = null
    message.value = next === 'ACTIVE' ? '优惠券已生效。' : '优惠券已停用。'
    loading.value = true
    await loadPage(page.value)
  } catch (cause) {
    // 失败时保留弹窗，便于在确认框内直接重试。
    message.value = (cause as Error).message
  } finally {
    statusChanging.value = false
    loading.value = false
  }
}

/** 删除需要二次确认，提交期间禁用按钮。 */
async function submitDelete() {
  if (!deleteTarget.value || deleting.value) return
  deleting.value = true
  try {
    await deleteCoupon(deleteTarget.value.id, token(), new AbortController().signal)
    deleteTarget.value = null
    message.value = '优惠券已删除。'
    loading.value = true
    await loadPage(page.value)
  } catch (cause) {
    message.value = (cause as Error).message
  } finally {
    deleting.value = false
    loading.value = false
  }
}

onMounted(() => {
  document.addEventListener('pointerdown', onDocumentPointerDown)
  void loadAll()
})
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown)
  controller?.abort()
})
</script>

<template>
  <section class="admin-coupons">
    <PageHeader title="优惠券管理" kicker="ADMIN" section="管理"
                description="发布与维护优惠券模板，控制发放量、有效期与适用范围；领取与核销计数由数据库原子累加。">
      <template #actions>
        <button type="button" class="ghost" @click="loadAll">刷新</button>
        <button type="button" class="primary" @click="openEditor()">新建优惠券</button>
      </template>
    </PageHeader>

    <p v-if="message" class="notice">{{ message }}</p>
    <p v-if="errorText" class="notice error">{{ errorText }}</p>

    <div class="panel">
      <div class="panel-head">
        <div>
          <h3>优惠券模板</h3>
          <p class="panel-sub">券码与名称按包含匹配，其余条件精确匹配；列表按模板 ID 倒序。</p>
        </div>
        <div class="panel-tools">
          <div ref="filterWrap" class="filter-wrap">
            <button type="button" class="ghost filter-toggle"
                    :class="{ applied: activeFilterCount > 0 }" @click="toggleFilters">
              筛选
              <span v-if="activeFilterCount" class="filter-count">{{ activeFilterCount }}</span>
            </button>

            <div v-if="filterOpen" class="filter-panel" role="group" aria-label="优惠券筛选条件">
              <div class="filter-grid">
                <label class="filter-field">
                  <span>券码</span>
                  <input v-model="filters.code" placeholder="按券码包含匹配" maxlength="32"
                         @keyup.enter="applyFilters" />
                </label>
                <label class="filter-field">
                  <span>名称</span>
                  <input v-model="filters.name" placeholder="按名称包含匹配" maxlength="32"
                         @keyup.enter="applyFilters" />
                </label>
                <label class="filter-field">
                  <span>优惠形式</span>
                  <select v-model="filters.couponType">
                    <option value="">全部形式</option>
                    <option value="AMOUNT">满减券</option>
                    <option value="DISCOUNT">折扣券</option>
                  </select>
                </label>
                <label class="filter-field">
                  <span>适用业务</span>
                  <select v-model="filters.applyScope">
                    <option value="">全部业务</option>
                    <option value="ALL">通用</option>
                    <option value="CAPACITY_PACK">空间扩容</option>
                    <option value="VIP">VIP 会员</option>
                  </select>
                </label>
                <label class="filter-field">
                  <span>状态</span>
                  <select v-model="filters.status">
                    <option value="">全部状态</option>
                    <option value="DRAFT">草稿</option>
                    <option value="ACTIVE">生效中</option>
                    <option value="DISABLED">已停用</option>
                  </select>
                </label>
                <div class="filter-field range-field">
                  <span>创建时间</span>
                  <div class="range-inputs">
                    <input v-model="filters.createdFrom" type="date" aria-label="创建时间下限" />
                    <em>至</em>
                    <input v-model="filters.createdTo" type="date" aria-label="创建时间上限" />
                  </div>
                </div>
              </div>
              <div class="filter-actions">
                <span class="filter-hint">筛选条件收起后仍会保持生效</span>
                <button type="button" class="ghost" @click="resetFilters">重置</button>
                <button type="button" class="primary" @click="applyFilters">查询</button>
              </div>
            </div>
          </div>
          <PageSizeSelect v-model="pageSize" @change="applyFilters" />
        </div>
      </div>

      <p v-if="loading" class="hint">正在加载…</p>

      <template v-else>
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>优惠券</th>
                <th>优惠规则</th>
                <th>适用业务</th>
                <th>有效期</th>
                <th class="numeric">发放 / 核销</th>
                <th>状态</th>
                <th>创建时间</th>
                <th class="numeric">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="coupon in coupons" :key="coupon.id">
                <td>
                  <p class="cell-title">{{ coupon.name }}</p>
                  <p class="cell-sub mono">{{ coupon.code }}</p>
                  <p v-if="coupon.description" class="cell-sub">{{ coupon.description }}</p>
                </td>
                <td>
                  <p class="cell-title">{{ ruleText(coupon) }}</p>
                  <p class="cell-sub">{{ thresholdOf(coupon) }} · {{ TYPE_LABELS[coupon.couponType] }}</p>
                </td>
                <td class="nowrap">
                  <span class="tag">{{ SCOPE_LABELS[coupon.applyScope] }}</span>
                </td>
                <td>
                  <p class="cell-title">{{ validityOf(coupon) }}</p>
                  <p v-if="isExpired(coupon)" class="cell-sub expired">已过有效期</p>
                </td>
                <td class="numeric">
                  <p class="cell-title">
                    {{ coupon.issuedCount }}
                    <span class="unit">/ {{ coupon.totalCount < 0 ? '不限' : coupon.totalCount }}</span>
                  </p>
                  <div v-if="issuedPercent(coupon) !== null" class="usage-track">
                    <span :style="{ width: `${issuedPercent(coupon)}%` }" />
                  </div>
                  <p class="cell-sub">
                    已核销 {{ coupon.usedCount }} · 每人限领 {{ coupon.perUserLimit < 0 ? '不限' : coupon.perUserLimit }}
                  </p>
                </td>
                <td class="nowrap">
                  <span class="tag status" :class="coupon.status.toLowerCase()">{{ STATUS_LABELS[coupon.status] }}</span>
                </td>
                <td class="cell-sub">{{ timeText(coupon.createdAt) }}</td>
                <td class="numeric actions">
                  <button type="button" class="link" @click="openEditor(coupon)">编辑</button>
                  <button type="button" class="link" @click="toggleStatus(coupon)">
                    {{ coupon.status === 'ACTIVE' ? '停用' : '启用' }}
                  </button>
                  <button type="button" class="link danger" @click="deleteTarget = coupon">删除</button>
                </td>
              </tr>
              <tr v-if="!coupons.length">
                <td colspan="8" class="empty">
                  <p class="empty-title">没有符合条件的优惠券</p>
                  <p class="empty-hint">调整筛选条件后重试，或点击右上角「新建优惠券」发布第一张模板。</p>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="pager">
          <button type="button" class="ghost" :disabled="page <= 1" @click="changePage(page - 1)">上一页</button>
          <span>{{ page }} / {{ totalPages }} · 共 {{ total }} 张</span>
          <button type="button" class="ghost" :disabled="page >= totalPages" @click="changePage(page + 1)">下一页</button>
        </div>
      </template>
    </div>

    <div v-if="editor" class="overlay" @click.self="closeEditor">
      <div class="dialog" role="dialog" aria-modal="true"
           :aria-label="editor.mode === 'create' ? '发布优惠券' : '编辑优惠券'">
        <header class="dialog-head">
          <div>
            <p class="dialog-kicker">{{ editor.mode === 'create' ? 'NEW COUPON' : 'EDIT COUPON' }}</p>
            <h2>{{ editor.mode === 'create' ? '发布优惠券' : '编辑优惠券' }}</h2>
          </div>
          <button type="button" class="close" aria-label="关闭" @click="closeEditor">×</button>
        </header>

        <div class="dialog-body">
          <aside class="ticket">
            <p class="ticket-type">{{ TYPE_LABELS[form.couponType] }}</p>
            <p class="ticket-face">{{ faceText }}</p>
            <p class="ticket-name">{{ form.name || '未命名优惠券' }}</p>
            <dl class="ticket-meta">
              <div>
                <dt>门槛</dt>
                <dd>{{ thresholdText }}</dd>
              </div>
              <div>
                <dt>有效期</dt>
                <dd>{{ validityText }}</dd>
              </div>
              <div>
                <dt>券码</dt>
                <dd class="mono">{{ form.code || '发布后固定' }}</dd>
              </div>
            </dl>
          </aside>

          <div class="fields">
            <fieldset>
              <legend>基本信息</legend>
              <label v-if="editor.mode === 'create'" class="field">
                <span>券码</span>
                <input v-model="form.code" placeholder="例如 CAPACITY_2026Q1" maxlength="32" />
              </label>
              <label v-else class="field">
                <span>券码</span>
                <input :value="form.code" disabled />
              </label>
              <label class="field">
                <span>名称</span>
                <input v-model="form.name" placeholder="例如 空间扩容满 100 减 20" maxlength="32" />
              </label>
              <label class="field wide">
                <span>使用说明</span>
                <textarea v-model="form.description" rows="2" maxlength="128"
                          placeholder="展示给用户的补充说明，可留空"></textarea>
              </label>
              <label class="field">
                <span>适用业务</span>
                <select v-model="form.applyScope">
                  <option value="ALL">通用</option>
                  <option value="CAPACITY_PACK">空间扩容</option>
                  <option value="VIP">VIP 会员</option>
                </select>
              </label>
              <label class="field">
                <span>状态</span>
                <select v-model="form.status">
                  <option value="DRAFT">草稿</option>
                  <option value="ACTIVE">生效中</option>
                  <option value="DISABLED">已停用</option>
                </select>
              </label>
            </fieldset>

            <fieldset>
              <legend>优惠规则</legend>
              <div class="field wide">
                <span>优惠形式</span>
                <div class="segmented">
                  <label :class="{ active: form.couponType === 'AMOUNT' }">
                    <input v-model="form.couponType" type="radio" value="AMOUNT" />满减券
                  </label>
                  <label :class="{ active: form.couponType === 'DISCOUNT' }">
                    <input v-model="form.couponType" type="radio" value="DISCOUNT" />折扣券
                  </label>
                </div>
              </div>
              <label v-if="form.couponType === 'AMOUNT'" class="field">
                <span>减免金额</span>
                <span class="input-wrap">
                  <input v-model="form.amountYuan" inputmode="decimal" placeholder="20.00" />
                  <em>元</em>
                </span>
              </label>
              <template v-else>
                <label class="field">
                  <span>折扣百分比</span>
                  <span class="input-wrap">
                    <input v-model="form.percent" inputmode="numeric" placeholder="80" />
                    <em>%</em>
                  </span>
                </label>
                <label class="field">
                  <span>折扣封顶</span>
                  <span class="input-wrap">
                    <input v-model="form.maxDiscountYuan" inputmode="decimal" placeholder="留空不封顶" />
                    <em>元</em>
                  </span>
                </label>
              </template>
              <label class="field">
                <span>使用门槛</span>
                <span class="input-wrap">
                  <input v-model="form.minOrderYuan" inputmode="decimal" placeholder="0" />
                  <em>元</em>
                </span>
              </label>
            </fieldset>

            <fieldset>
              <legend>有效期</legend>
              <div class="field wide">
                <span>有效期模式</span>
                <div class="segmented">
                  <label :class="{ active: form.validType === 'FIXED' }">
                    <input v-model="form.validType" type="radio" value="FIXED" />固定区间
                  </label>
                  <label :class="{ active: form.validType === 'RELATIVE' }">
                    <input v-model="form.validType" type="radio" value="RELATIVE" />领取后生效
                  </label>
                </div>
              </div>
              <template v-if="form.validType === 'FIXED'">
                <label class="field">
                  <span>开始日期</span>
                  <input v-model="form.validFrom" type="date" />
                </label>
                <label class="field">
                  <span>结束日期</span>
                  <input v-model="form.validTo" type="date" />
                </label>
              </template>
              <label v-else class="field">
                <span>有效天数</span>
                <span class="input-wrap">
                  <input v-model="form.validDays" inputmode="numeric" placeholder="30" />
                  <em>天</em>
                </span>
              </label>
            </fieldset>

            <fieldset>
              <legend>发放限制</legend>
              <label class="field">
                <span>发行总量</span>
                <span class="input-wrap">
                  <input v-model="form.totalCount" inputmode="numeric" placeholder="100 或 -1" />
                  <em>张</em>
                </span>
              </label>
              <label class="field">
                <span>每人限领</span>
                <span class="input-wrap">
                  <input v-model="form.perUserLimit" inputmode="numeric" placeholder="1 或 -1" />
                  <em>张</em>
                </span>
              </label>
              <p class="field-hint">填 -1 表示不限；发行总量不能小于已领取数量。</p>
            </fieldset>
          </div>
        </div>

        <p v-if="formError" class="dialog-error">{{ formError }}</p>

        <footer class="dialog-actions">
          <button type="button" class="ghost" :disabled="saving" @click="closeEditor">取消</button>
          <button type="button" class="primary" :disabled="saving" @click="submitEditor">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </footer>
      </div>
    </div>

    <div v-if="deleteTarget" class="overlay" @click.self="deleteTarget = null">
      <div class="dialog confirm" role="dialog" aria-modal="true" aria-label="删除优惠券">
        <h2>删除优惠券</h2>
        <p class="dialog-hint">
          将删除「{{ deleteTarget.name }}」（{{ deleteTarget.code }}）。删除后该模板不再出现在列表中，
          已领取的券是否可用由券实例决定，此操作不可撤销。
        </p>
        <div class="dialog-actions">
          <button type="button" class="ghost" :disabled="deleting" @click="deleteTarget = null">取消</button>
          <button type="button" class="danger-solid" :disabled="deleting" @click="submitDelete">
            {{ deleting ? '删除中…' : '确认删除' }}
          </button>
        </div>
      </div>
    </div>
    <div v-if="statusTarget" class="overlay" @click.self="closeStatusDialog">
      <div class="dialog confirm" role="dialog" aria-modal="true"
           :aria-label="statusTarget.status === 'ACTIVE' ? '停用优惠券' : '启用优惠券'">
        <h2>{{ statusTarget.status === 'ACTIVE' ? '停用优惠券' : '启用优惠券' }}</h2>
        <p class="dialog-hint">
          将{{ statusTarget.status === 'ACTIVE' ? '停用' : '启用' }}「{{ statusTarget.name }}」
          （{{ statusTarget.code }}）。
          {{
            statusTarget.status === 'ACTIVE'
              ? '停用后不再发放新的券，已领取的券不受影响。'
              : '启用后用户可继续领取，并按有效期使用。'
          }}
        </p>
        <div class="dialog-actions">
          <button type="button" class="ghost" :disabled="statusChanging" @click="closeStatusDialog">取消</button>
          <button type="button" class="primary" :disabled="statusChanging" @click="confirmToggleStatus">
            {{ statusChanging ? '提交中…' : statusTarget.status === 'ACTIVE' ? '确认停用' : '确认启用' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.admin-coupons {
  max-width: 1600px;
  margin: auto;
  padding: clamp(24px, 3vw, 44px);
}

.notice {
  margin: 0 0 20px;
  padding: 10px 14px;
  border-radius: var(--control-radius);
  background: var(--accent-soft);
  color: var(--ink-soft);
  font-size: 0.82rem;
}

.notice.error {
  background: var(--danger-soft);
  color: var(--danger);
}

.hint {
  color: var(--muted);
  font-size: 0.82rem;
}

.panel {
  padding: 24px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;
}

.panel-head h3 {
  margin: 0;
  font-size: 0.95rem;
  font-weight: 600;
}

.panel-sub {
  margin: 6px 0 0;
  color: var(--muted);
  font-size: 0.76rem;
  line-height: 1.6;
}

.panel-tools {
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 筛选入口固定在面板右上角，条件收进下拉面板，避免长期占用列表上方空间。 */
.filter-wrap {
  position: relative;
}

.panel-tools .filter-toggle {
  display: inline-flex;
  align-items: center;
  min-height: 38px;
  padding: 6px 14px;
  border-radius: 10px;
}

.filter-toggle.applied {
  border-color: var(--accent);
  color: var(--accent);
}

.filter-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  margin-left: 6px;
  padding: 0 4px;
  border-radius: 999px;
  background: var(--accent);
  color: var(--on-accent);
  font-size: 0.62rem;
}

.filter-panel {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 20;
  width: min(560px, 86vw);
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--surface);
  box-shadow: 0 18px 40px rgb(17 19 24 / 12%);
}

.filter-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 14px;
}

.filter-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  color: var(--faint);
  font-size: 0.7rem;
}

.filter-field input,
.filter-field select {
  width: 100%;
  padding: 8px 10px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.78rem;
}

.range-field {
  grid-column: 1 / -1;
}

.range-inputs {
  display: flex;
  align-items: center;
  gap: 8px;
}

.range-inputs input {
  flex: 1;
}

.range-inputs em {
  color: var(--faint);
  font-style: normal;
  font-size: 0.7rem;
}

.filter-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
}

.filter-hint {
  margin-right: auto;
  color: var(--faint);
  font-size: 0.68rem;
}

.table-wrap {
  overflow-x: auto;
}

table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.78rem;
}

th {
  padding: 0 14px 10px;
  color: var(--faint);
  font-weight: 500;
  font-size: 0.68rem;
  letter-spacing: 0.08em;
  text-align: left;
  white-space: nowrap;
}

td {
  padding: 14px;
  border-top: 1px solid var(--line-soft);
  vertical-align: middle;
}

tbody tr:hover {
  background: var(--surface-muted);
}

.numeric {
  text-align: right;
  font-variant-numeric: tabular-nums;
}

/* 状态与业务标签保持单行，避免窄列把「生效中」「空间扩容」拆成两行。 */
.nowrap {
  white-space: nowrap;
}

.cell-title {
  margin: 0;
  color: var(--ink);
  line-height: 1.35;
}

.cell-sub {
  margin: 4px 0 0;
  color: var(--faint);
  font-size: 0.7rem;
  line-height: 1.45;
}

.cell-sub.expired {
  color: var(--warn);
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  letter-spacing: 0.02em;
}

.unit {
  color: var(--faint);
  font-size: 0.7rem;
}

.usage-track {
  height: 4px;
  margin: 7px 0 0;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}

.usage-track span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
}

.tag {
  display: inline-block;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--surface-sunken);
  color: var(--muted);
  font-size: 0.66rem;
  letter-spacing: 0.04em;
  white-space: nowrap;
}

.tag.status.active {
  background: var(--success-soft);
  color: var(--success);
}

.tag.status.draft {
  background: var(--warn-soft);
  color: var(--warn);
}

.tag.status.disabled {
  background: var(--surface-sunken);
  color: var(--faint);
}

.actions {
  white-space: nowrap;
}

.link {
  padding: 0;
  margin-left: 12px;
  border: 0;
  background: transparent;
  color: var(--accent);
  font-size: 0.74rem;
  cursor: pointer;
}

.link:first-child {
  margin-left: 0;
}

.link.danger {
  color: var(--danger);
}

.empty {
  padding: 40px 0;
  text-align: center;
}

.empty-title {
  margin: 0;
  color: var(--ink-soft);
  font-size: 0.85rem;
}

.empty-hint {
  margin: 6px 0 0;
  color: var(--faint);
  font-size: 0.74rem;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 16px;
  margin-top: 20px;
  color: var(--muted);
  font-size: 0.75rem;
}

button {
  font: inherit;
}

.primary {
  padding: 8px 16px;
  border: 0;
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.78rem;
  cursor: pointer;
}

.primary:disabled {
  opacity: 0.55;
  cursor: wait;
}

.ghost {
  padding: 6px 13px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: transparent;
  color: var(--ink-soft);
  font-size: 0.76rem;
  cursor: pointer;
}

.ghost:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.danger-solid {
  padding: 8px 16px;
  border: 0;
  border-radius: var(--control-radius);
  background: var(--danger);
  color: var(--on-accent);
  font-size: 0.78rem;
  cursor: pointer;
}

.danger-solid:disabled {
  opacity: 0.55;
  cursor: wait;
}

.overlay {
  position: fixed;
  inset: 0;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgb(17 19 24 / 45%);
  z-index: 40;
}

.dialog {
  width: min(940px, 100%);
  max-height: min(88vh, 860px);
  display: flex;
  flex-direction: column;
  padding: 24px;
  border-radius: 14px;
  background: var(--surface);
}

.dialog.confirm {
  width: min(440px, 100%);
}

.dialog-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 24px;
}

.dialog-kicker {
  margin: 0 0 4px;
  color: var(--faint);
  font-size: 0.64rem;
  letter-spacing: 0.16em;
}

.dialog h2 {
  margin: 0;
  font-family: var(--font-display);
  font-size: 1.25rem;
}

.close {
  border: 0;
  background: transparent;
  color: var(--faint);
  font-size: 1.4rem;
  line-height: 1;
  cursor: pointer;
}

.dialog-body {
  display: grid;
  grid-template-columns: 250px minmax(0, 1fr);
  gap: 22px;
  overflow-y: auto;
  padding-right: 4px;
}

/* 左侧券面：模拟票券的版式，让面额与有效期在提交前即可核对。 */
.ticket {
  align-self: start;
  padding: 22px 18px;
  border: 1px dashed var(--line-strong);
  border-radius: 12px;
  background: var(--surface-muted);
}

.ticket-type {
  margin: 0;
  color: var(--accent);
  font-size: 0.66rem;
  letter-spacing: 0.14em;
}

.ticket-face {
  margin: 10px 0 2px;
  font-family: var(--font-display);
  font-size: 2rem;
  line-height: 1.1;
}

.ticket-name {
  margin: 0 0 16px;
  color: var(--ink-soft);
  font-size: 0.82rem;
}

.ticket-meta {
  margin: 0;
  padding-top: 12px;
  border-top: 1px dashed var(--line-strong);
}

.ticket-meta div {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  padding: 4px 0;
  font-size: 0.72rem;
}

.ticket-meta dt {
  color: var(--faint);
}

.ticket-meta dd {
  margin: 0;
  color: var(--ink-soft);
  text-align: right;
  word-break: break-all;
}

.fields {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

fieldset {
  margin: 0;
  padding: 14px 16px 16px;
  border: 1px solid var(--line-soft);
  border-radius: 12px;
}

legend {
  padding: 0 6px;
  color: var(--faint);
  font-size: 0.68rem;
  letter-spacing: 0.08em;
}

.field {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 0;
  color: var(--muted);
  font-size: 0.76rem;
}

.field.wide {
  flex-direction: column;
  align-items: stretch;
  gap: 6px;
}

.field input,
.field select,
.field textarea {
  width: 210px;
  padding: 7px 10px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.78rem;
}

.field.wide input,
.field.wide textarea {
  width: 100%;
}

.field textarea {
  resize: vertical;
  line-height: 1.5;
}

.field input:disabled {
  background: var(--surface-muted);
  color: var(--muted);
}

.input-wrap {
  position: relative;
  display: inline-flex;
  width: 210px;
}

.input-wrap input {
  width: 100%;
  padding-right: 40px;
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.input-wrap em {
  position: absolute;
  top: 50%;
  right: 10px;
  transform: translateY(-50%);
  color: var(--faint);
  font-style: normal;
  font-size: 0.68rem;
  pointer-events: none;
}

.segmented {
  display: inline-flex;
  gap: 8px;
}

.segmented label {
  display: inline-flex;
  align-items: center;
  padding: 6px 14px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  color: var(--muted);
  font-size: 0.76rem;
  cursor: pointer;
}

.segmented label.active {
  border-color: var(--ink);
  background: var(--ink);
  color: var(--on-accent);
}

.segmented input {
  position: absolute;
  opacity: 0;
  pointer-events: none;
}

.field-hint {
  margin: 6px 0 0;
  color: var(--faint);
  font-size: 0.7rem;
}

.dialog-error {
  margin: 14px 0 0;
  padding: 9px 12px;
  border-radius: var(--control-radius);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 0.76rem;
}

/* 标题与说明之间保留呼吸空间，说明与操作区之间再留一段更大的间隔。 */
.dialog-hint {
  margin: 12px 0 24px;
  color: var(--muted);
  font-size: 0.78rem;
  line-height: 1.7;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
}

@media (max-width: 860px) {
  .dialog-body {
    grid-template-columns: minmax(0, 1fr);
  }

  .ticket {
    order: -1;
  }

  .filter-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .filter-panel {
    width: min(420px, 86vw);
  }
}
</style>
