package com.blank.imagecloud.constant;

/** 优惠券形式，存储在 coupon.coupon_type。 */
public enum CouponType {
    /** 满减或立减券，使用固定减免金额。 */
    AMOUNT,
    /** 折扣券，使用折扣百分比并按需封顶。 */
    DISCOUNT
}
