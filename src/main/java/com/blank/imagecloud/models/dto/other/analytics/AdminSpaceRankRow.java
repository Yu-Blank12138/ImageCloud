package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端空间用量排行聚合行。
 */
@Getter
@Setter
public class AdminSpaceRankRow {

    /** 空间 ID。 */
    private Long id;

    /** 空间名称。 */
    private String name;

    /** 空间类型，PERSONAL 或 TEAM。 */
    private String spaceType;

    /** 所有者昵称。 */
    private String ownerName;

    /** 所有者登录账号。 */
    private String ownerAccount;

    /** 已用容量字节数。 */
    private Long usedBytes;

    /** 生效容量上限字节数，-1 表示不限。 */
    private Long capacityLimitBytes;

    /** 图片张数。 */
    private Long imageCount;

    /** 成员数量。 */
    private Long memberCount;
}
