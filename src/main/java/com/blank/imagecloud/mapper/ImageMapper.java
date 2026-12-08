package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.dto.image.UploaderThumbnailRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminAnalyticsOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminGalleryOverviewRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminGalleryTrendRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminUploadSummaryRow;
import com.blank.imagecloud.models.dto.other.analytics.AdminUploaderRankRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsBucketRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsDistributionRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsImageRow;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsTrendRow;
import com.blank.imagecloud.models.dto.other.image.ImageColorRow;
import com.blank.imagecloud.models.dto.other.analytics.UserAnalyticsOverviewRow;
import com.blank.imagecloud.models.dto.other.image.ViewCountDelta;
import com.blank.imagecloud.models.entity.Image;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/** 图片主表的数据访问接口，由项目的 Mapper 扫描配置注册。 */
public interface ImageMapper extends BaseMapper<Image> {

    /**
     * 按上传者分组，各取最新审核通过的若干张图片压缩图对象键。
     * SQL 定义在 mapper/ImageMapper.xml，使用窗口函数在数据库内完成每组限量。
     *
     * @param uploaderIds 图片上传者 ID 集合，不能为空
     * @param limitPerUser 每个上传者最多返回的图片数量
     * @return 按上传者、创建时间倒序截取后的行结果，仅包含上传者和压缩图对象键
     */
    List<UploaderThumbnailRow> selectLatestApprovedThumbnails(@Param("uploaderIds") Collection<Long> uploaderIds,
                                                              @Param("limitPerUser") int limitPerUser);

    /**
     * 批量累加图片浏览量，单条语句按图片 ID 分别累加不同增量。
     * SQL 定义在 mapper/ImageMapper.xml，数据库端原子自增，单条语句自动提交。
     * 逻辑删除的图片被 WHERE 条件跳过，视为增量已消费。
     *
     * @param deltas 图片 ID 与对应浏览量增量的列表，不能为空
     * @return 实际更新的行数
     */
    int batchIncreaseViewCount(@Param("deltas") List<ViewCountDelta> deltas);

    /**
     * 在 ES 不可用时按标签重叠返回相关图片 ID。
     * SQL 定义在 mapper/ImageMapper.xml，使用 JSON_CONTAINS 做标签精确匹配。
     *
     * @param excludeId 需要排除的源图片 ID
     * @param tags 源图片标签集合，不能为空
     * @param limit 返回数量
     * @return 按浏览量倒序排列的图片 ID
     */
    List<Long> selectRelatedIdsByTags(@Param("excludeId") Long excludeId,
                                      @Param("tags") Collection<String> tags,
                                      @Param("limit") int limit);

    /**
     * 查询空间内已建立颜色索引的图片 ID 与主色调，供主色筛选在内存中匹配与排序。
     * SQL 定义在 mapper/ImageMapper.xml，仅返回必要字段并限制候选数量。
     *
     * @param spaceId 目标空间 ID
     * @param limit 候选数量上限
     * @return 按图片 ID 倒序截取的候选行
     */
    List<ImageColorRow> selectSpaceColorCandidates(@Param("spaceId") Long spaceId, @Param("limit") int limit);

    /**
     * 统计指定用户全部未删除图片的概览指标，单次扫描完成计数与字节汇总。
     *
     * @param userId 用户 ID
     * @return 概览聚合行
     */
    UserAnalyticsOverviewRow selectUserAnalyticsOverview(@Param("userId") Long userId);

    /**
     * 按日统计指定用户在时间范围内的上传张数与字节数。
     *
     * @param userId 用户 ID
     * @param start 统计起始时间，包含该时刻
     * @return 按日期升序排列的趋势行，缺失日期由服务层补零
     */
    List<AnalyticsTrendRow> selectUserUploadTrend(@Param("userId") Long userId,
                                                  @Param("start") LocalDateTime start);

    /**
     * 统计指定用户图片的分类分布，展开 JSON 数组后按分类计数。
     *
     * @param userId 用户 ID
     * @return 按数量倒序排列的分类分布行
     */
    List<AnalyticsDistributionRow> selectUserCategoryDistribution(@Param("userId") Long userId);

    /**
     * 统计指定用户图片的格式分布。
     *
     * @param userId 用户 ID
     * @return 按数量倒序排列的格式分布行
     */
    List<AnalyticsDistributionRow> selectUserFormatDistribution(@Param("userId") Long userId);

    /**
     * 统计指定用户图片的文件大小区间分布。
     *
     * @param userId 用户 ID
     * @return 大小区间分布行，顺序由服务层固定
     */
    List<AnalyticsDistributionRow> selectUserSizeDistribution(@Param("userId") Long userId);

    /**
     * 统计指定用户图片在一天中各小时的上传数量。
     *
     * @param userId 用户 ID
     * @return 小时桶分布行，缺失小时由服务层补零
     */
    List<AnalyticsBucketRow> selectUserHourDistribution(@Param("userId") Long userId);

