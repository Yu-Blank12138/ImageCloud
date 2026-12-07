package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.entity.AiEditTask;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/** AI 改图任务的数据访问接口，由项目的 Mapper 扫描配置注册。 */
public interface AiEditTaskMapper extends BaseMapper<AiEditTask> {

    /**
     * 统计用户当月已占用点数，进行中与成功的任务计入，失败与取消不计入。
     * SQL 定义在 mapper/AiEditTaskMapper.xml。
     *
     * @param userId 用户 ID
     * @param monthStart 当月第一天的零点
     * @return 当月已占用点数，没有记录时返回零
     */
    int sumMonthlyPoints(@Param("userId") Long userId, @Param("monthStart") LocalDateTime monthStart);

    /**
     * 统计用户当前进行中的任务数量，用于限制同一用户同时只跑一个任务。
     * SQL 定义在 mapper/AiEditTaskMapper.xml。
     *
     * @param userId 用户 ID
     * @return 状态为 PENDING 或 RUNNING 的任务数量
     */
    int countActiveTasks(@Param("userId") Long userId);
}
