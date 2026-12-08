package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceRankRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceStatsRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceTrendRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsDistributionRow;
import com.blank.imagecloud.models.dto.other.space.AdminSpaceRow;
import com.blank.imagecloud.models.dto.other.space.SpaceRow;
import com.blank.imagecloud.models.dto.space.AdminSpaceQueryRequest;
import com.blank.imagecloud.models.entity.Space;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 空间主表数据访问接口。
 * 容量扣减使用带条件的单条 UPDATE 原子完成，避免并发上传突破上限。
 */
@Mapper
public interface SpaceMapper extends BaseMapper<Space> {

    /**
     * 尝试占用空间容量：仅当已用容量小于上限时累加，允许最后一张图片略微超出上限。
     * 上限为 -1 表示不限，此时不做容量校验。
     *
     * @param spaceId 空间 ID
     * @param bytes 本次图片原图字节数
     * @return 影响行数，0 表示容量不足或空间不可用
     */
    int tryConsumeCapacity(@Param("spaceId") Long spaceId, @Param("bytes") long bytes);

    /**
     * 释放空间容量：图片删除后扣减已用容量与图片张数，数值不会小于零。
     *
     * @param spaceId 空间 ID
     * @param bytes 被删除图片的原图字节数
     * @return 影响行数
     */
    int releaseCapacity(@Param("spaceId") Long spaceId, @Param("bytes") long bytes);

    /**
     * 替换图片后的容量差额校验：仅当替换后不超过上限时才累加正差额。
     *
     * @param spaceId 空间 ID
     * @param delta 正差额字节数
     * @return 影响行数，0 表示替换后超出上限
     */
    int tryExpandUsedBytes(@Param("spaceId") Long spaceId, @Param("delta") long delta);

    /**
     * 替换为更小的图片时扣减容量差额，数值不会小于零。
     *
     * @param spaceId 空间 ID
     * @param delta 扣减字节数，必须为正数
     * @return 影响行数
     */
    int shrinkUsedBytes(@Param("spaceId") Long spaceId, @Param("delta") long delta);

    /**
     * 按图片表重新计算单个空间的已用容量与图片张数，用于每日对账修复漂移。
     *
     * @param spaceId 空间 ID
     * @return 影响行数
     */
    int recomputeUsage(@Param("spaceId") Long spaceId);

    /**
     * 按图片表重新计算全部空间的已用容量与图片张数。
     *
     * @return 影响行数
     */
    int recomputeAllUsage();

    /**
     * 查询当前用户可访问的空间：自己的个人与团队空间，以及被邀请加入的团队空间。
     * 个人空间排在最前，其余按创建时间倒序。
     *
     * @param userId 当前登录用户 ID
     * @return 带所有者昵称、当前角色与成员数的空间行
     */
    List<SpaceRow> selectAccessibleSpaces(@Param("userId") Long userId);

    /**
     * 管理员按条件分页查询空间，联表带出所有者账号与昵称。
     *
     * @param page MyBatis-Plus 分页参数，插件自动生成 count 与 LIMIT
     * @param query 筛选条件与分页参数
     * @return 空间分页行
     */
    Page<AdminSpaceRow> selectAdminSpacePage(Page<AdminSpaceRow> page,
                                             @Param("query") AdminSpaceQueryRequest query);

    /**
     * 统计全平台未删除空间总数与已用容量之和。
     *
     * @return 空间概览聚合行
     */
    AdminSpaceOverviewRow selectAdminAnalyticsOverview();

    /**
     * 统计未删除空间的类型分布。
     *
     * @return 空间类型分布行
     */
    List<AnalyticsDistributionRow> selectAdminSpaceTypeDistribution();

    /**
     * 统计空间规模、容量利用与空置、接近上限数量。
     *
     * @return 空间统计聚合行
     */
    AdminSpaceStatsRow selectAdminSpaceStats();

    /**
     * 按日统计新建空间数量。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 按日期升序排列的趋势行，缺失日期由服务层补零
     */
    List<AdminSpaceTrendRow> selectAdminSpaceTrend(@Param("start") LocalDateTime start);

    /**
     * 按已用容量倒序查询空间排行。
     *
     * @param limit 返回数量上限
     * @return 空间排行行
     */
    List<AdminSpaceRankRow> selectAdminSpaceRank(@Param("limit") int limit);
}
