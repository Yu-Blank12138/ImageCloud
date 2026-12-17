package com.blank.imagecloud.payment.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** 支付渠道查单结果，交易状态已归一化为统一枚举。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PaymentChannelQueryResult {

    /** 归一化交易状态。 */
    private PaymentTradeStatus tradeStatus;

    /** 渠道交易号，未支付时可能为空。 */
    private String channelTradeNo;

    /** 渠道实收金额，单位分。 */
    private Long paidAmountCents;

    /** 渠道支付完成时间。 */
    private LocalDateTime paidAt;

    /** 渠道原始应答，用于写入回调凭证，禁止打印到日志。 */
    private String rawPayload;
}
