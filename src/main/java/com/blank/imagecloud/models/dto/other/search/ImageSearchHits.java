package com.blank.imagecloud.models.dto.other.search;

import lombok.Value;

import java.util.List;

/**
 * Elasticsearch 关键词检索的命中结果。
 *
 * <p>只携带图片 ID 与命中总数，列表展示字段仍由 MySQL 回填，避免索引成为展示数据的唯一来源。</p>
 */
@Value
public class ImageSearchHits {

    /** 按当前排序方式排列的候选图片 ID。 */
    List<Long> ids;

    /** ES 统计的命中总数，可能因索引同步延迟略滞后于数据库。 */
    long total;
}
