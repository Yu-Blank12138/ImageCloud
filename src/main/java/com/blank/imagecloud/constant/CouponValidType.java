package com.blank.imagecloud.constant;

/** 优惠券有效期类型，存储在 coupon.valid_type。 */
public enum CouponValidType {
    /** 固定区间，使用 valid_from 与 valid_to 限定，含首尾当天。 */
    FIXED,
    /** 领取后生效，使用 valid_days 表示领取当日起的有效天数。 */
    RELATIVE
}
