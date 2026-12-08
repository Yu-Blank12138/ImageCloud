package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端空间统计，覆盖规模、容量利用率、增长趋势与用量排行。
 */
@Getter
@Setter
@Schema(description = "管理端空间统计")
public class AdminSpaceAnalyticsVo {

    @Schema(description = "空间总数")
    private Long spaceTotal;

    @Schema(description = "个人空间数量")
    private Long personalTotal;

    @Schema(description = "团队空间数量")
    private Long teamTotal;

    @Schema(description = "有限容量空间的容量上限字节数之和")
    private Long capacityBytes;

    @Schema(description = "空间已用容量字节数之和")
    private Long usedBytes;

    @Schema(description = "不限容量空间数量")
    private Long unlimitedSpaceCount;

    @Schema(description = "空置空间数量")
    private Long emptySpaceCount;

    @Schema(description = "接近上限空间数量，使用率达到 80%")
    private Long nearLimitSpaceCount;

    @Schema(description = "有限容量空间的整体利用率，百分比整数；无有限容量空间时为空", nullable = true)
    private Integer utilizationRate;

    @Schema(description = "统计区间内的每日新建空间趋势")
    private List<AdminSpaceTrendPointVo> trend;

    @Schema(description = "按已用容量排序的空间排行")
    private List<AdminSpaceRankVo> topSpaces;

    @Schema(description = "数据生成时间，缓存命中时为原始计算时间")
    private LocalDateTime generatedAt;
}
