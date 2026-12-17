import { bearerOptions, requestJson, requireData } from './http'

/** 优惠形式：满减券或折扣券。 */
export type CouponType = 'AMOUNT' | 'DISCOUNT'
/** 适用业务：通用、空间扩容、VIP 会员。 */
export type CouponScope = 'ALL' | 'CAPACITY_PACK' | 'VIP'
/** 有效期模式：固定区间或领取后 N 天。 */
export type CouponValidType = 'FIXED' | 'RELATIVE'
/** 用户券实例状态：未使用、已使用、已过期。 */
export type UserCouponStatus = 'UNUSED' | 'USED' | 'EXPIRED'
/** 抢券受理状态：确认中、排队中、发券成功或确定失败。 */
export type ClaimStatus = 'CONFIRMING' | 'PENDING' | 'SUCCESS' | 'FAILED'

/** 领券中心展示的可领取券模板。 */
export interface CouponOffer {
  id: string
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
  validType: CouponValidType
  validFrom: string | null
  validTo: string | null
  validDays: number | null
  /** 发行总量，-1 表示不限量。 */
  totalCount: number
  /** 扣除已发和排队预占后的可领数量，-1 表示不限量。 */
  remainingCount: number
  /** 每人限领数量，-1 表示不限制。 */
  perUserLimit: number
  /** 本人已领取及预占的数量。 */
  myClaimedCount: number
  claimStartTime: string | null
  claimEndTime: string | null
  status: string
}

export interface CouponOfferPage {
  records: CouponOffer[]
  total: number
  page: number
  pageSize: number
}

/** 本人已领取的券实例。 */
export interface MyCoupon {
  id: string
  couponId: string
  name: string
  couponType: CouponType
  discountAmountCents: number | null
  discountPercent: number | null
  maxDiscountCents: number | null
  minOrderCents: number
  applyScope: CouponScope
  status: UserCouponStatus
  validFrom: string
  validTo: string
  claimedAt: string
  usedAt: string | null
}

export interface MyCouponPage {
  records: MyCoupon[]
  total: number
  page: number
  pageSize: number
}

/** 抢券受理结果：CONFIRMING 与 PENDING 需继续查询，只有 SUCCESS 表示已发券。 */
export interface ClaimResult {
  claimId: string
  status: ClaimStatus
  /** 未完成时建议再次查询的间隔，毫秒。 */
  retryAfterMs?: number
  /** 发券成功后的用户券 ID。 */
  userCouponId?: string
  /** 确定失败时的业务原因。 */
  failReason?: string
}

// 业务校验类错误码（4001、4096 至 4099、4291）不做映射，直接展示后端返回的具体提示。
const errorMessages = {
  4000: '请求格式有误，请稍后重试。',
  4030: '当前账号无法领取优惠券。',
  4040: '优惠券不存在或已下架。',
  5000: '服务器暂时无法处理请求，请稍后重试。',
  5030: '领取人数较多，请稍后重试。',
}

/**
 * 分页查询可领取的优惠券。
 *
 * @param page 页码，从 1 开始
 * @param pageSize 每页条数，1 至 100
 * @param accessToken 访问令牌
 * @param signal 离开页面时用于取消请求
 * @returns 按模板 ID 倒序的分页结果
 */
export async function fetchCouponOffers(page: number, pageSize: number, accessToken: string, signal: AbortSignal) {
  const query = new URLSearchParams({ page: String(page), pageSize: String(pageSize) })
  return requireData(await requestJson<CouponOfferPage>(
    `/api/coupons?${query}`, bearerOptions(accessToken, signal), errorMessages,
  ))
}

/**
 * 分页查询本人已领取的优惠券。
 *
 * @param status 状态筛选，空值表示全部
 * @param page 页码，从 1 开始
 * @param pageSize 每页条数，1 至 100
 * @param accessToken 访问令牌
 * @param signal 离开页面时用于取消请求
 * @returns 按用户券 ID 倒序的分页结果
 */
export async function fetchMyCoupons(
  status: UserCouponStatus | null,
  page: number,
  pageSize: number,
  accessToken: string,
  signal: AbortSignal,
) {
  const query = new URLSearchParams({ page: String(page), pageSize: String(pageSize) })
  if (status) query.set('status', status)
  return requireData(await requestJson<MyCouponPage>(
    `/api/coupons/mine?${query}`, bearerOptions(accessToken, signal), errorMessages,
  ))
}

/**
 * 提交抢券请求。
 * 同一次操作重试时必须复用原请求标识，服务端按标识去重。
 *
 * @param couponId 目标券模板 ID
 * @param requestId 本次领取的幂等标识，1 至 64 位字母、数字、下划线或短横线
 * @param accessToken 访问令牌
 * @param signal 离开页面时用于取消请求
 * @returns 受理状态或已存在的领取结果
 */
export async function claimCoupon(
  couponId: string, requestId: string, accessToken: string, signal: AbortSignal,
) {
  const options = bearerOptions(accessToken, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  return requireData(await requestJson<ClaimResult>(
    `/api/coupons/${couponId}/claim`,
    { ...options, headers, method: 'POST', body: JSON.stringify({ requestId }) },
    errorMessages,
  ))
}
