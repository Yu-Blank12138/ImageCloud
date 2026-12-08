package com.blank.imagecloud.models.vo.analytics.admin;

import com.blank.imagecloud.models.vo.analytics.AnalyticsDistributionVo;
import com.blank.imagecloud.models.vo.analytics.AnalyticsTrendPointVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端上传行为统计，覆盖趋势、时段、来源、格式与大小。
 */
@Getter
@Setter
@Schema(description = "管理端上传行为统计")
public class AdminUploadAnalyticsVo {

    @Schema(description = "统计区间内上传图片总数")
    private Long uploadCount;

    @Schema(description = "统计区间内上传原图字节数")
    private Long uploadBytes;

    @Schema(description = "统计区间内平均单图字节数")
    private Long averageFileSizeBytes;

    @Schema(description = "统计区间内平均宽度，像素；无上传时为空", nullable = true)
    private Long averageWidth;

    @Schema(description = "统计区间内平均高度，像素；无上传时为空", nullable = true)
    private Long averageHeight;

    @Schema(description = "统计区间内的每日上传趋势")
    private List<AnalyticsTrendPointVo> trend;

    @Schema(description = "0 到 23 点的上传数量，固定 24 个桶")
    private List<Long> hourlyCounts;

    @Schema(description = "周一至周日的上传数量，固定 7 个桶")
    private List<Long> weekdayCounts;

    @Schema(description = "上传来源分布，手动上传与批量导入")
    private List<AnalyticsDistributionVo> sources;

    @Schema(description = "上传格式分布")
    private List<AnalyticsDistributionVo> formats;

    @Schema(description = "文件大小区间分布")
    private List<AnalyticsDistributionVo> sizeBuckets;

    @Schema(description = "数据生成时间，缓存命中时为原始计算时间")
    private LocalDateTime generatedAt;
}
