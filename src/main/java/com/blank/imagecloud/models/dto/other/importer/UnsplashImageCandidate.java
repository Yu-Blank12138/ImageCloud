package com.blank.imagecloud.models.dto.other.importer;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 从 Unsplash 搜索页与详情页抓取到的单张图片信息，作为批量导入的中间数据。
 */
@Getter
@Setter
public class UnsplashImageCandidate {

    /**
     * 图片详情页路径，例如 /photos/xxx-id。
     */
    private String detailPath;

    /**
     * 图片原始页面地址，写入 image.source_url。
     */
    private String sourceUrl;

    /**
     * 搜索页卡片上的大图地址，导入前会替换为更高分辨率参数。
     */
    private String imageUrl;

    /**
     * 图片的 alt 描述，用作名称与说明的来源。
     */
    private String altText;

    /**
     * 摄影师展示名称，从详情页 JSON-LD 或 og:title 解析。
     */
    private String author;

    /**
     * 详情页展示的主题列表，第一个主题用于映射中文分类。
     */
    private List<String> topics;

    /**
     * 详情页展示的标签列表。
     */
    private List<String> tags;
}
