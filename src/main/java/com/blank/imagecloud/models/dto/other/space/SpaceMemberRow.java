package com.blank.imagecloud.models.dto.other.space;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 空间成员列表行，联表带出成员昵称与头像，仅用于内部组装。 */
@Getter
@Setter
public class SpaceMemberRow {

    /** 成员用户 ID。 */
    private Long userId;

    /** 成员展示昵称，账号已注销时为空。 */
    private String displayName;

    /** 成员头像地址，未设置时为空。 */
    private String avatarUrl;

    /** 空间角色。 */
    private String role;

    /** 加入时间。 */
    private LocalDateTime joinedAt;
}
