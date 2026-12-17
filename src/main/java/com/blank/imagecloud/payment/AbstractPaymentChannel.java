package com.blank.imagecloud.payment;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.payment.model.PaymentChannelAck;
import com.blank.imagecloud.payment.model.PaymentChannelCloseResult;
import com.blank.imagecloud.payment.model.PaymentChannelCommand;
import com.blank.imagecloud.payment.model.PaymentChannelCreateResult;
import com.blank.imagecloud.payment.model.PaymentChannelNotification;
import com.blank.imagecloud.payment.model.PaymentChannelQueryResult;
import com.blank.imagecloud.payment.model.PaymentTradeStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 支付渠道模板父类，固定「参数校验 → 渠道调用 → 结果校验 → 异常包装」流程。
 * 子类只实现具体渠道协议，不接触数据库、Redis、订单状态与权益发放。
 */
@Slf4j
public abstract class AbstractPaymentChannel {

    /**
     * 返回渠道编码，必须与 payment_order.channel 一致且全局唯一。
     *
     * @return 渠道编码
     */
    public abstract String channelCode();

    /**
     * 下单模板方法，校验公共参数与支付截止时间后调用子类渠道下单，并校验渠道返回结果。
     *
     * @param command 下单参数，包含商户订单号、金额与支付截止时间
     * @return 归一化后的支付参数
     */
    public final PaymentChannelCreateResult createPayment(PaymentChannelCommand command) {
        validateCommand(command);
        ThrowUtils.throwIf(command.getExpireAt() == null || !command.getExpireAt().isAfter(LocalDateTime.now()),
                ErrorCode.INVALID_REQUEST, "支付截止时间必须晚于当前时间");
        PaymentChannelCreateResult result = execute("create", command, () -> doCreatePayment(command));
        validateCreateResult(result);
        return result;
    }

    /**
     * 查单模板方法，将渠道交易状态归一化为统一枚举。
     *
     * @param command 查单参数，至少包含商户订单号
     * @return 归一化后的查单结果
     */
    public final PaymentChannelQueryResult queryPayment(PaymentChannelCommand command) {
        validateCommand(command);
        PaymentChannelQueryResult result = execute("query", command, () -> doQueryPayment(command));
        validateQueryResult(result);
        return result;
    }

    /**
     * 关单模板方法，由子类调用渠道关单接口并返回归一化结果。
     *
     * @param command 关单参数，至少包含商户订单号
     * @return 归一化后的关单结果
     */
    public final PaymentChannelCloseResult closePayment(PaymentChannelCommand command) {
        validateCommand(command);
        PaymentChannelCloseResult result = execute("close", command, () -> doClosePayment(command));
        validateCloseResult(result);
        return result;
    }

    /**
     * 回调解析模板方法，先验签再解析并校验必填字段。
     * 原始报文只交给调用方落库，模板内不打印完整报文。
     *
     * @param rawBody 渠道回调原始报文
     * @param headers 渠道回调请求头
     * @return 归一化后的支付通知
     */
    public final PaymentChannelNotification parseNotification(String rawBody, Map<String, String> headers) {
        ThrowUtils.throwIf(!StringUtils.hasText(rawBody), ErrorCode.PAYMENT_NOTIFY_INVALID);
        Map<String, String> safeHeaders = headers == null ? Map.of() : headers;
        try {
            verifyNotification(rawBody, safeHeaders);
            PaymentChannelNotification notification = doParseNotification(rawBody);
            validateNotification(notification);
            log.info("支付渠道回调解析成功，channel={}, orderNo={}, tradeStatus={}",
                    channelCode(), notification.getOrderNo(), notification.getTradeStatus());
            return notification;
        } catch (PaymentChannelException e) {
            log.warn("支付渠道回调解析失败，channel={}, errorCode={}, retryable={}",
                    channelCode(), e.getErrorCode(), e.isRetryable());
            throw e;
        } catch (RuntimeException e) {
            log.error("支付渠道回调解析异常，channel={}", channelCode(), e);
            throw new PaymentChannelException(channelCode(), "NOTIFY_PARSE_ERROR", "支付渠道回调解析异常", false, e);
        }
    }

    /**
     * 构造回调应答，默认返回 HTTP 200 空响应体；渠道有特殊应答格式时由子类覆盖。
     *
     * @param accepted 是否接受该回调
     * @return 渠道应答
     */
    public PaymentChannelAck buildAck(boolean accepted) {
        return accepted ? PaymentChannelAck.ok() : PaymentChannelAck.fail();
    }

    /**
     * 子类实现渠道下单协议。
     *
     * @param command 已通过公共校验的下单参数
     * @return 渠道下单结果
     */
    protected abstract PaymentChannelCreateResult doCreatePayment(PaymentChannelCommand command);

    /**
     * 子类实现渠道查单协议。
     *
     * @param command 已通过公共校验的查单参数
     * @return 渠道查单结果
     */
    protected abstract PaymentChannelQueryResult doQueryPayment(PaymentChannelCommand command);

    /**
     * 子类实现渠道关单协议。
     *
     * @param command 已通过公共校验的关单参数
     * @return 渠道关单结果
     */
    protected abstract PaymentChannelCloseResult doClosePayment(PaymentChannelCommand command);

