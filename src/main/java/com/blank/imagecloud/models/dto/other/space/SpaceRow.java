package com.blank.imagecloud.models.dto.other.space;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 空间列表查询行，包含所有者昵称、当前用户角色与成员数，仅用于内部组装。 */
@Getter
@Setter
public class SpaceRow {

    /** 空间 ID。 */
    private Long id;

    /** 空间名称。 */
    private String name;

    /** 空间类型。 */
    private String spaceType;

    /** 所有者用户 ID。 */
    private Long ownerId;

    /** 所有者展示昵称，所有者账号已注销时为空。 */
    private String ownerName;

    /** 当前查询用户在该空间的角色。 */
    private String myRole;

    /** 生效容量上限，-1 表示不限。 */
    private Long capacityLimitBytes;

    /** 已用容量。 */
    private Long usedBytes;

    /** 图片张数。 */
    private Integer imageCount;

    /** 成员数量。 */
    private Integer memberCount;

    /** 创建时间。 */
    private LocalDateTime createdAt;
}
