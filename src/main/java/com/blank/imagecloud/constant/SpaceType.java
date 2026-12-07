package com.blank.imagecloud.constant;

/** 空间类型，存储在 space.space_type。 */
public enum SpaceType {
    /** 每个人唯一的专属空间，随首次访问自动创建。 */
    PERSONAL,
    /** 多用户共同管理、数量受平台角色限制的团队空间。 */
    TEAM
}
