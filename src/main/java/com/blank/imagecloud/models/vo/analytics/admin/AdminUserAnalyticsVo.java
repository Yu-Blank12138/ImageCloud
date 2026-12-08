package com.blank.imagecloud.models.vo.analytics.admin;

import com.blank.imagecloud.models.vo.analytics.AnalyticsDistributionVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端用户统计，覆盖规模、角色状态、增长趋势与上传集中度。
 */
@Getter
@Setter
@Schema(description = "管理端用户统计")
public class AdminUserAnalyticsVo {

    @Schema(description = "有效用户总数")
    private Long userTotal;

    @Schema(description = "统计区间内新增用户数")
    private Long newUsers;

    @Schema(description = "统计区间内活跃上传用户数")
    private Long activeUploaders;

    @Schema(description = "VIP 用户数")
    private Long vipUserCount;

    @Schema(description = "停用用户数")
    private Long disabledUserCount;

    @Schema(description = "平台角色分布")
    private List<AnalyticsDistributionVo> roleDistribution;

    @Schema(description = "账号状态分布")
    private List<AnalyticsDistributionVo> statusDistribution;

    @Schema(description = "统计区间内的每日新增用户趋势")
    private List<AdminUserTrendPointVo> trend;

    @Schema(description = "统计区间内上传最多的用户")
    private List<AdminUploaderRankVo> uploaderTop;

    @Schema(description = "上传 Top 用户占总上传量的百分比；区间内无上传时为空", nullable = true)
    private Integer topUploaderSharePercent;

    @Schema(description = "数据生成时间，缓存命中时为原始计算时间")
    private LocalDateTime generatedAt;
}
