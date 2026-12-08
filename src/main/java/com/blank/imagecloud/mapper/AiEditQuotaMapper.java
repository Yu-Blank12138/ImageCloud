package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.entity.AiEditQuota;
import org.apache.ibatis.annotations.Param;

/**
 * AI 改图额度余额的数据访问接口，按用户与账期记录已用点数。
 * SQL 定义在 mapper/AiEditQuotaMapper.xml。
 */
public interface AiEditQuotaMapper extends BaseMapper<AiEditQuota> {

    /**
     * 确保账期行存在，已存在时不修改任何数据。
     *
     * @param userId 用户 ID
     * @param period 账期
     * @return 实际插入的行数
     */
    int insertIfAbsent(@Param("userId") Long userId, @Param("period") String period);

    /**
     * 原子扣减点数，仅当扣减后不超过上限时生效。
     *
     * @param userId 用户 ID
     * @param period 账期
     * @param cost 本次消耗点数
     * @param limit 本账期点数上限
     * @return 实际更新的行数，为零表示额度不足
     */
    int tryDeduct(@Param("userId") Long userId, @Param("period") String period,
                  @Param("cost") int cost, @Param("limit") int limit);

    /**
     * 返还点数，余额不足时不做修改，保证余额不会出现负数。
     *
     * @param userId 用户 ID
     * @param period 账期
     * @param cost 返还点数
     * @return 实际更新的行数
     */
    int refund(@Param("userId") Long userId, @Param("period") String period, @Param("cost") int cost);

    /**
     * 查询指定账期已用点数。
     *
     * @param userId 用户 ID
     * @param period 账期
     * @return 已用点数，没有记录时返回 null
     */
    Integer selectUsedPoints(@Param("userId") Long userId, @Param("period") String period);
}
