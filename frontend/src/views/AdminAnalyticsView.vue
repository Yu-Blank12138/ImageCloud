<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import type { EChartsCoreOption } from 'echarts/core'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import {
  fetchAdminAnalytics,
  type AdminAnalyticsSection,
  type AdminAnalyticsSectionMap,
  type AdminGalleryAnalytics,
  type AdminOverview,
  type AdminSpaceAnalytics,
  type AdminUploadAnalytics,
  type AdminUserAnalytics,
} from '../analytics/adminApi'
import type { AnalyticsDistribution } from '../analytics/api'
import AnalyticsChart from '../components/analytics/AnalyticsChart.vue'
import PageHeader from '../components/PageHeader.vue'

// 管理端在原有冷瓷白、墨色、钴蓝之上加入青绿与赭黄，用更收敛的仪表盘语汇区分平台视角。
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
const AUDIT_COLORS = [COLOR.ochre, COLOR.teal, COLOR.vermilion]
const SIZE_COLORS = ['#c7d7f7', '#7ea2ef', '#3b6fe0', COLOR.ink]
const WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日']
const RANGE_OPTIONS = [
  { value: 7, label: '近 7 天' },
  { value: 30, label: '近 30 天' },
  { value: 90, label: '近 90 天' },
] as const
const TABS = [
  { key: 'overview', index: '01', label: '概览', en: 'OVERVIEW' },
  { key: 'users', index: '02', label: '用户', en: 'USERS' },
  { key: 'gallery', index: '03', label: '公共图库', en: 'GALLERY' },
  { key: 'spaces', index: '04', label: '空间', en: 'SPACES' },
  { key: 'uploads', index: '05', label: '上传行为', en: 'UPLOADS' },
] as const
const TOOLTIP_STYLE = {
  backgroundColor: COLOR.ink,
  borderWidth: 0,
  padding: [8, 10],
  textStyle: { color: '#f7f8fa', fontSize: 11 },
  extraCssText: 'border-radius:9px;box-shadow:0 12px 28px rgba(17,19,24,.22);',
}

interface MetricItem {
  label: string
  value: string
  hint: string
  tone: 'ochre' | 'teal' | 'cobalt' | 'vermilion'
}

const router = useRouter()
const session = computed(() => getActiveSession())
const activeTab = ref<AdminAnalyticsSection>('overview')
const days = ref<(typeof RANGE_OPTIONS)[number]['value']>(30)
const data = ref<Partial<AdminAnalyticsSectionMap>>({})
const loading = ref(false)
const error = ref('')
const generatedAt = ref('')
const cache = new Map<string, AdminAnalyticsSectionMap[AdminAnalyticsSection]>()
let request: AbortController | undefined
let generation = 0
let disposed = false

const currentData = computed(() => data.value[activeTab.value])
const activeTabMeta = computed(() => TABS.find((tab) => tab.key === activeTab.value) ?? TABS[0])
const rangeLabel = computed(() => `近 ${days.value} 天`)
const updatedText = computed(() => {
  if (!generatedAt.value) return '—'
  return generatedAt.value.replace('T', ' ').slice(5, 16)
})
// 各分区只在自己被选中时暴露数据，避免已加载的概览数据一直命中首屏模板。
const overview = computed<AdminOverview | null>(() =>
  activeTab.value === 'overview' ? data.value.overview ?? null : null)
const users = computed<AdminUserAnalytics | null>(() =>
  activeTab.value === 'users' ? data.value.users ?? null : null)
const gallery = computed<AdminGalleryAnalytics | null>(() =>
  activeTab.value === 'gallery' ? data.value.gallery ?? null : null)
const spaces = computed<AdminSpaceAnalytics | null>(() =>
  activeTab.value === 'spaces' ? data.value.spaces ?? null : null)
const uploads = computed<AdminUploadAnalytics | null>(() =>
  activeTab.value === 'uploads' ? data.value.uploads ?? null : null)

/**
 * 读取指定分区的统计；未强制刷新且已有缓存时直接复用，避免重复聚合。
 *
 * @param section 统计分区
 * @param force 是否跳过前端缓存并携带 refresh 参数
 */
async function load(section: AdminAnalyticsSection, force = false) {
  const cacheKey = `${section}:${days.value}`
  if (!force && cache.has(cacheKey)) {
    const cached = cache.get(cacheKey)!
    data.value = { ...data.value, [section]: cached } as Partial<AdminAnalyticsSectionMap>
    generatedAt.value = cached.generatedAt
    error.value = ''
    return
  }
  const token = session.value?.accessToken
  if (!token) {
    data.value = {}
    return
  }
  request?.abort()
  const controller = new AbortController()
  request = controller
  const current = ++generation
  loading.value = true
  error.value = ''
  try {
    const result = await fetchAdminAnalytics(section, days.value, force, token, controller.signal)
    if (disposed || current !== generation) return
    cache.set(cacheKey, result)
    data.value = { ...data.value, [section]: result } as Partial<AdminAnalyticsSectionMap>
    generatedAt.value = result.generatedAt
  } catch (cause) {
    if (controller.signal.aborted || current !== generation) return
    if (isInvalidSessionError(cause)) {
      invalidateSession(token)
      await router.replace({ name: 'login', query: { redirect: router.currentRoute.value.fullPath, reason: 'expired' } })
      return
    }
    error.value = cause instanceof Error ? cause.message : '数据加载失败，请稍后重试。'
  } finally {
    if (current === generation) loading.value = false
  }
}

/**
 * 切换统计分区，已加载过的分区会立即从缓存还原。
 *
 * @param section 目标分区
 */
function selectTab(section: AdminAnalyticsSection) {
  if (activeTab.value === section) return
  activeTab.value = section
  void load(section)
}

/** 强制刷新当前分区，跳过前后端缓存。 */
function refresh() {
  void load(activeTab.value, true)
}

watch(days, () => {
  // 区间变化时先移除当前分区旧数据，让骨架屏明确表示正在重新聚合。
  const section = activeTab.value
  const next = { ...data.value }
  delete next[section]
  data.value = next
  generatedAt.value = ''
  void load(section)
})
watch(() => session.value?.user.id, (userId) => {
  if (!userId) {
    data.value = {}
    return
  }
  void load(activeTab.value)
}, { immediate: true })

onBeforeUnmount(() => {
  disposed = true
  request?.abort()
})

const hasDistribution = (items: AnalyticsDistribution[] | undefined) => (items ?? []).some((item) => item.value > 0)

const overviewGalleryPercent = computed(() => {
  const item = overview.value
  if (!item?.imageTotal) return 0
  return Math.min(100, Math.max(0, (item.galleryImageTotal / item.imageTotal) * 100))
})
const overviewStorageGalleryPercent = computed(() => {
  const item = overview.value
  if (!item?.storageBytes) return 0
  return Math.min(100, Math.max(0, (item.galleryBytes / item.storageBytes) * 100))
})
const overviewMetrics = computed<MetricItem[]>(() => {
  const item = overview.value
  if (!item) return []
  return [
    { label: '用户总数', value: formatNumber(item.userTotal), hint: `区间新增 ${formatNumber(item.newUsers)}`, tone: 'cobalt' },
    { label: '公共图库', value: formatNumber(item.galleryImageTotal), hint: `占平台图片 ${overviewGalleryPercent.value.toFixed(0)}%`, tone: 'ochre' },
    { label: '空间总数', value: formatNumber(item.spaceTotal), hint: `空间图片 ${formatNumber(item.imageTotal - item.galleryImageTotal)}`, tone: 'teal' },
    { label: '平台存储', value: formatBytes(item.storageBytes), hint: `图库 ${formatBytes(item.galleryBytes)} · 空间 ${formatBytes(item.spaceUsedBytes)}`, tone: 'vermilion' },
  ]
})

