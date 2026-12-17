package com.blank.imagecloud.payment.model;

/** 归一化后的支付交易状态，业务层不接触各渠道的原始状态码。 */
public enum PaymentTradeStatus {
    /** 尚未支付。 */
    NOT_PAY,
    /** 已支付成功。 */
    PAID,
    /** 已关闭，不能再支付。 */
    CLOSED,
    /** 已退款。 */
    REFUNDED,
    /** 渠道无法确定状态，需稍后重试查询。 */
    UNKNOWN
}
