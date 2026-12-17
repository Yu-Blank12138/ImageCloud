package com.blank.imagecloud.constant;

/** 优惠券适用业务，存储在 coupon.apply_scope。 */
public enum CouponScope {
    /** 通用券，可用于所有付费场景。 */
    ALL,
    /** 仅用于空间容量扩展包下单。 */
    CAPACITY_PACK,
    /** 仅用于 VIP 会员开通与续费。 */
    VIP
}
