package com.blank.imagecloud.payment.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 支付渠道关单结果，业务层据此判断订单是否可关闭或已支付。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PaymentChannelCloseResult {

    /** 渠道侧订单是否已关闭。 */
    private boolean closed;

    /** 关单后的归一化交易状态。 */
    private PaymentTradeStatus tradeStatus;

    /** 渠道交易号，未支付时可能为空。 */
    private String channelTradeNo;

    /** 渠道原始应答，禁止打印到日志。 */
    private String rawPayload;
}
