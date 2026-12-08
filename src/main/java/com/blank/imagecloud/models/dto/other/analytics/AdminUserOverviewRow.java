package com.blank.imagecloud.models.dto.other.analytics;

import lombok.Getter;
import lombok.Setter;

/**
 * 管理端用户全局概览聚合行，统计范围为全部未删除用户。
 */
@Getter
@Setter
public class AdminUserOverviewRow {

    /** 用户总数。 */
    private Long userTotal;

    /** 统计区间内新增用户数。 */
    private Long newUsers;
}
