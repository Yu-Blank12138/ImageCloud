package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.models.dto.other.analytics.AnalyticsImageRow;
import com.blank.imagecloud.models.dto.other.favorite.FavoriteImageRow;
import com.blank.imagecloud.models.entity.ImageFavorite;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 图片收藏关系数据访问接口，写操作仅涉及 image_favorite 表；收藏列表经用户批准使用只读联表查询。 */
@Mapper
public interface ImageFavoriteMapper extends BaseMapper<ImageFavorite> {

    /**
     * 批量查询用户对指定图片集中已收藏的图片 ID，走 (user_id, image_id) 唯一索引覆盖扫描。
     *
     * @param userId 当前登录用户 ID
     * @param imageIds 本页图片 ID 集合，调用方保证非空
     * @return 已收藏的图片 ID 列表
     */
    List<Long> selectFavoritedImageIds(@Param("userId") Long userId,
                                       @Param("imageIds") List<Long> imageIds);

    /**
     * 分页联表查询我的收藏：以收藏关系为主表 LEFT JOIN 图片与 active 上传者，
     * 失效图片保留为占位行，分页 total 恒等于收藏关系数。
     *
     * @param page MyBatis-Plus 分页参数，插件自动生成 count 与 LIMIT
     * @param userId 当前登录用户 ID
     * @return 含图片卡片字段与上传者摘要的收藏行分页
     */
    Page<FavoriteImageRow> selectMyFavoritePage(Page<FavoriteImageRow> page, @Param("userId") Long userId);

    /**
     * 统计指定上传者公开图片累计收到的收藏数量。
     *
     * @param uploaderId 上传者用户 ID
     * @return 收藏记录数，收藏关系指向已删除图片时不计入
     */
    long countReceivedFavorites(@Param("uploaderId") Long uploaderId);

    /**
     * 查询指定上传者收到收藏最多的公开图片，用于个人数据看板榜单。
     *
     * @param uploaderId 上传者用户 ID
     * @param limit 返回数量上限
     * @return 按收藏数倒序排列的图片行
     */
    List<AnalyticsImageRow> selectUserFavoriteTop(@Param("uploaderId") Long uploaderId,
                                                   @Param("limit") int limit);

    /**
     * 统计公共图库中仍有效图片的收藏记录总数。
     *
     * @return 有效收藏总数
     */
    long countAdminGalleryFavorites();

    /**
     * 查询公共图库中收藏最多的图片，用于管理端图库榜单。
     *
     * @param limit 返回数量上限
     * @return 按收藏数倒序排列的图片行
     */
    List<AnalyticsImageRow> selectAdminGalleryFavoriteTop(@Param("limit") int limit);
}