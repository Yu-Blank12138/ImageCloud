package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端上传者排行榜聚合行。
 */
@Getter
@Setter
public class AdminUploaderRankRow {

    /** 上传者用户 ID。 */
    private Long uploaderId;

    /** 上传者昵称。 */
    private String displayName;

    /** 上传者登录账号。 */
    private String account;

    /** 统计区间内上传数量。 */
    private Long imageCount;
}
