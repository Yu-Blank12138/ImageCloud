package com.blank.imagecloud.models.vo.analytics.admin;

import com.blank.imagecloud.models.vo.analytics.AnalyticsDistributionVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端全局概览，覆盖用户、图片、公共图库、空间、收藏与 AI 使用。
 */
@Getter
@Setter
@Schema(description = "管理端全局概览")
public class AdminAnalyticsOverviewVo {

    @Schema(description = "有效用户总数")
    private Long userTotal;

    @Schema(description = "统计区间内新增用户数")
    private Long newUsers;

    @Schema(description = "统计区间内活跃上传用户数")
    private Long activeUploaders;

    @Schema(description = "未删除图片总数，包含公共图库与空间图片")
    private Long imageTotal;

    @Schema(description = "公共图库图片数，即未归属空间且审核通过的图片")
    private Long galleryImageTotal;

    @Schema(description = "未删除空间总数")
    private Long spaceTotal;

    @Schema(description = "公共图库原图占用字节数")
    private Long galleryBytes;

    @Schema(description = "空间已用容量字节数之和")
    private Long spaceUsedBytes;

    @Schema(description = "平台总存储字节数，等于公共图库与空间已用容量之和")
    private Long storageBytes;

    @Schema(description = "公共图库待审核图片数")
    private Long pendingAuditCount;

    @Schema(description = "公共图库审核不通过图片数")
    private Long rejectedCount;

    @Schema(description = "公共图库审核通过率，百分比整数；尚无已审核图片时为空", nullable = true)
    private Integer approvalRate;

    @Schema(description = "公共图库有效收藏总数")
    private Long favoriteTotal;

    @Schema(description = "本自然月全平台 AI 改图任务数")
    private Long aiTaskCount;

    @Schema(description = "数据生成时间，缓存命中时为原始计算时间")
    private LocalDateTime generatedAt;

    @Schema(description = "统计区间内的每日上传与新增用户趋势")
    private List<AdminAnalyticsTrendPointVo> trend;

    @Schema(description = "公共图库审核状态分布")
    private List<AnalyticsDistributionVo> auditStatuses;

    @Schema(description = "空间类型分布，PERSONAL 与 TEAM")
    private List<AnalyticsDistributionVo> spaceTypes;

    @Schema(description = "用户平台角色分布，USER、VIP 与 ADMIN")
    private List<AnalyticsDistributionVo> userRoles;
}
