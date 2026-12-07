package com.blank.imagecloud.models.vo.space;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 空间成员信息，账号已注销时昵称与头像为空。 */
@Getter
@Setter
@Schema(description = "空间成员信息")
public class SpaceMemberVo {

    @Schema(description = "成员用户 ID", example = "42")
    Long userId;

    @Schema(description = "成员展示昵称", nullable = true)
    String displayName;

    @Schema(description = "成员头像地址", nullable = true)
    String avatarUrl;

    @Schema(description = "空间角色", allowableValues = {"OWNER", "EDITOR", "VIEWER"})
    String role;

    @Schema(description = "加入时间，使用本地日期时间", type = "string", format = "local-date-time")
    LocalDateTime joinedAt;
}
