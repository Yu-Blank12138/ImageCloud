package com.blank.imagecloud.models.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * AI 改图额度余额实体。
 * 按用户与账期记录已用点数，扣减使用原子条件更新，避免并发提交造成额度超用。
 */
@Getter
@Setter
@TableName(value = "ai_edit_quota")
public class AiEditQuota {

    /**
     * 用户 ID，与账期共同构成复合主键。
     * 复合主键仅通过自定义 SQL 操作，不要调用按单主键生成的 selectById、updateById。
     */
    @TableId(value = "user_id", type = IdType.INPUT)
    private Long userId;

    /**
     * 账期，格式 yyyy-MM，每月一行，跨月时懒创建。
     */
    @TableField("period")
    private String period;

    /**
     * 本账期已占用点数，失败与取消的任务会返还。
     */
    @TableField("used_points")
    private Integer usedPoints;

    /**
     * 最近一次编辑时间，由扣减与返还语句显式设置为数据库当前时间。
     */
    @TableField("edit_time")
    private LocalDateTime editTime;

    /**
     * 创建时间，由 MySQL 默认值生成。
     */
    @TableField("created_at")
    private LocalDateTime createdAt;

    /**
     * 最近一次变更时间，由 MySQL 自动维护。
     */
    @TableField("update_time")
    private LocalDateTime updateTime;
}
