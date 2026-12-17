package com.blank.imagecloud.payment.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** 支付渠道回调解析后的统一通知，字段已通过模板父类校验。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PaymentChannelNotification {

    /** 渠道编码。 */
    private String channel;

    /** 商户订单号。 */
    private String orderNo;

    /** 渠道交易号。 */
    private String channelTradeNo;

    /** 归一化交易状态。 */
    private PaymentTradeStatus tradeStatus;

    /** 渠道实收金额，单位分。 */
    private Long paidAmountCents;

    /** 渠道支付完成时间。 */
    private LocalDateTime paidAt;

    /** 回调原始报文，只用于写入支付回调凭证表。 */
    private String rawPayload;
}
