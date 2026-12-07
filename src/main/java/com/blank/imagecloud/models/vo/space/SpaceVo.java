package com.blank.imagecloud.models.vo.space;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 空间列表与详情共用的空间信息，包含配额用量与当前用户角色。 */
@Getter
@Setter
@Schema(description = "空间信息")
public class SpaceVo {

    @Schema(description = "空间 ID", example = "1")
    Long id;

    @Schema(description = "空间名称", example = "设计素材库")
    String name;

    @Schema(description = "空间类型，PERSONAL 个人，TEAM 团队", allowableValues = {"PERSONAL", "TEAM"})
    String spaceType;

    @Schema(description = "所有者用户 ID", example = "42")
    Long ownerId;

    @Schema(description = "所有者展示昵称", nullable = true)
    String ownerName;

    @Schema(description = "当前用户在该空间的角色", allowableValues = {"OWNER", "EDITOR", "VIEWER"})
    String myRole;

    @Schema(description = "生效容量上限，单位字节，-1 表示不限", example = "5368709120")
    Long capacityLimitBytes;

    @Schema(description = "已用容量，单位字节", example = "1048576")
    Long usedBytes;

    @Schema(description = "图片张数", example = "12")
    Integer imageCount;

    @Schema(description = "成员数量", example = "3")
    Integer memberCount;

    @Schema(description = "创建时间，使用本地日期时间", type = "string", format = "local-date-time")
    LocalDateTime createdAt;
}