const userMetrics = computed<MetricItem[]>(() => {
  const item = users.value
  if (!item) return []
  return [
    { label: '区间新增', value: formatNumber(item.newUsers), hint: `总用户 ${formatNumber(item.userTotal)}`, tone: 'cobalt' },
    { label: '活跃上传', value: formatNumber(item.activeUploaders), hint: '区间内有上传行为', tone: 'teal' },
    { label: 'VIP 用户', value: formatNumber(item.vipUserCount), hint: '按平台角色统计', tone: 'ochre' },
    { label: '停用账号', value: formatNumber(item.disabledUserCount), hint: '状态为 DISABLED', tone: 'vermilion' },
  ]
})

const galleryMetrics = computed<MetricItem[]>(() => {
  const item = gallery.value
  if (!item) return []
  return [
    { label: '图库存储', value: formatBytes(item.galleryBytes), hint: `共 ${formatNumber(item.imageTotal)} 张`, tone: 'ochre' },
    { label: '审核通过率', value: formatPercent(item.approvalRate), hint: `通过 ${formatNumber(item.approvedCount)} · 不通过 ${formatNumber(item.rejectedCount)}`, tone: 'teal' },
    { label: '待审核', value: formatNumber(item.pendingCount), hint: `平均审核 ${formatDuration(item.averageAuditSeconds)}`, tone: 'cobalt' },
    { label: '有效收藏', value: formatNumber(item.favoriteTotal), hint: '仍可访问的公开图片', tone: 'vermilion' },
  ]
})

const spaceMetrics = computed<MetricItem[]>(() => {
  const item = spaces.value
  if (!item) return []
  return [
    { label: '有限容量', value: formatBytes(item.capacityBytes), hint: '仅统计有限容量空间', tone: 'cobalt' },
    { label: '已用容量', value: formatBytes(item.usedBytes), hint: `利用率 ${formatPercent(item.utilizationRate)}`, tone: 'teal' },
    { label: '空置空间', value: formatNumber(item.emptySpaceCount), hint: '图片数为零', tone: 'ochre' },
    { label: '接近上限', value: formatNumber(item.nearLimitSpaceCount), hint: '使用率达到 80%', tone: 'vermilion' },
  ]
})

const uploadMetrics = computed<MetricItem[]>(() => {
  const item = uploads.value
  if (!item) return []
  return [
    { label: '上传体积', value: formatBytes(item.uploadBytes), hint: `共 ${formatNumber(item.uploadCount)} 张`, tone: 'ochre' },
    { label: '平均单图', value: formatBytes(item.averageFileSizeBytes), hint: '原图体积均值', tone: 'cobalt' },
    { label: '平均尺寸', value: formatDimensions(item.averageWidth, item.averageHeight), hint: '按像素计算', tone: 'teal' },
    { label: '批量导入', value: formatPercent(importedShare.value), hint: '占区间上传量', tone: 'vermilion' },
  ]
})

const spaceUsagePercent = computed(() => {
  const item = spaces.value
  if (!item?.capacityBytes) return 0
  return Math.min(100, Math.max(0, (item.usedBytes / item.capacityBytes) * 100))
})
const manualShare = computed(() => {
  const items = uploads.value?.sources ?? []
  const total = items.reduce((sum, item) => sum + item.value, 0)
  if (!total) return 0
  const manual = items.find((item) => item.name === '手动上传')?.value ?? 0
  return (manual / total) * 100
})
const importedShare = computed(() => (uploads.value ? 100 - manualShare.value : 0))
const galleryAuditItems = computed<AnalyticsDistribution[]>(() => {
  const item = gallery.value
  if (!item) return []
  return [
    { name: '待审核', value: item.pendingCount },
    { name: '已通过', value: item.approvedCount },
    { name: '未通过', value: item.rejectedCount },
  ]
})
const spaceTypeItems = computed<AnalyticsDistribution[]>(() => {
  const item = spaces.value
  if (!item) return []
  return [
    { name: '个人空间', value: item.personalTotal },
    { name: '团队空间', value: item.teamTotal },
  ]
})

const hourMax = computed(() => Math.max(0, ...(uploads.value?.hourlyCounts ?? [0])))
const weekdayMax = computed(() => Math.max(1, ...(uploads.value?.weekdayCounts ?? [0])))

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

