<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import type { EChartsCoreOption } from 'echarts/core'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import { fetchMyAnalytics, type AnalyticsDistribution, type UserAnalytics } from '../analytics/api'
import AnalyticsChart from '../components/analytics/AnalyticsChart.vue'
import PageHeader from '../components/PageHeader.vue'
import UserTime from '../components/UserTime.vue'

// 主题扩展色：在冷瓷白、墨色、钴蓝之外，用赭黄、青绿、朱砂与鼠尾草绿承担语义区分。
const COLOR = {
  cobalt: '#2563eb',
  cobaltDeep: '#1d4ed8',
  ochre: '#b98a2e',
  teal: '#0f766e',
  vermilion: '#c2543a',
  sage: '#6b8f71',
  ink: '#111318',
  steel: '#8a929e',
} as const
const DISTRIBUTION_COLORS = [
  COLOR.cobalt, COLOR.ochre, COLOR.teal, COLOR.vermilion, COLOR.sage, COLOR.ink, '#7ea2ef', COLOR.steel,
]
// 审核状态语义色：待审核赭黄、已通过青绿、未通过朱砂，与后端返回顺序一致。
const AUDIT_COLORS = [COLOR.ochre, COLOR.teal, COLOR.vermilion]
const SIZE_COLORS = ['#c7d7f7', '#7ea2ef', '#3b6fe0', COLOR.ink]
const WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日']
const RANGE_OPTIONS = [
  { value: 7, label: '近 7 天' },
  { value: 30, label: '近 30 天' },
  { value: 90, label: '近 90 天' },
] as const
const TOOLTIP_STYLE = {
  backgroundColor: COLOR.ink,
  borderWidth: 0,
  padding: [8, 10],
  textStyle: { color: '#f7f8fa', fontSize: 11 },
  extraCssText: 'border-radius:9px;box-shadow:0 12px 28px rgba(17,19,24,.22);',
}

const router = useRouter()
const days = ref<(typeof RANGE_OPTIONS)[number]['value']>(30)
const data = ref<UserAnalytics | null>(null)
const busy = ref(false)
const error = ref('')
const session = computed(() => getActiveSession())
let request: AbortController | undefined
let generation = 0
let disposed = false

const hasData = (items: AnalyticsDistribution[] | undefined) => (items ?? []).some((item) => item.value > 0)

const metrics = computed(() => {
  const overview = data.value?.overview
  if (!overview) return []
  return [
    {
      label: '占用存储', value: formatBytes(overview.totalBytes),
      hint: `公共图库 ${formatNumber(overview.galleryImages)} 张`, tone: 'ochre',
    },
    {
      label: '收到收藏', value: formatNumber(overview.receivedFavoriteCount),
      hint: '来自公开图片', tone: 'teal',
    },
    {
      label: '审核通过率', value: overview.approvalRate == null ? '—' : `${overview.approvalRate}%`,
      hint: `通过 ${formatNumber(overview.approvedCount)} · 未通过 ${formatNumber(overview.rejectedCount)}`,
      tone: 'cobalt',
    },
    {
      label: '待审核', value: formatNumber(overview.pendingCount),
      hint: '通过后进入公共图库', tone: 'vermilion',
    },
  ]
})

// 趋势区间内的累计与日均，用于首屏大数字下方的补充说明。
const trendTotal = computed(() => (data.value?.trend ?? []).reduce((sum, point) => sum + point.uploadCount, 0))
const dailyAverage = computed(() => {
  const length = data.value?.trend.length ?? 0
  return length ? (trendTotal.value / length).toFixed(1) : '0'
})
// 近 7 天与前 7 天对比，仅在区间覆盖 14 天以上时给出环比。
const weekPulse = computed(() => {
  const trend = data.value?.trend ?? []
  if (!trend.length) return ''
  const recent = trend.slice(-7).reduce((sum, point) => sum + point.uploadCount, 0)
  if (trend.length < 14) return `近 7 天 ${formatNumber(recent)} 张`
  const previous = trend.slice(-14, -7).reduce((sum, point) => sum + point.uploadCount, 0)
  if (!previous) return `近 7 天 ${formatNumber(recent)} 张`
  const delta = Math.round(((recent - previous) / previous) * 100)
  return `近 7 天 ${formatNumber(recent)} 张 · 较前 7 天 ${delta >= 0 ? '+' : ''}${delta}%`
})

const totalForSplit = computed(() => Math.max(1, data.value?.overview.totalImages ?? 0))
const galleryPercent = computed(() => ((data.value?.overview.galleryImages ?? 0) / totalForSplit.value) * 100)
const spacePercent = computed(() => ((data.value?.overview.spaceImages ?? 0) / totalForSplit.value) * 100)
const manualPercent = computed(() => {
  const overview = data.value?.overview
  if (!overview || overview.totalImages === 0) return 0
  return ((overview.totalImages - overview.importedCount) / overview.totalImages) * 100
})

