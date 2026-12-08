package com.blank.imagecloud.models.vo.analytics.admin;

import com.blank.imagecloud.models.vo.analytics.AnalyticsDistributionVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端公共图库统计，覆盖规模、审核、趋势、构成与榜单。
 */
@Getter
@Setter
@Schema(description = "管理端公共图库统计")
public class AdminGalleryAnalyticsVo {

    @Schema(description = "公共图库图片总数")
    private Long imageTotal;

    @Schema(description = "公共图库原图占用字节数")
    private Long galleryBytes;

    @Schema(description = "审核通过数量")
    private Long approvedCount;

    @Schema(description = "待审核数量")
    private Long pendingCount;

    @Schema(description = "审核不通过数量")
    private Long rejectedCount;

    @Schema(description = "审核通过率，百分比整数；尚无已审核图片时为空", nullable = true)
    private Integer approvalRate;

    @Schema(description = "平均审核耗时秒数；尚无已审核图片时为空", nullable = true)
    private Long averageAuditSeconds;

    @Schema(description = "公共图库有效收藏总数")
    private Long favoriteTotal;

    @Schema(description = "统计区间内的每日新增与审核趋势")
    private List<AdminGalleryTrendPointVo> trend;

    @Schema(description = "公共图库分类分布")
    private List<AnalyticsDistributionVo> categories;

    @Schema(description = "公共图库格式分布")
    private List<AnalyticsDistributionVo> formats;

    @Schema(description = "收藏最多的图片")
    private List<AdminGalleryImageVo> favoriteTop;

    @Schema(description = "统计区间内上传最多的用户")
    private List<AdminUploaderRankVo> uploaderTop;

    @Schema(description = "数据生成时间，缓存命中时为原始计算时间")
    private LocalDateTime generatedAt;
}
