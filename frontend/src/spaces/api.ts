import { bearerOptions, requestJson, requireData } from '../api/http'
import type { GalleryImage } from '../images/search'

/** 空间信息，与后端 SpaceVo 对应。 */
export interface Space {
  id: string
  name: string
  spaceType: 'PERSONAL' | 'TEAM'
  ownerId: string
  ownerName: string | null
  myRole: 'OWNER' | 'EDITOR' | 'VIEWER'
  /** 生效容量上限，-1 表示不限 */
  capacityLimitBytes: number
  usedBytes: number
  imageCount: number
  memberCount: number
  createdAt: string
}

/** 空间成员。 */
export interface SpaceMember {
  userId: string
  displayName: string | null
  avatarUrl: string | null
  role: 'OWNER' | 'EDITOR' | 'VIEWER'
  joinedAt: string
}

/** 容量扩展包套餐。 */
export interface CapacityPack {
  code: string
  displayName: string
  capacityBytes: number
  priceCents: number
}

/** 扩容记录。 */
export interface CapacityPackRecord {
  id: string
  packCode: string
  capacityBytesDelta: number
  priceCents: number
  status: string
  createdAt: string
}

/** 管理员空间信息。 */
export interface AdminSpace {
  id: string
  name: string
  spaceType: 'PERSONAL' | 'TEAM'
  ownerId: string
  ownerName: string | null
  ownerAccount: string | null
  baseCapacityBytes: number
  extraCapacityBytes: number
  capacityOverrideBytes: number | null
  capacityLimitBytes: number
  usedBytes: number
  imageCount: number
  memberCount: number
  createdAt: string
  updateTime: string
}

export interface AdminSpacePage { records: AdminSpace[]; total: number; page: number; pageSize: number }

export interface QuotaPolicy {
  platformRole: 'USER' | 'VIP' | 'ADMIN'
  maxTeamSpaces: number
  personalCapacityBytes: number
  teamCapacityBytes: number
}

export interface SpaceImagePage { records: GalleryImage[]; total: number; page: number; pageSize: number }

const messages = {
  4001: '提交的参数无效。',
  4010: '请先登录。',
  4012: '登录已失效，请重新登录。',
  4030: '没有执行该空间操作的权限。',
  4040: '空间不存在或无权访问。',
  4090: '操作与现有空间冲突。',
  4093: '空间容量已用尽，请清理图片或购买扩容包。',
  4094: '当前身份可创建的空间数量已达上限。',
}

function jsonOptions(token: string, method: string, body?: unknown, signal?: AbortSignal): RequestInit {
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  return { ...options, headers, method, ...(body === undefined ? {} : { body: JSON.stringify(body) }) }
}

/** 查询当前用户可访问的空间，个人空间不存在时由服务端自动创建。 */
export async function fetchSpaces(token: string, signal?: AbortSignal): Promise<Space[]> {
  const data = requireData(await requestJson<Space[]>('/api/spaces', bearerOptions(token, signal), messages))
  return Array.isArray(data) ? data : []
}

/** 查询单个空间详情。 */
export async function fetchSpace(id: string, token: string, signal?: AbortSignal): Promise<Space> {
  return requireData(await requestJson<Space>(`/api/spaces/${encodeURIComponent(id)}`,
    bearerOptions(token, signal), messages))
}

/** 创建团队空间。 */
export async function createSpace(name: string, token: string): Promise<Space> {
  return requireData(await requestJson<Space>('/api/spaces', jsonOptions(token, 'POST', { name }), messages))
}

/** 修改团队空间名称。 */
export async function renameSpace(id: string, name: string, token: string) {
  await requestJson<void>('/api/spaces', jsonOptions(token, 'PATCH', { id, name }), messages)
}

/** 删除团队空间。 */
export async function deleteSpace(id: string, token: string) {
  await requestJson<void>(`/api/spaces/${encodeURIComponent(id)}`, jsonOptions(token, 'DELETE'), messages)
}

/** 查询空间成员。 */
export async function fetchSpaceMembers(spaceId: string, token: string,
                                        signal?: AbortSignal): Promise<SpaceMember[]> {
  const data = requireData(await requestJson<SpaceMember[]>(
    `/api/spaces/${encodeURIComponent(spaceId)}/members`, bearerOptions(token, signal), messages))
  return Array.isArray(data) ? data : []
}

/** 添加空间成员。 */
export async function addSpaceMember(spaceId: string, userId: string, role: string, token: string) {
  await requestJson<void>('/api/spaces/members', jsonOptions(token, 'POST', { spaceId, userId, role }), messages)
}

/** 修改空间成员角色。 */
export async function updateSpaceMemberRole(spaceId: string, userId: string, role: string, token: string) {
  await requestJson<void>('/api/spaces/members', jsonOptions(token, 'PATCH', { spaceId, userId, role }), messages)
}

