package com.blank.imagecloud.payment.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** 支付渠道回调应答，兼容不同渠道对 HTTP 状态码与响应体的要求。 */
@Getter
@AllArgsConstructor
public class PaymentChannelAck {

    /** HTTP 状态码。 */
    private final int httpStatus;

    /** 响应体。 */
    private final String body;

    /** 响应内容类型。 */
    private final String contentType;

    /**
     * 构造默认的成功应答，返回 HTTP 200 空响应体。
     *
     * @return 成功应答
     */
    public static PaymentChannelAck ok() {
        return new PaymentChannelAck(200, "", "text/plain;charset=UTF-8");
    }

    /**
     * 构造默认的失败应答，返回 HTTP 400 空响应体。
     *
     * @return 失败应答
     */
    public static PaymentChannelAck fail() {
        return new PaymentChannelAck(400, "", "text/plain;charset=UTF-8");
    }
}
