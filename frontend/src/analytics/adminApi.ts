import { bearerOptions, requestJson, requireData } from '../api/http'
import type { AnalyticsDistribution, AnalyticsTrendPoint } from './api'

/** 管理端概览趋势单日数据点，同时包含上传与新增用户。 */
export interface AdminOverviewTrendPoint {
  date: string
  uploadCount: number
  uploadBytes: number
  newUserCount: number
}

/** 管理端全局概览。 */
export interface AdminOverview {
  userTotal: number
  newUsers: number
  activeUploaders: number
  imageTotal: number
  galleryImageTotal: number
  spaceTotal: number
  galleryBytes: number
  spaceUsedBytes: number
  storageBytes: number
  pendingAuditCount: number
  rejectedCount: number
  approvalRate: number | null
  favoriteTotal: number
  aiTaskCount: number
  generatedAt: string
  trend: AdminOverviewTrendPoint[]
  auditStatuses: AnalyticsDistribution[]
  spaceTypes: AnalyticsDistribution[]
  userRoles: AnalyticsDistribution[]
}

/** 用户增长趋势单日数据点。 */
export interface AdminUserTrendPoint {
  date: string
  newUserCount: number
}

/** 上传者排行项。 */
export interface AdminUploaderRank {
  userId: string
  displayName: string | null
  account: string | null
  imageCount: number
  sharePercent: number | null
}

/** 管理端用户统计。 */
export interface AdminUserAnalytics {
  userTotal: number
  newUsers: number
  activeUploaders: number
  vipUserCount: number
  disabledUserCount: number
  roleDistribution: AnalyticsDistribution[]
  statusDistribution: AnalyticsDistribution[]
  trend: AdminUserTrendPoint[]
  uploaderTop: AdminUploaderRank[]
  topUploaderSharePercent: number | null
  generatedAt: string
}

/** 公共图库趋势单日数据点，同时包含新增与审核。 */
export interface AdminGalleryTrendPoint {
  date: string
  uploadCount: number
  uploadBytes: number
  auditCount: number
}

/** 公共图库榜单图片。 */
export interface AdminGalleryImage {
  id: string
  name: string
  thumbnailUrl: string | null
  originalUrl: string
  favoriteCount: number | null
}

/** 管理端公共图库统计。 */
export interface AdminGalleryAnalytics {
  imageTotal: number
  galleryBytes: number
  approvedCount: number
  pendingCount: number
  rejectedCount: number
  approvalRate: number | null
  averageAuditSeconds: number | null
  favoriteTotal: number
  trend: AdminGalleryTrendPoint[]
  categories: AnalyticsDistribution[]
  formats: AnalyticsDistribution[]
  favoriteTop: AdminGalleryImage[]
  uploaderTop: AdminUploaderRank[]
  generatedAt: string
}

/** 空间增长趋势单日数据点。 */
export interface AdminSpaceTrendPoint {
  date: string
  spaceCount: number
}

/** 空间用量排行项。 */
export interface AdminSpaceRank {
  id: string
  name: string
  spaceType: string
  ownerName: string | null
  ownerAccount: string | null
  usedBytes: number
  capacityLimitBytes: number
  utilizationRate: number | null
  imageCount: number
  memberCount: number
}

/** 管理端空间统计。 */
export interface AdminSpaceAnalytics {
  spaceTotal: number
  personalTotal: number
  teamTotal: number
  capacityBytes: number
  usedBytes: number
  unlimitedSpaceCount: number
  emptySpaceCount: number
  nearLimitSpaceCount: number
  utilizationRate: number | null
  trend: AdminSpaceTrendPoint[]
  topSpaces: AdminSpaceRank[]
  generatedAt: string
}

/** 管理端上传行为统计。 */
export interface AdminUploadAnalytics {
  uploadCount: number
  uploadBytes: number
  averageFileSizeBytes: number
  averageWidth: number | null
  averageHeight: number | null
  trend: AnalyticsTrendPoint[]
  hourlyCounts: number[]
  weekdayCounts: number[]
  sources: AnalyticsDistribution[]
  formats: AnalyticsDistribution[]
  sizeBuckets: AnalyticsDistribution[]
  generatedAt: string
}

/** 管理端统计分区与响应类型的映射。 */
export interface AdminAnalyticsSectionMap {
  overview: AdminOverview
  users: AdminUserAnalytics
  gallery: AdminGalleryAnalytics
  spaces: AdminSpaceAnalytics
  uploads: AdminUploadAnalytics
}

/** 管理端统计分区标识。 */
export type AdminAnalyticsSection = keyof AdminAnalyticsSectionMap

const paths: Record<AdminAnalyticsSection, string> = {
  overview: '/api/admin/analytics/overview',
  users: '/api/admin/analytics/users',
  gallery: '/api/admin/analytics/gallery',
  spaces: '/api/admin/analytics/spaces',
  uploads: '/api/admin/analytics/uploads',
}

const messages = {
  4000: '请求格式有误，请稍后重试。',
  4001: '统计区间无效，请选择 1 到 365 天。',
  4010: '请先登录。',
  4012: '登录已失效，请重新登录。',
  4030: '仅管理员可查看平台统计。',
}

/**
 * 查询管理端指定分区的统计数据。
 *
 * @param section 统计分区
 * @param days 趋势统计天数，取值 1 到 365
 * @param refresh 是否跳过服务端缓存强制刷新
 * @param token 当前会话访问令牌
 * @param signal 用于切换分区或区间时取消请求
 * @returns 对应分区的统计数据
 */
export async function fetchAdminAnalytics<K extends AdminAnalyticsSection>(
  section: K,
  days: number,
  refresh: boolean,
  token: string,
  signal: AbortSignal,
): Promise<AdminAnalyticsSectionMap[K]> {
  if (!Number.isInteger(days) || days < 1 || days > 365) throw new Error('统计区间无效。')
  const query = new URLSearchParams({ days: String(days) })
  if (refresh) query.set('refresh', 'true')
  return requireData(await requestJson<AdminAnalyticsSectionMap[K]>(`${paths[section]}?${query.toString()}`, {
    ...bearerOptions(token, signal),
    method: 'GET',
  }, messages))
}
