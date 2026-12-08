package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 通用分布聚合行，承载分类、格式、文件大小区间等维度的名称与计数。
 * 仅用于服务内部组装，不直接返回给前端。
 */
@Getter
@Setter
public class AnalyticsDistributionRow {

    /** 维度名称，例如分类名、格式名或大小区间标签。 */
    private String itemName;

    /** 该维度下的图片数量。 */
    private Long itemValue;
}
