<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '../api/http'
import {
  claimCoupon, fetchCouponOffers, fetchMyCoupons,
  type CouponOffer, type MyCoupon, type UserCouponStatus,
} from '../api/coupons'
import { getActiveSession } from '../auth/session'
import { useAutoDismiss } from '../utils/autoDismiss'
import PageHeader from '../components/PageHeader.vue'
import UserTime from '../components/UserTime.vue'

type TabKey = 'center' | 'mine'

/** 每次加载的条数，领券中心与券包共用。 */
const PAGE_SIZE = 12

const route = useRoute()
const router = useRouter()

// 领券中心列表。
const offers = ref<CouponOffer[]>([])
const offersTotal = ref(0)
const offersPage = ref(0)
const offersLoading = ref(false)

// 本人券包列表。
const mine = ref<MyCoupon[]>([])
const mineTotal = ref(0)
const minePage = ref(0)
const mineLoading = ref(false)

const notice = ref('')
const error = ref('')
const claimingId = ref('')
const statusFilter = ref<UserCouponStatus>('UNUSED')

let offerController: AbortController | null = null
let mineController: AbortController | null = null

useAutoDismiss(notice)

// Tab 与地址栏同步，刷新或分享链接时停留在同一分区。
const activeTab = computed<TabKey>(() => (route.query.tab === 'mine' ? 'mine' : 'center'))

const statusFilters: { key: UserCouponStatus; label: string }[] = [
  { key: 'UNUSED', label: '未使用' },
  { key: 'USED', label: '已使用' },
  { key: 'EXPIRED', label: '已过期' },
]

const statusLabels: Record<UserCouponStatus, string> = {
  UNUSED: '未使用',
  USED: '已使用',
  EXPIRED: '已过期',
}

watch(activeTab, (tab) => {
  notice.value = ''
  error.value = ''
  if (tab === 'center' && !offersPage.value) void loadOffers(true)
  if (tab === 'mine' && !minePage.value) void loadMine(true)
})

watch(statusFilter, () => {
  if (activeTab.value === 'mine') void loadMine(true)
})

onMounted(() => {
  void loadOffers(true)
  if (activeTab.value === 'mine') void loadMine(true)
})

/** 切换分区并同步到地址栏，避免产生多余的历史记录。 */
function switchTab(tab: TabKey) {
  router.replace({ name: 'coupons', query: tab === 'mine' ? { tab: 'mine' } : {} })
}

/** 金额以分为单位存储，展示时换算为元。 */
function amountText(cents: number | null) {
  if (cents == null) return '—'
  return `¥${(cents / 100).toLocaleString('zh-CN')}`
}

/** 折扣百分比换算为「8 折」这类口语化表达。 */
function discountText(percent: number | null) {
  if (percent == null) return '—'
  return `${(percent / 10).toFixed(percent % 10 === 0 ? 0 : 1)} 折`
}

/** 卡片主视觉：满减展示金额，折扣展示折数。 */
function valueText(coupon: CouponOffer | MyCoupon) {
  return coupon.couponType === 'AMOUNT' ? amountText(coupon.discountAmountCents) : discountText(coupon.discountPercent)
}

/** 门槛与封顶说明，无门槛时不展示多余条件。 */
function thresholdText(coupon: CouponOffer | MyCoupon) {
  const parts: string[] = []
  parts.push(coupon.minOrderCents > 0 ? `满 ${amountText(coupon.minOrderCents).slice(1)} 元可用` : '无门槛')
  if (coupon.couponType === 'DISCOUNT' && coupon.maxDiscountCents) {
    parts.push(`封顶 ${amountText(coupon.maxDiscountCents)}`)
  }
  return parts.join(' · ')
}

const scopeLabels: Record<string, string> = {
  ALL: '通用',
  CAPACITY_PACK: '空间扩容',
  VIP: 'VIP 会员',
}

function scopeLabel(scope: string) {
  return scopeLabels[scope] ?? scope
}

