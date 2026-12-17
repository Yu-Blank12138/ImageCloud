package com.blank.imagecloud.payment.channel;

import com.blank.imagecloud.config.properties.PaymentProperties;
import com.blank.imagecloud.constant.PaymentChannelType;
import com.blank.imagecloud.payment.AbstractPaymentChannel;
import com.blank.imagecloud.payment.PaymentChannelException;
import com.blank.imagecloud.payment.model.PaymentChannelCloseResult;
import com.blank.imagecloud.payment.model.PaymentChannelCommand;
import com.blank.imagecloud.payment.model.PaymentChannelCreateResult;
import com.blank.imagecloud.payment.model.PaymentChannelNotification;
import com.blank.imagecloud.payment.model.PaymentChannelQueryResult;
import com.blank.imagecloud.payment.model.PaymentTradeStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模拟支付渠道，仅在开发联调开启时注册。
 * 交易状态保存在内存中，支付成功时生成带 HMAC-SHA256 签名的回调报文，
 * 由业务层按真实回调管线验签、落库和入账，便于演练幂等与崩溃恢复。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "imagecloud.payment.mock", name = "enabled", havingValue = "true")
public class MockPaymentChannel extends AbstractPaymentChannel {

    /** 模拟回调签名请求头名称。 */
    public static final String SIGNATURE_HEADER = "X-Mock-Signature";

    /** 模拟收银台支付方式标识。 */
    public static final String PAY_TYPE = "MOCK";

    private static final String CHANNEL_CODE = PaymentChannelType.MOCK.name();

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private static final DateTimeFormatter ISO_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final PaymentProperties properties;

    private final ObjectMapper objectMapper;

    /** 内存交易表，键为商户订单号，仅用于开发联调，重启后丢失不影响订单表状态。 */
    private final Map<String, MockTrade> trades = new ConcurrentHashMap<>();

    /**
     * 返回模拟渠道编码。
     *
     * @return 渠道编码 MOCK
     */
    @Override
    public String channelCode() {
        return CHANNEL_CODE;
    }

    /**
     * 创建模拟交易并返回模拟收银台所需参数，同一订单号重复下单按幂等处理。
     *
     * @param command 已通过公共校验的下单参数
     * @return 模拟收银台支付参数
     */
    @Override
    protected PaymentChannelCreateResult doCreatePayment(PaymentChannelCommand command) {
        trades.compute(command.getOrderNo(), (orderNo, existing) -> {
            if (existing != null) {
                if (!existing.amountCents.equals(command.getAmountCents())) {
                    throw new PaymentChannelException(CHANNEL_CODE, "MOCK_ORDER_AMOUNT_MISMATCH",
                            "同一订单号的支付金额不一致", false);
                }
                if (existing.status == PaymentTradeStatus.CLOSED) {
                    throw new PaymentChannelException(CHANNEL_CODE, "MOCK_ORDER_CLOSED",
                            "模拟支付订单已关闭，不能重复下单", false);
                }
                return existing;
            }
            return new MockTrade(command.getOrderNo(), command.getAmountCents());
        });
        Map<String, String> payParams = new LinkedHashMap<>();
        payParams.put("orderNo", command.getOrderNo());
        payParams.put("amountCents", String.valueOf(command.getAmountCents()));
        payParams.put("expireAt", command.getExpireAt().format(ISO_FORMATTER));
        payParams.put("channel", CHANNEL_CODE);
        return new PaymentChannelCreateResult(PAY_TYPE, payParams);
    }

