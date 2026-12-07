package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 空间成员关系，个人空间只写所有者一条，团队空间按角色共同管理。 */
@Getter
@Setter
@TableName("space_member")
public class SpaceMember {

    /** 成员记录主键，由应用侧雪花算法生成。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 空间 ID。 */
    @TableField("space_id")
    private Long spaceId;

    /** 成员用户 ID，与空间 ID 组成唯一键防止重复加入。 */
    @TableField("user_id")
    private Long userId;

    /** 空间角色，OWNER 所有者，EDITOR 编辑者，VIEWER 查看者。 */
    @TableField("role")
    private String role;

    /** 加入时间，由数据库默认值生成，应用不赋值。 */
    @TableField(value = "joined_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime joinedAt;

    /** MySQL 自动维护的最近变更时间，应用不赋值。 */
    @TableField(value = "update_time", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updateTime;
}