/** 有效期描述：固定区间展示截止日，领取后生效展示天数。 */
function validityText(offer: CouponOffer) {
  if (offer.validType === 'RELATIVE') return `领取后 ${offer.validDays ?? '—'} 天内有效`
  if (offer.validTo) return `至 ${offer.validTo.slice(0, 10)}`
  return '长期有效'
}

function remainingText(offer: CouponOffer) {
  return offer.remainingCount < 0 ? '不限量' : `剩余 ${offer.remainingCount} 张`
}

function limitText(limit: number) {
  return limit < 0 ? '不限领' : `每人限领 ${limit} 张`
}

/** 领取按钮文案：按已领数量、余量与模板状态推导，最终以后端受理结果为准。 */
function actionText(offer: CouponOffer) {
  if (claimingId.value === offer.id) return '领取中…'
  if (offer.perUserLimit >= 0 && offer.myClaimedCount >= offer.perUserLimit) {
    return offer.perUserLimit > 1 ? `已领 ${offer.myClaimedCount}/${offer.perUserLimit}` : '已领取'
  }
  if (offer.remainingCount === 0) return '已领完'
  if (offer.status !== 'ACTIVE') return '已结束'
  return '立即领取'
}

function actionDisabled(offer: CouponOffer) {
  if (claimingId.value) return true
  if (offer.status !== 'ACTIVE' || offer.remainingCount === 0) return true
  return offer.perUserLimit >= 0 && offer.myClaimedCount >= offer.perUserLimit
}

/**
 * 加载领券中心列表。
 *
 * @param reset true 表示从第一页重新加载，false 表示追加下一页
 */
async function loadOffers(reset = false) {
  const accessToken = getActiveSession()?.accessToken
  if (!accessToken) {
    error.value = '登录状态已失效，请重新登录。'
    return
  }
  const nextPage = reset ? 1 : offersPage.value + 1
  offerController?.abort()
  const controller = new AbortController()
  offerController = controller
  offersLoading.value = true
  error.value = ''
  try {
    const result = await fetchCouponOffers(nextPage, PAGE_SIZE, accessToken, controller.signal)
    offers.value = reset ? result.records : [...offers.value, ...result.records]
    offersTotal.value = result.total
    offersPage.value = result.page
  } catch (err) {
    if (controller.signal.aborted) return
    error.value = err instanceof ApiError ? err.message : '无法读取领券列表，请稍后重试。'
  } finally {
    if (offerController === controller) {
      offersLoading.value = false
      offerController = null
    }
  }
}

/**
 * 加载本人券包列表。
 *
 * @param reset true 表示从第一页重新加载，false 表示追加下一页
 */
async function loadMine(reset = false) {
  const accessToken = getActiveSession()?.accessToken
  if (!accessToken) {
    error.value = '登录状态已失效，请重新登录。'
    return
  }
  const nextPage = reset ? 1 : minePage.value + 1
  mineController?.abort()
  const controller = new AbortController()
  mineController = controller
  mineLoading.value = true
  error.value = ''
  try {
    const result = await fetchMyCoupons(statusFilter.value, nextPage, PAGE_SIZE, accessToken, controller.signal)
    mine.value = reset ? result.records : [...mine.value, ...result.records]
    mineTotal.value = result.total
    minePage.value = result.page
  } catch (err) {
    if (controller.signal.aborted) return
    error.value = err instanceof ApiError ? err.message : '无法读取优惠券，请稍后重试。'
  } finally {
    if (mineController === controller) {
      mineLoading.value = false
      mineController = null
    }
  }
}

/**
 * 提交抢券请求。
 * 每次点击生成新的幂等标识；受理成功后刷新券包，排队中的请求按服务端建议的间隔再刷新。
 *
 * @param offer 目标券模板
 */
