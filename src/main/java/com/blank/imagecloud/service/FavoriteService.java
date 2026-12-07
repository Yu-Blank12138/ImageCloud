package com.blank.imagecloud.service;

import com.blank.imagecloud.models.dto.image.FavoriteQueryRequest;
import com.blank.imagecloud.models.vo.image.FavoriteImagePageVo;
import com.blank.imagecloud.models.vo.image.FavoriteToggleVo;

import java.util.List;
import java.util.Set;

/** 图片收藏服务，负责收藏切换、我的收藏分页与批量收藏态查询。 */
public interface FavoriteService {

    /**
     * 切换当前用户对指定图片的收藏状态：已收藏则取消，未收藏则校验图片可见性后收藏。
     *
     * @param imageId 目标图片 ID
     * @param userId 当前登录用户 ID
     * @return 切换后的收藏状态
     */
    FavoriteToggleVo toggleFavorite(Long imageId, Long userId);

    /**
     * 分页查询当前用户的收藏图片，按收藏时间倒序；失效图片保留并降级为占位项。
     *
     * @param request 分页参数
     * @param userId 当前登录用户 ID
     * @return 收藏图片分页结果
     */
    FavoriteImagePageVo pageMyFavorites(FavoriteQueryRequest request, Long userId);

    /**
     * 批量查询用户对给定图片集中已收藏的图片 ID，供列表接口一次性回填收藏态。
     *
     * @param userId 当前登录用户 ID，可为空（未登录返回空集合）
     * @param imageIds 本页图片 ID 集合
     * @return 已收藏的图片 ID 集合
     */
    Set<Long> findFavoritedImageIds(Long userId, List<Long> imageIds);
}