    /**
     * 子类实现回调验签，验签失败应抛出不可重试的 PaymentChannelException。
     *
     * @param rawBody 回调原始报文
     * @param headers 回调请求头
     */
    protected abstract void verifyNotification(String rawBody, Map<String, String> headers);

    /**
     * 子类实现回调报文解析，将渠道字段映射为统一通知。
     *
     * @param rawBody 已通过验签的回调原始报文
     * @return 渠道原始字段映射出的通知
     */
    protected abstract PaymentChannelNotification doParseNotification(String rawBody);

    /**
     * 校验渠道调用公共参数，避免把缺失或错配的订单信息交给渠道。
     *
     * @param command 渠道调用参数
     */
    protected void validateCommand(PaymentChannelCommand command) {
        ThrowUtils.throwIf(command == null, ErrorCode.INVALID_REQUEST, "支付渠道参数不能为空");
        ThrowUtils.throwIf(!StringUtils.hasText(command.getOrderNo()), ErrorCode.INVALID_REQUEST, "商户订单号不能为空");
        ThrowUtils.throwIf(command.getAmountCents() == null || command.getAmountCents() <= 0,
                ErrorCode.INVALID_REQUEST, "支付金额必须大于 0");
        ThrowUtils.throwIf(StringUtils.hasText(command.getChannel()) && !channelCode().equals(command.getChannel()),
                ErrorCode.INVALID_REQUEST, "支付渠道与订单渠道不一致");
    }

    /**
     * 校验下单结果是否包含前端拉起支付所需字段。
     *
     * @param result 渠道下单结果
     */
    protected void validateCreateResult(PaymentChannelCreateResult result) {
        if (result == null || !StringUtils.hasText(result.getPayType()) || result.getPayParams() == null) {
            throw new PaymentChannelException(channelCode(), "INVALID_CREATE_RESULT", "支付渠道下单结果不完整", false);
        }
    }

    /**
     * 校验查单结果是否包含归一化交易状态。
     *
     * @param result 渠道查单结果
     */
    protected void validateQueryResult(PaymentChannelQueryResult result) {
        if (result == null || result.getTradeStatus() == null) {
            throw new PaymentChannelException(channelCode(), "INVALID_QUERY_RESULT", "支付渠道查单结果不完整", false);
        }
    }

    /**
     * 校验关单结果是否包含归一化交易状态。
     *
     * @param result 渠道关单结果
     */
    protected void validateCloseResult(PaymentChannelCloseResult result) {
        if (result == null || result.getTradeStatus() == null) {
            throw new PaymentChannelException(channelCode(), "INVALID_CLOSE_RESULT", "支付渠道关单结果不完整", false);
        }
    }

    /**
     * 校验回调通知必填字段，支付与退款类通知必须携带正数实收金额。
     *
     * @param notification 回调解析结果
     */
    protected void validateNotification(PaymentChannelNotification notification) {
        boolean amountRequired = notification != null
                && (notification.getTradeStatus() == PaymentTradeStatus.PAID
                || notification.getTradeStatus() == PaymentTradeStatus.REFUNDED);
        if (notification == null
                || !StringUtils.hasText(notification.getOrderNo())
                || !StringUtils.hasText(notification.getChannelTradeNo())
                || notification.getTradeStatus() == null
                || notification.getTradeStatus() == PaymentTradeStatus.UNKNOWN
                || (amountRequired && (notification.getPaidAmountCents() == null
                || notification.getPaidAmountCents() <= 0))) {
            throw new PaymentChannelException(channelCode(), "INVALID_NOTIFICATION", "支付渠道回调通知字段不完整", false);
        }
    }

    /**
     * 统一执行渠道调用，记录脱敏日志并把未知异常包装为可重试的渠道异常。
     *
     * @param action 调用动作，用于日志区分下单、查单与关单
     * @param command 渠道调用参数
     * @param call 子类渠道协议调用
     * @param <T> 渠道返回结果类型
     * @return 子类返回结果
     */
    private <T> T execute(String action, PaymentChannelCommand command, Supplier<T> call) {
        long startNanos = System.nanoTime();
        try {
            T result = call.get();
            log.info("支付渠道调用成功，channel={}, action={}, orderNo={}, durationMs={}",
                    channelCode(), action, command.getOrderNo(), elapsedMillis(startNanos));
            return result;
        } catch (PaymentChannelException e) {
            log.warn("支付渠道调用失败，channel={}, action={}, orderNo={}, errorCode={}, retryable={}, durationMs={}",
                    channelCode(), action, command.getOrderNo(), e.getErrorCode(), e.isRetryable(),
                    elapsedMillis(startNanos));
            throw e;
        } catch (RuntimeException e) {
            log.error("支付渠道调用异常，channel={}, action={}, orderNo={}, durationMs={}",
                    channelCode(), action, command.getOrderNo(), elapsedMillis(startNanos), e);
            throw new PaymentChannelException(channelCode(), "CHANNEL_ERROR", "支付渠道调用异常", true, e);
        }
    }

    /**
     * 计算从起始纳秒到当前时刻的毫秒耗时。
     *
     * @param startNanos 起始纳秒时间戳
     * @return 毫秒耗时
     */
    private long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
