import { reactive } from 'vue'
import { bearerOptions, requestJson, requireData } from '../api/http'
import type { GalleryImage } from './search'

/** 本人收藏列表项：可用图片沿用图库卡片字段，失效图片只保留快照标题与收藏时间。 */
export interface FavoriteImage extends GalleryImage {
  /** 图片是否仍可查看，false 表示已删除或未过审 */
  available: boolean
  /** 收藏时间 */
  favoritedAt: string
}

export interface FavoriteImagePage { records: FavoriteImage[]; total: number; page: number; pageSize: number }

const messages = {
  4001: '图片 ID 无效。',
  4010: '请先登录。',
  4012: '登录已失效，请重新登录。',
  4030: '该图片暂不可收藏。',
  4040: '图片不存在或已被删除。',
}

/**
 * 本次会话内的收藏态覆盖层：列表接口回填的收藏态与用户点击后的最新结果都写入这里，
 * 供图库卡片、详情页与收藏页共享，避免各页面自行请求单张收藏态。
 */
const states = reactive(new Map<string, boolean>())

/**
 * 记录单张图片的最新收藏态。
 *
 * @param id 图片 ID
 * @param favorited 是否已收藏
 */
export function rememberFavoriteState(id: string, favorited: boolean) {
  states.set(id, favorited)
}

/**
 * 批量记录列表接口返回的收藏态，只写入带 favorited 字段的记录。
 *
 * @param records 含收藏态的图片卡片
 */
export function rememberFavoriteStates(records: Array<{ id: string; favorited?: boolean }>) {
  for (const record of records) {
    if (typeof record.favorited === 'boolean') states.set(record.id, record.favorited)
  }
}

/**
 * 读取图片的收藏态：优先使用本次会话内的最新结果，否则回退到调用方提供的初始值。
 *
 * @param id 图片 ID
 * @param fallback 没有最新结果时使用的初始值
 * @returns 图片当前是否已收藏
 */
export function isFavorite(id: string, fallback = false) {
  return states.get(id) ?? fallback
}

/**
 * 切换图片收藏状态，服务端返回切换后的真实结果并同步到共享收藏态。
 *
 * @param id 图片 ID
 * @param token 当前会话访问令牌
 * @param signal 离开页面或重新点击时取消请求
 * @returns 切换后的收藏状态
 */
export async function toggleFavorite(id: string, token: string, signal?: AbortSignal) {
  const data = requireData(await requestJson<{ favorited: boolean }>(
    `/api/images/${encodeURIComponent(id)}/favorite`,
    { ...bearerOptions(token, signal), method: 'POST' },
    messages,
  ))
  const favorited = data.favorited === true
  rememberFavoriteState(id, favorited)
  return favorited
}

/**
 * 分页查询本人收藏的图片，失效图片以 available=false 的占位项返回。
 *
 * @param page 目标页码，从 1 开始
 * @param pageSize 每页条数，1–100
 * @param token 当前会话访问令牌
 * @param signal 切换页面或离开时取消请求
 * @returns 收藏图片分页结果
 */
export async function fetchMyFavorites(
  page: number, pageSize: number, token: string, signal: AbortSignal,
): Promise<FavoriteImagePage> {
  if (!Number.isSafeInteger(page) || page < 1 || !Number.isInteger(pageSize) || pageSize < 1 || pageSize > 100) {
    throw new Error('分页参数无效。')
  }
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  const data = requireData(await requestJson<FavoriteImagePage>('/api/images/favorites', {
    ...options, headers, method: 'POST', body: JSON.stringify({ page, pageSize }),
  }, messages))
  const records = Array.isArray(data.records) ? data.records.map((record) => ({
    id: record.id,
    name: record.name ?? '',
    categories: Array.isArray(record.categories) ? record.categories : [],
    thumbnailUrl: record.thumbnailUrl ?? null,
    width: record.width ?? 0,
    height: record.height ?? 0,
    vipOnly: record.vipOnly ?? 0,
    favorited: true,
    available: record.available !== false,
    favoritedAt: record.favoritedAt,
  })) : []
  // 收藏页的每条记录都是已收藏，写入覆盖层后详情页可直接读取正确初始态。
  rememberFavoriteStates(records)
  return {
    records,
    total: Number.isFinite(data.total) ? data.total : records.length,
    page: Number.isSafeInteger(data.page) ? data.page : page,
    pageSize: Number.isSafeInteger(data.pageSize) ? data.pageSize : pageSize,
  }
}