package com.blank.imagecloud.payment.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.Map;

/** 支付渠道下单、查单、关单的统一入参。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PaymentChannelCommand {

    /** 渠道编码，调用前由业务层按订单渠道填写。 */
    private String channel;

    /** 商户订单号，作为渠道侧 out_trade_no。 */
    private String orderNo;

    /** 应付金额，单位分。 */
    private Long amountCents;

    /** 支付主题，展示在渠道收银台。 */
    private String subject;

    /** 支付截止时间，仅下单时必填。 */
    private LocalDateTime expireAt;

    /** 渠道交易号，查单与关单时可选。 */
    private String channelTradeNo;

    /** 发起支付的客户端 IP，供渠道风控使用。 */
    private String clientIp;

    /** 渠道专属扩展参数，保持扩展位。 */
    private Map<String, String> extra;
}
