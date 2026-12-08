package com.blank.imagecloud.models.vo.analytics;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 个人数据看板响应，汇总概览、趋势、分布、榜单与上传行为。
 * 概览、分布与行为基于本人全部未删除图片统计，趋势仅覆盖请求的时间区间。
 */
@Getter
@Setter
@Schema(description = "个人数据看板")
public class UserAnalyticsVo {

    @Schema(description = "概览指标")
    private UserAnalyticsOverviewVo overview;

    @Schema(description = "按日上传趋势，缺失日期补零")
    private List<AnalyticsTrendPointVo> trend;

    @Schema(description = "分类分布，按图片数量倒序")
    private List<AnalyticsDistributionVo> categories;

    @Schema(description = "格式分布，按图片数量倒序")
    private List<AnalyticsDistributionVo> formats;

    @Schema(description = "审核状态分布")
    private List<AnalyticsDistributionVo> auditStatuses;

    @Schema(description = "上传来源分布，区分手动上传与批量导入")
    private List<AnalyticsDistributionVo> sources;

    @Schema(description = "文件大小区间分布，固定四个区间")
    private List<AnalyticsDistributionVo> sizeBuckets;

    @Schema(description = "24 小时上传分布，索引为小时，长度固定 24")
    private List<Long> hourlyCounts;

    @Schema(description = "星期上传分布，索引 0 为周一，长度固定 7")
    private List<Long> weekdayCounts;

    @Schema(description = "收到收藏最多的图片，最多 8 条")
    private List<UserAnalyticsImageVo> favoriteTop;

    @Schema(description = "最近上传的图片，最多 6 条")
    private List<UserAnalyticsImageVo> recentImages;
}
