package com.blank.imagecloud.models.vo.analytics;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 个人数据概览指标，统计范围为本人全部未删除图片。
 */
@Getter
@Setter
@Schema(description = "个人数据概览指标")
public class UserAnalyticsOverviewVo {

    @Schema(description = "上传图片总数")
    private Long totalImages;

    @Schema(description = "未归属空间、已发布到公共图库的图片数")
    private Long galleryImages;

    @Schema(description = "归属个人或团队空间的图片数")
    private Long spaceImages;

    @Schema(description = "原图占用字节数")
    private Long totalBytes;

    @Schema(description = "本人图片累计收到的收藏数")
    private Long receivedFavoriteCount;

    @Schema(description = "审核通过数量")
    private Long approvedCount;

    @Schema(description = "审核不通过数量")
    private Long rejectedCount;

    @Schema(description = "其中由管理员批量导入的图片数")
    private Long importedCount;

    @Schema(description = "待审核数量")
    private Long pendingCount;

    @Schema(description = "审核通过率，百分比整数；尚无已审核图片时为空", nullable = true)
    private Integer approvalRate;

    @Schema(description = "本自然月发起的 AI 改图任务数")
    private Long aiTaskCount;

    @Schema(description = "本自然月已使用的 AI 改图点数")
    private Integer aiPointsUsed;
}
