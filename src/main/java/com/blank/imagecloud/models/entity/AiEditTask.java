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
 * AI 改图任务实体。
 * 只记录任务状态与临时对象键，输入图、涂抹图和结果图均不进入图片主表。
 */
@Getter
@Setter
@TableName(value = "ai_edit_task")
public class AiEditTask {

    /**
     * 任务主键，由应用侧雪花算法生成。
     */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 发起用户 ID，由服务端从登录身份取得。
     */
    @TableField("user_id")
    private Long userId;

    /**
     * 功能类型，取值 EXPAND、MATTING、INPAINT。
     */
    @TableField("feature")
    private String feature;

    /**
     * 任务状态，取值 PENDING、RUNNING、SUCCEEDED、FAILED、CANCELED。
     */
    @TableField("status")
    private String status;

    /**
     * 模型厂商，取值 DASHSCOPE、COS_CI。
     */
    @TableField("provider")
    private String provider;

    /**
     * 输入图临时对象键，位于 ai-tmp/input/ 前缀下。
     */
    @TableField("input_object_key")
    private String inputObjectKey;

    /**
     * 涂抹图临时对象键，仅局部消除功能使用，其余功能为空。
     */
    @TableField("mask_object_key")
    private String maskObjectKey;

    /**
     * 结果图临时对象键，任务成功后写入，位于 ai-tmp/result/ 前缀下。
     */
    @TableField("result_object_key")
    private String resultObjectKey;

    /**
     * 提示词或参数摘要，最多 800 个字符。
     */
    @TableField("prompt")
    private String prompt;

    /**
     * 扩图方向，取值 ALL、HORIZONTAL、VERTICAL，非扩图功能为空。
     * 落库保存是为了让定时调度不依赖原始请求对象。
     */
    @TableField("expand_direction")
    private String expandDirection;

    /**
     * 扩图比例，范围 1.05 到 2.0，非扩图功能为空。
     */
    @TableField("expand_scale")
    private Double expandScale;

    /**
     * 提交时预扣的点数；失败或取消时按该值返还，成功后不再变动。
     */
    @TableField("points_cost")
    private Integer pointsCost;

    /**
     * 厂商异步任务 ID，仅百炼等异步厂商使用，同步完成的抠图任务为空。
     */
    @TableField("provider_task_id")
    private String providerTaskId;

    /**
     * 失败错误码，成功或进行中的任务为空。
     */
    @TableField("error_code")
    private String errorCode;

    /**
     * 失败原因，最多 512 个字符，成功或进行中的任务为空。
     */
    @TableField("error_message")
    private String errorMessage;

    /**
     * 开始处理时间，由应用服务器写入本地时间。
     */
    @TableField("started_at")
    private LocalDateTime startedAt;

    /**
     * 任务结束时间，成功或失败时由应用服务器写入本地时间。
     */
    @TableField("finished_at")
    private LocalDateTime finishedAt;

    /**
     * 创建时间，由数据库在创建数据行时生成，创建后保持不变。
     */
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    /**
     * 最近一次主动编辑时间，初始为创建时间，由数据库默认值填充。
     */
    @TableField("edit_time")
    private LocalDateTime editTime;

    /**
     * MySQL 自动维护的最近变更时间。
     */
    @TableField(value = "update_time", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updateTime;
}
