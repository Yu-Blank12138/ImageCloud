package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 按小时或星期聚合的上传行为行，桶值由数据库函数计算。
 * 仅用于服务内部组装，缺失桶由服务层补零。
 */
@Getter
@Setter
public class AnalyticsBucketRow {

    /** 桶序号，小时为 0-23，星期为 0-6（周一为 0）。 */
    private Integer bucket;

    /** 该桶内的上传张数。 */
    private Long itemValue;
}