const hourMax = computed(() => Math.max(0, ...(data.value?.hourlyCounts ?? [0])))
const weekdayMax = computed(() => Math.max(1, ...(data.value?.weekdayCounts ?? [0])))

/**
 * 将小时上传量映射为热力等级，零值保持空白格。
 *
 * @param count 该小时的上传数量
 * @returns 0 到 4 的热力等级
 */
function hourLevel(count: number) {
  if (!hourMax.value || !count) return 0
  const ratio = count / hourMax.value
  if (ratio <= 0.2) return 1
  if (ratio <= 0.45) return 2
  if (ratio <= 0.7) return 3
  return 4
}

/**
 * 计算星期柱形的相对高度，非零值保留最小可见高度。
 *
 * @param count 该星期的上传数量
 * @returns 百分比高度
 */
function weekdayHeight(count: number) {
  if (!count) return '0%'
  return `${Math.max(8, (count / weekdayMax.value) * 100)}%`
}

/**
 * 读取个人数据看板，切换区间时取消上一次请求，避免旧响应覆盖新结果。
 */
async function load() {
  request?.abort()
  const current = ++generation
  const token = session.value?.accessToken
  if (!token) {
    data.value = null
    return
  }
  busy.value = true
  error.value = ''
  const controller = new AbortController()
  request = controller
  try {
    const result = await fetchMyAnalytics(days.value, token, controller.signal)
    if (disposed || current !== generation) return
    data.value = result
  } catch (cause) {
    if (controller.signal.aborted || current !== generation) return
    if (isInvalidSessionError(cause)) {
      invalidateSession(token)
      await router.replace({ name: 'login', query: { redirect: router.currentRoute.value.fullPath, reason: 'expired' } })
      return
    }
    error.value = cause instanceof Error ? cause.message : '数据加载失败，请稍后重试。'
  } finally {
    if (current === generation) busy.value = false
  }
}

watch(days, () => { void load() })
watch(() => session.value?.user.id, (userId) => {
  if (!userId) {
    data.value = null
    return
  }
  void load()
}, { immediate: true })

onBeforeUnmount(() => {
  disposed = true
  request?.abort()
})

const trendOption = computed<EChartsCoreOption>(() => {
  const trend = data.value?.trend ?? []
  return {
    grid: { left: 44, right: 54, top: 46, bottom: 28 },
    tooltip: {
      ...TOOLTIP_STYLE,
      trigger: 'axis',
      formatter: (params: any) => {
        const lines = (Array.isArray(params) ? params : [params]).map((item: any) =>
          `${item.marker}${item.seriesName}：${item.seriesName === '上传体积' ? `${Number(item.value).toFixed(2)} MB` : `${item.value} 张`}`)
        return `${params?.[0]?.axisValue ?? ''}<br/>${lines.join('<br/>')}`
      },
    },
    legend: {
      top: 2, right: 0, icon: 'roundRect', itemWidth: 10, itemHeight: 5, itemGap: 16,
      textStyle: { color: '#5f6773', fontSize: 10 },
    },
    xAxis: categoryAxis(trend.map((point) => point.date.slice(5)), true),
    yAxis: [
      valueAxis({ name: '张', nameTextStyle: { color: '#858d9a', fontSize: 10 } }),
      valueAxis({ name: 'MB', nameTextStyle: { color: '#858d9a', fontSize: 10 }, splitLine: { show: false } }),
    ],
    series: [
      {
        name: '上传张数', type: 'bar', data: trend.map((point) => point.uploadCount),
        itemStyle: { color: COLOR.cobalt, borderRadius: [4, 4, 0, 0] }, barMaxWidth: 18,
        emphasis: { itemStyle: { color: COLOR.cobaltDeep } },
      },
      {
        name: '上传体积', type: 'line', yAxisIndex: 1, smooth: true, showSymbol: false,
        data: trend.map((point) => Number((point.uploadBytes / 1048576).toFixed(2))),
        lineStyle: { color: COLOR.ochre, width: 2 }, itemStyle: { color: COLOR.ochre },
        areaStyle: { color: 'rgba(185, 138, 46, 0.10)' },
      },
    ],
  }
})