    /**
     * 查询内存中的模拟交易状态，不存在的订单返回 UNKNOWN。
     *
     * @param command 已通过公共校验的查单参数
     * @return 归一化查单结果
     */
    @Override
    protected PaymentChannelQueryResult doQueryPayment(PaymentChannelCommand command) {
        MockTrade trade = trades.get(command.getOrderNo());
        if (trade == null) {
            return new PaymentChannelQueryResult(PaymentTradeStatus.UNKNOWN, null, null, null, null);
        }
        PaymentTradeStatus status;
        String channelTradeNo;
        Long paidAmountCents;
        LocalDateTime paidAt;
        synchronized (trade) {
            status = trade.status;
            channelTradeNo = trade.channelTradeNo;
            paidAmountCents = trade.paidAmountCents;
            paidAt = trade.paidAt;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderNo", trade.orderNo);
        payload.put("tradeStatus", status.name());
        payload.put("channelTradeNo", channelTradeNo);
        payload.put("paidAmountCents", paidAmountCents);
        payload.put("paidAt", paidAt == null ? null : paidAt.format(ISO_FORMATTER));
        return new PaymentChannelQueryResult(status, channelTradeNo, paidAmountCents, paidAt, toJson(payload));
    }

    /**
     * 关闭未支付的模拟交易；已支付订单不会被关闭，由业务层转入账流程。
     *
     * @param command 已通过公共校验的关单参数
     * @return 归一化关单结果
     */
    @Override
    protected PaymentChannelCloseResult doClosePayment(PaymentChannelCommand command) {
        MockTrade trade = trades.get(command.getOrderNo());
        if (trade == null) {
            // 渠道不存在该订单时按幂等关闭处理，避免超时关单任务被未知订单阻塞
            return new PaymentChannelCloseResult(true, PaymentTradeStatus.CLOSED, null, null);
        }
        synchronized (trade) {
            if (trade.status == PaymentTradeStatus.NOT_PAY) {
                trade.status = PaymentTradeStatus.CLOSED;
            }
            boolean closed = trade.status == PaymentTradeStatus.CLOSED;
            return new PaymentChannelCloseResult(closed, trade.status, trade.channelTradeNo, null);
        }
    }

    /**
     * 使用模拟密钥校验回调签名，签名缺失或不匹配时抛出不可重试异常。
     *
     * @param rawBody 回调原始报文
     * @param headers 回调请求头
     */
    @Override
    protected void verifyNotification(String rawBody, Map<String, String> headers) {
        String signature = findSignature(headers);
        if (!StringUtils.hasText(signature)) {
            throw new PaymentChannelException(CHANNEL_CODE, "MOCK_SIGNATURE_MISSING",
                    "模拟支付回调缺少签名", false);
        }
        String expected = sign(rawBody);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8))) {
            throw new PaymentChannelException(CHANNEL_CODE, "MOCK_SIGNATURE_INVALID",
                    "模拟支付回调签名校验失败", false);
        }
    }

    /**
     * 解析模拟回调 JSON 报文并映射为统一支付通知。
     *
     * @param rawBody 已通过验签的回调原始报文
     * @return 统一支付通知
     */
    @Override
    protected PaymentChannelNotification doParseNotification(String rawBody) {
        try {
            JsonNode root = objectMapper.readTree(rawBody);
            String orderNo = root.path("orderNo").asText(null);
            String channelTradeNo = root.path("channelTradeNo").asText(null);
            String statusText = root.path("tradeStatus").asText(null);
            if (!StringUtils.hasText(statusText)) {
                throw new IllegalArgumentException("tradeStatus is required");
            }
            PaymentTradeStatus status = PaymentTradeStatus.valueOf(statusText);
            Long paidAmountCents = root.hasNonNull("paidAmountCents")
                    ? root.get("paidAmountCents").asLong() : null;
            String paidAtText = root.path("paidAt").asText(null);
            LocalDateTime paidAt = StringUtils.hasText(paidAtText)
                    ? LocalDateTime.parse(paidAtText, ISO_FORMATTER) : null;
            return new PaymentChannelNotification(CHANNEL_CODE, orderNo, channelTradeNo,
                    status, paidAmountCents, paidAt, rawBody);
        } catch (JsonProcessingException | DateTimeException | IllegalArgumentException e) {
            throw new PaymentChannelException(CHANNEL_CODE, "MOCK_NOTIFY_BODY_INVALID",
                    "模拟支付回调报文格式错误", false, e);
        }
    }

    /**
     * 模拟渠道侧支付成功并生成带签名的回调报文，供业务层按真实回调入口处理。
     * 同一订单重复调用时复用已生成的渠道交易号与支付时间，保证回调报文幂等。
     *
     * @param orderNo 商户订单号
     * @return 带签名的回调原始报文与请求头
     */
    public MockNotificationPayload simulatePaid(String orderNo) {
        MockTrade trade = trades.get(orderNo);
        if (trade == null) {
            throw new PaymentChannelException(CHANNEL_CODE, "MOCK_ORDER_NOT_FOUND",
                    "模拟支付订单不存在", false);
        }
        synchronized (trade) {
            if (trade.status == PaymentTradeStatus.CLOSED || trade.status == PaymentTradeStatus.REFUNDED) {
                throw new PaymentChannelException(CHANNEL_CODE, "MOCK_ORDER_CLOSED",
                        "模拟支付订单已关闭，不能支付", false);
            }
            if (trade.status == PaymentTradeStatus.NOT_PAY) {
                trade.status = PaymentTradeStatus.PAID;
                trade.channelTradeNo = "MOCK" + UUID.randomUUID().toString().replace("-", "");
                trade.paidAmountCents = trade.amountCents;
                trade.paidAt = LocalDateTime.now();
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        synchronized (trade) {
            payload.put("orderNo", trade.orderNo);
            payload.put("channelTradeNo", trade.channelTradeNo);
            payload.put("tradeStatus", trade.status.name());
            payload.put("paidAmountCents", trade.paidAmountCents);
            payload.put("paidAt", trade.paidAt == null ? null : trade.paidAt.format(ISO_FORMATTER));
        }
        String rawBody = toJson(payload);
        String signature = sign(rawBody);
        return new MockNotificationPayload(rawBody, Map.of(SIGNATURE_HEADER, signature));
    }

    /**
     * 按请求头名称忽略大小写查找模拟签名。
     *
     * @param headers 回调请求头
     * @return 签名值，未携带时返回 null
     */
    private String findSignature(Map<String, String> headers) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (SIGNATURE_HEADER.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * 使用配置的模拟密钥计算 HMAC-SHA256 十六进制签名。
     *
     * @param rawBody 待签名原始报文
     * @return 十六进制签名
     */
    private String sign(String rawBody) {
        String secret = properties.getMock() == null ? null : properties.getMock().getNotifySecret();
        if (!StringUtils.hasText(secret)) {
            throw new PaymentChannelException(CHANNEL_CODE, "MOCK_SECRET_MISSING",
                    "模拟支付回调密钥未配置", false);
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(rawBody.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new PaymentChannelException(CHANNEL_CODE, "MOCK_SIGN_ERROR",
                    "模拟支付回调签名失败", false, e);
        }
    }

    /**
     * 将模拟渠道报文序列化为 JSON 字符串。
     *
     * @param value 待序列化对象
     * @return JSON 字符串
     */
    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new PaymentChannelException(CHANNEL_CODE, "MOCK_SERIALIZE_ERROR",
                    "模拟支付报文序列化失败", false, e);
        }
    }

    /** 内存中的模拟交易，仅保存联调所需字段。 */
    private static class MockTrade {

        /** 商户订单号。 */
        private final String orderNo;

        /** 应付金额，单位分。 */
        private final Long amountCents;

        /** 当前模拟交易状态。 */
        private PaymentTradeStatus status = PaymentTradeStatus.NOT_PAY;

        /** 模拟渠道交易号，支付成功后生成。 */
        private String channelTradeNo;

        /** 模拟实收金额，单位分。 */
        private Long paidAmountCents;

        /** 模拟支付完成时间。 */
        private LocalDateTime paidAt;

        /**
         * 创建一笔待支付的模拟交易。
         *
         * @param orderNo 商户订单号
         * @param amountCents 应付金额，单位分
         */
        MockTrade(String orderNo, Long amountCents) {
            this.orderNo = orderNo;
            this.amountCents = amountCents;
        }
    }

    /** 模拟回调报文与请求头，交给业务层按真实回调入口处理。 */
    @Getter
    @AllArgsConstructor
    public static class MockNotificationPayload {

        /** 回调原始报文。 */
        private final String rawBody;

        /** 回调请求头，包含模拟签名。 */
        private final Map<String, String> headers;
    }
}
