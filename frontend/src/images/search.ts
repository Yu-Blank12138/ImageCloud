import { bearerOptions, requestJson, requireData } from '../api/http'

/** 图片内嵌的上传者公开摘要，仅用于展示与跳转主页。 */
export interface GalleryUploader {
  id: string
  displayName: string | null
  avatarUrl: string | null
}

/** 公共图库白名单，不包含审核或内部管理字段。 */
export interface GalleryImage {
  id: string
  uploader: GalleryUploader | null
  name: string
  description: string | null
  category: string | null
  tags: string[]
  originalUrl: string
  thumbnailUrl: string | null
  format: string
  fileSize: number
  width: number
  height: number
  vipOnly: number
  viewCount: number
  createdAt: string
}
export interface GalleryPage { records: GalleryImage[]; total: number; page: number; pageSize: number }
export interface GalleryFilters {
  spaceName?: string
  name?: string
  category?: string
  format?: string
  tags?: string[]
  vipOnly?: number
  createdAtStart?: string
  createdAtEnd?: string
}
export async function searchImages(filters: GalleryFilters, page: number, pageSize: number, token: string, signal: AbortSignal) {
  if (!Number.isSafeInteger(page) || page < 1 || !Number.isInteger(pageSize) || pageSize < 1 || pageSize > 100) throw new Error('分页参数无效。')
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  // 请求独立投影白名单，避免旧筛选对象残留的图片 ID、上传者 ID 或管理字段进入搜索。
  const { spaceName: rawSpaceName, name, category, format, tags, vipOnly, createdAtStart, createdAtEnd } = filters
  const spaceName = rawSpaceName?.trim() || undefined
  // 服务端固定审核及 VIP 可见范围，筛选仅在该范围内组合生效。
  // 不覆盖搜索的 5030 文案，以便展示空间服务尚未接入等具体原因。
  const data = requireData(await requestJson<GalleryPage>('/api/images/search', {
    ...options, headers, method: 'POST', body: JSON.stringify({ spaceName, name, category, format, tags, vipOnly, createdAtStart, createdAtEnd, page, pageSize }),
  }, { 4000: '查询格式有误，请检查后重试。', 4001: '查询条件无效，请检查后重试。', 4030: '当前账号无权访问图库。' }))
  // 显式投影公开白名单，即使响应误带管理字段也不会进入页面状态。
  const records = data.records.map(({ id, uploader, name, description, category, tags, originalUrl,
    thumbnailUrl, format, fileSize, width, height, vipOnly, viewCount, createdAt }) => ({
    id,
    // 上传者只保留展示与跳转所需字段，账号已注销时为空。
    uploader: uploader
      ? { id: uploader.id, displayName: uploader.displayName ?? null, avatarUrl: uploader.avatarUrl ?? null }
      : null,
    name, description, category, tags, originalUrl, thumbnailUrl,
    format, fileSize, width, height, vipOnly, viewCount, createdAt,
  }))
  return { records, total: data.total, page: data.page, pageSize: data.pageSize }
}
