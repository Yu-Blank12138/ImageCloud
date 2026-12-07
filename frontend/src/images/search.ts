import { bearerOptions, requestJson, requireData } from '../api/http'

/** 图片内嵌的上传者公开摘要，仅用于展示与跳转主页。 */
export interface GalleryUploader {
  id: string
  displayName: string | null
  avatarUrl: string | null
}

/** 公共图库列表卡片，只包含列表渲染所需字段，说明与原图地址由详情接口返回。 */
export interface GalleryImage {
  id: string
  name: string
  categories: string[]
  thumbnailUrl: string | null
  width: number
  height: number
  vipOnly: number
  /** 当前登录用户是否已收藏该图片，服务端随列表回填 */
  favorited: boolean
}

/** 公共图片详情，无下载权益时 originalUrl 为空，只能使用 previewUrl 展示。 */
export interface ImageDetail {
  id: string
  uploader: GalleryUploader | null
  name: string
  description: string | null
  categories: string[]
  tags: string[]
  previewUrl: string
  originalUrl: string | null
  downloadable: boolean
  format: string
  fileSize: number
  width: number
  height: number
  vipOnly: number
  viewCount: number
  createdAt: string
  /** 所属空间 ID，公共图库图片为 null。 */
  spaceId: string | null
  /** 当前用户是否可编辑或删除该图片，仅空间图片可能为 true。 */
  editable: boolean
}

/** 图库卡片快照上限，避免长时间浏览后快照无限增长。 */
const GALLERY_SNAPSHOT_LIMIT = 500

/** 记录最近打开的图库卡片，供详情页在详情接口返回前先撑出占位与原始比例。 */
const gallerySnapshots = new Map<string, GalleryImage>()

/**
 * 记录被打开的图库卡片，供详情页即时复用缩略图与尺寸。
 *
 * @param image 用户点击打开的图库卡片
 */
export function rememberGalleryImage(image: GalleryImage) {
  if (!gallerySnapshots.has(image.id) && gallerySnapshots.size >= GALLERY_SNAPSHOT_LIMIT) {
    const oldest = gallerySnapshots.keys().next().value
    if (oldest !== undefined) gallerySnapshots.delete(oldest)
  }
  gallerySnapshots.set(image.id, image)
}

/**
 * 读取图库卡片快照，用于详情页预先占位。
 *
 * @param id 图片 ID
 * @returns 最近一次从图库打开的卡片信息，直接访问详情页时为 null
 */
export function readGalleryImageSnapshot(id: string): GalleryImage | null {
  return gallerySnapshots.get(id) ?? null
}

/** 在图库外被删除的图片 ID，缓存中的公共图库重新激活时需要移除对应卡片。 */
const deletedGalleryIds = new Set<string>()

/**
 * 记录已删除的图片，供被 KeepAlive 缓存的公共图库在重新激活时同步移除卡片。
 *
 * @param id 被删除的图片 ID
 */
export function rememberDeletedGalleryImage(id: string) {
  deletedGalleryIds.add(id)
}

/**
 * 取出并清空待移除的已删除图片 ID。
 *
 * @returns 自上次读取后被删除的图片 ID 集合
 */
export function consumeDeletedGalleryImages(): Set<string> {
  const ids = new Set(deletedGalleryIds)
  deletedGalleryIds.clear()
  return ids
}

export interface GalleryPage { records: GalleryImage[]; total: number; page: number; pageSize: number }
export interface GalleryFilters {
  name?: string
  category?: string
  format?: string
  tags?: string[]
  vipOnly?: number
  sortBy?: 'latest' | 'hottest'
  createdAtStart?: string
  createdAtEnd?: string
}

/**
 * 只保留卡片渲染字段，避免响应误带的其他字段进入页面状态。
 *
 * @param records 服务端返回的图片卡片
 * @returns 投影后的卡片列表
 */
function projectGalleryRecords(records: GalleryImage[]): GalleryImage[] {
  return records.map(({ id, name, categories, thumbnailUrl, width, height, vipOnly, favorited }) => ({
    id,
    name,
    categories: Array.isArray(categories) ? categories : [],
    thumbnailUrl: thumbnailUrl ?? null,
    width: width ?? 0,
    height: height ?? 0,
    vipOnly: vipOnly ?? 0,
    favorited: favorited === true,
  }))
}

export async function searchImages(filters: GalleryFilters, page: number, pageSize: number, token: string, signal: AbortSignal) {
  if (!Number.isSafeInteger(page) || page < 1 || !Number.isInteger(pageSize) || pageSize < 1 || pageSize > 100) throw new Error('分页参数无效。')
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  // 请求独立投影白名单，避免旧筛选对象残留的图片 ID、上传者 ID 或管理字段进入搜索。
  const { name, category, format, tags, vipOnly, sortBy, createdAtStart, createdAtEnd } = filters
  // 服务端固定审核范围，VIP 只影响下载权益，不再限制列表可见性；空间图片默认私有，不参与公共图库查询。
  const data = requireData(await requestJson<GalleryPage>('/api/images/search', {
    ...options, headers, method: 'POST', body: JSON.stringify({ name, category, format, tags, vipOnly, sortBy, createdAtStart, createdAtEnd, page, pageSize }),
  }, { 4000: '查询格式有误，请检查后重试。', 4001: '查询条件无效，请检查后重试。', 4030: '当前账号无权访问图库。' }))
  return { records: projectGalleryRecords(data.records), total: data.total, page: data.page, pageSize: data.pageSize }
}

