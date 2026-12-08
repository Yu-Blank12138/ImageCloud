import { bearerOptions, requestJson, requireData } from '../api/http'

/** 个人数据概览指标，统计本人全部未删除图片。 */
export interface AnalyticsOverview {
  totalImages: number
  galleryImages: number
  spaceImages: number
  totalBytes: number
  receivedFavoriteCount: number
  approvedCount: number
  rejectedCount: number
  pendingCount: number
  importedCount: number
  approvalRate: number | null
  aiTaskCount: number
  aiPointsUsed: number
}

/** 上传趋势单日数据点。 */
export interface AnalyticsTrendPoint {
  date: string
  uploadCount: number
  uploadBytes: number
}

/** 通用分布项。 */
export interface AnalyticsDistribution {
  name: string
  value: number
}

/** 数据看板中的图片卡片。 */
export interface AnalyticsImage {
  id: string
  name: string
  thumbnailUrl: string | null
  originalUrl: string
  favoriteCount: number | null
  createdAt: string | null
}

/** 个人数据看板响应。 */
export interface UserAnalytics {
  overview: AnalyticsOverview
  trend: AnalyticsTrendPoint[]
  categories: AnalyticsDistribution[]
  formats: AnalyticsDistribution[]
  auditStatuses: AnalyticsDistribution[]
  sources: AnalyticsDistribution[]
  sizeBuckets: AnalyticsDistribution[]
  hourlyCounts: number[]
  weekdayCounts: number[]
  favoriteTop: AnalyticsImage[]
  recentImages: AnalyticsImage[]
}

const messages = {
  4000: '请求格式有误，请稍后重试。',
  4001: '统计区间无效，请选择 1 到 365 天。',
  4010: '请先登录。',
  4012: '登录已失效，请重新登录。',
}

/**
 * 查询当前登录用户的个人数据看板。
 *
 * @param days 趋势统计天数，取值 1 到 365
 * @param token 当前会话访问令牌
 * @param signal 用于切换区间或离开页面时取消请求
 * @returns 个人数据看板
 */
export async function fetchMyAnalytics(days: number, token: string, signal: AbortSignal): Promise<UserAnalytics> {
  if (!Number.isInteger(days) || days < 1 || days > 365) throw new Error('统计区间无效。')
  const query = new URLSearchParams({ days: String(days) })
  return requireData(await requestJson<UserAnalytics>(`/api/analytics/me?${query.toString()}`, {
    ...bearerOptions(token, signal),
    method: 'GET',
  }, messages))
}
