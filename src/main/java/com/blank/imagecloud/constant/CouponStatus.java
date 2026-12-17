package com.blank.imagecloud.constant;

/** 优惠券模板状态，存储在 coupon.status。 */
public enum CouponStatus {
    /** 草稿，尚未对外发放。 */
    DRAFT,
    /** 生效，可被用户领取。 */
    ACTIVE,
    /** 已停用，不再发放，已领取的券是否可用由券实例决定。 */
    DISABLED
}