async function claim(offer: CouponOffer) {
  const accessToken = getActiveSession()?.accessToken
  if (!accessToken) {
    error.value = '登录状态已失效，请重新登录后再领取。'
    return
  }
  claimingId.value = offer.id
  error.value = ''
  const controller = new AbortController()
  try {
    const result = await claimCoupon(offer.id, crypto.randomUUID(), accessToken, controller.signal)
    if (result.status === 'FAILED') {
      error.value = result.failReason || '领取失败，请稍后重试。'
      return
    }
    // 已受理即占用本人名额与库存，先本地更新卡片，避免重复点击。
    offer.myClaimedCount += 1
    if (offer.remainingCount > 0) offer.remainingCount -= 1
    notice.value = result.status === 'SUCCESS'
      ? '领取成功，已存入我的优惠券。'
      : '已受理，正在发放，稍后可在我的优惠券查看。'
    void loadMine(true)
    if (result.status !== 'SUCCESS') {
      setTimeout(() => { void loadMine(true) }, (result.retryAfterMs ?? 1000) + 400)
    }
  } catch (err) {
    error.value = err instanceof ApiError ? err.message : '领取失败，请稍后重试。'
  } finally {
    claimingId.value = ''
  }
}
</script>

<template>
  <main class="coupons-page">
    <PageHeader
      title="优惠券" kicker="COUPON" section="我的账号" watermark="券"
      description="领取平台发放的优惠券，集中查看券包中每一张券的有效期与使用状态。"
    />

    <div class="tabs" role="tablist" aria-label="优惠券分区">
      <button
        type="button" role="tab" class="tab" :class="{ 'is-active': activeTab === 'center' }"
        :aria-selected="activeTab === 'center'" @click="switchTab('center')"
      >
        领券中心
      </button>
      <button
        type="button" role="tab" class="tab" :class="{ 'is-active': activeTab === 'mine' }"
        :aria-selected="activeTab === 'mine'" @click="switchTab('mine')"
      >
        我的优惠券
      </button>
    </div>

    <p v-if="notice" class="notice" role="status">{{ notice }}</p>
    <div v-if="error" class="error" role="alert">
      {{ error }}
      <button type="button" :disabled="offersLoading || mineLoading" @click="activeTab === 'center' ? loadOffers(true) : loadMine(true)">
        重试
      </button>
    </div>

    <section v-if="activeTab === 'center'" role="tabpanel" aria-label="领券中心">
      <section v-if="offersLoading && !offers.length" class="loading-state" role="status">正在读取可领取的优惠券…</section>

      <section v-else-if="!offers.length" class="empty" role="status">
        <span class="empty-mark" aria-hidden="true">
          <svg width="30" height="30" viewBox="0 0 24 24" fill="none">
            <path d="M3.8 8.4V6.2h16.4v2.2a2.2 2.2 0 0 0 0 4.4v5h-16.4v-5a2.2 2.2 0 0 0 0-4.4Z"
              stroke="currentColor" stroke-width="1.4" stroke-linejoin="round" />
            <path d="M12 7.6v8.8" stroke="currentColor" stroke-width="1.2" stroke-dasharray="2 2" />
          </svg>
        </span>
        <h2>暂无可领取的优惠券</h2>
        <p>平台上线新活动后会在这里展示，届时可直接领取并存入券包。</p>
      </section>

      <section v-else class="coupon-grid" aria-label="可领取优惠券">
        <article v-for="offer in offers" :key="offer.id" class="coupon-card">
          <header class="coupon-head">
            <span class="coupon-kind">{{ offer.couponType === 'AMOUNT' ? '满减' : '折扣' }}</span>
            <span class="coupon-scope">{{ scopeLabel(offer.applyScope) }}</span>
          </header>
          <p class="coupon-value">{{ valueText(offer) }}</p>
          <p class="coupon-threshold">{{ thresholdText(offer) }}</p>
          <dl class="coupon-meta">
            <div><dt>有效期</dt><dd>{{ validityText(offer) }}</dd></div>
            <div><dt>余量</dt><dd>{{ remainingText(offer) }}</dd></div>
            <div><dt>限领</dt><dd>{{ limitText(offer.perUserLimit) }}</dd></div>
          </dl>
          <button
            type="button" class="coupon-action" :disabled="actionDisabled(offer)"
            @click="claim(offer)"
          >
            {{ actionText(offer) }}
          </button>
        </article>
      </section>

      <div v-if="offers.length < offersTotal" class="list-foot">
        <button type="button" class="more-btn" :disabled="offersLoading" @click="loadOffers()">
          {{ offersLoading ? '正在加载…' : '加载更多' }}
        </button>
      </div>
    </section>

    <section v-else role="tabpanel" aria-label="我的优惠券">
      <div class="filters" role="group" aria-label="按状态筛选">
        <button
          v-for="filter in statusFilters" :key="filter.key" type="button" class="filter"
          :class="{ 'is-active': statusFilter === filter.key }" @click="statusFilter = filter.key"
        >
          {{ filter.label }}
        </button>
      </div>

      <section v-if="mineLoading && !mine.length" class="loading-state" role="status">正在读取券包…</section>

      <section v-else-if="!mine.length" class="empty" role="status">
        <span class="empty-mark" aria-hidden="true">
          <svg width="30" height="30" viewBox="0 0 24 24" fill="none">
            <path d="M4.6 5.4h14.8v4.2a2.4 2.4 0 0 0 0 4.8v4.2H4.6v-4.2a2.4 2.4 0 0 0 0-4.8Z"
              stroke="currentColor" stroke-width="1.4" stroke-linejoin="round" />
          </svg>
        </span>
        <h2>{{ statusFilter === 'UNUSED' ? '券包还是空的' : '这里还没有优惠券' }}</h2>
        <p>去领券中心领取平台优惠，领取后可随时查看有效期与使用状态。</p>
        <button type="button" class="primary-btn" @click="switchTab('center')">去领券中心</button>
      </section>

      <section v-else class="coupon-grid" aria-label="我的优惠券列表">
        <article
          v-for="coupon in mine" :key="coupon.id" class="coupon-card is-owned"
          :class="{ 'is-dim': coupon.status !== 'UNUSED' }"
        >
          <header class="coupon-head">
            <span class="coupon-name">{{ coupon.name }}</span>
            <span class="coupon-status" :class="`is-${coupon.status.toLowerCase()}`">
              {{ statusLabels[coupon.status] }}
            </span>
          </header>
          <p class="coupon-value">{{ valueText(coupon) }}</p>
          <p class="coupon-threshold">{{ thresholdText(coupon) }}</p>
          <dl class="coupon-meta">
            <div><dt>适用</dt><dd>{{ scopeLabel(coupon.applyScope) }}</dd></div>
            <div v-if="coupon.status === 'USED'"><dt>核销</dt><dd><UserTime :value="coupon.usedAt" inline /></dd></div>
            <div v-else><dt>有效期至</dt><dd>{{ coupon.validTo }}</dd></div>
            <div><dt>领取于</dt><dd><UserTime :value="coupon.claimedAt" inline /></dd></div>
          </dl>
        </article>
      </section>

      <div v-if="mine.length < mineTotal" class="list-foot">
        <button type="button" class="more-btn" :disabled="mineLoading" @click="loadMine()">
          {{ mineLoading ? '正在加载…' : '加载更多' }}
        </button>
      </div>
    </section>
  </main>
