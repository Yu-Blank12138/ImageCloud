package com.blank.imagecloud.constant;

/** 支付渠道编码，与 payment_order.channel 及渠道实现类 channelCode() 保持一致。 */
public enum PaymentChannelType {
    /** 模拟支付渠道，仅用于开发联调，不具备真实资金能力。 */
    MOCK,
    /** 微信支付，预留编码，后续接入时实现对应渠道子类。 */
    WECHAT,
    /** 支付宝，预留编码，后续接入时实现对应渠道子类。 */
    ALIPAY
}
