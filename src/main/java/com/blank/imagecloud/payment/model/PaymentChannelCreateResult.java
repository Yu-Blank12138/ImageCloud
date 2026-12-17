package com.blank.imagecloud.payment.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;

/** 支付渠道下单结果，payType 决定前端如何拉起支付。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PaymentChannelCreateResult {

    /** 支付方式标识，例如 MOCK、QR_CODE、REDIRECT、JSAPI。 */
    private String payType;

    /** 前端拉起支付所需的参数集合。 */
    private Map<String, String> payParams;
}