</template>

<style scoped>
.coupons-page { max-width: 1600px; margin: auto; padding: clamp(24px, 3vw, 44px); color: var(--ink); }

/* 分区切换：沿用标题的印刷式排版，用底线区分当前分区。 */
.tabs { display: flex; gap: 28px; border-bottom: 1px solid var(--line); }
.tab {
  position: relative;
  padding: 0 0 12px;
  border: 0;
  background: transparent;
  color: var(--faint);
  font: inherit;
  font-size: 0.92rem;
  letter-spacing: 0.04em;
  cursor: pointer;
}
.tab:hover { color: var(--ink); }
.tab.is-active { color: var(--ink); font-weight: 600; }
.tab.is-active::after {
  content: '';
  position: absolute;
  right: 0;
  bottom: -1px;
  left: 0;
  height: 2px;
  background: var(--accent);
}

.notice {
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  margin: 12px 0 0;
  padding: 0 12px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent);
  font-size: 0.76rem;
  font-weight: 600;
}

.error {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  margin: 12px 0 0;
  padding: 6px 12px;
  border-radius: var(--control-radius);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 0.78rem;
}
.error button {
  padding: 3px 10px;
  border: 1px solid currentcolor;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 0.76rem;
  cursor: pointer;
}

.loading-state { margin-top: 22px; color: var(--faint); font-size: 0.8rem; }

