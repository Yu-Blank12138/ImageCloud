package com.blank.imagecloud.constant;

/** 优惠券相关常量，长度上限与 coupon 表的列宽一致。 */
public final class CouponConstant {

    /** 券码长度上限，与 coupon.code 的 VARCHAR(32) 一致。 */
    public static final int CODE_MAX_LENGTH = 32;

    /** 优惠券名称长度上限，与 coupon.name 的 VARCHAR(32) 一致。 */
    public static final int NAME_MAX_LENGTH = 32;

    /** 使用说明长度上限，与 coupon.description 的 VARCHAR(128) 一致。 */
    public static final int DESCRIPTION_MAX_LENGTH = 128;

    /** 折扣百分比下限，100 表示原价，无优惠意义。 */
    public static final int DISCOUNT_PERCENT_MIN = 1;

    /** 折扣百分比上限，必须小于 100。 */
    public static final int DISCOUNT_PERCENT_MAX = 99;

    /** 发行量与每人限领数量使用 -1 表示不限。 */
    public static final int UNLIMITED = -1;

    private CouponConstant() {
    }
}
