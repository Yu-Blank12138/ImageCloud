import { bearerOptions, requestJson, requireData } from '../api/http'

/** 我的图库图片，比公共图片多出本人可见的审核状态与审核信息。 */
export interface MyImage {
  id: string
  name: string
  description: string | null
  categories: string[]
  tags: string[]
  originalUrl: string
  thumbnailUrl: string | null
  format: string
  fileSize: number
  width: number
  height: number
  vipOnly: number
  viewCount: number
  auditStatus: number
  auditMessage: string | null
  createdAt: string
  editTime: string | null
}
export interface MyImagePage { records: MyImage[]; total: number; page: number; pageSize: number }
export interface MyImageQuery { name?: string; category?: string; auditStatus?: number }
/** 本人图片的局部更新字段，省略表示保持原值，空字符串和空数组用于清空。 */
export interface MyImageUpdate {
  name?: string
  description?: string
  categories?: string[]
  tags?: string[]
  vipOnly?: number
}

const messages = {
  4000: '请求格式有误，请检查后重试。',
  4001: '请检查字段是否符合要求。',
  4010: '请先登录。',
  4012: '登录已失效，请重新登录。',
  4030: '只能操作自己上传的图片。',
  4040: '图片不存在或已被删除。',
}

/**
 * 分页查询当前登录用户上传的图片，服务端固定上传者为本账号。
 *
 * @param query 名称片段、分类与审核状态条件
 * @param page 目标页码，从 1 开始
 * @param pageSize 每页条数，1–100
 * @param token 当前会话访问令牌
 * @param signal 用于切换筛选或离开页面时取消请求
 * @returns 图片列表及分页信息
 */
export async function fetchMyImages(
  query: MyImageQuery,
  page: number,
  pageSize: number,
  token: string,
  signal: AbortSignal,
): Promise<MyImagePage> {
  if (!Number.isSafeInteger(page) || page < 1 || !Number.isInteger(pageSize) || pageSize < 1 || pageSize > 100) {
    throw new Error('分页参数无效。')
  }
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  const data = requireData(await requestJson<MyImagePage>('/api/images/mine', {
    ...options,
    headers,
    method: 'POST',
    body: JSON.stringify({ name: query.name, category: query.category, auditStatus: query.auditStatus, page, pageSize }),
  }, { 4000: '查询格式有误，请检查后重试。', 4001: '查询条件无效，请检查后重试。' }))
  return { records: data.records, total: data.total, page: data.page, pageSize: data.pageSize }
}

/**
 * 局部更新本人上传的图片，保存后服务端会把图片重置为待审核。
 *
 * @param id 目标图片 ID
 * @param fields 本次提交的可更新字段，省略表示保持原值
 * @param token 当前会话访问令牌
 * @param signal 用于取消请求
 */
export async function updateMyImage(id: string, fields: MyImageUpdate, token: string, signal: AbortSignal) {
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  // 修改类请求的目标 ID 统一放在请求体中，写入仅要求业务码 200。
  await requestJson<void>('/api/images', {
    ...options, headers, method: 'PATCH', body: JSON.stringify({ ...fields, id }),
  }, messages)
}

/**
 * 逻辑删除本人上传的图片，对象存储中的文件保留。
 *
 * @param id 目标图片 ID
 * @param token 当前会话访问令牌
 * @param signal 用于取消请求
 */
export async function deleteMyImage(id: string, token: string, signal: AbortSignal) {
  await requestJson<void>(`/api/images/${id}`, {
    ...bearerOptions(token, signal), method: 'DELETE',
  }, messages)
}