    /**
     * 统计指定用户图片在星期各天的上传数量。
     *
     * @param userId 用户 ID
     * @return 星期桶分布行，周一为 0，缺失星期由服务层补零
     */
    List<AnalyticsBucketRow> selectUserWeekdayDistribution(@Param("userId") Long userId);

    /**
     * 查询指定用户最近上传的图片，按创建时间倒序。
     *
     * @param userId 用户 ID
     * @param limit 返回数量上限
     * @return 最近上传的图片行
     */
    List<AnalyticsImageRow> selectUserRecentImages(@Param("userId") Long userId, @Param("limit") int limit);

    /**
     * 统计全平台图片、公共图库与审核状态概览，单次扫描完成全部计数与字节汇总。
     *
     * @return 管理端图片概览聚合行
     */
    AdminAnalyticsOverviewRow selectAdminAnalyticsOverview();

    /**
     * 统计指定时间范围内有上传行为的去重用户数。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 活跃上传用户数
     */
    long countAdminActiveUploaders(@Param("start") LocalDateTime start);

    /**
     * 按日统计全平台图片上传张数与字节数。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 按日期升序排列的趋势行，缺失日期由服务层补零
     */
    List<AnalyticsTrendRow> selectAdminUploadTrend(@Param("start") LocalDateTime start);

    /**
     * 统计公共图库规模、审核状态、存储与平均审核耗时。
     *
     * @return 公共图库概览聚合行
     */
    AdminGalleryOverviewRow selectAdminGalleryOverview();

    /**
     * 按日统计公共图库新增图片张数与字节数。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 按日期升序排列的趋势行，缺失日期由服务层补零
     */
    List<AdminGalleryTrendRow> selectAdminGalleryUploadTrend(@Param("start") LocalDateTime start);

    /**
     * 按审核时间统计公共图库每日审核完成数量。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 按日期升序排列的趋势行，缺失日期由服务层补零
     */
    List<AdminGalleryTrendRow> selectAdminGalleryAuditTrend(@Param("start") LocalDateTime start);

    /**
     * 统计公共图库图片的分类分布，展开 JSON 数组后按分类计数。
     *
     * @return 按数量倒序排列的分类分布行
     */
    List<AnalyticsDistributionRow> selectAdminGalleryCategoryDistribution();

    /**
     * 统计公共图库图片的格式分布。
     *
     * @return 按数量倒序排列的格式分布行
     */
    List<AnalyticsDistributionRow> selectAdminGalleryFormatDistribution();

    /**
     * 统计指定时间范围内公共图库上传最多的用户。
     *
     * @param start 统计起始时间，包含该时刻
     * @param limit 返回数量上限
     * @return 按上传数量倒序排列的上传者排行
     */
    List<AdminUploaderRankRow> selectAdminGalleryUploaderTop(@Param("start") LocalDateTime start,
                                                             @Param("limit") int limit);

    /**
     * 统计指定时间范围内全平台上传规模与平均尺寸。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 上传行为汇总行
     */
    AdminUploadSummaryRow selectAdminUploadSummary(@Param("start") LocalDateTime start);

    /**
     * 统计指定时间范围内全平台上传最多的用户。
     *
     * @param start 统计起始时间，包含该时刻
     * @param limit 返回数量上限
     * @return 按上传数量倒序排列的上传者排行
     */
    List<AdminUploaderRankRow> selectAdminUploaderTop(@Param("start") LocalDateTime start,
                                                      @Param("limit") int limit);

    /**
     * 统计全平台图片在一天中各小时的上传数量。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 小时桶分布行，缺失小时由服务层补零
     */
    List<AnalyticsBucketRow> selectAdminHourDistribution(@Param("start") LocalDateTime start);

    /**
     * 统计全平台图片在星期各天的上传数量。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 星期桶分布行，周一为 0，缺失星期由服务层补零
     */
    List<AnalyticsBucketRow> selectAdminWeekdayDistribution(@Param("start") LocalDateTime start);

    /**
     * 统计全平台图片的上传来源分布。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 手动上传与批量导入两项分布
     */
    List<AnalyticsDistributionRow> selectAdminSourceDistribution(@Param("start") LocalDateTime start);

    /**
     * 统计全平台图片的格式分布。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 按数量倒序排列的格式分布行
     */
    List<AnalyticsDistributionRow> selectAdminFormatDistribution(@Param("start") LocalDateTime start);

    /**
     * 统计全平台图片的文件大小区间分布。
     *
     * @param start 统计起始时间，包含该时刻
     * @return 大小区间分布行，顺序由服务层固定
     */
    List<AnalyticsDistributionRow> selectAdminSizeDistribution(@Param("start") LocalDateTime start);
}
