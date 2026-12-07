package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 图片收藏关系，记录用户与已过审图片的收藏绑定，取消收藏即物理删除。 */
@Getter
@Setter
@TableName("image_favorite")
public class ImageFavorite {

    /** 收藏记录主键，由 MyBatis-Plus 雪花算法生成。 */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 收藏用户 ID。 */
    @TableField("user_id")
    private Long userId;

    /** 被收藏图片 ID，与 user_id 组成唯一键防止重复收藏。 */
    @TableField("image_id")
    private Long imageId;

    /** 收藏时的图片名称快照，收藏后不随图片改名更新；图片删除或下架后仍用于收藏列表展示原标题。 */
    @TableField("image_name")
    private String imageName;

    /** 收藏时间，由数据库 DEFAULT CURRENT_TIMESTAMP 生成，秒精度，Java 侧不赋值。 */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}