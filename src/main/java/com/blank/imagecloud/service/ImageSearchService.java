package com.blank.imagecloud.service;

import com.blank.imagecloud.models.dto.image.ImageSearchRequest;
import com.blank.imagecloud.models.dto.other.search.ImageSearchHits;
import com.blank.imagecloud.models.entity.Image;

import java.util.List;

/**
 * 图片检索服务，负责 ES 索引维护、相关图片候选检索与公共图库关键词检索。
 *
 * <p>索引只收录审核通过的图片，且仅作为候选筛选器，展示数据仍以 MySQL 为准。</p>
 */
public interface ImageSearchService {

    /**
     * 按标签、分类、名称、说明的相关程度检索相关图片候选 ID。
     *
     * @param source 作为检索基准的图片
     * @return 按相关度倒序排列的候选图片 ID，最多 {@code ImageConstant.RELATED_CANDIDATE_SIZE} 条；
     *         ES 不可用时返回空集合，由调用方回落到 MySQL
     */
    List<Long> findRelatedImageIds(Image source);

    /**
     * 按用户输入的关键词检索公共图库候选图片。
     *
     * <p>关键词在标签、分类、名称与说明间按权重召回，分类、标签、格式、VIP 筛选与创建时间范围作为过滤条件；
     * 索引只收录审核通过的图片，展示数据仍需调用方从 MySQL 回填。</p>
     *
     * @param request 已校验的查询条件，必须包含非空关键词
     * @return 命中 ID 与总数；ES 未启用、检索异常或页码超出结果窗口时返回 null，由调用方回落 MySQL
     */
    ImageSearchHits searchImageIds(ImageSearchRequest request);

    /**
     * 投递图片索引同步消息，数据库写入成功后调用。
     *
     * @param imageId 发生变更的图片 ID
     */
    void publishIndexSync(Long imageId);

    /**
     * 按图片 ID 重新同步索引，消费端调用。
     *
     * @param imageId 发生变更的图片 ID
     */
    void syncDocument(Long imageId);

    /**
     * 确保索引存在，应用启动后执行。
     */
    void initializeIndex();

    /**
     * 全量重建索引，用于修复消息丢失造成的长期漂移。
     */
    void rebuildIndex();
}