/** 移除空间成员。 */
export async function removeSpaceMember(spaceId: string, userId: string, token: string) {
  await requestJson<void>(
    `/api/spaces/${encodeURIComponent(spaceId)}/members/${encodeURIComponent(userId)}`,
    jsonOptions(token, 'DELETE'), messages)
}

/** 查询可购买的扩容套餐。 */
export async function fetchPackCatalog(token: string, signal?: AbortSignal): Promise<CapacityPack[]> {
  const data = requireData(await requestJson<CapacityPack[]>('/api/spaces/pack-catalog',
    bearerOptions(token, signal), messages))
  return Array.isArray(data) ? data : []
}

/** 购买扩容套餐，模拟支付下单即到账。 */
export async function purchasePack(spaceId: string, packCode: string, token: string) {
  await requestJson<void>('/api/spaces/packs', jsonOptions(token, 'POST', { spaceId, packCode }), messages)
}

/** 查询空间扩容记录。 */
export async function fetchPackRecords(spaceId: string, token: string,
                                       signal?: AbortSignal): Promise<CapacityPackRecord[]> {
  const data = requireData(await requestJson<CapacityPackRecord[]>(
    `/api/spaces/${encodeURIComponent(spaceId)}/packs`, bearerOptions(token, signal), messages))
  return Array.isArray(data) ? data : []
}

/** 分页查询空间内图片，仅所有者与成员可访问；可按主色调筛选。 */
export async function fetchSpaceImages(spaceId: string, page: number, pageSize: number, token: string,
                                       filters?: { color?: string; tolerance?: number },
                                       signal?: AbortSignal): Promise<SpaceImagePage> {
  const body: Record<string, unknown> = { spaceId, page, pageSize }
  if (filters?.color) {
    body.color = filters.color
    body.tolerance = filters.tolerance ?? 30
  }
  const data = requireData(await requestJson<SpaceImagePage>('/api/images/space',
    jsonOptions(token, 'POST', body, signal), messages))
  const records = Array.isArray(data.records) ? data.records.map((record) => ({
    id: record.id,
    name: record.name ?? '',
    categories: Array.isArray(record.categories) ? record.categories : [],
    thumbnailUrl: record.thumbnailUrl ?? null,
    width: record.width ?? 0,
    height: record.height ?? 0,
    vipOnly: record.vipOnly ?? 0,
    favorited: false,
  })) : []
  return {
    records,
    total: Number.isFinite(data.total) ? data.total : records.length,
    page: Number.isSafeInteger(data.page) ? data.page : page,
    pageSize: Number.isSafeInteger(data.pageSize) ? data.pageSize : pageSize,
  }
}

/** 管理员查询各角色空间配额策略。 */
export async function adminFetchQuotaPolicies(token: string, signal?: AbortSignal): Promise<QuotaPolicy[]> {
  const data = requireData(await requestJson<QuotaPolicy[]>('/api/admin/spaces/quota-policies',
    bearerOptions(token, signal), messages))
  return Array.isArray(data) ? data : []
}

/** 管理员更新角色空间配额策略。 */
export async function adminUpdateQuotaPolicy(policy: QuotaPolicy, token: string) {
  await requestJson<void>('/api/admin/spaces/quota-policies',
    jsonOptions(token, 'PATCH', policy), messages)
}

/** 管理员分页查询空间。 */
export async function adminFetchSpaces(
  params: { page: number; pageSize: number; ownerId?: string; spaceType?: string; name?: string },
  token: string, signal?: AbortSignal,
): Promise<AdminSpacePage> {
  const query = new URLSearchParams()
  query.set('page', String(params.page))
  query.set('pageSize', String(params.pageSize))
  if (params.ownerId) query.set('ownerId', params.ownerId)
  if (params.spaceType) query.set('spaceType', params.spaceType)
  if (params.name) query.set('name', params.name)
  return requireData(await requestJson<AdminSpacePage>(`/api/admin/spaces?${query.toString()}`,
    bearerOptions(token, signal), messages))
}

/** 管理员覆盖空间容量上限，-1 表示不限，null 表示清除覆盖。 */
export async function adminUpdateSpaceCapacity(id: string, capacityOverrideBytes: number | null,
                                               token: string) {
  await requestJson<void>('/api/admin/spaces/capacity',
    jsonOptions(token, 'PATCH', { id, capacityOverrideBytes }), messages)
}

/** 管理员手工发放扩容容量。 */
export async function adminGrantPack(spaceId: string, capacityBytesDelta: number, token: string) {
  await requestJson<void>('/api/admin/spaces/packs',
    jsonOptions(token, 'POST', { spaceId, capacityBytesDelta }), messages)
}
