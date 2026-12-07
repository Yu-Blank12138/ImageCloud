package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 空间实体，个人空间与团队空间共用一张表。
 * 生效容量上限由数据库生成列计算，应用只维护角色模板容量、扩展包累加容量与管理员覆盖值。
 */
@Getter
@Setter
@TableName("space")
public class Space {

    /** 空间主键，由应用侧雪花算法生成。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 空间名称，个人空间由服务端按所有者昵称生成。 */
    @TableField("name")
    private String name;

    /** 空间类型，PERSONAL 个人空间，TEAM 团队空间。 */
    @TableField("space_type")
    private String spaceType;

    /** 所有者用户 ID，团队空间唯一所有者，个人空间即本人。 */
    @TableField("owner_id")
    private Long ownerId;

    /** 按所有者身份快照的角色模板容量，-1 表示不限。 */
    @TableField("base_capacity_bytes")
    private Long baseCapacityBytes;

    /** 扩展包累加容量，购买或管理员发放后递增。 */
    @TableField("extra_capacity_bytes")
    private Long extraCapacityBytes;

    /** 管理员专属容量覆盖，-1 表示不限，为空表示未覆盖。 */
    @TableField("capacity_override_bytes")
    private Long capacityOverrideBytes;

    /** 生效容量上限，由数据库生成列维护，-1 表示不限，应用只读。 */
    @TableField(value = "capacity_limit_bytes", insertStrategy = FieldStrategy.NEVER,
            updateStrategy = FieldStrategy.NEVER)
    private Long capacityLimitBytes;

    /** 已用容量，未删除图片原图大小之和。 */
    @TableField("used_bytes")
    private Long usedBytes;

    /** 图片张数，仅用于展示与对账，不作为上传上限。 */
    @TableField("image_count")
    private Integer imageCount;

    /** 逻辑删除标记，0 未删除，1 已删除。 */
    @TableLogic
    @TableField("is_delete")
    private Integer isDelete;

    /** 创建时间，由数据库生成，创建后保持不变。 */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    /** 最近一次编辑时间，初始为创建时间，改名等编辑由更新语句取数据库当前本地时间。 */
    @TableField("edit_time")
    private LocalDateTime editTime;

    /** MySQL 自动维护的最近变更时间，应用不赋值。 */
    @TableField(value = "update_time", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updateTime;
}