const overviewTrendOption = computed<EChartsCoreOption>(() => {
  const trend = overview.value?.trend ?? []
  return {
    grid: { left: 44, right: 54, top: 46, bottom: 28 },
    tooltip: {
      ...TOOLTIP_STYLE,
      trigger: 'axis',
      formatter: (params: any) => {
        const lines = (Array.isArray(params) ? params : [params]).map((item: any) => {
          const unit = item.seriesName === '新增用户' ? '人' : '张'
          return `${item.marker}${item.seriesName}：${item.value} ${unit}`
        })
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
      valueAxis({ name: '人', nameTextStyle: { color: '#858d9a', fontSize: 10 }, splitLine: { show: false } }),
    ],
    series: [
      {
        name: '上传张数', type: 'bar', data: trend.map((point) => point.uploadCount),
        itemStyle: { color: COLOR.cobalt, borderRadius: [4, 4, 0, 0] }, barMaxWidth: 18,
        emphasis: { itemStyle: { color: COLOR.cobaltDeep } },
      },
      {
        name: '新增用户', type: 'line', yAxisIndex: 1, smooth: true, showSymbol: false,
        data: trend.map((point) => point.newUserCount),
        lineStyle: { color: COLOR.ochre, width: 2 }, itemStyle: { color: COLOR.ochre },
        areaStyle: { color: 'rgba(185, 138, 46, 0.10)' },
      },
    ],
  }
})

const userTrendOption = computed<EChartsCoreOption>(() => {
  const trend = users.value?.trend ?? []
  return {
    grid: { left: 40, right: 18, top: 24, bottom: 28 },
    tooltip: { ...TOOLTIP_STYLE, trigger: 'axis', formatter: '{b}<br/>{c} 人' },
    xAxis: categoryAxis(trend.map((point) => point.date.slice(5)), true),
    yAxis: valueAxis({ name: '人', nameTextStyle: { color: '#858d9a', fontSize: 10 } }),
    series: [{
      type: 'bar',
      data: trend.map((point) => point.newUserCount),
      itemStyle: { color: COLOR.cobalt, borderRadius: [4, 4, 0, 0] },
      barMaxWidth: 18,
      emphasis: { itemStyle: { color: COLOR.cobaltDeep } },
    }],
  }
})

const galleryTrendOption = computed<EChartsCoreOption>(() => {
  const trend = gallery.value?.trend ?? []
  return {
    grid: { left: 44, right: 22, top: 46, bottom: 28 },
    tooltip: {
      ...TOOLTIP_STYLE,
      trigger: 'axis',
      formatter: (params: any) => {
        const lines = (Array.isArray(params) ? params : [params]).map((item: any) =>
          `${item.marker}${item.seriesName}：${item.value} 张`)
        return `${params?.[0]?.axisValue ?? ''}<br/>${lines.join('<br/>')}`
      },
    },
    legend: {
      top: 2, right: 0, icon: 'roundRect', itemWidth: 10, itemHeight: 5, itemGap: 16,
      textStyle: { color: '#5f6773', fontSize: 10 },
    },
    xAxis: categoryAxis(trend.map((point) => point.date.slice(5)), true),
    yAxis: valueAxis({ name: '张', nameTextStyle: { color: '#858d9a', fontSize: 10 } }),
    series: [
      {
        name: '新增图片', type: 'bar', data: trend.map((point) => point.uploadCount),
        itemStyle: { color: COLOR.cobalt, borderRadius: [4, 4, 0, 0] }, barMaxWidth: 18,
      },
      {
        name: '审核完成', type: 'line', smooth: true, showSymbol: false,
        data: trend.map((point) => point.auditCount),
        lineStyle: { color: COLOR.teal, width: 2 }, itemStyle: { color: COLOR.teal },
      },
    ],
  }
})

const spaceTrendOption = computed<EChartsCoreOption>(() => {
  const trend = spaces.value?.trend ?? []
  return {
    grid: { left: 40, right: 18, top: 24, bottom: 28 },
    tooltip: { ...TOOLTIP_STYLE, trigger: 'axis', formatter: '{b}<br/>{c} 个空间' },
    xAxis: categoryAxis(trend.map((point) => point.date.slice(5)), true),
    yAxis: valueAxis({ name: '个', nameTextStyle: { color: '#858d9a', fontSize: 10 } }),
    series: [{
      type: 'bar',
      data: trend.map((point) => point.spaceCount),
      itemStyle: { color: COLOR.sage, borderRadius: [4, 4, 0, 0] },
      barMaxWidth: 18,
      emphasis: { itemStyle: { color: COLOR.teal } },
    }],
  }
})

const uploadTrendOption = computed<EChartsCoreOption>(() => {
  const trend = uploads.value?.trend ?? []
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
  const items = [...(gallery.value?.categories ?? [])].slice(0, 10).reverse()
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

const formatOption = computed(() => donutOption(gallery.value?.formats, DISTRIBUTION_COLORS))
const galleryAuditOption = computed(() => donutOption(galleryAuditItems.value, AUDIT_COLORS))
const roleOption = computed(() => donutOption(users.value?.roleDistribution, DISTRIBUTION_COLORS))
const statusOption = computed(() => donutOption(users.value?.statusDistribution, [COLOR.teal, COLOR.vermilion]))
const overviewAuditOption = computed(() => donutOption(overview.value?.auditStatuses, AUDIT_COLORS))
const overviewSpaceOption = computed(() => donutOption(overview.value?.spaceTypes, DISTRIBUTION_COLORS))
const overviewRoleOption = computed(() => donutOption(overview.value?.userRoles, DISTRIBUTION_COLORS))
const spaceTypeOption = computed(() => donutOption(spaceTypeItems.value, DISTRIBUTION_COLORS))
const uploadFormatOption = computed(() => donutOption(uploads.value?.formats, DISTRIBUTION_COLORS))

const sizeOption = computed<EChartsCoreOption>(() => {
  const items = uploads.value?.sizeBuckets ?? []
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
    tooltip: { ...TOOLTIP_STYLE, trigger: 'item', formatter: '{b}<br/>{c}（{d}%）' },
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
function formatBytes(value: number | null | undefined) {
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

/**
 * 格式化百分比，空值展示占位符。
 *
 * @param value 百分比整数
 */
function formatPercent(value: number | null | undefined) {
  if (value == null) return '—'
  return `${Number.isInteger(value) ? value : value.toFixed(1)}%`
}

/**
 * 格式化审核耗时。
 *
 * @param seconds 秒数
 */
function formatDuration(seconds: number | null | undefined) {
  if (seconds == null) return '—'
  if (seconds < 60) return `${seconds} 秒`
  const minutes = Math.round(seconds / 60)
  if (minutes < 60) return `${minutes} 分钟`
  return `${(seconds / 3600).toFixed(1)} 小时`
}

/**
 * 格式化平均宽高。
 *
 * @param width 宽度
 * @param height 高度
 */
function formatDimensions(width: number | null | undefined, height: number | null | undefined) {
  if (width == null || height == null) return '—'
  return `${formatNumber(width)} × ${formatNumber(height)}`
}

/**
 * 标准化空间类型名称。
 *
 * @param type 空间类型
 */
function spaceTypeLabel(type: string) {
  return type === 'TEAM' ? '团队' : '个人'
}
</script>

<template>
  <main class="admin-analytics">
    <PageHeader title="平台数据" kicker="PLATFORM" section="管理" watermark="览"
      description="从用户、图库、空间到上传行为，查看平台整体运行状况。">
      <template #actions>
        <div class="header-tools">
          <div class="range" role="group" aria-label="统计区间">
            <button
              v-for="option in RANGE_OPTIONS" :key="option.value" type="button"
              :aria-selected="days === option.value" :disabled="loading"
              @click="days = option.value"
            >{{ option.label }}</button>
          </div>
          <button class="refresh" type="button" :disabled="loading" @click="refresh">
            {{ loading ? '更新中' : '刷新数据' }}
          </button>
        </div>
      </template>
    </PageHeader>

    <nav class="tabs" role="tablist" aria-label="统计分区">
      <button
        v-for="tab in TABS" :key="tab.key" class="tab" type="button" role="tab"
        :aria-selected="activeTab === tab.key" @click="selectTab(tab.key)"
      >
        <span class="tab-no">{{ tab.index }}</span>
        <span class="tab-label">{{ tab.label }}</span>
        <span class="tab-en">{{ tab.en }}</span>
      </button>
    </nav>

    <div class="meta-strip">
      <span class="live"><i aria-hidden="true"></i>数据更新于 {{ updatedText }}</span>
      <span class="meta-range">{{ rangeLabel }}</span>
      <span class="meta-spacer"></span>
      <span class="meta-hint">{{ activeTabMeta.label }} · 服务端缓存十分钟</span>
    </div>

    <p v-if="error" class="notice is-error">
      {{ error }}
      <button type="button" @click="load(activeTab)">重试</button>
    </p>

    <div v-if="loading && !currentData" class="skeleton-grid" aria-hidden="true">
      <div v-for="index in 3" :key="index" class="skeleton-card"></div>
    </div>

    <div v-else :key="`${activeTab}-${days}`" class="board">
      <template v-if="overview">
        <div class="group-label">
          <span class="group-no">01</span><span class="group-rule"></span>
          <h2>平台总览</h2><span class="group-note">PLATFORM PULSE</span>
        </div>

        <article class="tile hero">
          <div class="hero-top">
            <p class="hero-kicker">TOTAL IMAGES</p>
            <span class="hero-chip">{{ rangeLabel }}</span>
          </div>
          <p class="hero-value">{{ formatNumber(overview.imageTotal) }}</p>
          <div class="hero-split" aria-hidden="true">
            <span class="is-gallery" :style="{ width: `${overviewGalleryPercent}%` }"></span>
            <span class="is-space" :style="{ width: `${100 - overviewGalleryPercent}%` }"></span>
          </div>
          <div class="hero-legend">
            <span><i class="dot is-gallery"></i>公共图库 {{ formatNumber(overview.galleryImageTotal) }}</span>
            <span><i class="dot is-space"></i>空间图片 {{ formatNumber(overview.imageTotal - overview.galleryImageTotal) }}</span>
          </div>
          <p class="hero-foot">
            用户 {{ formatNumber(overview.userTotal) }} · 空间 {{ formatNumber(overview.spaceTotal) }} · 收藏 {{ formatNumber(overview.favoriteTotal) }}
          </p>
        </article>

        <section class="tile trend">
          <header class="tile-head">
            <div><p class="tile-kicker">PLATFORM RHYTHM</p><h3>上传与用户增长</h3></div>
            <p class="tile-note">{{ rangeLabel }} · 双轴</p>
          </header>
          <AnalyticsChart :option="overviewTrendOption" :height="264" label="平台上传与用户增长趋势" />
        </section>

        <article v-for="item in overviewMetrics" :key="item.label" class="tile metric" :class="`is-${item.tone}`">
          <p class="metric-label">{{ item.label }}</p>
          <p class="metric-value">{{ item.value }}</p>
          <p class="metric-hint">{{ item.hint }}</p>
        </article>

        <div class="group-label">
          <span class="group-no">02</span><span class="group-rule"></span>
          <h2>平台构成</h2><span class="group-note">COMPOSITION</span>
        </div>

        <section class="tile donut">
          <header class="tile-head">
            <div><p class="tile-kicker">AUDIT</p><h3>审核构成</h3></div>
            <p class="tile-note">{{ formatPercent(overview.approvalRate) }}</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(overview.auditStatuses)" :option="overviewAuditOption" :height="210" label="审核状态分布" />
          <p v-else class="tile-empty">暂无审核数据。</p>
        </section>

        <section class="tile donut">
          <header class="tile-head">
            <div><p class="tile-kicker">SPACE</p><h3>空间类型</h3></div>
            <p class="tile-note">{{ formatNumber(overview.spaceTotal) }} 个</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(overview.spaceTypes)" :option="overviewSpaceOption" :height="210" label="空间类型分布" />
          <p v-else class="tile-empty">暂无空间数据。</p>
        </section>

        <section class="tile donut">
          <header class="tile-head">
            <div><p class="tile-kicker">ROLE</p><h3>用户角色</h3></div>
            <p class="tile-note">{{ formatNumber(overview.userTotal) }} 人</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(overview.userRoles)" :option="overviewRoleOption" :height="210" label="用户角色分布" />
          <p v-else class="tile-empty">暂无用户数据。</p>
        </section>

        <div class="group-label">
          <span class="group-no">03</span><span class="group-rule"></span>
          <h2>运营脉搏</h2><span class="group-note">OPERATIONS</span>
        </div>

        <section class="tile pulse">
          <header class="tile-head">
            <div><p class="tile-kicker">OPERATIONS</p><h3>审核、收藏与 AI 使用</h3></div>
            <p class="tile-note">全平台累计</p>
          </header>
          <div class="pulse-grid">
            <div class="pulse-item"><span>待审核</span><strong>{{ formatNumber(overview.pendingAuditCount) }}</strong></div>
            <div class="pulse-item"><span>审核不通过</span><strong>{{ formatNumber(overview.rejectedCount) }}</strong></div>
            <div class="pulse-item"><span>有效收藏</span><strong>{{ formatNumber(overview.favoriteTotal) }}</strong></div>
            <div class="pulse-item"><span>本月 AI 任务</span><strong>{{ formatNumber(overview.aiTaskCount) }}</strong></div>
          </div>
          <div class="capacity-block">
            <div class="capacity-head">
              <span>存储构成</span><span class="mono">{{ formatBytes(overview.storageBytes) }}</span>
            </div>
            <div class="split-bar" aria-hidden="true">
              <span class="is-gallery" :style="{ width: `${overviewStorageGalleryPercent}%` }"></span>
              <span class="is-space" :style="{ width: `${100 - overviewStorageGalleryPercent}%` }"></span>
            </div>
            <div class="split-legend">
              <span><i class="dot is-gallery"></i>公共图库 {{ formatBytes(overview.galleryBytes) }}</span>
              <span><i class="dot is-space"></i>空间已用 {{ formatBytes(overview.spaceUsedBytes) }}</span>
            </div>
          </div>
        </section>
      </template>

      <template v-else-if="users">
        <div class="group-label">
          <span class="group-no">01</span><span class="group-rule"></span>
          <h2>用户规模</h2><span class="group-note">USER BASE</span>
        </div>

        <article class="tile hero">
          <div class="hero-top">
            <p class="hero-kicker">TOTAL USERS</p>
            <span class="hero-chip">{{ rangeLabel }}</span>
          </div>
          <p class="hero-value">{{ formatNumber(users.userTotal) }}</p>
          <p class="hero-foot">
            区间新增 {{ formatNumber(users.newUsers) }} · 活跃上传 {{ formatNumber(users.activeUploaders) }} · VIP {{ formatNumber(users.vipUserCount) }}
          </p>
        </article>

        <section class="tile trend">
          <header class="tile-head">
            <div><p class="tile-kicker">NEW USERS</p><h3>用户增长</h3></div>
            <p class="tile-note">{{ rangeLabel }} · 每日新增</p>
          </header>
          <AnalyticsChart :option="userTrendOption" :height="264" label="用户每日新增趋势" />
        </section>

        <article v-for="item in userMetrics" :key="item.label" class="tile metric" :class="`is-${item.tone}`">
          <p class="metric-label">{{ item.label }}</p>
          <p class="metric-value">{{ item.value }}</p>
          <p class="metric-hint">{{ item.hint }}</p>
        </article>

        <div class="group-label">
          <span class="group-no">02</span><span class="group-rule"></span>
          <h2>身份结构</h2><span class="group-note">IDENTITY</span>
        </div>

        <section class="tile donut">
          <header class="tile-head">
            <div><p class="tile-kicker">ROLE</p><h3>平台角色</h3></div>
            <p class="tile-note">{{ formatNumber(users.userTotal) }} 人</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(users.roleDistribution)" :option="roleOption" :height="210" label="平台角色分布" />
          <p v-else class="tile-empty">暂无角色数据。</p>
        </section>

        <section class="tile donut is-compact">
          <header class="tile-head">
            <div><p class="tile-kicker">STATUS</p><h3>账号状态</h3></div>
            <p class="tile-note">停用 {{ formatNumber(users.disabledUserCount) }}</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(users.statusDistribution)" :option="statusOption" :height="210" label="账号状态分布" />
          <p v-else class="tile-empty">暂无状态数据。</p>
        </section>

        <article class="tile focus">
          <p class="tile-kicker">CONCENTRATION</p>
          <p class="focus-value">{{ users.topUploaderSharePercent == null ? '—' : `${users.topUploaderSharePercent}%` }}</p>
          <p class="focus-note">Top 8 上传者占区间总上传量</p>
          <div class="focus-list">
            <div v-for="(item, index) in users.uploaderTop.slice(0, 3)" :key="item.userId" class="focus-row">
              <span class="focus-no">{{ String(index + 1).padStart(2, '0') }}</span>
              <span class="focus-name">{{ item.displayName || item.account || '未知用户' }}</span>
              <span class="focus-share">{{ item.sharePercent ?? 0 }}%</span>
            </div>
          </div>
        </article>

        <div class="group-label">
          <span class="group-no">03</span><span class="group-rule"></span>
          <h2>上传者排行</h2><span class="group-note">TOP UPLOADERS</span>
        </div>

        <section class="tile rank is-full">
          <header class="tile-head">
            <div><p class="tile-kicker">TOP UPLOADERS</p><h3>区间上传最多的用户</h3></div>
            <p class="tile-note">Top {{ users.uploaderTop.length }}</p>
          </header>
          <ol v-if="users.uploaderTop.length" class="rank-list is-wide">
            <li v-for="(item, index) in users.uploaderTop" :key="item.userId" class="rank-row">
              <span class="rank-no" :class="{ 'is-top': index < 3 }">{{ String(index + 1).padStart(2, '0') }}</span>
              <div class="rank-main">
                <p class="rank-name">{{ item.displayName || item.account || '未知用户' }}</p>
                <p class="rank-sub">{{ item.account }} · {{ formatNumber(item.imageCount) }} 张</p>
                <div class="rank-bar"><span :style="{ width: `${item.sharePercent ?? 0}%` }"></span></div>
              </div>
              <span class="rank-count">{{ item.sharePercent == null ? '—' : `${item.sharePercent}%` }}</span>
            </li>
          </ol>
          <p v-else class="tile-empty">区间内还没有上传记录。</p>
        </section>
      </template>

      <template v-else-if="gallery">
        <div class="group-label">
          <span class="group-no">01</span><span class="group-rule"></span>
          <h2>图库规模</h2><span class="group-note">GALLERY SCALE</span>
        </div>

        <article class="tile hero">
          <div class="hero-top">
            <p class="hero-kicker">GALLERY IMAGES</p>
            <span class="hero-chip">{{ rangeLabel }}</span>
          </div>
          <p class="hero-value">{{ formatNumber(gallery.imageTotal) }}</p>
          <div class="hero-legend">
            <span><i class="dot is-gallery"></i>通过 {{ formatNumber(gallery.approvedCount) }}</span>
            <span><i class="dot is-space"></i>待审核 {{ formatNumber(gallery.pendingCount) }}</span>
          </div>
          <p class="hero-foot">
            审核不通过 {{ formatNumber(gallery.rejectedCount) }} · 平均审核 {{ formatDuration(gallery.averageAuditSeconds) }}
          </p>
        </article>

        <section class="tile trend">
          <header class="tile-head">
            <div><p class="tile-kicker">GALLERY FLOW</p><h3>新增与审核</h3></div>
            <p class="tile-note">{{ rangeLabel }} · 每日</p>
          </header>
          <AnalyticsChart :option="galleryTrendOption" :height="264" label="公共图库新增与审核趋势" />
        </section>

        <article v-for="item in galleryMetrics" :key="item.label" class="tile metric" :class="`is-${item.tone}`">
          <p class="metric-label">{{ item.label }}</p>
          <p class="metric-value">{{ item.value }}</p>
          <p class="metric-hint">{{ item.hint }}</p>
        </article>

        <div class="group-label">
          <span class="group-no">02</span><span class="group-rule"></span>
          <h2>图库构成</h2><span class="group-note">COMPOSITION</span>
        </div>

        <section class="tile category">
          <header class="tile-head">
            <div><p class="tile-kicker">CATEGORY</p><h3>分类分布</h3></div>
            <p class="tile-note">前 10 个分类</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(gallery.categories)" :option="categoryOption" :height="250" label="公共图库分类分布" />
          <p v-else class="tile-empty">暂无分类数据。</p>
        </section>

        <section class="tile donut is-compact">
          <header class="tile-head">
            <div><p class="tile-kicker">FORMAT</p><h3>格式</h3></div>
          </header>
          <AnalyticsChart v-if="hasDistribution(gallery.formats)" :option="formatOption" :height="210" label="公共图库格式分布" />
          <p v-else class="tile-empty">暂无格式数据。</p>
        </section>

        <section class="tile donut is-compact">
          <header class="tile-head">
            <div><p class="tile-kicker">AUDIT</p><h3>审核</h3></div>
            <p class="tile-note">{{ formatPercent(gallery.approvalRate) }}</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(galleryAuditItems)" :option="galleryAuditOption" :height="210" label="公共图库审核状态分布" />
          <p v-else class="tile-empty">暂无审核数据。</p>
        </section>

        <div class="group-label">
          <span class="group-no">03</span><span class="group-rule"></span>
          <h2>图库榜单</h2><span class="group-note">RANKINGS</span>
        </div>

        <section class="tile favorites">
          <header class="tile-head">
            <div><p class="tile-kicker">MOST FAVORITED</p><h3>收藏最多的图片</h3></div>
            <p class="tile-note">Top {{ gallery.favoriteTop.length }}</p>
          </header>
          <div v-if="gallery.favoriteTop.length" class="gallery-mini">
            <figure v-for="item in gallery.favoriteTop" :key="item.id" class="mini-card">
              <div class="mini-thumb">
                <img v-if="item.thumbnailUrl" :src="item.thumbnailUrl" :alt="item.name" loading="lazy" />
                <span v-else>无预览</span>
              </div>
              <figcaption>
                <p>{{ item.name }}</p>
                <span>{{ formatNumber(item.favoriteCount) }} 次收藏</span>
              </figcaption>
            </figure>
          </div>
          <p v-else class="tile-empty">还没有收藏记录。</p>
        </section>

        <section class="tile rank">
          <header class="tile-head">
            <div><p class="tile-kicker">TOP UPLOADERS</p><h3>图库上传者</h3></div>
            <p class="tile-note">Top {{ gallery.uploaderTop.length }}</p>
          </header>
          <ol v-if="gallery.uploaderTop.length" class="rank-list">
            <li v-for="(item, index) in gallery.uploaderTop" :key="item.userId" class="rank-row">
              <span class="rank-no" :class="{ 'is-top': index < 3 }">{{ String(index + 1).padStart(2, '0') }}</span>
              <div class="rank-main">
                <p class="rank-name">{{ item.displayName || item.account || '未知用户' }}</p>
                <p class="rank-sub">{{ item.account }} · {{ formatNumber(item.imageCount) }} 张</p>
              </div>
              <span class="rank-count">{{ formatNumber(item.imageCount) }}</span>
            </li>
          </ol>
          <p v-else class="tile-empty">区间内还没有上传记录。</p>
        </section>
      </template>

      <template v-else-if="spaces">
        <div class="group-label">
          <span class="group-no">01</span><span class="group-rule"></span>
          <h2>空间规模</h2><span class="group-note">SPACE SCALE</span>
        </div>

        <article class="tile hero">
          <div class="hero-top">
            <p class="hero-kicker">TOTAL SPACES</p>
            <span class="hero-chip">{{ rangeLabel }}</span>
          </div>
          <p class="hero-value">{{ formatNumber(spaces.spaceTotal) }}</p>
          <div class="hero-split" aria-hidden="true">
            <span class="is-gallery" :style="{ width: `${spaces.spaceTotal ? (spaces.personalTotal / spaces.spaceTotal) * 100 : 0}%` }"></span>
            <span class="is-space" :style="{ width: `${spaces.spaceTotal ? (spaces.teamTotal / spaces.spaceTotal) * 100 : 0}%` }"></span>
          </div>
          <div class="hero-legend">
            <span><i class="dot is-gallery"></i>个人 {{ formatNumber(spaces.personalTotal) }}</span>
            <span><i class="dot is-space"></i>团队 {{ formatNumber(spaces.teamTotal) }}</span>
          </div>
          <p class="hero-foot">空置 {{ formatNumber(spaces.emptySpaceCount) }} · 接近上限 {{ formatNumber(spaces.nearLimitSpaceCount) }}</p>
        </article>

        <section class="tile trend">
          <header class="tile-head">
            <div><p class="tile-kicker">SPACE GROWTH</p><h3>新建空间</h3></div>
            <p class="tile-note">{{ rangeLabel }} · 每日</p>
          </header>
          <AnalyticsChart :option="spaceTrendOption" :height="264" label="空间每日新建趋势" />
        </section>

        <article v-for="item in spaceMetrics" :key="item.label" class="tile metric" :class="`is-${item.tone}`">
          <p class="metric-label">{{ item.label }}</p>
          <p class="metric-value">{{ item.value }}</p>
          <p class="metric-hint">{{ item.hint }}</p>
        </article>

        <div class="group-label">
          <span class="group-no">02</span><span class="group-rule"></span>
          <h2>容量与健康度</h2><span class="group-note">CAPACITY</span>
        </div>

        <section class="tile capacity">
          <p class="tile-kicker">UTILIZATION</p>
          <p class="focus-value">{{ formatPercent(spaces.utilizationRate) }}</p>
          <p class="focus-note">有限容量空间整体利用率</p>
          <div class="split-bar is-usage" aria-hidden="true">
            <span class="is-used" :style="{ width: `${spaceUsagePercent}%` }"></span>
          </div>
          <div class="split-legend">
            <span>已用 {{ formatBytes(spaces.usedBytes) }}</span>
            <span>上限 {{ formatBytes(spaces.capacityBytes) }}</span>
          </div>
        </section>

        <section class="tile health">
          <header class="tile-head">
            <div><p class="tile-kicker">HEALTH</p><h3>空间健康度</h3></div>
          </header>
          <div class="health-grid">
            <div><span>空置</span><strong>{{ formatNumber(spaces.emptySpaceCount) }}</strong></div>
            <div><span>接近上限</span><strong>{{ formatNumber(spaces.nearLimitSpaceCount) }}</strong></div>
            <div><span>不限容量</span><strong>{{ formatNumber(spaces.unlimitedSpaceCount) }}</strong></div>
          </div>
        </section>

        <section class="tile donut is-compact">
          <header class="tile-head">
            <div><p class="tile-kicker">TYPE</p><h3>空间类型</h3></div>
          </header>
          <AnalyticsChart v-if="hasDistribution(spaceTypeItems)" :option="spaceTypeOption" :height="210" label="空间类型分布" />
          <p v-else class="tile-empty">暂无空间数据。</p>
        </section>

        <div class="group-label">
          <span class="group-no">03</span><span class="group-rule"></span>
          <h2>空间排行</h2><span class="group-note">TOP SPACES</span>
        </div>

        <section class="tile spaces-table">
          <header class="tile-head">
            <div><p class="tile-kicker">TOP SPACES</p><h3>按已用容量排序</h3></div>
            <p class="tile-note">Top {{ spaces.topSpaces.length }}</p>
          </header>
          <div v-if="spaces.topSpaces.length" class="table-wrap">
            <table class="space-table">
              <thead>
                <tr>
                  <th>#</th><th>空间</th><th>类型</th><th>所有者</th><th>用量</th><th>利用率</th><th>图片</th><th>成员</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(item, index) in spaces.topSpaces" :key="item.id">
                  <td class="mono">{{ String(index + 1).padStart(2, '0') }}</td>
                  <td><p class="cell-title">{{ item.name }}</p></td>
                  <td><span class="badge" :class="item.spaceType === 'TEAM' ? 'is-team' : 'is-personal'">{{ spaceTypeLabel(item.spaceType) }}</span></td>
                  <td>
                    <p class="cell-title">{{ item.ownerName || item.ownerAccount || '—' }}</p>
                    <p class="cell-sub">{{ item.ownerAccount }}</p>
                  </td>
                  <td class="mono">{{ formatBytes(item.usedBytes) }}</td>
                  <td>
                    <div class="usage">
                      <span :style="{ width: `${Math.min(100, Math.max(0, item.utilizationRate ?? 0))}%` }"></span>
                    </div>
                    <span class="usage-text">{{ item.utilizationRate == null ? '不限' : `${item.utilizationRate}%` }}</span>
                  </td>
                  <td class="mono">{{ formatNumber(item.imageCount) }}</td>
                  <td class="mono">{{ formatNumber(item.memberCount) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="tile-empty">还没有空间数据。</p>
        </section>
      </template>

      <template v-else-if="uploads">
        <div class="group-label">
          <span class="group-no">01</span><span class="group-rule"></span>
          <h2>上传规模</h2><span class="group-note">UPLOAD SCALE</span>
        </div>

        <article class="tile hero">
          <div class="hero-top">
            <p class="hero-kicker">UPLOADED IMAGES</p>
            <span class="hero-chip">{{ rangeLabel }}</span>
          </div>
          <p class="hero-value">{{ formatNumber(uploads.uploadCount) }}</p>
          <p class="hero-foot">
            总体积 {{ formatBytes(uploads.uploadBytes) }} · 平均单图 {{ formatBytes(uploads.averageFileSizeBytes) }}
          </p>
        </article>

        <section class="tile trend">
          <header class="tile-head">
            <div><p class="tile-kicker">UPLOAD RHYTHM</p><h3>上传趋势</h3></div>
            <p class="tile-note">{{ rangeLabel }} · 张数与体积</p>
          </header>
          <AnalyticsChart :option="uploadTrendOption" :height="264" label="全平台上传趋势" />
        </section>

        <article v-for="item in uploadMetrics" :key="item.label" class="tile metric" :class="`is-${item.tone}`">
          <p class="metric-label">{{ item.label }}</p>
          <p class="metric-value">{{ item.value }}</p>
          <p class="metric-hint">{{ item.hint }}</p>
        </article>

        <div class="group-label">
          <span class="group-no">02</span><span class="group-rule"></span>
          <h2>上传节奏</h2><span class="group-note">RHYTHM</span>
        </div>

        <section class="tile weekday">
          <header class="tile-head">
            <div><p class="tile-kicker">WEEKDAY</p><h3>星期分布</h3></div>
            <p class="tile-note">周一至周日</p>
          </header>
          <div class="weekday-chart">
            <div v-for="(count, index) in uploads.weekdayCounts" :key="index" class="weekday-col">
              <span class="weekday-value">{{ formatNumber(count) }}</span>
              <div class="weekday-track"><span :style="{ height: weekdayHeight(count) }"></span></div>
              <span class="weekday-label">{{ WEEKDAYS[index] }}</span>
            </div>
          </div>
        </section>

        <section class="tile hours">
          <header class="tile-head">
            <div><p class="tile-kicker">HOUR</p><h3>小时分布</h3></div>
            <p class="tile-note">0 点到 23 点</p>
          </header>
          <div class="heat-grid">
            <span
              v-for="(count, hour) in uploads.hourlyCounts" :key="hour" class="heat-cell"
              :class="`is-${hourLevel(count)}`" :title="`${hour} 点 · ${count} 张`"
            ></span>
          </div>
          <div class="heat-axis"><span>00</span><span>06</span><span>12</span><span>18</span><span>23</span></div>
        </section>

        <div class="group-label">
          <span class="group-no">03</span><span class="group-rule"></span>
          <h2>上传构成</h2><span class="group-note">COMPOSITION</span>
        </div>

        <section class="tile source">
          <header class="tile-head">
            <div><p class="tile-kicker">SOURCE</p><h3>上传来源</h3></div>
            <p class="tile-note">手动 / 导入</p>
          </header>
          <div class="split-bar" aria-hidden="true">
            <span class="is-manual" :style="{ width: `${manualShare}%` }"></span>
            <span class="is-import" :style="{ width: `${100 - manualShare}%` }"></span>
          </div>
          <div class="split-legend">
            <span><i class="dot is-manual"></i>手动 {{ manualShare.toFixed(1) }}%</span>
            <span><i class="dot is-import"></i>导入 {{ importedShare.toFixed(1) }}%</span>
          </div>
        </section>

        <section class="tile donut is-compact">
          <header class="tile-head">
            <div><p class="tile-kicker">FORMAT</p><h3>格式</h3></div>
          </header>
          <AnalyticsChart v-if="hasDistribution(uploads.formats)" :option="uploadFormatOption" :height="210" label="上传格式分布" />
          <p v-else class="tile-empty">暂无格式数据。</p>
        </section>

        <section class="tile size">
          <header class="tile-head">
            <div><p class="tile-kicker">FILE SIZE</p><h3>大小分布</h3></div>
            <p class="tile-note">按原图体积分档</p>
          </header>
          <AnalyticsChart v-if="hasDistribution(uploads.sizeBuckets)" :option="sizeOption" :height="230" label="上传文件大小分布" />
          <p v-else class="tile-empty">暂无大小数据。</p>
        </section>
      </template>
    </div>
  </main>
</template>

<style scoped>
.admin-analytics {
  --ochre: #b98a2e;
  --teal: #0f766e;
  --vermilion: #c2543a;
  --sage: #6b8f71;
  position: relative;
  max-width: 1600px;
  margin: 0 auto;
  padding: clamp(24px, 3vw, 44px);
}

/* 页面底色：冷瓷白上叠两层极淡光晕，再加一层近乎不可见的测量网格。 */
.admin-analytics::before {
  content: '';
  position: absolute;
  z-index: -1;
  inset: 0;
  pointer-events: none;
  background:
    radial-gradient(52% 30% at 0% 0%, rgb(37 99 235 / 7%), transparent 66%),
    radial-gradient(44% 28% at 100% 12%, rgb(15 118 110 / 6%), transparent 60%);
}

.admin-analytics::after {
  content: '';
  position: absolute;
  z-index: -1;
  inset: 0;
  pointer-events: none;
  opacity: 0.42;
  background-image:
    linear-gradient(var(--line-soft) 1px, transparent 1px),
    linear-gradient(90deg, var(--line-soft) 1px, transparent 1px);
  background-size: 52px 52px;
  mask-image: linear-gradient(180deg, #000 0 34%, transparent 82%);
}

.header-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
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

.refresh {
  min-height: 36px;
  padding: 0 16px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font: inherit;
  font-size: 0.8rem;
  cursor: pointer;
  transition: background 0.16s ease, transform 0.16s ease;
}

.refresh:hover:not(:disabled) {
  background: var(--ink-soft);
  transform: translateY(-1px);
}

.refresh:disabled {
  cursor: wait;
  opacity: 0.6;
}

/* ===== 分区索引 ===== */
.tabs {
  display: flex;
  gap: 3px;
  margin: 0 0 12px;
  border-bottom: 1px solid var(--line-strong);
  overflow-x: auto;
  scrollbar-width: none;
}

.tabs::-webkit-scrollbar {
  display: none;
}

.tab {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: baseline;
  gap: 9px;
  padding: 11px 17px 12px;
  border: 1px solid transparent;
  border-bottom: 0;
  border-radius: 10px 10px 0 0;
  background: transparent;
  color: var(--muted);
  font: inherit;
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.16s ease, color 0.16s ease, border-color 0.16s ease;
}

.tab:hover {
  background: var(--surface-muted);
  color: var(--ink);
}

.tab[aria-selected='true'] {
  border-color: var(--ink);
  background: var(--ink);
  color: var(--on-accent);
}

.tab-no {
  color: var(--accent);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.6rem;
  letter-spacing: 0.06em;
}

.tab[aria-selected='true'] .tab-no {
  color: #a8c0ff;
}

.tab-label {
  font-size: 0.9rem;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.tab-en {
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.52rem;
  letter-spacing: 0.16em;
  opacity: 0.55;
}

.meta-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin: 0 0 18px;
  padding: 9px 13px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: rgb(255 255 255 / 66%);
  color: var(--muted);
  font-size: 0.72rem;
}

.live {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--ink-soft);
  font-family: 'SFMono-Regular', Menlo, monospace;
}

.live i {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--teal);
  box-shadow: 0 0 0 3px rgb(15 118 110 / 12%);
  animation: live-pulse 2.6s ease infinite;
}

.meta-range {
  padding-left: 12px;
  border-left: 1px solid var(--line);
}

.meta-spacer {
  flex: 1 1 auto;
}

.meta-hint {
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.62rem;
  letter-spacing: 0.08em;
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
  height: 210px;
  border-radius: 18px;
  background: linear-gradient(90deg, #eef0f4 25%, #f7f8fa 37%, #eef0f4 63%);
  background-size: 400% 100%;
  animation: shimmer 1.4s ease infinite;
}

/* ===== 十二栏拼贴 ===== */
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
  margin: 14px 0 2px;
}

.group-label:first-child {
  margin-top: 0;
}

.group-no {
  color: var(--accent);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.7rem;
  letter-spacing: 0.08em;
}

.group-rule {
  width: 40px;
  height: 1px;
  background: linear-gradient(90deg, var(--accent), transparent);
}

.group-label h2 {
  margin: 0;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: 1.02rem;
  font-weight: 600;
  letter-spacing: 0.06em;
}

.group-note {
  margin-left: auto;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.6rem;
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
  animation: tile-in 0.5s cubic-bezier(0.2, 0.7, 0.2, 1) both;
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
  font-size: 0.58rem;
  letter-spacing: 0.2em;
}

.tile-head h3 {
  margin: 0;
  color: var(--ink);
  font-size: 0.96rem;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.tile-note {
  margin: 0;
  color: var(--faint);
  font-size: 0.7rem;
}

.tile-empty {
  display: grid;
  place-items: center;
  min-height: 120px;
  margin: 0;
  color: var(--faint);
  font-size: 0.82rem;
}

/* ===== 首屏主视觉 ===== */
.hero {
  grid-column: span 5;
  display: flex;
  flex-direction: column;
  padding: 22px 22px 20px;
  border-color: rgb(255 255 255 / 8%);
  background:
    radial-gradient(130% 150% at 100% -10%, rgb(37 99 235 / 52%), transparent 58%),
    radial-gradient(90% 100% at 0% 112%, rgb(15 118 110 / 24%), transparent 62%),
    linear-gradient(148deg, #10131a 0%, #171c26 54%, #10131a 100%);
  color: #f7f8fa;
}

.hero::after {
  content: '览';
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
  font-size: 0.6rem;
  letter-spacing: 0.22em;
}

.hero-chip {
  padding: 4px 9px;
  border: 1px solid rgb(255 255 255 / 16%);
  border-radius: 999px;
  color: rgb(247 248 250 / 78%);
  font-size: 0.64rem;
}

.hero-value {
  position: relative;
  z-index: 1;
  margin: 20px 0 18px;
  font-family: var(--font-display);
  font-size: clamp(3.1rem, 6vw, 4.5rem);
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
  background: linear-gradient(90deg, #0f766e, #5fb7a9);
}

.hero-legend {
  position: relative;
  z-index: 1;
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 10px;
  color: rgb(247 248 250 / 72%);
  font-size: 0.72rem;
}

.hero-legend .dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
}

.hero-legend .dot.is-gallery { background: #7ea2ef; }
.hero-legend .dot.is-space { background: #5fb7a9; }

.hero-foot {
  position: relative;
  z-index: 1;
  margin: auto 0 0;
  padding-top: 18px;
  color: rgb(247 248 250 / 48%);
  font-size: 0.7rem;
  line-height: 1.6;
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
  font-size: 0.66rem;
  letter-spacing: 0.14em;
}

.metric-value {
  margin: 10px 0 6px;
  color: var(--ink);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: clamp(1.3rem, 2vw, 1.65rem);
  font-weight: 600;
  line-height: 1.05;
  font-variant-numeric: tabular-nums;
}

.metric-hint {
  margin: 0;
  color: var(--muted);
  font-size: 0.7rem;
  line-height: 1.5;
}

/* ===== 构成 ===== */
.donut {
  grid-column: span 4;
}

.donut.is-compact {
  grid-column: span 3;
}

.category {
  grid-column: span 6;
}

.favorites {
  grid-column: span 7;
}

.rank {
  grid-column: span 5;
}

.rank.is-full {
  grid-column: span 12;
}

/* ===== 脉搏 ===== */
.pulse {
  grid-column: span 12;
}

.pulse-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin: 6px 0 18px;
}

.pulse-item {
  padding: 12px 14px;
  border: 1px solid var(--line-soft);
  border-radius: 12px;
  background: var(--surface-muted);
}

.pulse-item span {
  display: block;
  color: var(--faint);
  font-size: 0.68rem;
  letter-spacing: 0.1em;
}

.pulse-item strong {
  display: block;
  margin-top: 6px;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: 1.5rem;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.capacity-block {
  padding-top: 2px;
}

.capacity-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 8px;
  color: var(--muted);
  font-size: 0.72rem;
}

.mono {
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-variant-numeric: tabular-nums;
}

.split-bar {
  display: flex;
  height: 8px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--surface-sunken);
}

.split-bar.is-usage {
  height: 10px;
  margin-top: 14px;
}

.split-bar .is-gallery,
.split-bar .is-manual {
  background: linear-gradient(90deg, #3b6fe0, #7ea2ef);
}

.split-bar .is-space,
.split-bar .is-import {
  background: linear-gradient(90deg, #0f766e, #5fb7a9);
}

.split-bar .is-used {
  background: linear-gradient(90deg, var(--accent), #5f8df0);
}

.split-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 10px;
  color: var(--muted);
  font-size: 0.72rem;
}

.split-legend .dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
}

.split-legend .dot.is-gallery,
.split-legend .dot.is-manual { background: #7ea2ef; }
.split-legend .dot.is-space,
.split-legend .dot.is-import { background: #5fb7a9; }

/* ===== 集中度与容量大数字 ===== */
.focus {
  grid-column: span 5;
  display: flex;
  flex-direction: column;
}

.capacity {
  grid-column: span 6;
  display: flex;
  flex-direction: column;
}

.focus-value {
  margin: 10px 0 4px;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: clamp(2.3rem, 4vw, 3.1rem);
  font-weight: 600;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.focus-note {
  margin: 0;
  color: var(--muted);
  font-size: 0.74rem;
}

.focus-list {
  display: grid;
  gap: 8px;
  margin-top: auto;
  padding-top: 16px;
}

.focus-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--line);
  font-size: 0.74rem;
}

.focus-no {
  color: var(--accent);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.62rem;
}

.focus-name {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  color: var(--ink-soft);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.focus-share {
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.66rem;
}

.health {
  grid-column: span 3;
}

.health-grid {
  display: grid;
  gap: 10px;
  margin-top: 6px;
}

.health-grid div {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding-bottom: 8px;
  border-bottom: 1px dashed var(--line);
}

.health-grid span {
  color: var(--faint);
  font-size: 0.7rem;
}

.health-grid strong {
  color: var(--ink);
  font-family: var(--font-display);
  font-size: 1.4rem;
  font-weight: 600;
}

/* ===== 排行榜 ===== */
.rank-list {
  display: grid;
  gap: 2px;
  margin: 6px 0 0;
  padding: 0;
  list-style: none;
}

.rank-list.is-wide {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 26px;
}

.rank-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 0;
  border-bottom: 1px solid var(--line-soft);
}

.rank-row:last-child {
  border-bottom: 0;
}

.rank-no {
  width: 26px;
  flex: 0 0 auto;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.66rem;
}

.rank-no.is-top {
  color: var(--accent);
}

.rank-main {
  flex: 1 1 auto;
  min-width: 0;
}

.rank-name {
  margin: 0;
  overflow: hidden;
  color: var(--ink);
  font-size: 0.82rem;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rank-sub {
  margin: 3px 0 0;
  overflow: hidden;
  color: var(--faint);
  font-size: 0.68rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rank-bar {
  height: 3px;
  margin-top: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--surface-sunken);
}

.rank-bar span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--accent), #7ea2ef);
}

.rank-count {
  flex: 0 0 auto;
  color: var(--ink-soft);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.74rem;
}

/* ===== 图库小卡片 ===== */
.gallery-mini {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(118px, 1fr));
  gap: 10px;
  margin-top: 6px;
}

.mini-card {
  margin: 0;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--surface);
}

.mini-thumb {
  display: grid;
  place-items: center;
  aspect-ratio: 4 / 3;
  background: var(--surface-muted);
  color: var(--faint);
  font-size: 0.66rem;
}

.mini-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.mini-card figcaption {
  padding: 8px 9px 9px;
}

.mini-card figcaption p {
  margin: 0;
  overflow: hidden;
  color: var(--ink);
  font-size: 0.7rem;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mini-card figcaption span {
  display: block;
  margin-top: 3px;
  color: var(--faint);
  font-size: 0.62rem;
}

/* ===== 空间表格 ===== */
.spaces-table {
  grid-column: span 12;
}

.table-wrap {
  overflow-x: auto;
}

.space-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.76rem;
  text-align: left;
}

.space-table th {
  padding: 8px 10px;
  border-bottom: 1px solid var(--line-strong);
  color: var(--faint);
  font-size: 0.62rem;
  font-weight: 500;
  letter-spacing: 0.12em;
  white-space: nowrap;
}

.space-table td {
  padding: 10px;
  border-bottom: 1px solid var(--line-soft);
  color: var(--ink-soft);
  vertical-align: middle;
}

.space-table tr:last-child td {
  border-bottom: 0;
}

.space-table tr:hover td {
  background: var(--surface-muted);
}

.cell-title {
  margin: 0;
  color: var(--ink);
  font-weight: 600;
}

.cell-sub {
  margin: 2px 0 0;
  color: var(--faint);
  font-size: 0.66rem;
}

.badge {
  display: inline-block;
  padding: 2px 7px;
  border-radius: 999px;
  font-size: 0.62rem;
}

.badge.is-team {
  background: rgb(15 118 110 / 10%);
  color: var(--teal);
}

.badge.is-personal {
  background: var(--accent-soft);
  color: var(--accent);
}

.usage {
  width: 96px;
  height: 4px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--surface-sunken);
}

.usage span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
}

.usage-text {
  display: block;
  margin-top: 4px;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.62rem;
}

/* ===== 上传节奏 ===== */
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
  min-height: 170px;
  margin-top: 10px;
}

.weekday-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.weekday-value {
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.58rem;
}

.weekday-track {
  display: flex;
  flex: 1 1 auto;
  align-items: flex-end;
  width: 100%;
  min-height: 110px;
  border-radius: 5px;
  background: var(--surface-muted);
}

.weekday-track span {
  display: block;
  width: 100%;
  border-radius: 5px 5px 3px 3px;
  background: linear-gradient(180deg, #7ea2ef, var(--accent));
  transition: height 0.4s cubic-bezier(0.2, 0.7, 0.2, 1);
}

.weekday-label {
  color: var(--muted);
  font-size: 0.66rem;
}

.heat-grid {
  display: grid;
  grid-template-columns: repeat(24, minmax(0, 1fr));
  gap: 4px;
  margin-top: 12px;
}

.heat-cell {
  aspect-ratio: 1 / 1.35;
  border-radius: 3px;
  transition: transform 0.15s ease;
}

.heat-cell:hover {
  transform: scale(1.12);
}

.heat-cell.is-0 { background: var(--surface-muted); }
.heat-cell.is-1 { background: #c7d7f7; }
.heat-cell.is-2 { background: #7ea2ef; }
.heat-cell.is-3 { background: #3b6fe0; }
.heat-cell.is-4 { background: var(--accent); }

.heat-axis {
  display: flex;
  justify-content: space-between;
  margin-top: 8px;
  color: var(--faint);
  font-family: 'SFMono-Regular', Menlo, monospace;
  font-size: 0.58rem;
}

.source {
  grid-column: span 5;
}

.size {
  grid-column: span 4;
}

/* ===== 动效 ===== */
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

@keyframes live-pulse {
  0%, 100% {
    box-shadow: 0 0 0 3px rgb(15 118 110 / 12%);
  }
  50% {
    box-shadow: 0 0 0 6px rgb(15 118 110 / 4%);
  }
}

@keyframes shimmer {
  from { background-position: 100% 0; }
  to { background-position: 0 0; }
}

/* ===== 响应式 ===== */
@media (max-width: 1180px) {
  .hero, .trend, .category, .favorites, .rank, .spaces-table,
  .capacity, .health, .focus, .weekday, .hours, .source, .size {
    grid-column: span 12;
  }

  .metric, .donut {
    grid-column: span 6;
  }

  .donut.is-compact {
    grid-column: span 6;
  }

  .pulse-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .rank-list.is-wide {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 760px) {
  .admin-analytics {
    padding: 20px 16px 32px;
  }

  .metric, .donut, .donut.is-compact {
    grid-column: span 12;
  }

  .tab {
    padding: 10px 13px;
  }

  .tab-en {
    display: none;
  }

  .pulse-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .heat-grid {
    grid-template-columns: repeat(12, minmax(0, 1fr));
  }

  .heat-axis {
    display: none;
  }

  .weekday-chart {
    min-height: 150px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .tile, .live i, .weekday-track span {
    animation: none;
    transition: none;
  }
}
</style>
