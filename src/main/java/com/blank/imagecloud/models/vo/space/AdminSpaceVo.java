package com.blank.imagecloud.models.vo.space;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 管理员视角的空间信息，包含配额明细与所有者账号。 */
@Getter
@Setter
@Schema(description = "管理员空间信息")
public class AdminSpaceVo {

    @Schema(description = "空间 ID", example = "1")
    Long id;

    @Schema(description = "空间名称", example = "设计素材库")
    String name;

    @Schema(description = "空间类型", allowableValues = {"PERSONAL", "TEAM"})
    String spaceType;

    @Schema(description = "所有者用户 ID", example = "42")
    Long ownerId;

    @Schema(description = "所有者展示昵称", nullable = true)
    String ownerName;

    @Schema(description = "所有者登录账号", nullable = true)
    String ownerAccount;

    @Schema(description = "角色模板容量，单位字节，-1 表示不限")
    Long baseCapacityBytes;

    @Schema(description = "扩展包累加容量，单位字节")
    Long extraCapacityBytes;

    @Schema(description = "管理员容量覆盖值，为空表示未覆盖", nullable = true)
    Long capacityOverrideBytes;

    @Schema(description = "生效容量上限，单位字节，-1 表示不限")
    Long capacityLimitBytes;

    @Schema(description = "已用容量，单位字节")
    Long usedBytes;

    @Schema(description = "图片张数")
    Integer imageCount;

    @Schema(description = "成员数量")
    Integer memberCount;

    @Schema(description = "创建时间", type = "string", format = "local-date-time")
    LocalDateTime createdAt;

    @Schema(description = "最近更新时间", type = "string", format = "local-date-time")
    LocalDateTime updateTime;
}
