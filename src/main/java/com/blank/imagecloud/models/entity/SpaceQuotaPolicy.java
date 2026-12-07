package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 按平台角色维护的空间配额策略。
 * 缺少对应角色的记录时，应用回退到 {@code SpaceConstant} 中的默认值，管理员修改后才会持久化。
 */
@Getter
@Setter
@TableName("space_quota_policy")
public class SpaceQuotaPolicy {

    /** 策略主键，由应用侧雪花算法生成。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 平台角色，USER/VIP/ADMIN 各一条。 */
    @TableField("platform_role")
    private String platformRole;

    /** 可创建团队空间数量上限，-1 表示不限。 */
    @TableField("max_team_spaces")
    private Integer maxTeamSpaces;

    /** 个人空间默认容量，-1 表示不限。 */
    @TableField("personal_capacity_bytes")
    private Long personalCapacityBytes;

    /** 团队空间默认容量，-1 表示不限。 */
    @TableField("team_capacity_bytes")
    private Long teamCapacityBytes;

    /** 创建时间，由数据库生成，应用不赋值。 */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    /** 最近一次编辑时间，由更新语句取数据库当前本地时间。 */
    @TableField("edit_time")
    private LocalDateTime editTime;

    /** MySQL 自动维护的最近变更时间，应用不赋值。 */
    @TableField(value = "update_time", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updateTime;
}
