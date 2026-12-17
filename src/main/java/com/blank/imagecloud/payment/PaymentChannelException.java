package com.blank.imagecloud.payment;

import lombok.Getter;

import java.io.Serial;

/** 支付渠道协议调用异常，携带渠道编码、渠道错误码与是否可重试标记。 */
@Getter
public class PaymentChannelException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 渠道编码。 */
    private final String channel;

    /** 渠道侧错误码，用于日志与告警归类。 */
    private final String errorCode;

    /** 当前失败是否允许业务层重试。 */
    private final boolean retryable;

    /**
     * 构造不带原始异常的渠道异常。
     *
     * @param channel 渠道编码
     * @param errorCode 渠道错误码
     * @param message 错误提示
     * @param retryable 是否允许重试
     */
    public PaymentChannelException(String channel, String errorCode, String message, boolean retryable) {
        super(message);
        this.channel = channel;
        this.errorCode = errorCode;
        this.retryable = retryable;
    }

    /**
     * 构造保留原始异常的渠道异常。
     *
     * @param channel 渠道编码
     * @param errorCode 渠道错误码
     * @param message 错误提示
     * @param retryable 是否允许重试
     * @param cause 原始异常
     */
    public PaymentChannelException(String channel, String errorCode, String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.channel = channel;
        this.errorCode = errorCode;
        this.retryable = retryable;
    }
}
