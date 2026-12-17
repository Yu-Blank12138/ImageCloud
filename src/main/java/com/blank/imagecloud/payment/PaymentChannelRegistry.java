package com.blank.imagecloud.payment;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 支付渠道注册表，按渠道编码路由到唯一实现，启动时拦截编码为空或重复的配置错误。 */
@Slf4j
@Component
public class PaymentChannelRegistry {

    private final Map<String, AbstractPaymentChannel> channels;

    /**
     * 收集容器中的全部渠道实现并校验编码唯一。
     *
     * @param channelList Spring 注入的渠道实现列表
     */
    public PaymentChannelRegistry(List<AbstractPaymentChannel> channelList) {
        Map<String, AbstractPaymentChannel> collected = new LinkedHashMap<>();
        if (channelList != null) {
            for (AbstractPaymentChannel channel : channelList) {
                String code = channel.channelCode();
                if (!StringUtils.hasText(code)) {
                    throw new IllegalStateException(
                            "Payment channel code must not be blank: " + channel.getClass().getName());
                }
                AbstractPaymentChannel previous = collected.putIfAbsent(code, channel);
                if (previous != null) {
                    throw new IllegalStateException("Duplicate payment channel code: " + code);
                }
            }
        }
        this.channels = Collections.unmodifiableMap(collected);
        log.info("支付渠道注册完成，channels={}", channels.keySet());
    }

    /**
     * 获取指定渠道实现，不支持时抛出业务异常。
     *
     * @param channelCode 渠道编码
     * @return 渠道实现
     */
    public AbstractPaymentChannel require(String channelCode) {
        ThrowUtils.throwIf(!StringUtils.hasText(channelCode), ErrorCode.INVALID_REQUEST, "支付渠道不能为空");
        AbstractPaymentChannel channel = channels.get(channelCode);
        ThrowUtils.throwIf(channel == null, ErrorCode.PAYMENT_CHANNEL_NOT_SUPPORTED);
        return channel;
    }

    /**
     * 判断指定渠道是否已注册。
     *
     * @param channelCode 渠道编码
     * @return 已注册返回 true
     */
    public boolean supports(String channelCode) {
        return StringUtils.hasText(channelCode) && channels.containsKey(channelCode);
    }

    /**
     * 返回已注册的渠道编码集合。
     *
     * @return 不可变渠道编码集合
     */
    public Set<String> channelCodes() {
        return channels.keySet();
    }
}
