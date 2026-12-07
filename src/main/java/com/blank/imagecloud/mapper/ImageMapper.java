package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.dto.image.UploaderThumbnailRow;
import com.blank.imagecloud.models.dto.other.ImageColorRow;
import com.blank.imagecloud.models.dto.other.ViewCountDelta;
import com.blank.imagecloud.models.entity.Image;
import org.apache.ibatis.annotations.Param;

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
}
