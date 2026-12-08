package com.blank.imagecloud.models.vo.analytics.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 空间用量排行项。
 */
@Getter
@Setter
@Schema(description = "空间用量排行项")
public class AdminSpaceRankVo {

    @Schema(description = "空间 ID")
    private Long id;

    @Schema(description = "空间名称")
    private String name;

    @Schema(description = "空间类型，PERSONAL 或 TEAM")
    private String spaceType;

    @Schema(description = "所有者昵称")
    private String ownerName;

    @Schema(description = "所有者登录账号")
    private String ownerAccount;

    @Schema(description = "已用容量字节数")
    private Long usedBytes;

    @Schema(description = "生效容量上限字节数，-1 表示不限")
    private Long capacityLimitBytes;

    @Schema(description = "容量使用率，百分比整数；不限容量时为空", nullable = true)
    private Integer utilizationRate;

    @Schema(description = "图片张数")
    private Long imageCount;

    @Schema(description = "成员数量")
    private Long memberCount;
}
