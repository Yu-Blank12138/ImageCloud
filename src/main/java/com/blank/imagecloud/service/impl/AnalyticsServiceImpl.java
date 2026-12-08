package com.blank.imagecloud.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.AiEditQuotaMapper;
import com.blank.imagecloud.mapper.AiEditTaskMapper;
import com.blank.imagecloud.mapper.ImageFavoriteMapper;
import com.blank.imagecloud.mapper.ImageMapper;
import com.blank.imagecloud.mapper.SpaceMapper;
import com.blank.imagecloud.mapper.UserAccountMapper;
import com.blank.imagecloud.models.dto.other.analytics.AdminAnalyticsOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminGalleryOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminGalleryTrendRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceRankRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceStatsRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminSpaceTrendRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminUploadSummaryRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminUploaderRankRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminUserOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminUserTrendRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsBucketRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsDistributionRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsImageRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsTrendRow;
import com.blank.imagecloud.models.dto.other.analytics.UserAnalyticsOverviewRow;
import com.blank.imagecloud.models.entity.AiEditTask;
import com.blank.imagecloud.models.vo.analytics.AnalyticsDistributionVo;
import com.blank.imagecloud.models.vo.analytics.AnalyticsTrendPointVo;
import com.blank.imagecloud.models.vo.analytics.UserAnalyticsImageVo;
import com.blank.imagecloud.models.vo.analytics.UserAnalyticsOverviewVo;
import com.blank.imagecloud.models.vo.analytics.UserAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminAnalyticsOverviewVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminAnalyticsTrendPointVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminGalleryAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminGalleryImageVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminGalleryTrendPointVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminSpaceAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminSpaceRankVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminSpaceTrendPointVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUploadAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUploaderRankVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUserAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUserTrendPointVo;
import com.blank.imagecloud.service.AnalyticsService;
import com.blank.imagecloud.utils.CosUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 实现个人数据看板的只读聚合，所有统计直接读取现有业务表，不维护额外快照。
 * 结果按用户与统计区间缓存三分钟，避免高并发下重复执行整组聚合查询。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalyticsServiceImpl implements AnalyticsService {

    /** 趋势统计允许的最小天数。 */
    private static final int MIN_DAYS = 1;

    /** 趋势统计允许的最大天数。 */
    private static final int MAX_DAYS = 365;

    /** 收藏榜返回条数上限。 */
    private static final int FAVORITE_TOP_LIMIT = 8;

    /** 最近上传列表返回条数上限。 */
    private static final int RECENT_LIMIT = 6;

    /** 管理端排行榜返回条数上限。 */
    private static final int ADMIN_RANK_LIMIT = 8;

    /** 小时桶数量。 */
    private static final int HOUR_BUCKETS = 24;

    /** 星期桶数量。 */
    private static final int WEEKDAY_BUCKETS = 7;

    /** 文件大小区间的固定展示顺序，与聚合 SQL 的标签一致。 */
    private static final List<String> SIZE_BUCKET_ORDER = List.of("小于 1 MB", "1-5 MB", "5-10 MB", "10 MB 及以上");

    /** 趋势日期输出格式。 */
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;

    /** 个人分析缓存 key 前缀，带结构版本号便于后续契约变更时整体失效。 */
    private static final String USER_CACHE_KEY_PREFIX = "imagecloud:analytics:user:v1:";

    /** 管理端概览缓存 key 前缀，全局共享同一份结果。 */
    private static final String ADMIN_CACHE_KEY_PREFIX = "imagecloud:analytics:admin:v1:overview:";

    /** 管理端公共图库缓存 key 前缀。 */
    private static final String ADMIN_GALLERY_CACHE_KEY_PREFIX = "imagecloud:analytics:admin:v1:gallery:";

    /** 管理端空间统计缓存 key 前缀。 */
    private static final String ADMIN_SPACE_CACHE_KEY_PREFIX = "imagecloud:analytics:admin:v1:spaces:";

    /** 管理端用户统计缓存 key 前缀。 */
    private static final String ADMIN_USER_CACHE_KEY_PREFIX = "imagecloud:analytics:admin:v1:users:";

    /** 管理端上传行为缓存 key 前缀。 */
    private static final String ADMIN_UPLOAD_CACHE_KEY_PREFIX = "imagecloud:analytics:admin:v1:uploads:";

    /** 个人分析缓存有效期，数据变化最多滞后三分钟，换取高并发下的数据库保护。 */
    private static final Duration USER_CACHE_TTL = Duration.ofMinutes(3);

    /** 管理端概览缓存有效期，全局统计允许十分钟延迟以降低全表聚合压力。 */
    private static final Duration ADMIN_CACHE_TTL = Duration.ofMinutes(10);

    private final ImageMapper imageMapper;
    private final ImageFavoriteMapper imageFavoriteMapper;
    private final SpaceMapper spaceMapper;
    private final UserAccountMapper userAccountMapper;
    private final AiEditTaskMapper aiEditTaskMapper;
    private final AiEditQuotaMapper aiEditQuotaMapper;
    private final CosUtil cosUtil;
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * {@inheritDoc}
     */
    @Override
    public UserAnalyticsVo getUserAnalytics(Long userId, int days) {
        ThrowUtils.throwIf(days < MIN_DAYS || days > MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "统计区间需在 1 到 365 天之间");
        String cacheKey = USER_CACHE_KEY_PREFIX + userId + ":" + days;
        UserAnalyticsVo cached = readCache(cacheKey, UserAnalyticsVo.class);
        if (cached != null) {
            return cached;
        }
        UserAnalyticsVo result = computeUserAnalytics(userId, days);
        writeCache(cacheKey, result, USER_CACHE_TTL);
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public AdminAnalyticsOverviewVo getAdminAnalyticsOverview(int days, boolean refresh) {
        ThrowUtils.throwIf(days < MIN_DAYS || days > MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "统计区间需在 1 到 365 天之间");
        String cacheKey = ADMIN_CACHE_KEY_PREFIX + days;
        if (!refresh) {
            AdminAnalyticsOverviewVo cached = readCache(cacheKey, AdminAnalyticsOverviewVo.class);
            if (cached != null) {
                return cached;
            }
        }
        AdminAnalyticsOverviewVo result = computeAdminOverview(days);
        writeCache(cacheKey, result, ADMIN_CACHE_TTL);
        return result;
    }

    /**
     * 执行管理端概览的全局聚合查询，仅在缓存未命中或强制刷新时调用。
     *
     * @param days 趋势统计天数
     * @return 管理端全局概览
     */
    private AdminAnalyticsOverviewVo computeAdminOverview(int days) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(days - 1L);
        LocalDateTime start = startDate.atStartOfDay();
        AdminAnalyticsOverviewRow imageRow = imageMapper.selectAdminAnalyticsOverview();
        AdminSpaceOverviewRow spaceRow = spaceMapper.selectAdminAnalyticsOverview();
        AdminUserOverviewRow userRow = userAccountMapper.selectAdminAnalyticsOverview(start);
        long galleryImages = longValue(imageRow == null ? null : imageRow.getGalleryImages());
        long pendingCount = longValue(imageRow == null ? null : imageRow.getPendingCount());
        long rejectedCount = longValue(imageRow == null ? null : imageRow.getRejectedCount());
        long galleryBytes = longValue(imageRow == null ? null : imageRow.getGalleryBytes());
        long spaceUsedBytes = longValue(spaceRow == null ? null : spaceRow.getUsedBytes());
        AdminAnalyticsOverviewVo vo = new AdminAnalyticsOverviewVo();
        vo.setUserTotal(longValue(userRow == null ? null : userRow.getUserTotal()));
        vo.setNewUsers(longValue(userRow == null ? null : userRow.getNewUsers()));
        vo.setActiveUploaders(imageMapper.countAdminActiveUploaders(start));
        vo.setImageTotal(longValue(imageRow == null ? null : imageRow.getTotalImages()));
        vo.setGalleryImageTotal(galleryImages);
        vo.setSpaceTotal(longValue(spaceRow == null ? null : spaceRow.getSpaceTotal()));
        vo.setGalleryBytes(galleryBytes);
        vo.setSpaceUsedBytes(spaceUsedBytes);
        vo.setStorageBytes(galleryBytes + spaceUsedBytes);
        vo.setPendingAuditCount(pendingCount);
        vo.setRejectedCount(rejectedCount);
        // 尚无已审核图片时通过率无意义，返回空值由前端展示占位。
        vo.setApprovalRate(galleryImages + rejectedCount == 0 ? null
                : (int) Math.round(galleryImages * 100.0 / (galleryImages + rejectedCount)));
        vo.setFavoriteTotal(imageFavoriteMapper.countAdminGalleryFavorites());
        LocalDateTime monthStart = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        vo.setAiTaskCount(aiEditTaskMapper.selectCount(Wrappers.<AiEditTask>lambdaQuery()
                .ge(AiEditTask::getCreatedAt, monthStart)));
        vo.setTrend(buildAdminTrend(startDate, today));
        vo.setAuditStatuses(buildAuditDistribution(pendingCount, galleryImages, rejectedCount));
        vo.setSpaceTypes(toDistribution(spaceMapper.selectAdminSpaceTypeDistribution()));
        vo.setUserRoles(toDistribution(userAccountMapper.selectAdminRoleDistribution()));
        // 与项目时间精度保持一致，缓存往返时不会被截断到毫秒。
        vo.setGeneratedAt(LocalDateTime.now().withNano(0));
        return vo;
    }

    /**
     * 合并全平台每日上传与新增用户趋势，缺失日期补零。
     *
     * @param startDate 统计起始日期，包含当天
     * @param endDate 统计结束日期，包含当天
     * @return 连续日期的管理端趋势点
     */
    private List<AdminAnalyticsTrendPointVo> buildAdminTrend(LocalDate startDate, LocalDate endDate) {
        Map<LocalDate, AnalyticsTrendRow> uploads = imageMapper
                .selectAdminUploadTrend(startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AnalyticsTrendRow::getStatDate, Function.identity()));
        Map<LocalDate, AdminUserTrendRow> users = userAccountMapper
                .selectAdminUserTrend(startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AdminUserTrendRow::getStatDate, Function.identity()));
        List<AdminAnalyticsTrendPointVo> points = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            AnalyticsTrendRow upload = uploads.get(date);
            AdminUserTrendRow user = users.get(date);
            AdminAnalyticsTrendPointVo point = new AdminAnalyticsTrendPointVo();
            point.setDate(date.format(DATE_FORMAT));
            point.setUploadCount(upload == null ? 0L : longValue(upload.getUploadCount()));
            point.setUploadBytes(upload == null ? 0L : longValue(upload.getUploadBytes()));
            point.setNewUserCount(user == null ? 0L : longValue(user.getUserCount()));
            points.add(point);
        }
        return points;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public AdminGalleryAnalyticsVo getAdminGalleryAnalytics(int days, boolean refresh) {
        ThrowUtils.throwIf(days < MIN_DAYS || days > MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "统计区间需在 1 到 365 天之间");
        String cacheKey = ADMIN_GALLERY_CACHE_KEY_PREFIX + days;
        if (!refresh) {
            AdminGalleryAnalyticsVo cached = readCache(cacheKey, AdminGalleryAnalyticsVo.class);
            if (cached != null) {
                return cached;
            }
        }
        AdminGalleryAnalyticsVo result = computeAdminGallery(days);
        writeCache(cacheKey, result, ADMIN_CACHE_TTL);
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public AdminSpaceAnalyticsVo getAdminSpaceAnalytics(int days, boolean refresh) {
        ThrowUtils.throwIf(days < MIN_DAYS || days > MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "统计区间需在 1 到 365 天之间");
        String cacheKey = ADMIN_SPACE_CACHE_KEY_PREFIX + days;
        if (!refresh) {
            AdminSpaceAnalyticsVo cached = readCache(cacheKey, AdminSpaceAnalyticsVo.class);
            if (cached != null) {
                return cached;
            }
        }
        AdminSpaceAnalyticsVo result = computeAdminSpace(days);
        writeCache(cacheKey, result, ADMIN_CACHE_TTL);
        return result;
    }

    /**
     * 执行管理端公共图库的聚合查询，仅在缓存未命中或强制刷新时调用。
     *
     * @param days 趋势统计天数
     * @return 公共图库统计
     */
    private AdminGalleryAnalyticsVo computeAdminGallery(int days) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(days - 1L);
        LocalDateTime start = startDate.atStartOfDay();
        AdminGalleryOverviewRow row = imageMapper.selectAdminGalleryOverview();
        long approved = longValue(row == null ? null : row.getApprovedCount());
        long pending = longValue(row == null ? null : row.getPendingCount());
        long rejected = longValue(row == null ? null : row.getRejectedCount());
        AdminGalleryAnalyticsVo vo = new AdminGalleryAnalyticsVo();
        vo.setImageTotal(longValue(row == null ? null : row.getImageTotal()));
        vo.setGalleryBytes(longValue(row == null ? null : row.getGalleryBytes()));
        vo.setApprovedCount(approved);
        vo.setPendingCount(pending);
        vo.setRejectedCount(rejected);
        // 尚无已审核图片时通过率无意义，返回空值由前端展示占位。
        vo.setApprovalRate(approved + rejected == 0 ? null
                : (int) Math.round(approved * 100.0 / (approved + rejected)));
        Double averageAuditSeconds = row == null ? null : row.getAverageAuditSeconds();
        vo.setAverageAuditSeconds(averageAuditSeconds == null ? null : Math.round(averageAuditSeconds));
        vo.setFavoriteTotal(imageFavoriteMapper.countAdminGalleryFavorites());
        vo.setTrend(buildAdminGalleryTrend(startDate, today));
        vo.setCategories(toDistribution(imageMapper.selectAdminGalleryCategoryDistribution()));
        vo.setFormats(toDistribution(imageMapper.selectAdminGalleryFormatDistribution()));
        vo.setFavoriteTop(buildGalleryImages(imageFavoriteMapper.selectAdminGalleryFavoriteTop(ADMIN_RANK_LIMIT)));
        vo.setUploaderTop(buildUploaderRank(imageMapper.selectAdminGalleryUploaderTop(start, ADMIN_RANK_LIMIT)));
        vo.setGeneratedAt(LocalDateTime.now().withNano(0));
        return vo;
    }

    /**
     * 合并公共图库每日新增与审核量，缺失日期补零。
     *
     * @param startDate 统计起始日期，包含当天
     * @param endDate 统计结束日期，包含当天
     * @return 连续日期的图库趋势点
     */
    private List<AdminGalleryTrendPointVo> buildAdminGalleryTrend(LocalDate startDate, LocalDate endDate) {
        Map<LocalDate, AdminGalleryTrendRow> uploads = imageMapper
                .selectAdminGalleryUploadTrend(startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AdminGalleryTrendRow::getStatDate, Function.identity()));
        Map<LocalDate, AdminGalleryTrendRow> audits = imageMapper
                .selectAdminGalleryAuditTrend(startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AdminGalleryTrendRow::getStatDate, Function.identity()));
        List<AdminGalleryTrendPointVo> points = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            AdminGalleryTrendRow upload = uploads.get(date);
            AdminGalleryTrendRow audit = audits.get(date);
            AdminGalleryTrendPointVo point = new AdminGalleryTrendPointVo();
            point.setDate(date.format(DATE_FORMAT));
            point.setUploadCount(upload == null ? 0L : longValue(upload.getUploadCount()));
            point.setUploadBytes(upload == null ? 0L : longValue(upload.getUploadBytes()));
            point.setAuditCount(audit == null ? 0L : longValue(audit.getAuditCount()));
            points.add(point);
        }
        return points;
    }

    /**
     * 把公共图库榜单图片行转换为卡片，并拼接长期访问地址。
     *
     * @param rows 数据库图片行
     * @return 图库榜单图片卡片
     */
    private List<AdminGalleryImageVo> buildGalleryImages(List<AnalyticsImageRow> rows) {
        List<AdminGalleryImageVo> items = new ArrayList<>(rows.size());
        for (AnalyticsImageRow row : rows) {
            AdminGalleryImageVo vo = new AdminGalleryImageVo();
            vo.setId(row.getId());
            vo.setName(row.getName());
            vo.setFavoriteCount(longValue(row.getFavoriteCount()));
            vo.setThumbnailUrl(StringUtils.hasText(row.getThumbnailObjectKey())
                    ? cosUtil.getObjectUrl(row.getThumbnailObjectKey())
                    : null);
            vo.setOriginalUrl(cosUtil.getObjectUrl(row.getOriginalObjectKey()));
            items.add(vo);
        }
        return items;
    }

    /**
     * 把上传者排行行转换为响应项。
     *
     * @param rows 数据库上传者排行行
     * @return 上传者排行
     */
    private List<AdminUploaderRankVo> buildUploaderRank(List<AdminUploaderRankRow> rows) {
        return buildUploaderRank(rows, 0L);
    }

    /**
     * 把上传者排行行转换为响应项，并按区间总上传量计算占比。
     *
     * @param rows 数据库上传者排行行
     * @param totalUploads 区间总上传量，为零时不计算占比
     * @return 上传者排行
     */
    private List<AdminUploaderRankVo> buildUploaderRank(List<AdminUploaderRankRow> rows, long totalUploads) {
        List<AdminUploaderRankVo> items = new ArrayList<>(rows.size());
        for (AdminUploaderRankRow row : rows) {
            long imageCount = longValue(row.getImageCount());
            AdminUploaderRankVo vo = new AdminUploaderRankVo();
            vo.setUserId(row.getUploaderId());
            vo.setDisplayName(row.getDisplayName());
            vo.setAccount(row.getAccount());
            vo.setImageCount(imageCount);
            vo.setSharePercent(totalUploads <= 0 ? null
                    : (int) Math.round(imageCount * 100.0 / totalUploads));
            items.add(vo);
        }
        return items;
    }

    /**
     * 执行管理端空间统计的聚合查询，仅在缓存未命中或强制刷新时调用。
     *
     * @param days 趋势统计天数
     * @return 空间统计
     */
    private AdminSpaceAnalyticsVo computeAdminSpace(int days) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(days - 1L);
        AdminSpaceStatsRow stats = spaceMapper.selectAdminSpaceStats();
        long capacityBytes = longValue(stats == null ? null : stats.getCapacityBytes());
        long limitedUsedBytes = longValue(stats == null ? null : stats.getLimitedUsedBytes());
        AdminSpaceAnalyticsVo vo = new AdminSpaceAnalyticsVo();
        vo.setSpaceTotal(longValue(stats == null ? null : stats.getSpaceTotal()));
        vo.setPersonalTotal(longValue(stats == null ? null : stats.getPersonalTotal()));
        vo.setTeamTotal(longValue(stats == null ? null : stats.getTeamTotal()));
        vo.setCapacityBytes(capacityBytes);
        vo.setUsedBytes(longValue(stats == null ? null : stats.getUsedBytes()));
        vo.setUnlimitedSpaceCount(longValue(stats == null ? null : stats.getUnlimitedCount()));
        vo.setEmptySpaceCount(longValue(stats == null ? null : stats.getEmptyCount()));
        vo.setNearLimitSpaceCount(longValue(stats == null ? null : stats.getNearLimitCount()));
        // 整体利用率只统计有限容量空间，无有限容量空间时返回空值。
        vo.setUtilizationRate(capacityBytes == 0 ? null
                : (int) Math.round(limitedUsedBytes * 100.0 / capacityBytes));
        vo.setTrend(buildAdminSpaceTrend(startDate, today));
        vo.setTopSpaces(buildSpaceRank(spaceMapper.selectAdminSpaceRank(ADMIN_RANK_LIMIT)));
        vo.setGeneratedAt(LocalDateTime.now().withNano(0));
        return vo;
    }

    /**
     * 构建空间每日新建趋势，缺失日期补零。
     *
     * @param startDate 统计起始日期，包含当天
     * @param endDate 统计结束日期，包含当天
     * @return 连续日期的空间趋势点
     */
    private List<AdminSpaceTrendPointVo> buildAdminSpaceTrend(LocalDate startDate, LocalDate endDate) {
        Map<LocalDate, AdminSpaceTrendRow> rows = spaceMapper
                .selectAdminSpaceTrend(startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AdminSpaceTrendRow::getStatDate, Function.identity()));
        List<AdminSpaceTrendPointVo> points = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            AdminSpaceTrendRow row = rows.get(date);
            AdminSpaceTrendPointVo point = new AdminSpaceTrendPointVo();
            point.setDate(date.format(DATE_FORMAT));
            point.setSpaceCount(row == null ? 0L : longValue(row.getSpaceCount()));
            points.add(point);
        }
        return points;
    }

    /**
     * 把空间排行行转换为响应项，并计算有限容量空间的使用率。
     *
     * @param rows 数据库空间排行行
     * @return 空间用量排行
     */
    private List<AdminSpaceRankVo> buildSpaceRank(List<AdminSpaceRankRow> rows) {
        List<AdminSpaceRankVo> items = new ArrayList<>(rows.size());
        for (AdminSpaceRankRow row : rows) {
            AdminSpaceRankVo vo = BeanUtil.copyProperties(row, AdminSpaceRankVo.class);
            long limit = longValue(row.getCapacityLimitBytes());
            vo.setUtilizationRate(limit <= 0 ? null
                    : (int) Math.round(longValue(row.getUsedBytes()) * 100.0 / limit));
            items.add(vo);
        }
        return items;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public AdminUserAnalyticsVo getAdminUserAnalytics(int days, boolean refresh) {
        ThrowUtils.throwIf(days < MIN_DAYS || days > MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "统计区间需在 1 到 365 天之间");
        String cacheKey = ADMIN_USER_CACHE_KEY_PREFIX + days;
        if (!refresh) {
            AdminUserAnalyticsVo cached = readCache(cacheKey, AdminUserAnalyticsVo.class);
            if (cached != null) {
                return cached;
            }
        }
        AdminUserAnalyticsVo result = computeAdminUser(days);
        writeCache(cacheKey, result, ADMIN_CACHE_TTL);
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public AdminUploadAnalyticsVo getAdminUploadAnalytics(int days, boolean refresh) {
        ThrowUtils.throwIf(days < MIN_DAYS || days > MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                "统计区间需在 1 到 365 天之间");
        String cacheKey = ADMIN_UPLOAD_CACHE_KEY_PREFIX + days;
        if (!refresh) {
            AdminUploadAnalyticsVo cached = readCache(cacheKey, AdminUploadAnalyticsVo.class);
            if (cached != null) {
                return cached;
            }
        }
        AdminUploadAnalyticsVo result = computeAdminUpload(days);
        writeCache(cacheKey, result, ADMIN_CACHE_TTL);
        return result;
    }

    /**
     * 执行管理端用户统计的聚合查询，仅在缓存未命中或强制刷新时调用。
     *
     * @param days 趋势统计天数
     * @return 用户统计
     */
    private AdminUserAnalyticsVo computeAdminUser(int days) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(days - 1L);
        LocalDateTime start = startDate.atStartOfDay();
        AdminUserOverviewRow userRow = userAccountMapper.selectAdminAnalyticsOverview(start);
        List<AnalyticsDistributionRow> roles = userAccountMapper.selectAdminRoleDistribution();
        List<AnalyticsDistributionRow> statuses = userAccountMapper.selectAdminUserStatusDistribution();
        AdminUserAnalyticsVo vo = new AdminUserAnalyticsVo();
        vo.setUserTotal(longValue(userRow == null ? null : userRow.getUserTotal()));
        vo.setNewUsers(longValue(userRow == null ? null : userRow.getNewUsers()));
        vo.setActiveUploaders(imageMapper.countAdminActiveUploaders(start));
        vo.setVipUserCount(distributionValue(roles, "VIP"));
        vo.setDisabledUserCount(distributionValue(statuses, "DISABLED"));
        vo.setRoleDistribution(toDistribution(roles));
        vo.setStatusDistribution(toDistribution(statuses));
        vo.setTrend(buildAdminUserTrend(startDate, today));
        long totalUploads = imageMapper.selectAdminUploadTrend(start).stream()
                .mapToLong(row -> longValue(row.getUploadCount())).sum();
        List<AdminUploaderRankRow> topRows = imageMapper.selectAdminUploaderTop(start, ADMIN_RANK_LIMIT);
        vo.setUploaderTop(buildUploaderRank(topRows, totalUploads));
        long topUploads = topRows.stream().mapToLong(row -> longValue(row.getImageCount())).sum();
        // 区间内无上传时集中度无意义，返回空值由前端展示占位。
        vo.setTopUploaderSharePercent(totalUploads == 0 ? null
                : (int) Math.round(topUploads * 100.0 / totalUploads));
        vo.setGeneratedAt(LocalDateTime.now().withNano(0));
        return vo;
    }

    /**
     * 构建用户每日新增趋势，缺失日期补零。
     *
     * @param startDate 统计起始日期，包含当天
     * @param endDate 统计结束日期，包含当天
     * @return 连续日期的用户趋势点
     */
    private List<AdminUserTrendPointVo> buildAdminUserTrend(LocalDate startDate, LocalDate endDate) {
        Map<LocalDate, AdminUserTrendRow> rows = userAccountMapper
                .selectAdminUserTrend(startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AdminUserTrendRow::getStatDate, Function.identity()));
        List<AdminUserTrendPointVo> points = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            AdminUserTrendRow row = rows.get(date);
            AdminUserTrendPointVo point = new AdminUserTrendPointVo();
            point.setDate(date.format(DATE_FORMAT));
            point.setNewUserCount(row == null ? 0L : longValue(row.getUserCount()));
            points.add(point);
        }
        return points;
    }

    /**
     * 从分布行中读取指定维度的数量，缺失时返回零。
     *
     * @param rows 分布行
     * @param name 维度名称
     * @return 对应数量
     */
    private long distributionValue(List<AnalyticsDistributionRow> rows, String name) {
        for (AnalyticsDistributionRow row : rows) {
            if (name.equals(row.getItemName())) {
                return longValue(row.getItemValue());
            }
        }
        return 0L;
    }

    /**
     * 执行管理端上传行为的聚合查询，仅在缓存未命中或强制刷新时调用。
     *
     * @param days 趋势统计天数
     * @return 上传行为统计
     */
    private AdminUploadAnalyticsVo computeAdminUpload(int days) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(days - 1L);
        LocalDateTime start = startDate.atStartOfDay();
        AdminUploadSummaryRow summary = imageMapper.selectAdminUploadSummary(start);
        long uploadCount = longValue(summary == null ? null : summary.getUploadCount());
        long uploadBytes = longValue(summary == null ? null : summary.getUploadBytes());
        Double averageWidth = summary == null ? null : summary.getAverageWidth();
        Double averageHeight = summary == null ? null : summary.getAverageHeight();
        AdminUploadAnalyticsVo vo = new AdminUploadAnalyticsVo();
        vo.setUploadCount(uploadCount);
        vo.setUploadBytes(uploadBytes);
        vo.setAverageFileSizeBytes(uploadCount == 0 ? 0L : uploadBytes / uploadCount);
        vo.setAverageWidth(averageWidth == null ? null : Math.round(averageWidth));
        vo.setAverageHeight(averageHeight == null ? null : Math.round(averageHeight));
        vo.setTrend(buildAdminUploadTrend(startDate, today));
        vo.setHourlyCounts(toFixedBuckets(imageMapper.selectAdminHourDistribution(start), HOUR_BUCKETS));
        vo.setWeekdayCounts(toFixedBuckets(imageMapper.selectAdminWeekdayDistribution(start), WEEKDAY_BUCKETS));
        vo.setSources(toDistribution(imageMapper.selectAdminSourceDistribution(start)));
        vo.setFormats(toDistribution(imageMapper.selectAdminFormatDistribution(start)));
        vo.setSizeBuckets(buildSizeDistribution(imageMapper.selectAdminSizeDistribution(start)));
        vo.setGeneratedAt(LocalDateTime.now().withNano(0));
        return vo;
    }

    /**
     * 构建全平台每日上传趋势，缺失日期补零。
     *
     * @param startDate 统计起始日期，包含当天
     * @param endDate 统计结束日期，包含当天
     * @return 连续日期的上传趋势点
     */
    private List<AnalyticsTrendPointVo> buildAdminUploadTrend(LocalDate startDate, LocalDate endDate) {
        Map<LocalDate, AnalyticsTrendRow> rows = imageMapper
                .selectAdminUploadTrend(startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AnalyticsTrendRow::getStatDate, Function.identity()));
        List<AnalyticsTrendPointVo> points = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            AnalyticsTrendRow row = rows.get(date);
            AnalyticsTrendPointVo point = new AnalyticsTrendPointVo();
            point.setDate(date.format(DATE_FORMAT));
            point.setUploadCount(row == null ? 0L : longValue(row.getUploadCount()));
            point.setUploadBytes(row == null ? 0L : longValue(row.getUploadBytes()));
            points.add(point);
        }
        return points;
    }

    /**
     * 执行个人分析的全部聚合查询，仅在缓存未命中时调用。
     *
     * @param userId 用户 ID
     * @param days 趋势统计天数
     * @return 个人数据看板
     */
    private UserAnalyticsVo computeUserAnalytics(Long userId, int days) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(days - 1L);
        UserAnalyticsVo vo = new UserAnalyticsVo();
        UserAnalyticsOverviewVo overview = buildOverview(userId);
        vo.setOverview(overview);
        vo.setTrend(buildTrend(userId, startDate, today));
        vo.setCategories(toDistribution(imageMapper.selectUserCategoryDistribution(userId)));
        vo.setFormats(toDistribution(imageMapper.selectUserFormatDistribution(userId)));
        vo.setAuditStatuses(buildAuditDistribution(overview.getPendingCount(),
                overview.getApprovedCount(), overview.getRejectedCount()));
        vo.setSources(buildSourceDistribution(overview));
        vo.setSizeBuckets(buildSizeDistribution(imageMapper.selectUserSizeDistribution(userId)));
        vo.setHourlyCounts(toFixedBuckets(imageMapper.selectUserHourDistribution(userId), HOUR_BUCKETS));
        vo.setWeekdayCounts(toFixedBuckets(imageMapper.selectUserWeekdayDistribution(userId), WEEKDAY_BUCKETS));
        vo.setFavoriteTop(buildImages(imageFavoriteMapper.selectUserFavoriteTop(userId, FAVORITE_TOP_LIMIT)));
        vo.setRecentImages(buildImages(imageMapper.selectUserRecentImages(userId, RECENT_LIMIT)));
        return vo;
    }

    /**
     * 读取个人分析缓存；Redis 不可用或反序列化失败时返回空，自动回退数据库。
     *
     * @param cacheKey 完整缓存 key
     * @return 缓存命中时的看板结果，未命中或异常时为空
     */
    private <T> T readCache(String cacheKey, Class<T> type) {
        try {
            String cached = stringRedisTemplate.opsForValue().get(cacheKey);
            if (!StringUtils.hasText(cached)) {
                return null;
            }
            return JSONUtil.toBean(cached, type);
        } catch (Exception exception) {
            log.warn("Failed to read analytics cache, fallback to database: key={}", cacheKey, exception);
            return null;
        }
    }

    /**
     * 写入个人分析缓存；写入失败只记录告警，不影响本次实时结果。
     *
     * @param cacheKey 完整缓存 key
     * @param value 个人数据看板
     */
    private void writeCache(String cacheKey, Object value, Duration ttl) {
        try {
            stringRedisTemplate.opsForValue().set(cacheKey, JSONUtil.toJsonStr(value), ttl);
        } catch (Exception exception) {
            log.warn("Failed to write analytics cache: key={}", cacheKey, exception);
        }
    }

    /**
     * 组装概览指标，并补充收藏总数与本月 AI 使用情况。
     *
     * @param userId 用户 ID
     * @return 概览指标
     */
    private UserAnalyticsOverviewVo buildOverview(Long userId) {
        UserAnalyticsOverviewRow row = imageMapper.selectUserAnalyticsOverview(userId);
        UserAnalyticsOverviewVo vo = new UserAnalyticsOverviewVo();
        long total = longValue(row == null ? null : row.getTotalImages());
        long approved = longValue(row == null ? null : row.getApprovedCount());
        long rejected = longValue(row == null ? null : row.getRejectedCount());
        long imported = longValue(row == null ? null : row.getImportedCount());
        vo.setTotalImages(total);
        vo.setGalleryImages(longValue(row == null ? null : row.getGalleryImages()));
        vo.setSpaceImages(longValue(row == null ? null : row.getSpaceImages()));
        vo.setTotalBytes(longValue(row == null ? null : row.getTotalBytes()));
        vo.setApprovedCount(approved);
        vo.setRejectedCount(rejected);
        vo.setPendingCount(longValue(row == null ? null : row.getPendingCount()));
        vo.setImportedCount(imported);
        // 尚无已审核图片时通过率无意义，返回空值由前端展示占位。
        vo.setApprovalRate(approved + rejected == 0 ? null
                : (int) Math.round(approved * 100.0 / (approved + rejected)));
        vo.setReceivedFavoriteCount(imageFavoriteMapper.countReceivedFavorites(userId));
        LocalDateTime monthStart = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        vo.setAiTaskCount(aiEditTaskMapper.selectCount(Wrappers.<AiEditTask>lambdaQuery()
                .eq(AiEditTask::getUserId, userId)
                .ge(AiEditTask::getCreatedAt, monthStart)));
        Integer usedPoints = aiEditQuotaMapper.selectUsedPoints(userId, YearMonth.now().toString());
        vo.setAiPointsUsed(usedPoints == null ? 0 : usedPoints);
        return vo;
    }

    /**
     * 构建按日上传趋势，数据库缺失的日期补零，保证前端折线图连续。
     *
     * @param userId 用户 ID
     * @param startDate 统计起始日期，包含当天
     * @param endDate 统计结束日期，包含当天
     * @return 连续日期的趋势点
     */
    private List<AnalyticsTrendPointVo> buildTrend(Long userId, LocalDate startDate, LocalDate endDate) {
        Map<LocalDate, AnalyticsTrendRow> rows = imageMapper
                .selectUserUploadTrend(userId, startDate.atStartOfDay()).stream()
                .collect(Collectors.toMap(AnalyticsTrendRow::getStatDate, Function.identity()));
        List<AnalyticsTrendPointVo> points = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            AnalyticsTrendRow row = rows.get(date);
            AnalyticsTrendPointVo point = new AnalyticsTrendPointVo();
            point.setDate(date.format(DATE_FORMAT));
            point.setUploadCount(row == null ? 0L : longValue(row.getUploadCount()));
            point.setUploadBytes(row == null ? 0L : longValue(row.getUploadBytes()));
            points.add(point);
        }
        return points;
    }

    /**
     * 由概览计数构建审核状态分布，保持待审核、已通过、未通过三段顺序。
     *
     * @param overview 概览指标
     * @return 审核状态分布
     */
    private List<AnalyticsDistributionVo> buildAuditDistribution(long pending, long approved, long rejected) {
        List<AnalyticsDistributionVo> items = new ArrayList<>(3);
        items.add(distribution("待审核", pending));
        items.add(distribution("已通过", approved));
        items.add(distribution("未通过", rejected));
        return items;
    }

    /**
     * 由概览计数构建上传来源分布，区分手动上传与管理员批量导入。
     *
     * @param overview 概览指标
     * @return 来源分布
     */
    private List<AnalyticsDistributionVo> buildSourceDistribution(UserAnalyticsOverviewVo overview) {
        long total = longValue(overview.getTotalImages());
        long imported = Math.min(total, longValue(overview.getImportedCount()));
        long manual = Math.max(0L, total - imported);
        List<AnalyticsDistributionVo> items = new ArrayList<>(2);
        items.add(distribution("手动上传", manual));
        items.add(distribution("批量导入", imported));
        return items;
    }

    /**
     * 按固定区间顺序构建文件大小分布，缺失区间补零。
     *
     * @param rows 数据库返回的大小区间分布
     * @return 固定四个区间的分布
     */
    private List<AnalyticsDistributionVo> buildSizeDistribution(List<AnalyticsDistributionRow> rows) {
        Map<String, Long> counts = rows.stream()
                .collect(Collectors.toMap(AnalyticsDistributionRow::getItemName,
                        row -> longValue(row.getItemValue()), (left, right) -> left));
        List<AnalyticsDistributionVo> items = new ArrayList<>(SIZE_BUCKET_ORDER.size());
        for (String bucket : SIZE_BUCKET_ORDER) {
            items.add(distribution(bucket, counts.getOrDefault(bucket, 0L)));
        }
        return items;
    }

    /**
     * 将数据库分布行转换为响应分布项。
     *
     * @param rows 数据库分布行
     * @return 响应分布项
     */
    private List<AnalyticsDistributionVo> toDistribution(List<AnalyticsDistributionRow> rows) {
        List<AnalyticsDistributionVo> items = new ArrayList<>(rows.size());
        for (AnalyticsDistributionRow row : rows) {
            items.add(distribution(row.getItemName(), longValue(row.getItemValue())));
        }
        return items;
    }

    /**
     * 把小时或星期分布填充为固定长度的计数列表，缺失桶补零。
     *
     * @param rows 数据库返回的桶分布
     * @param size 桶数量
     * @return 固定长度的计数列表
     */
    private List<Long> toFixedBuckets(List<AnalyticsBucketRow> rows, int size) {
        List<Long> counts = new ArrayList<>(Collections.nCopies(size, 0L));
        for (AnalyticsBucketRow row : rows) {
            Integer bucket = row.getBucket();
            if (bucket != null && bucket >= 0 && bucket < size) {
                counts.set(bucket, longValue(row.getItemValue()));
            }
        }
        return counts;
    }

    /**
     * 把数据库图片行转换为卡片，并拼接长期访问地址；缩略图缺失时前端回退原图。
     *
     * @param rows 数据库图片行
     * @return 数据看板图片卡片
     */
    private List<UserAnalyticsImageVo> buildImages(List<AnalyticsImageRow> rows) {
        List<UserAnalyticsImageVo> items = new ArrayList<>(rows.size());
        for (AnalyticsImageRow row : rows) {
            UserAnalyticsImageVo vo = BeanUtil.copyProperties(row, UserAnalyticsImageVo.class);
            vo.setThumbnailUrl(StringUtils.hasText(row.getThumbnailObjectKey())
                    ? cosUtil.getObjectUrl(row.getThumbnailObjectKey())
                    : null);
            vo.setOriginalUrl(cosUtil.getObjectUrl(row.getOriginalObjectKey()));
            items.add(vo);
        }
        return items;
    }

    /**
     * 构建单个分布项。
     *
     * @param name 维度名称
     * @param value 数量
     * @return 分布项
     */
    private AnalyticsDistributionVo distribution(String name, Long value) {
        AnalyticsDistributionVo item = new AnalyticsDistributionVo();
        item.setName(name);
        item.setValue(longValue(value));
        return item;
    }

    /**
     * 将包装类型计数转换为原始类型，空值按零处理。
     *
     * @param value 可空计数
     * @return 非空计数
     */
    private long longValue(Long value) {
        return value == null ? 0L : value;
    }
}