/**
 * 按关键词搜索公共图库，服务端在标签、分类、名称与说明间按相关度召回。
 *
 * @param keyword 搜索关键词，最多 64 字符
 * @param filters 附加筛选条件，未设置的字段不参与筛选
 * @param sort 排序方式，relevance 综合相关度，latest 最新优先
 * @param page 页码，从 1 开始
 * @param pageSize 每页条数，取值范围为 1 到 100
 * @param token 当前访问令牌
 * @param signal 取消上一次请求时使用
 * @returns 按指定排序返回的图片分页结果
 */
export async function searchGalleryImages(
  keyword: string, filters: GalleryFilters, sort: 'relevance' | 'latest',
  page: number, pageSize: number, token: string, signal: AbortSignal,
) {
  if (!Number.isSafeInteger(page) || page < 1 || !Number.isInteger(pageSize) || pageSize < 1 || pageSize > 100) throw new Error('分页参数无效。')
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  const { name, category, format, tags, vipOnly, createdAtStart, createdAtEnd } = filters
  const data = requireData(await requestJson<GalleryPage>('/api/images/gallery/search', {
    ...options, headers, method: 'POST',
    body: JSON.stringify({ keyword, name, category, format, tags, vipOnly, createdAtStart, createdAtEnd, sort, page, pageSize }),
  }, { 4000: '搜索格式有误，请检查后重试。', 4001: '搜索关键词无效，请检查后重试。', 4030: '当前账号无权访问图库。' }))
  return { records: projectGalleryRecords(data.records), total: data.total, page: data.page, pageSize: data.pageSize }
}

/**
 * 按 ID 读取公共图片详情，用于详情页展示与下载权益判断。
 *
 * @param id 图片 ID
 * @param token 当前访问令牌
 * @param signal 离开页面时用于取消请求
 * @returns 按当前用户权益返回的图片详情
 */
export async function fetchImageDetail(id: string, token: string, signal?: AbortSignal) {
  const data = requireData(await requestJson<ImageDetail>(`/api/images/${encodeURIComponent(id)}`, {
    ...bearerOptions(token, signal), method: 'GET',
  }, { 4001: '图片 ID 无效。', 4040: '图片不存在或当前账户无权查看。' }))
  return {
    ...data,
    // 上传者只保留展示与跳转所需字段，账号已注销时为空。
    uploader: data.uploader
      ? { id: data.uploader.id, displayName: data.uploader.displayName ?? null, avatarUrl: data.uploader.avatarUrl ?? null }
      : null,
    tags: Array.isArray(data.tags) ? data.tags : [],
    categories: Array.isArray(data.categories) ? data.categories : [],
    originalUrl: data.originalUrl ?? null,
    downloadable: data.downloadable === true,
  }
}

/** 相关图片分页结果，累计最多 30 条。 */
export interface RelatedImagePage {
  records: GalleryImage[]
  page: number
  pageSize: number
  hasMore: boolean
}

/**
 * 读取与目标图片相关的已审核图片，服务端按标签、分类、名称、说明的相关程度排序。
 *
 * @param id 目标图片 ID
 * @param token 当前访问令牌
 * @param signal 离开页面时用于取消请求
 * @param page 页码，从 1 开始
 * @param pageSize 每页条数，取值范围为 1 到 10
 * @returns 相关图片分页结果
 */
export async function fetchRelatedImages(
  id: string, token: string, signal?: AbortSignal, page = 1, pageSize = 10,
): Promise<RelatedImagePage> {
  if (!Number.isSafeInteger(page) || page < 1 || !Number.isInteger(pageSize) || pageSize < 1 || pageSize > 10) {
    throw new Error('相关图片分页参数无效。')
  }
  const data = requireData(await requestJson<RelatedImagePage>(
    `/api/images/${encodeURIComponent(id)}/related?page=${page}&pageSize=${pageSize}`, {
      ...bearerOptions(token, signal), method: 'GET',
    }, { 4001: '参数无效。', 4040: '图片不存在或当前账户无权查看。' }))
  // 与列表接口保持一致，只保留卡片渲染字段。
  const records = Array.isArray(data.records) ? projectGalleryRecords(data.records) : []
  return {
    records,
    page: Number.isSafeInteger(data.page) ? data.page : page,
    pageSize: Number.isSafeInteger(data.pageSize) ? data.pageSize : pageSize,
    hasMore: data.hasMore === true,
  }
}
