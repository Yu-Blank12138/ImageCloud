package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.dto.other.analytics.AdminUserOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminUserTrendRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsDistributionRow;
import com.blank.imagecloud.models.entity.UserAccount;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** 用户账号的数据访问接口，由项目的 Mapper 扫描配置注册。 */
public interface UserAccountMapper extends BaseMapper<UserAccount> {

    /**
     * 统计有效用户总数与指定时间范围内的新增用户数。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 用户概览聚合行
     */
    AdminUserOverviewRow selectAdminAnalyticsOverview(@Param("start") LocalDateTime start);

    /**
     * 统计有效用户的平台角色分布。
     *
     * @return 按数量倒序排列的角色分布行
     */
    List<AnalyticsDistributionRow> selectAdminRoleDistribution();

    /**
     * 按日统计有效用户的新增数量。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 按日期升序排列的趋势行，缺失日期由服务层补零
     */
    List<AdminUserTrendRow> selectAdminUserTrend(@Param("start") LocalDateTime start);

    /**
     * 统计有效用户的账号状态分布。
     *
     * @return 按数量倒序排列的状态分布行
     */
    List<AnalyticsDistributionRow> selectAdminUserStatusDistribution();
}
