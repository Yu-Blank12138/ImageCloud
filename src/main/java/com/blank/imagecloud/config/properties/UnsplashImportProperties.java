package com.blank.imagecloud.config.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 管理员批量导入 Unsplash 图片的配置，控制单次数量上限、SSE 超时和浏览器运行模式。
 */
@Getter
@Setter
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties(prefix = "imagecloud.import.unsplash")
public class UnsplashImportProperties {

    /**
     * 单次批量导入允许抓取的最大图片数量，对应配置项 imagecloud.import.unsplash.max-count。
     */
    private int maxCount = 60;

    /**
     * 单个导入任务的 SSE 连接最长存活时间，对应配置项 imagecloud.import.unsplash.task-timeout。
     */
    private Duration taskTimeout = Duration.ofMinutes(10);

    /**
     * 是否以无头模式运行 Chromium，本地排查抓取问题时可以设为 false。
     */
    private boolean headless = true;

    /**
     * 浏览器通道，chrome 表示复用系统安装的 Google Chrome，留空时使用 Playwright 自带的 Chromium。
     * 站点会把自带的无头 Chromium 识别为自动化客户端并下发高难度校验，因此默认使用系统 Chrome。
     */
    private String browserChannel = "chrome";

    /**
     * 单张图片允许下载的最大字节数，超过时跳过该图片，避免占用过多内存与存储。
     */
    private long maxDownloadBytes = 20L * 1024 * 1024;
}
