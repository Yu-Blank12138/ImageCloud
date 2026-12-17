import { bearerOptions, requestJson, requireData } from '../api/http'

/** 优惠形式：满减券或折扣券。 */
export type CouponType = 'AMOUNT' | 'DISCOUNT'
/** 适用业务：通用、空间扩容、VIP 会员。 */
export type CouponScope = 'ALL' | 'CAPACITY_PACK' | 'VIP'
/** 有效期模式：固定区间或领取后 N 天。 */
export type CouponValidType = 'FIXED' | 'RELATIVE'
/** 模板状态：草稿、生效、已停用。 */
export type CouponStatus = 'DRAFT' | 'ACTIVE' | 'DISABLED'

/** 优惠券模板详情，与后端 CouponVo 对应。 */
export interface AdminCoupon {
  /** 模板主键，接口以字符串返回以避免雪花 ID 精度丢失。 */
  id: string
  code: string
  name: string
  description: string | null
  couponType: CouponType
  /** 减免金额，单位分，仅满减券有值。 */
  discountAmountCents: number | null
  /** 折扣百分比，80 表示 8 折，仅折扣券有值。 */
  discountPercent: number | null
  /** 折扣封顶减免金额，单位分，为空表示不封顶。 */
  maxDiscountCents: number | null
  minOrderCents: number
  applyScope: CouponScope
  /** 发行总量，-1 表示不限量。 */
  totalCount: number
  issuedCount: number
  usedCount: number
  /** 每人限领数量，-1 表示不限制。 */
  perUserLimit: number
  validType: CouponValidType
  validFrom: string | null
  validTo: string | null
  validDays: number | null
  status: CouponStatus
  /** 创建人管理员用户 ID。 */
  createdBy: string
  createdAt: string
  editTime: string | null
}

export interface AdminCouponPage {
  records: AdminCoupon[]
  total: number
  page: number
  pageSize: number
}

/** 列表筛选条件，空值表示不参与筛选。 */
export interface CouponPageFilters {
  code?: string
  name?: string
  couponType?: string
  applyScope?: string
  status?: string
  /** 创建时间下限，无时区的 ISO 8601 本地日期时间。 */
  createdAtStart?: string
  createdAtEnd?: string
}

/** 发布或修改优惠券的请求体，修改时以 id 为必填项。 */
export interface CouponPayload {
  id?: string
  code?: string
  name: string
  description?: string
  couponType: CouponType
  discountAmountCents?: number
  discountPercent?: number
  maxDiscountCents?: number
  minOrderCents: number
  applyScope: CouponScope
  totalCount: number
  perUserLimit: number
  validType: CouponValidType
  validFrom?: string
  validTo?: string
  validDays?: number
  status?: CouponStatus
}

/** 修改优惠券的请求体，只有 id 必填，其余字段省略表示保持原值。 */
export type CouponUpdatePayload = Partial<Omit<CouponPayload, 'id'>> & { id: string }

const resource = '/api/coupons/admin'
// 4001、4090 故意不映射，直接展示后端给出的具体校验提示（如券码已存在、发行量不能小于已领取数量）。
const errorMessages = {
  4000: '请求格式有误，请检查后重试。',
  4030: '当前账号没有优惠券管理权限。',
  4040: '未找到该优惠券。',
  5000: '服务器暂时无法处理请求，请稍后重试。',
  5030: '服务暂时不可用，请稍后重试。',
}

/** 最后一条记录所在的页码，用于删除后修正越界页码。 */
export function lastCouponPage({ total, pageSize }: AdminCouponPage) {
  return Math.max(1, Math.ceil(total / pageSize))
}

/**
 * 按条件分页查询优惠券模板。
 *
 * @param page 页码，从 1 开始
 * @param pageSize 每页条数
 * @param filters 筛选条件
 * @param token 访问令牌
 * @param signal 离开页面时用于取消请求
 * @returns 按模板 ID 倒序的分页结果
 */
export async function fetchCoupons(
  page: number,
  pageSize: number,
  filters: CouponPageFilters,
  token: string,
  signal: AbortSignal,
) {
  const query = new URLSearchParams({ page: String(page), pageSize: String(pageSize) })
  for (const key of ['code', 'name', 'couponType', 'applyScope', 'status', 'createdAtStart', 'createdAtEnd'] as const) {
    const value = filters[key]
    if (value) query.set(key, value)
  }
  return requireData(await requestJson<AdminCouponPage>(
    `${resource}?${query}`, bearerOptions(token, signal), errorMessages,
  ))
}

/**
 * 发布优惠券模板。
 *
 * @param payload 券码、名称、优惠规则与有效期
 * @param token 访问令牌
 * @param signal 用于取消请求
 * @returns 创建后的模板详情
 */
export async function createCoupon(payload: CouponPayload, token: string, signal: AbortSignal) {
  return requireData(await requestJson<AdminCoupon>(
    `${resource}/create`, writeOptions(payload, 'POST', token, signal), errorMessages,
  ))
}

/**
 * 局部修改优惠券模板，省略的字段保持原值。
 *
 * @param payload 目标模板 ID 与本次修改的字段
 * @param token 访问令牌
 * @param signal 用于取消请求
 */
export async function updateCoupon(payload: CouponUpdatePayload, token: string, signal: AbortSignal) {
  await requestJson<void>(resource, writeOptions(payload, 'PATCH', token, signal), errorMessages)
}

/**
 * 逻辑删除优惠券模板。
 *
 * @param id 目标模板 ID
 * @param token 访问令牌
 * @param signal 用于取消请求
 */
export async function deleteCoupon(id: string, token: string, signal: AbortSignal) {
  await requestJson<void>(
    `${resource}/${id}`, { ...bearerOptions(token, signal), method: 'DELETE' }, errorMessages,
  )
}

/** 组装带 JSON 请求体的写操作配置。 */
function writeOptions(
  body: CouponPayload | CouponUpdatePayload,
  method: 'POST' | 'PATCH',
  token: string,
  signal: AbortSignal,
) {
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  return { ...options, headers, method, body: JSON.stringify(body) }
}
