package com.blank.imagecloud.config.properties;

import com.blank.imagecloud.constant.PaymentChannelType;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 支付配置，包含默认渠道、订单有效期与模拟渠道开关。 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "imagecloud.payment")
public class PaymentProperties {

    /** 默认支付渠道，当前仅支持 MOCK，后续接入真实渠道后按需调整。 */
    private String defaultChannel = PaymentChannelType.MOCK.name();

    /** 支付订单有效期，与渠道下单有效期保持一致。 */
    private Duration orderExpire = Duration.ofMinutes(30);

    /** 模拟支付渠道配置。 */
    private Mock mock = new Mock();

    /** 模拟支付渠道配置，仅开发联调启用。 */
    @Getter
    @Setter
    public static class Mock {

        /** 是否启用模拟支付渠道，生产必须关闭。 */
        private boolean enabled = false;

        /** 模拟回调 HMAC-SHA256 签名密钥，禁止在日志中输出。 */
        private String notifySecret = "";
    }
}