const categoryOption = computed<EChartsCoreOption>(() => {
  const items = [...(data.value?.categories ?? [])].slice(0, 10).reverse()
  return {
    grid: { left: 96, right: 40, top: 8, bottom: 8 },
    tooltip: { ...TOOLTIP_STYLE, trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: valueAxis({ splitLine: { lineStyle: { color: '#eef0f4', type: 'dashed' } } }),
    yAxis: categoryAxis(items.map((item) => item.name), false),
    series: [{
      type: 'bar',
      data: items.map((item, index) => ({
        value: item.value,
        itemStyle: {
          color: DISTRIBUTION_COLORS[index % DISTRIBUTION_COLORS.length],
          borderRadius: [0, 3, 3, 0],
        },
      })),
      barMaxWidth: 12,
      label: { show: true, position: 'right', color: '#5f6773', fontSize: 10 },
    }],
  }
})

const formatOption = computed(() => donutOption(data.value?.formats, DISTRIBUTION_COLORS))
const auditOption = computed(() => donutOption(data.value?.auditStatuses, AUDIT_COLORS))

const sizeOption = computed<EChartsCoreOption>(() => {
  const items = data.value?.sizeBuckets ?? []
  return {
    grid: { left: 40, right: 20, top: 26, bottom: 46 },
    tooltip: { ...TOOLTIP_STYLE, trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: {
      type: 'category', data: items.map((item) => item.name),
      axisLine: { lineStyle: { color: '#e3e6ec' } },
      axisTick: { show: false },
      axisLabel: { color: '#5f6773', fontSize: 10, interval: 0, rotate: 18 },
    },
    yAxis: valueAxis(),
    series: [{
      type: 'bar',
      data: items.map((item, index) => ({
        value: item.value,
        itemStyle: { color: SIZE_COLORS[index % SIZE_COLORS.length], borderRadius: [4, 4, 0, 0] },
      })),
      barMaxWidth: 30,
      label: { show: true, position: 'top', color: '#5f6773', fontSize: 10 },
    }],
  }
})

/**
 * 构建类目轴配置。
 *
 * @param items 类目名称
 * @param boundaryGap 是否在两端保留间隔
 */
function categoryAxis(items: string[], boundaryGap: boolean) {
  return {
    type: 'category' as const,
    data: items,
    boundaryGap,
    axisLine: { lineStyle: { color: '#e3e6ec' } },
    axisTick: { show: false },
    axisLabel: { color: '#5f6773', fontSize: 10 },
  }
}

/**
 * 构建数值轴配置。
 *
 * @param extra 覆盖默认配置的额外字段
 */
function valueAxis(extra: Record<string, unknown> = {}) {
  return {
    type: 'value' as const,
    axisLine: { show: false },
    axisTick: { show: false },
    axisLabel: { color: '#858d9a', fontSize: 10 },
    splitLine: { lineStyle: { color: '#eef0f4' } },
    ...extra,
  }
}

/**
 * 构建环形图配置，过滤零值项避免图例出现空白序列。
 *
 * @param items 分布项
 * @param colors 环形分区颜色
 */
function donutOption(items: AnalyticsDistribution[] | undefined, colors: string[]): EChartsCoreOption {
  const list = (items ?? []).filter((item) => item.value > 0)
  return {
    tooltip: { ...TOOLTIP_STYLE, trigger: 'item', formatter: '{b}<br/>{c} 张（{d}%）' },
    legend: {
      bottom: 0, left: 'center', icon: 'circle', itemWidth: 7, itemHeight: 7, itemGap: 12,
      textStyle: { color: '#5f6773', fontSize: 10 },
    },
    series: [{
      type: 'pie', radius: ['54%', '76%'], center: ['50%', '43%'], avoidLabelOverlap: true,
      itemStyle: { borderColor: '#ffffff', borderWidth: 2 },
      label: { show: false }, labelLine: { show: false },
      data: list.map((item, index) => ({
        name: item.name, value: item.value,
        itemStyle: { color: colors[index % colors.length] },
      })),
    }],
  }
}

/**
 * 格式化字节数为便于阅读的单位。
 *
 * @param value 字节数
 */
function formatBytes(value: number) {
  if (!value) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let size = value
  let index = 0
  while (size >= 1024 && index < units.length - 1) {
    size /= 1024
    index += 1
  }
  return `${size.toFixed(index === 0 ? 0 : 1)} ${units[index]}`
}

/**
 * 格式化整数计数。
 *
 * @param value 计数
 */
function formatNumber(value: number | null | undefined) {
  return (value ?? 0).toLocaleString('zh-CN')
}
</script>

<template>
  <main class="analytics">
    <PageHeader title="数据看板" kicker="INSIGHTS" section="我的空间" watermark="析"
      description="从上传、审核到收藏，了解你的图库构成与使用情况。">
      <template #actions>
        <div class="range" role="tablist" aria-label="统计区间">
          <button v-for="option in RANGE_OPTIONS" :key="option.value" type="button" role="tab"
            :aria-selected="days === option.value" :disabled="busy" @click="days = option.value">
            {{ option.label }}
          </button>
        </div>
      </template>
    </PageHeader>

    <p v-if="error" class="notice is-error" role="alert">
      {{ error }}
      <button type="button" :disabled="busy" @click="load">重试</button>
    </p>

    <section v-if="!data && busy" class="skeleton-grid" aria-hidden="true">
      <div v-for="item in 6" :key="item" class="skeleton-card"></div>
    </section>

    <template v-else-if="data">
      <section v-if="data.overview.totalImages === 0" class="empty">
        <p class="empty-kicker">NO DATA YET</p>
        <h2>还没有可分析的数据</h2>
        <p>上传第一张图片后，这里会展示你的上传趋势、审核进度与收藏情况。</p>
        <RouterLink class="primary-link" :to="{ name: 'image-upload' }">上传图片</RouterLink>
      </section>

      <div v-else class="board">
        <div class="group-label">
          <span class="group-no">01</span>
          <span class="group-rule" aria-hidden="true"></span>
          <h2>总览与趋势</h2>
          <span class="group-note">OVERVIEW / TREND</span>
        </div>

        <article class="tile hero">
          <div class="hero-top">
            <p class="hero-kicker">TOTAL UPLOADS</p>
            <span class="hero-chip">近 {{ days }} 天</span>
          </div>
          <p class="hero-value">{{ formatNumber(data.overview.totalImages) }}</p>
          <div class="hero-split" aria-hidden="true">
            <span class="is-gallery" :style="{ width: `${galleryPercent}%` }"></span>
            <span class="is-space" :style="{ width: `${spacePercent}%` }"></span>
          </div>
          <div class="hero-legend">
            <span><i class="dot is-gallery"></i>公共图库 {{ formatNumber(data.overview.galleryImages) }}</span>
            <span><i class="dot is-space"></i>空间 {{ formatNumber(data.overview.spaceImages) }}</span>
          </div>
          <p class="hero-foot">
            日均 {{ dailyAverage }} 张 · 区间新增 {{ formatNumber(trendTotal) }} 张
          </p>
        </article>

        <section class="tile trend">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">UPLOAD RHYTHM</p>
              <h3>上传趋势</h3>
            </div>
            <p class="tile-note">{{ weekPulse }}</p>
          </header>
          <AnalyticsChart :option="trendOption" :height="276" label="上传趋势图" />
        </section>

        <article v-for="item in metrics" :key="item.label" class="tile metric" :class="`is-${item.tone}`">
          <p class="metric-label">{{ item.label }}</p>
          <p class="metric-value">{{ item.value }}</p>
          <p class="metric-hint">{{ item.hint }}</p>
        </article>

        <div class="group-label">
          <span class="group-no">02</span>
          <span class="group-rule" aria-hidden="true"></span>
          <h2>结构构成</h2>
          <span class="group-note">COMPOSITION</span>
        </div>

        <section class="tile category">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">CATEGORY</p>
              <h3>分类分布</h3>
            </div>
            <p class="tile-note">前 10 个分类</p>
          </header>
          <AnalyticsChart v-if="hasData(data.categories)" :option="categoryOption" :height="296" label="分类分布图" />
          <p v-else class="tile-empty">还没有分类数据。</p>
        </section>

        <section class="tile formats">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">FORMAT</p>
              <h3>格式</h3>
            </div>
          </header>
          <AnalyticsChart v-if="hasData(data.formats)" :option="formatOption" :height="218" label="格式分布图" />
          <p v-else class="tile-empty">还没有格式数据。</p>
        </section>

        <section class="tile audit">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">AUDIT</p>
              <h3>审核状态</h3>
            </div>
          </header>
          <AnalyticsChart :option="auditOption" :height="218" label="审核状态分布图" />
        </section>

        <section class="tile source">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">SOURCE</p>
              <h3>上传来源</h3>
            </div>
            <p class="tile-note">手动 / 批量导入</p>
          </header>
          <div class="source-split" aria-hidden="true">
            <span class="is-manual" :style="{ width: `${manualPercent}%` }"></span>
            <span class="is-import"></span>
          </div>
          <div class="source-legend">
            <span class="source-item is-manual">
              <i class="dot"></i>
              <span class="source-label">手动上传</span>
              <span class="source-value">{{ formatNumber(data.overview.totalImages - data.overview.importedCount) }}</span>
            </span>
            <span class="source-item is-import">
              <i class="dot"></i>
              <span class="source-label">批量导入</span>
              <span class="source-value">{{ formatNumber(data.overview.importedCount) }}</span>
            </span>
          </div>
          <p class="source-foot">本月 AI 任务 {{ formatNumber(data.overview.aiTaskCount) }} 次 · 耗点 {{ formatNumber(data.overview.aiPointsUsed) }}</p>
        </section>

        <section class="tile size">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">FILE SIZE</p>
              <h3>文件大小</h3>
            </div>
            <p class="tile-note">按原图体积分档</p>
          </header>
          <AnalyticsChart :option="sizeOption" :height="236" label="文件大小分布图" />
        </section>

        <div class="group-label">
          <span class="group-no">03</span>
          <span class="group-rule" aria-hidden="true"></span>
          <h2>使用节奏</h2>
          <span class="group-note">CADENCE</span>
        </div>

        <section class="tile weekday">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">WEEKDAY</p>
              <h3>星期分布</h3>
            </div>
          </header>
          <div class="weekday-chart" role="img" aria-label="星期上传分布">
            <div v-for="(count, index) in data.weekdayCounts" :key="index" class="weekday-item">
              <span class="weekday-count">{{ count }}</span>
              <span class="weekday-track">
                <span class="weekday-bar" :style="{ height: weekdayHeight(count) }"></span>
              </span>
              <span class="weekday-label">{{ WEEKDAYS[index] }}</span>
            </div>
          </div>
        </section>

        <section class="tile hours">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">24 HOURS</p>
              <h3>小时分布</h3>
            </div>
            <div class="heat-legend" aria-hidden="true">
              <span>少</span>
              <i v-for="level in 5" :key="level" :class="`heat-swatch is-${level - 1}`"></i>
              <span>多</span>
            </div>
          </header>
          <div class="heat-grid" role="img" aria-label="24 小时上传热力分布">
            <span v-for="(count, hour) in data.hourlyCounts" :key="hour"
              class="heat-cell" :class="`is-${hourLevel(count)}`"
              :title="`${hour}:00 · ${count} 张`" :aria-label="`${hour} 点 ${count} 张`">
            </span>
          </div>
          <div class="heat-axis" aria-hidden="true">
            <span>00:00</span><span>06:00</span><span>12:00</span><span>18:00</span><span>23:00</span>
          </div>
        </section>

        <div class="group-label">
          <span class="group-no">04</span>
          <span class="group-rule" aria-hidden="true"></span>
          <h2>作品</h2>
          <span class="group-note">WORKS</span>
        </div>

        <section class="tile favorites">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">MOST FAVORITED</p>
              <h3>收藏榜</h3>
            </div>
            <p class="tile-note">按图片收到的收藏数排序</p>
          </header>
          <ol v-if="data.favoriteTop.length" class="rank-list">
            <li v-for="(item, index) in data.favoriteTop" :key="item.id" class="rank-row">
              <span class="rank-no" :class="{ 'is-top': index < 3 }">{{ String(index + 1).padStart(2, '0') }}</span>
              <span class="rank-thumb">
                <img v-if="item.thumbnailUrl || item.originalUrl" :src="item.thumbnailUrl || item.originalUrl"
                  :alt="item.name" loading="lazy" />
              </span>
              <span class="rank-main">
                <span class="rank-name" :title="item.name">{{ item.name }}</span>
                <span class="rank-sub">公开图片</span>
              </span>
              <span class="rank-count">{{ formatNumber(item.favoriteCount) }}</span>
            </li>
          </ol>
          <p v-else class="tile-empty">还没有图片收到收藏。</p>
        </section>

        <section class="tile recent">
          <header class="tile-head">
            <div>
              <p class="tile-kicker">RECENTLY ADDED</p>
              <h3>最近上传</h3>
            </div>
          </header>
          <div v-if="data.recentImages.length" class="mosaic">
            <article v-for="(item, index) in data.recentImages" :key="item.id"
              class="mosaic-card" :class="{ 'is-feature': index === 0 }">
              <img v-if="item.thumbnailUrl || item.originalUrl" :src="item.thumbnailUrl || item.originalUrl"
                :alt="item.name" loading="lazy" />
              <span class="mosaic-caption">
                <span class="mosaic-name" :title="item.name">{{ item.name }}</span>
                <span v-if="item.createdAt" class="mosaic-time"><UserTime :value="item.createdAt" inline /></span>
              </span>
            </article>
          </div>
          <p v-else class="tile-empty">还没有上传记录。</p>
        </section>
      </div>
    </template>
  </main>
</template>

<style scoped>
.analytics {
  --ochre: #b98a2e;
  --teal: #0f766e;
  --vermilion: #c2543a;
  --sage: #6b8f71;
  position: relative;
  max-width: 1600px;
  margin: 0 auto;
  padding: clamp(24px, 3vw, 44px);
}

/* 页面底色：冷瓷白上叠两层极淡的钴蓝与赭黄光晕，增加空间层次而不抢内容。 */
.analytics::before {
  content: '';
  position: absolute;
  z-index: -1;
  inset: 0;
  pointer-events: none;
  background:
    radial-gradient(58% 34% at 4% 0%, rgb(37 99 235 / 7%), transparent 68%),
    radial-gradient(46% 30% at 100% 16%, rgb(185 138 46 / 6%), transparent 62%);
}

.range {
  display: inline-flex;
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: rgb(255 255 255 / 62%);
  backdrop-filter: blur(6px);
}

.range button {
  min-height: 32px;
  padding: 0 14px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 0.82rem;
  cursor: pointer;
  transition: background 0.16s ease, color 0.16s ease;
}

.range button[aria-selected='true'] {
  background: var(--ink);
  color: var(--on-accent);
  font-weight: 600;
}

.range button:disabled {
  cursor: wait;
  opacity: 0.6;
}

.notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin: 0 0 18px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-muted);
  color: var(--muted);
  font-size: 0.82rem;
}

