package com.blank.imagecloud.service;

import com.blank.imagecloud.models.vo.analytics.UserAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminAnalyticsOverviewVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminGalleryAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminSpaceAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUploadAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUserAnalyticsVo;

/**
 * 提供数据看板统计能力，包含个人维度与管理端全局维度的只读聚合。
 */
public interface AnalyticsService {

    /**
     * 汇总指定用户的图片数据看板，概览与分布统计本人全部未删除图片，趋势仅覆盖指定区间。
     *
     * @param userId 当前登录用户 ID
     * @param days 趋势统计天数，取值 1 到 365
     * @return 个人数据看板
     */
    UserAnalyticsVo getUserAnalytics(Long userId, int days);

    /**
     * 汇总管理端全局概览，覆盖用户、图片、公共图库、空间、收藏与 AI 使用。
     *
     * @param days 趋势统计天数，取值 1 到 365
     * @param refresh 为 true 时跳过读缓存，强制重新计算
     * @return 管理端全局概览
     */
    AdminAnalyticsOverviewVo getAdminAnalyticsOverview(int days, boolean refresh);

    /**
     * 汇总管理端公共图库统计，覆盖规模、审核、趋势、构成与榜单。
     *
     * @param days 趋势统计天数，取值 1 到 365
     * @param refresh 为 true 时跳过读缓存，强制重新计算
     * @return 管理端公共图库统计
     */
    AdminGalleryAnalyticsVo getAdminGalleryAnalytics(int days, boolean refresh);

    /**
     * 汇总管理端空间统计，覆盖规模、容量利用率、增长趋势与用量排行。
     *
     * @param days 趋势统计天数，取值 1 到 365
     * @param refresh 为 true 时跳过读缓存，强制重新计算
     * @return 管理端空间统计
     */
    AdminSpaceAnalyticsVo getAdminSpaceAnalytics(int days, boolean refresh);

    /**
     * 汇总管理端用户统计，覆盖规模、角色状态、增长趋势与上传集中度。
     *
     * @param days 趋势统计天数，取值 1 到 365
     * @param refresh 为 true 时跳过读缓存，强制重新计算
     * @return 管理端用户统计
     */
    AdminUserAnalyticsVo getAdminUserAnalytics(int days, boolean refresh);

    /**
     * 汇总管理端上传行为统计，覆盖趋势、时段、来源、格式与大小。
     *
     * @param days 趋势统计天数，取值 1 到 365
     * @param refresh 为 true 时跳过读缓存，强制重新计算
     * @return 管理端上传行为统计
     */
    AdminUploadAnalyticsVo getAdminUploadAnalytics(int days, boolean refresh);
}