.coupon-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: 16px;
  margin-top: 20px;
}

.coupon-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 18px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--surface);
}

.coupon-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.coupon-kind,
.coupon-scope,
.coupon-status {
  padding: 3px 8px;
  border-radius: 999px;
  background: var(--surface-muted);
  color: var(--muted);
  font-size: 0.68rem;
  letter-spacing: 0.04em;
  white-space: nowrap;
}
.coupon-kind { color: var(--ink-soft); font-weight: 600; }
.coupon-name { overflow: hidden; color: var(--ink); font-weight: 600; text-overflow: ellipsis; white-space: nowrap; }
.coupon-status.is-unused { background: var(--accent-soft); color: var(--accent); }

/* 面额是卡片的视觉主体，其余信息主动降级为注释层。 */
.coupon-value { margin: 4px 0 0; font-family: var(--font-display); font-size: 2rem; line-height: 1.1; letter-spacing: 0.01em; }
.coupon-threshold { margin: 0; color: var(--muted); font-size: 0.8rem; }

.coupon-meta {
  display: grid;
  gap: 6px;
  margin: 8px 0 0;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
}
.coupon-meta > div { display: flex; justify-content: space-between; gap: 12px; }
.coupon-meta dt { color: var(--faint); font-size: 0.76rem; }
.coupon-meta dd { margin: 0; color: var(--ink-soft); font-size: 0.78rem; text-align: right; }

.coupon-action {
  margin-top: 14px;
  padding: 9px 14px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: #fff;
  font: inherit;
  font-size: 0.82rem;
  cursor: pointer;
  transition: background 0.2s ease, border-color 0.2s ease;
}
.coupon-action:hover:not(:disabled) { border-color: var(--accent); background: var(--accent); }
.coupon-action:disabled { border-color: var(--line-strong); background: var(--surface-muted); color: var(--faint); cursor: not-allowed; }

.coupon-card.is-owned .coupon-value { font-size: 1.6rem; }
.coupon-card.is-dim { opacity: 0.66; }

.filters { display: flex; flex-wrap: wrap; gap: 10px; margin-top: 18px; }
.filter {
  padding: 6px 12px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface);
  color: var(--muted);
  font: inherit;
  font-size: 0.78rem;
  cursor: pointer;
}
.filter:hover { border-color: var(--line-strong); color: var(--ink); }
.filter.is-active { border-color: var(--accent); background: var(--accent-soft); color: var(--accent); font-weight: 600; }

.empty {
  display: grid;
  justify-items: center;
  gap: 10px;
  margin-top: 22px;
  padding: clamp(36px, 6vw, 64px) 24px;
  border: 1px dashed var(--line-strong);
  border-radius: 16px;
  text-align: center;
}
.empty-mark {
  display: grid;
  place-items: center;
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: var(--surface-muted);
  color: var(--faint);
}
.empty h2 { margin: 0; font-family: var(--font-display); font-size: clamp(1.15rem, 1.8vw, 1.4rem); font-weight: 600; letter-spacing: 0.04em; }
.empty p { max-width: 34em; margin: 0; color: var(--muted); font-size: 0.88rem; line-height: 1.7; }

.primary-btn,
.more-btn {
  margin-top: 8px;
  padding: 9px 18px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: #fff;
  font: inherit;
  font-size: 0.82rem;
  text-decoration: none;
  cursor: pointer;
  transition: background 0.2s ease, border-color 0.2s ease, transform 0.2s ease;
}
.primary-btn:hover,
.more-btn:hover:not(:disabled) { border-color: var(--accent); background: var(--accent); transform: translateY(-1px); }
.more-btn:disabled { border-color: var(--line-strong); background: var(--surface-muted); color: var(--faint); cursor: not-allowed; }

.list-foot { display: flex; justify-content: center; margin-top: 24px; }

@media (max-width: 560px) {
  .coupon-grid { grid-template-columns: minmax(0, 1fr); }
  .tabs { gap: 20px; }
}
</style>
