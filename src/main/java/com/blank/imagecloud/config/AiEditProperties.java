package com.blank.imagecloud.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * AI 改图配置。
 *
 * <p>额度与点数给出安全默认值，运行期可通过 imagecloud.ai 覆盖；API Key 必须由环境变量注入。</p>
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "imagecloud.ai")
public class AiEditProperties {

    /** 阿里云百炼 API Key，为空时扩图与消除功能返回服务不可用。 */
    private String dashscopeApiKey;

    /** 百炼接口地址，默认使用公共域名。 */
    private String dashscopeBaseUrl = "https://dashscope.aliyuncs.com";

    /** 万相通用图像编辑模型名称。 */
    private String imageEditModel = "wanx2.1-imageedit";

    /** 轮询厂商异步任务的间隔。 */
    private Duration pollInterval = Duration.ofSeconds(3);

    /** 单个任务的总体超时时间，超时后标记失败并释放点数。 */
    private Duration taskTimeout = Duration.ofSeconds(120);

    /** VIP 每月可用点数。 */
    private int vipMonthlyPoints = 100;

    /** 扩图单次消耗点数。 */
    private int expandPoints = 10;

    /** 抠图单次消耗点数。 */
    private int mattingPoints = 5;

    /** 局部消除单次消耗点数。 */
    private int inpaintPoints = 10;

    /**
     * 获取指定功能的单次点数消耗。
     *
     * @param feature 功能类型
     * @return 对应点数
     */
    public int pointsOf(com.blank.imagecloud.constant.AiEditFeature feature) {
        return switch (feature) {
            case EXPAND -> expandPoints;
            case MATTING -> mattingPoints;
            case INPAINT -> inpaintPoints;
        };
    }
}
