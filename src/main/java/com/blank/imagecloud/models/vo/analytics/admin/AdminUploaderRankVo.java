package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 公共图库上传者排行项。
 */
@Getter
@Setter
@Schema(description = "上传者排行项")
public class AdminUploaderRankVo {

    @Schema(description = "上传者用户 ID")
    private Long userId;

    @Schema(description = "上传者昵称")
    private String displayName;

    @Schema(description = "上传者登录账号")
    private String account;

    @Schema(description = "统计区间内上传数量")
    private Long imageCount;

    @Schema(description = "占区间总上传量的百分比，仅用户分析填充", nullable = true)
    private Integer sharePercent;
}
