package com.blank.imagecloud.mapper;

import org.apache.ibatis.annotations.Param;

/**
 * 批量导入主题游标表的数据访问接口，SQL 定义在 mapper/ImageImportCursorMapper.xml。
 */
public interface ImageImportCursorMapper {

    /**
     * 查询某个搜索关键词上次批量导入后记录的候选偏移量。
     *
     * @param query 搜索关键词
     * @return 已抓取的免费候选数量，从未导入过时返回 null
     */
    Integer selectImportOffset(@Param("query") String query);

    /**
     * 写入或覆盖某个搜索关键词的候选偏移量。
     *
     * @param query 搜索关键词
     * @param nextOffset 下次抓取时需要跳过的免费候选数量
     * @return 受影响的行数
     */
    int upsertImportOffset(@Param("query") String query, @Param("nextOffset") int nextOffset);
}
