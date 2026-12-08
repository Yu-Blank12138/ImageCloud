package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.entity.AiEditTask;
import org.apache.ibatis.annotations.Param;

/** AI 改图任务的数据访问接口，由项目的 Mapper 扫描配置注册。 */
public interface AiEditTaskMapper extends BaseMapper<AiEditTask> {

    /**
     * 统计用户当前进行中的任务数量，用于限制同一用户同时只跑一个任务。
     * SQL 定义在 mapper/AiEditTaskMapper.xml。
     *
     * @param userId 用户 ID
     * @return 状态为 PENDING 或 RUNNING 的任务数量
     */
    int countActiveTasks(@Param("userId") Long userId);
}
