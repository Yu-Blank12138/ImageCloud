package com.blank.imagecloud.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 图片检索与索引同步配置。
 *
 * <p>索引名与缓存时间在代码中给出安全默认值，运行期可通过 imagecloud.search 覆盖。</p>
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "imagecloud.search")
public class ImageSearchProperties {

    /** 是否启用 ES 索引与同步，关闭后相关推荐直接走 MySQL 兜底。 */
    private boolean enabled = true;

    /** 图片索引名称，同时作为写入与查询的目标。 */
    private String indexName = "imagecloud_image";

    /** 相关图片推荐结果的 Redis 缓存时间。 */
    private Duration relatedCacheTtl = Duration.ofMinutes(5);
}