.notice.is-error {
  border-color: #f4c7c3;
  background: var(--danger-soft);
  color: var(--danger);
}

.notice button {
  padding: 4px 10px;
  border: 1px solid currentcolor;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 0.78rem;
  cursor: pointer;
}

.skeleton-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.skeleton-card {
  height: 200px;
  border-radius: 18px;
  background: linear-gradient(90deg, #eef0f4 25%, #f7f8fa 37%, #eef0f4 63%);
  background-size: 400% 100%;
  animation: shimmer 1.4s ease infinite;
}

/* ===== 编辑部式十二栏拼贴 ===== */
.board {
  display: grid;
  grid-template-columns: repeat(12, minmax(0, 1fr));
  gap: 14px;
}

.group-label {
  grid-column: 1 / -1;
  display: flex;
  align-items: center;
  gap: 14px;
  margin: 16px 0 2px;
}

.group-label:first-child {
  margin-top: 0;
}

.group-no {
  color: var(--accent);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.72rem;
  letter-spacing: 0.08em;
}

.group-rule {
  width: 44px;
  height: 1px;
  background: linear-gradient(90deg, var(--accent), transparent);
}

.group-label h2 {
  margin: 0;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: 1.05rem;
  font-weight: 600;
  letter-spacing: 0.06em;
}

.group-note {
  margin-left: auto;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.62rem;
  letter-spacing: 0.18em;
}

.tile {
  position: relative;
  min-width: 0;
  padding: 18px;
  border: 1px solid var(--line);
  border-radius: 18px;
  background: rgb(255 255 255 / 88%);
  box-shadow: 0 1px 0 rgb(17 19 24 / 2%);
  overflow: hidden;
  animation: tile-in 0.55s cubic-bezier(0.2, 0.7, 0.2, 1) both;
  transition: transform 0.22s ease, box-shadow 0.22s ease, border-color 0.22s ease;
}

.tile:hover {
  transform: translateY(-2px);
  border-color: #d5dae3;
  box-shadow: 0 18px 42px rgb(17 19 24 / 9%);
}

.tile-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.tile-kicker {
  margin: 0 0 4px;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.6rem;
  letter-spacing: 0.2em;
}

.tile-head h3 {
  margin: 0;
  color: var(--ink);
  font-size: 0.98rem;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.tile-note {
  margin: 0;
  color: var(--faint);
  font-size: 0.72rem;
}

.tile-empty {
  display: grid;
  place-items: center;
  min-height: 120px;
  margin: 0;
  color: var(--faint);
  font-size: 0.82rem;
}

/* ===== 首屏主视觉：深墨底 + 钴蓝光晕 ===== */
.hero {
  grid-column: span 5;
  display: flex;
  flex-direction: column;
  padding: 22px 22px 20px;
  border-color: rgb(255 255 255 / 8%);
  background:
    radial-gradient(130% 150% at 102% -10%, rgb(37 99 235 / 58%), transparent 58%),
    radial-gradient(90% 100% at 0% 110%, rgb(185 138 46 / 18%), transparent 60%),
    linear-gradient(148deg, #10131a 0%, #171c26 54%, #10131a 100%);
  color: #f7f8fa;
}

/* 装饰字只做极低对比的背景排版，避免干扰数字。 */
.hero::after {
  content: '析';
  position: absolute;
  right: -14px;
  bottom: -44px;
  color: rgb(255 255 255 / 4%);
  font-family: var(--font-display);
  font-size: 180px;
  line-height: 1;
  pointer-events: none;
}

.hero-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.hero-kicker {
  margin: 0;
  color: rgb(247 248 250 / 58%);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.62rem;
  letter-spacing: 0.22em;
}

.hero-chip {
  padding: 4px 9px;
  border: 1px solid rgb(255 255 255 / 16%);
  border-radius: 999px;
  color: rgb(247 248 250 / 78%);
  font-size: 0.66rem;
}

.hero-value {
  position: relative;
  z-index: 1;
  margin: 20px 0 18px;
  font-family: var(--font-display);
  font-size: clamp(3.2rem, 6vw, 4.6rem);
  font-weight: 600;
  line-height: 0.92;
  letter-spacing: 0.01em;
  font-variant-numeric: tabular-nums;
}

.hero-split {
  position: relative;
  z-index: 1;
  display: flex;
  height: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: rgb(255 255 255 / 10%);
}

.hero-split .is-gallery {
  background: linear-gradient(90deg, #3b6fe0, #7ea2ef);
}

.hero-split .is-space {
  background: linear-gradient(90deg, #b98a2e, #d8b873);
}

.hero-legend {
  position: relative;
  z-index: 1;
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 10px;
  color: rgb(247 248 250 / 72%);
  font-size: 0.74rem;
}

.hero-legend .dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
}

.hero-legend .dot.is-gallery { background: #7ea2ef; }
.hero-legend .dot.is-space { background: #d8b873; }

.hero-foot {
  position: relative;
  z-index: 1;
  margin: auto 0 0;
  padding-top: 18px;
  color: rgb(247 248 250 / 48%);
  font-size: 0.7rem;
  letter-spacing: 0.02em;
}

.trend {
  grid-column: span 7;
}

/* ===== 指标带 ===== */
.metric {
  grid-column: span 3;
  padding-left: 20px;
}

.metric::before {
  content: '';
  position: absolute;
  top: 18px;
  bottom: 18px;
  left: 0;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--tone);
}

.metric.is-ochre { --tone: var(--ochre); }
.metric.is-teal { --tone: var(--teal); }
.metric.is-cobalt { --tone: var(--accent); }
.metric.is-vermilion { --tone: var(--vermilion); }

.metric-label {
  margin: 0;
  color: var(--faint);
  font-size: 0.68rem;
  letter-spacing: 0.14em;
}

.metric-value {
  margin: 10px 0 6px;
  color: var(--ink);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: clamp(1.35rem, 2vw, 1.7rem);
  font-weight: 600;
  line-height: 1.05;
  font-variant-numeric: tabular-nums;
}

.metric-hint {
  margin: 0;
  color: var(--muted);
  font-size: 0.72rem;
  line-height: 1.5;
}

/* ===== 构成区 ===== */
.category {
  grid-column: span 6;
}

.formats {
  grid-column: span 3;
}

.audit {
  grid-column: span 3;
}

.source {
  grid-column: span 4;
}

.size {
  grid-column: span 8;
}

.source-split {
  display: flex;
  height: 14px;
  margin: 18px 0 16px;
  overflow: hidden;
  border-radius: 6px;
  background: var(--surface-sunken);
}

.source-split .is-manual {
  background: linear-gradient(90deg, var(--accent), #7ea2ef);
}

.source-split .is-import {
  flex: 1;
  background: repeating-linear-gradient(135deg, #c9ced8 0 5px, #e3e6ec 5px 10px);
}

.source-legend {
  display: grid;
  gap: 10px;
}

.source-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 0.78rem;
}

.source-item .dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
}

.source-item.is-manual .dot { background: var(--accent); }
.source-item.is-import .dot { background: #c9ced8; }

.source-label {
  color: var(--muted);
}

.source-value {
  margin-left: auto;
  color: var(--ink);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.82rem;
  font-variant-numeric: tabular-nums;
}

.source-foot {
  margin: 16px 0 0;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
  color: var(--faint);
  font-size: 0.7rem;
}

/* ===== 节奏区 ===== */
.weekday {
  grid-column: span 4;
}

.hours {
  grid-column: span 8;
}

.weekday-chart {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
  margin-top: 14px;
}

.weekday-item {
  display: grid;
  justify-items: center;
  gap: 6px;
}

.weekday-count {
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.62rem;
  font-variant-numeric: tabular-nums;
}

.weekday-track {
  display: flex;
  align-items: flex-end;
  width: 100%;
  height: 142px;
  border-radius: 5px;
  background: linear-gradient(180deg, transparent, var(--surface-muted));
}

.weekday-bar {
  display: block;
  width: 100%;
  border-radius: 5px 5px 2px 2px;
  background: linear-gradient(180deg, #7ea2ef, var(--accent));
  transition: filter 0.18s ease;
}

.weekday-item:hover .weekday-bar {
  filter: saturate(1.25) brightness(1.05);
}

.weekday-label {
  color: var(--muted);
  font-size: 0.72rem;
}

.heat-legend {
  display: flex;
  align-items: center;
  gap: 5px;
  color: var(--faint);
  font-size: 0.62rem;
}

.heat-swatch {
  width: 10px;
  height: 10px;
  border-radius: 3px;
}

.heat-grid {
  display: grid;
  grid-template-columns: repeat(24, minmax(0, 1fr));
  gap: 3px;
  margin-top: 18px;
}

.heat-cell {
  aspect-ratio: 1 / 1.35;
  border-radius: 3px;
  background: var(--surface-muted);
  transition: transform 0.16s ease;
}

.heat-cell:hover {
  transform: scale(1.14);
}

.heat-swatch.is-0, .heat-cell.is-0 { background: #eef0f4; }
.heat-swatch.is-1, .heat-cell.is-1 { background: #c7d7f7; }
.heat-swatch.is-2, .heat-cell.is-2 { background: #7ea2ef; }
.heat-swatch.is-3, .heat-cell.is-3 { background: #3b6fe0; }
.heat-swatch.is-4, .heat-cell.is-4 { background: var(--accent); }

.heat-axis {
  display: flex;
  justify-content: space-between;
  margin-top: 8px;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.6rem;
}

/* ===== 作品区 ===== */
.favorites {
  grid-column: span 7;
}

.recent {
  grid-column: span 5;
}

.rank-list {
  display: grid;
  gap: 4px;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}

.rank-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 8px 8px 4px;
  border-radius: 10px;
  transition: background 0.16s ease, transform 0.16s ease;
}

.rank-row:hover {
  background: var(--surface-muted);
  transform: translateX(2px);
}

.rank-no {
  flex: 0 0 30px;
  color: var(--faint);
  font-family: var(--font-display);
  font-size: 0.86rem;
  font-variant-numeric: tabular-nums;
}

.rank-no.is-top {
  color: var(--ochre);
  font-size: 1.05rem;
}

.rank-thumb {
  flex: 0 0 46px;
  width: 46px;
  height: 34px;
  overflow: hidden;
  border-radius: 7px;
  background: var(--surface-sunken);
}

.rank-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.rank-main {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.rank-name {
  overflow: hidden;
  color: var(--ink);
  font-size: 0.83rem;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rank-sub {
  color: var(--faint);
  font-size: 0.68rem;
}

.rank-count {
  margin-left: auto;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: 1.2rem;
  font-variant-numeric: tabular-nums;
}

.mosaic {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  grid-auto-rows: 74px;
  gap: 8px;
  margin-top: 10px;
}

.mosaic-card {
  position: relative;
  overflow: hidden;
  border-radius: 10px;
  background: var(--surface-sunken);
}

/* 第一张放大为 2×2 主图，打破规整网格。 */
.mosaic-card.is-feature {
  grid-column: span 2;
  grid-row: span 2;
}

.mosaic-card img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 0.5s cubic-bezier(0.2, 0.7, 0.2, 1);
}

.mosaic-card:hover img {
  transform: scale(1.05);
}

.mosaic-caption {
  position: absolute;
  inset: auto 0 0;
  display: grid;
  gap: 1px;
  padding: 18px 9px 8px;
  background: linear-gradient(180deg, transparent, rgb(17 19 24 / 72%));
  color: #fff;
}

.mosaic-name {
  overflow: hidden;
  font-size: 0.72rem;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mosaic-time {
  color: rgb(255 255 255 / 66%);
  font-size: 0.62rem;
}

/* ===== 空态 ===== */
.empty {
  display: grid;
  justify-items: start;
  gap: 10px;
  padding: clamp(26px, 4vw, 46px);
  border: 1px dashed var(--line-strong);
  border-radius: 18px;
  background: var(--surface);
}

.empty-kicker {
  margin: 0;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.62rem;
  letter-spacing: 0.24em;
}

.empty h2 {
  margin: 0;
  font-family: var(--font-display);
  font-size: 1.6rem;
  font-weight: 600;
}

.empty p {
  margin: 0;
  max-width: 520px;
  color: var(--muted);
  font-size: 0.85rem;
  line-height: 1.6;
}

.primary-link {
  display: inline-flex;
  align-items: center;
  min-height: 42px;
  margin-top: 6px;
  padding: 0 18px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.84rem;
  font-weight: 600;
  text-decoration: none;
  transition: background 0.16s ease, border-color 0.16s ease;
}

.primary-link:hover {
  border-color: var(--accent);
  background: var(--accent);
}

@keyframes shimmer {
  from { background-position: 100% 0; }
  to { background-position: 0 0; }
}

@keyframes tile-in {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@media (max-width: 1180px) {
  .hero,
  .trend {
    grid-column: span 12;
  }

  .metric {
    grid-column: span 6;
  }

  .category {
    grid-column: span 12;
  }

  .formats,
  .audit {
    grid-column: span 6;
  }

  .source,
  .size,
  .weekday,
  .hours,
  .favorites,
  .recent {
    grid-column: span 12;
  }

  .skeleton-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .metric,
  .formats,
  .audit {
    grid-column: span 12;
  }

  .group-note {
    display: none;
  }

  .heat-grid {
    grid-template-columns: repeat(12, minmax(0, 1fr));
    gap: 4px;
  }

  .mosaic {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .mosaic-card.is-feature {
    grid-column: span 2;
  }

  .range {
    width: 100%;
    justify-content: space-between;
  }

  .skeleton-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (prefers-reduced-motion: reduce) {
  .tile,
  .mosaic-card img,
  .heat-cell,
  .rank-row {
    animation: none;
    transition: none;
  }
}
</style>
