package com.blank.imagecloud.models.dto.other.space;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 管理员空间分页行，包含所有者账号与配额明细，仅用于内部组装。 */
@Getter
@Setter
public class AdminSpaceRow {

    /** 空间 ID。 */
    private Long id;

    /** 空间名称。 */
    private String name;

    /** 空间类型。 */
    private String spaceType;

    /** 所有者用户 ID。 */
    private Long ownerId;

    /** 所有者展示昵称。 */
    private String ownerName;

    /** 所有者登录账号。 */
    private String ownerAccount;

    /** 角色模板容量。 */
    private Long baseCapacityBytes;

    /** 扩展包累加容量。 */
    private Long extraCapacityBytes;

    /** 管理员容量覆盖值。 */
    private Long capacityOverrideBytes;

    /** 生效容量上限。 */
    private Long capacityLimitBytes;

    /** 已用容量。 */
    private Long usedBytes;

    /** 图片张数。 */
    private Integer imageCount;

    /** 成员数量。 */
    private Integer memberCount;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 最近更新时间。 */
    private LocalDateTime updateTime;
}
