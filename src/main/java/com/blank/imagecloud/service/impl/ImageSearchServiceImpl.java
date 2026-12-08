package com.blank.imagecloud.service.impl;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.config.ImageSearchProperties;
import com.blank.imagecloud.config.RabbitMqConfig;
import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.mapper.ImageMapper;
import com.blank.imagecloud.models.dto.image.ImageSearchRequest;
import com.blank.imagecloud.models.dto.other.search.ImageSearchHits;
import com.blank.imagecloud.models.entity.Image;
import com.blank.imagecloud.service.ImageSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 图片检索服务实现。
 *
 * <p>索引只保存审核通过的图片；检索只返回候选 ID，最终展示数据仍由 ImageService 从 MySQL 回填。
 * ES 不可用时返回空集合，由调用方回落到 MySQL 标签查询。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImageSearchServiceImpl implements ImageSearchService {

    /** 索引 mapping 资源路径。 */
    private static final String MAPPING_LOCATION = "elasticsearch/imagecloud-image-mapping.json";

    /** 全量重建时每页读取的图片数量。 */
    private static final int REBUILD_PAGE_SIZE = 200;

    private final ElasticsearchClient elasticsearchClient;

    private final ImageMapper imageMapper;

    private final RabbitTemplate rabbitTemplate;

    private final StringRedisTemplate stringRedisTemplate;

    private final ImageSearchProperties properties;

    /**
     * 按标签、分类、名称、说明检索相关图片候选 ID，并优先读取缓存。
     *
     * <p>一次预取 {@code ImageConstant.RELATED_CANDIDATE_SIZE} 条候选并整体缓存，分页只在候选列表上切片，
     * 保证同一缓存周期内各页顺序稳定。</p>
     *
     * @param source 作为检索基准的图片
     * @return 按相关度倒序排列的候选图片 ID；ES 不可用时返回空集合
     */
    @Override
    public List<Long> findRelatedImageIds(Image source) {
        if (!properties.isEnabled() || source == null || source.getId() == null) {
            return List.of();
        }
        List<Long> cached = readCache(source.getId());
        if (cached != null) {
            return cached;
        }
        try {
            List<Long> ids = searchRelated(source);
            writeCache(source.getId(), ids);
            return ids;
        } catch (Exception e) {
            log.warn("Elasticsearch related search failed, falling back to MySQL: imageId={}", source.getId(), e);
            return List.of();
        }
    }

    /**
     * 按关键词检索公共图库候选图片，并读取 ES 统计的命中总数。
     *
     * <p>超出结果窗口的深分页不在 ES 侧执行，直接返回 null 交给 MySQL 处理，避免 from + size 超过上限。</p>
     *
     * @param request 已校验的查询条件，必须包含非空关键词
     * @return 命中 ID 与总数；ES 未启用、检索异常或页码超出窗口时返回 null
     */
    @Override
    public ImageSearchHits searchImageIds(ImageSearchRequest request) {
        if (!properties.isEnabled() || request == null || !StringUtils.hasText(request.getKeyword())) {
            return null;
        }
        long from = (long) (request.getPage() - 1) * request.getPageSize();
        if (from >= ImageConstant.SEARCH_RESULT_WINDOW_MAX) {
            return null;
        }
        int size = (int) Math.min(request.getPageSize(), ImageConstant.SEARCH_RESULT_WINDOW_MAX - from);
        try {
            return searchByKeyword(request, (int) from, size);
        } catch (Exception e) {
            // 索引或分词插件异常时降级为 MySQL 模糊查询，搜索接口本身不回显错误。
            log.warn("Elasticsearch keyword search failed, falling back to MySQL: keyword={}",
                    request.getKeyword(), e);
            return null;
        }
    }

    /**
     * 投递图片索引同步消息，数据库写入成功后调用。
     *
     * @param imageId 发生变更的图片 ID
     */
    @Override
    public void publishIndexSync(Long imageId) {
        if (!properties.isEnabled() || imageId == null) {
            return;
        }
        try {
            CorrelationData correlationData = new CorrelationData(String.valueOf(imageId));
            rabbitTemplate.convertAndSend(
                    RabbitMqConfig.IMAGE_EXCHANGE,
                    RabbitMqConfig.IMAGE_SYNC_ROUTING_KEY,
                    imageId,
                    correlationData);
            correlationData.getFuture().whenComplete((confirm, error) -> {
                if (error != null) {
                    log.error("Failed to publish image index sync: imageId={}", imageId, error);
                } else if (confirm != null && !confirm.isAck()) {
                    log.error("Image index sync message was rejected: imageId={}, reason={}",
                            imageId, confirm.getReason());
                }
            });
        } catch (Exception e) {
            // 索引属于派生数据，投递失败不影响业务写入，由每日全量重建兜底。
            log.warn("Failed to publish image index sync, waiting for the daily rebuild: imageId={}", imageId, e);
        }
    }

    /**
     * 按图片 ID 重新同步索引，审核通过时写入文档，否则删除文档。
     *
     * @param imageId 发生变更的图片 ID
     */
    @Override
    public void syncDocument(Long imageId) {
        if (!properties.isEnabled() || imageId == null) {
            return;
        }
        Image image = imageMapper.selectById(imageId);
        // 空间图片默认私有，不进入公共检索索引；审核未通过或空间图片一律删除文档。
        boolean approved = image != null
                && image.getSpaceId() == null
                && Objects.equals(image.getAuditStatus(), ImageConstant.AUDIT_STATUS_APPROVED);
        if (!approved) {
            deleteDocument(imageId);
            log.info("Image search document removed: imageId={}", imageId);
            return;
        }
        try {
            Map<String, Object> document = toDocument(image);
            elasticsearchClient.index(request -> request
                    .index(properties.getIndexName())
                    .id(String.valueOf(imageId))
                    .document(document));
            log.info("Image search document synced: imageId={}", imageId);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to index image document: " + imageId, e);
        }
    }

    /**
     * 应用启动完成后确保索引存在，初始化失败不阻塞应用启动。
     */
    @Override
    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndex() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            boolean exists = elasticsearchClient.indices()
                    .exists(request -> request.index(properties.getIndexName()))
                    .value();
            if (!exists) {
                createIndex();
                log.info("Image search index created: {}", properties.getIndexName());
            }
        } catch (Exception e) {
            log.warn("Failed to initialize image search index, related images will fall back to MySQL", e);
        }
    }

    /**
     * 全量重建索引，先删除旧索引再按页写入审核通过的图片。
     */
    @Override
    public void rebuildIndex() {
        if (!properties.isEnabled()) {
            return;
        }
        String indexName = properties.getIndexName();
        try {
            boolean exists = elasticsearchClient.indices()
                    .exists(request -> request.index(indexName))
                    .value();
            if (exists) {
                elasticsearchClient.indices().delete(request -> request.index(indexName));
            }
            createIndex();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to recreate image search index", e);
        }

        long pageNumber = 1;
        long total = 0;
        while (true) {
            Page<Image> page = imageMapper.selectPage(
                    new Page<>(pageNumber, REBUILD_PAGE_SIZE, false),
                    Wrappers.<Image>lambdaQuery()
                            .isNull(Image::getSpaceId)
                            .eq(Image::getAuditStatus, ImageConstant.AUDIT_STATUS_APPROVED)
                            .orderByAsc(Image::getId));
            List<Image> records = page.getRecords();
            if (records.isEmpty()) {
                break;
            }
            bulkIndex(records);
            total += records.size();
            if (records.size() < REBUILD_PAGE_SIZE) {
                break;
            }
            pageNumber++;
        }
        log.info("Image search index rebuilt: index={}, documents={}", indexName, total);
    }

    /**
     * 执行 ES 检索，返回按得分倒序的候选图片 ID。
     *
     * @param source 检索基准图片
     * @return 候选图片 ID，最多 {@code ImageConstant.RELATED_CANDIDATE_SIZE} 条
     * @throws IOException ES 请求失败
     */
    private List<Long> searchRelated(Image source) throws IOException {
        List<Query> shouldQueries = buildShouldQueries(source);
        if (shouldQueries.isEmpty()) {
            return List.of();
        }
        SearchRequest request = SearchRequest.of(search -> search
                .index(properties.getIndexName())
                .size(ImageConstant.RELATED_CANDIDATE_SIZE)
                .source(sourceConfig -> sourceConfig.fetch(false))
                .query(query -> query.bool(bool -> bool
                        .mustNot(mustNot -> mustNot.term(term -> term
                                .field("id")
                                .value(String.valueOf(source.getId()))))
                        .should(shouldQueries)
                        .minimumShouldMatch("1"))));
        SearchResponse<Void> response = elasticsearchClient.search(request, Void.class);
        return response.hits().hits().stream()
                .map(hit -> hit.id())
                .filter(StringUtils::hasText)
                .map(Long::valueOf)
                .toList();
    }

    /**
     * 执行关键词检索：标签、分类、名称、说明按权重召回，其余条件作为过滤。
     *
     * @param request 查询条件
     * @param from 结果偏移量
     * @param size 本次取回数量
     * @return 命中 ID 与总数
     * @throws IOException ES 请求失败
     */
    private ImageSearchHits searchByKeyword(ImageSearchRequest request, int from, int size) throws IOException {
        String keyword = request.getKeyword();
        List<Query> shouldQueries = new ArrayList<>();
        shouldQueries.add(Query.of(query -> query.match(match -> match
                .field("tags.text")
                .query(keyword)
                .boost(ImageConstant.SEARCH_WEIGHT_TAGS))));
        shouldQueries.add(Query.of(query -> query.match(match -> match
                .field("categories.text")
                .query(keyword)
                .boost(ImageConstant.SEARCH_WEIGHT_CATEGORIES))));
        shouldQueries.add(Query.of(query -> query.match(match -> match
                .field("name")
                .query(keyword)
                .boost(ImageConstant.SEARCH_WEIGHT_NAME))));
        // 名称整串连续命中额外加分，避免只命中分词片段的结果排在完整匹配之前。
        shouldQueries.add(Query.of(query -> query.matchPhrase(match -> match
                .field("name")
                .query(keyword)
                .boost(ImageConstant.SEARCH_WEIGHT_NAME_PHRASE))));
        shouldQueries.add(Query.of(query -> query.match(match -> match
                .field("description")
                .query(keyword)
                .boost(ImageConstant.SEARCH_WEIGHT_DESCRIPTION))));

        List<Query> filters = buildKeywordFilters(request);
        boolean latest = ImageConstant.SEARCH_SORT_LATEST.equals(request.getSort());
        SearchRequest searchRequest = SearchRequest.of(search -> {
            search.index(properties.getIndexName())
                    .from(from)
                    .size(size)
                    .trackTotalHits(track -> track.enabled(true))
                    .source(source -> source.fetch(false))
                    .query(query -> query.bool(bool -> {
                        bool.should(shouldQueries).minimumShouldMatch("1");
                        if (!filters.isEmpty()) {
                            bool.filter(filters);
                        }
                        return bool;
                    }));
            if (latest) {
                search.sort(sort -> sort.field(field -> field.field("created_at").order(SortOrder.Desc)))
                        .sort(sort -> sort.field(field -> field.field("id").order(SortOrder.Desc)));
            } else {
                search.sort(sort -> sort.score(score -> score.order(SortOrder.Desc)))
                        .sort(sort -> sort.field(field -> field.field("id").order(SortOrder.Desc)));
            }
            return search;
        });
        SearchResponse<Void> response = elasticsearchClient.search(searchRequest, Void.class);
        List<Long> ids = response.hits().hits().stream()
                .map(hit -> hit.id())
                .filter(StringUtils::hasText)
                .map(Long::valueOf)
                .toList();
        long total = response.hits().total() == null ? ids.size() : response.hits().total().value();
        return new ImageSearchHits(ids, total);
    }

    /**
     * 将现有查询条件转换为索引侧过滤子句，保证关键词与其他筛选项同时生效。
     *
     * @param request 查询条件
     * @return 过滤子句，无条件时为空集合
     */
    private List<Query> buildKeywordFilters(ImageSearchRequest request) {
        List<Query> filters = new ArrayList<>();
        if (request.getCategory() != null) {
            filters.add(Query.of(query -> query.term(term -> term
                    .field("categories")
                    .value(request.getCategory()))));
        }
        // 标签在索引与查询时都统一小写，多个标签之间是“同时匹配”。
        for (String tag : normalizeTags(request.getTags())) {
            filters.add(Query.of(query -> query.term(term -> term
                    .field("tags")
                    .value(tag))));
        }
        if (request.getFormat() != null) {
            filters.add(Query.of(query -> query.term(term -> term
                    .field("format")
                    .value(request.getFormat()))));
        }
        if (request.getVipOnly() != null) {
            filters.add(Query.of(query -> query.term(term -> term
                    .field("vip_only")
                    .value(request.getVipOnly().longValue()))));
        }
        if (request.getCreatedAtStart() != null) {
            filters.add(Query.of(query -> query.range(range -> range.date(date -> date
                    .field("created_at")
                    .gte(request.getCreatedAtStart().toString())))));
        }
        if (request.getCreatedAtEnd() != null) {
            filters.add(Query.of(query -> query.range(range -> range.date(date -> date
                    .field("created_at")
                    .lte(request.getCreatedAtEnd().toString())))));
        }
        return filters;
    }

    /**
     * 按“标签 > 分类 > 名称 > 说明”的优先级构建检索子句，权重通过 boost 体现。
     *
     * @param source 检索基准图片
     * @return 至少一条检索子句，全部字段为空时返回空集合
     */
    private List<Query> buildShouldQueries(Image source) {
        List<Query> queries = new ArrayList<>();
        List<String> tags = normalizeTags(source.getTags());
        if (!tags.isEmpty()) {
            List<String> queryTags = tags.size() > ImageConstant.RELATED_MAX_QUERY_TAGS
                    ? tags.subList(0, ImageConstant.RELATED_MAX_QUERY_TAGS)
                    : tags;
            List<FieldValue> values = queryTags.stream().map(FieldValue::of).toList();
            queries.add(Query.of(query -> query.terms(terms -> terms
                    .field("tags")
                    .terms(termValues -> termValues.value(values))
                    .boost(ImageConstant.RELATED_WEIGHT_TAGS))));
        }
        if (source.getCategories() != null && !source.getCategories().isEmpty()) {
            // 「其它」是兜底分类，几乎覆盖所有未归类图片，作为召回条件会让相关性退化，直接剔除。
            List<FieldValue> values = source.getCategories().stream()
                    .filter(StringUtils::hasText)
                    .filter(category -> !ImageConstant.CATEGORY_OTHER.equals(category))
                    .map(FieldValue::of)
                    .toList();
            if (!values.isEmpty()) {
                queries.add(Query.of(query -> query.terms(terms -> terms
                        .field("categories")
                        .terms(termValues -> termValues.value(values))
                        .boost(ImageConstant.RELATED_WEIGHT_CATEGORIES))));
            }
        }
        if (StringUtils.hasText(source.getName())) {
            queries.add(Query.of(query -> query.match(match -> match
                    .field("name")
                    .query(source.getName())
                    .boost(ImageConstant.RELATED_WEIGHT_NAME))));
        }
        if (StringUtils.hasText(source.getDescription())) {
            queries.add(Query.of(query -> query.match(match -> match
                    .field("description")
                    .query(source.getDescription())
                    .boost(ImageConstant.RELATED_WEIGHT_DESCRIPTION))));
        }
        return queries;
    }

    /**
     * 将图片实体转换为索引文档。
     *
     * @param image 图片实体
     * @return 索引文档
     */
    private Map<String, Object> toDocument(Image image) {
        Map<String, Object> document = new HashMap<>();
        document.put("id", String.valueOf(image.getId()));
        document.put("tags", normalizeTags(image.getTags()));
        document.put("categories", image.getCategories() == null ? List.of() : image.getCategories());
        document.put("name", image.getName() == null ? "" : image.getName());
        document.put("description", image.getDescription() == null ? "" : image.getDescription());
        // 过滤与排序所需的稳定字段；浏览量随浏览高频变化，不进入索引。
        document.put("format", image.getFormat() == null ? "" : image.getFormat());
        document.put("vip_only", image.getVipOnly() == null ? ImageConstant.VIP_ONLY_DISABLED : image.getVipOnly());
        if (image.getCreatedAt() != null) {
            document.put("created_at", image.getCreatedAt().toString());
        }
        return document;
    }

    /**
     * 批量写入索引文档。
     *
     * @param images 待写入的图片
     */
    private void bulkIndex(List<Image> images) {
        String indexName = properties.getIndexName();
        BulkRequest.Builder builder = new BulkRequest.Builder();
        for (Image image : images) {
            Map<String, Object> document = toDocument(image);
            builder.operations(operation -> operation.index(index -> index
                    .index(indexName)
                    .id(String.valueOf(image.getId()))
                    .document(document)));
        }
        try {
            BulkResponse response = elasticsearchClient.bulk(builder.build());
            if (response.errors()) {
                long failed = response.items().stream()
                        .filter(item -> item.error() != null)
                        .count();
                log.error("Image search bulk indexing finished with errors: failed={}", failed);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to bulk index image documents", e);
        }
    }

    /**
     * 删除图片索引文档，文档不存在时忽略。
     *
     * @param imageId 图片 ID
     */
    private void deleteDocument(Long imageId) {
        try {
            elasticsearchClient.delete(request -> request
                    .index(properties.getIndexName())
                    .id(String.valueOf(imageId)));
        } catch (ElasticsearchException e) {
            if (e.status() != 404) {
                throw e;
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to delete image document: " + imageId, e);
        }
    }

    /**
     * 根据 mapping 资源创建索引。
     *
     * @throws IOException 读取 mapping 或创建索引失败
     */
    private void createIndex() throws IOException {
        String mapping = readMapping();
        elasticsearchClient.indices().create(request -> request
                .index(properties.getIndexName())
                .withJson(new StringReader(mapping)));
    }

    /**
     * 读取索引 mapping 资源内容。
     *
     * @return mapping JSON
     * @throws IOException 读取失败
     */
    private String readMapping() throws IOException {
        try (InputStream inputStream = new ClassPathResource(MAPPING_LOCATION).getInputStream()) {
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * 归一化标签：去空白、转小写并去重，保证索引与查询使用同一形式。
     *
     * @param tags 原始标签
     * @return 归一化后的标签
     */
    private List<String> normalizeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        return tags.stream()
                .filter(StringUtils::hasText)
                .map(tag -> tag.strip().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }

    /**
     * 读取相关推荐缓存。
     *
     * @param imageId 源图片 ID
     * @return 缓存的图片 ID；无缓存时返回 null
     */
    private List<Long> readCache(Long imageId) {
        try {
            String value = stringRedisTemplate.opsForValue()
                    .get(ImageConstant.RELATED_CACHE_KEY_PREFIX + imageId);
            if (value == null) {
                return null;
            }
            if (value.isBlank()) {
                return List.of();
            }
            return Arrays.stream(value.split(",")).map(Long::valueOf).toList();
        } catch (Exception e) {
            log.warn("Failed to read related image cache: imageId={}", imageId, e);
            return null;
        }
    }

    /**
     * 写入相关推荐缓存，空结果不缓存，避免索引初始化阶段长期返回空列表。
     *
     * @param imageId 源图片 ID
     * @param ids 相关图片 ID
     */
    private void writeCache(Long imageId, List<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        try {
            String value = String.join(",", ids.stream().map(String::valueOf).toList());
            stringRedisTemplate.opsForValue().set(
                    ImageConstant.RELATED_CACHE_KEY_PREFIX + imageId,
                    value,
                    properties.getRelatedCacheTtl());
        } catch (Exception e) {
            log.warn("Failed to write related image cache: imageId={}", imageId, e);
        }
    }
}
