package com.blank.imagecloud.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.ImageFavoriteMapper;
import com.blank.imagecloud.mapper.ImageMapper;
import com.blank.imagecloud.models.dto.image.FavoriteQueryRequest;
import com.blank.imagecloud.models.dto.other.favorite.FavoriteImageRow;
import com.blank.imagecloud.models.entity.Image;
import com.blank.imagecloud.models.entity.ImageFavorite;
import com.blank.imagecloud.models.vo.image.FavoriteImagePageVo;
import com.blank.imagecloud.models.vo.image.FavoriteImageVo;
import com.blank.imagecloud.models.vo.image.FavoriteToggleVo;
import com.blank.imagecloud.models.vo.image.ImageUploaderVo;
import com.blank.imagecloud.service.FavoriteService;
import com.blank.imagecloud.utils.CosUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 实现收藏切换、我的收藏分页与批量收藏态查询，收藏关系物理删除、唯一键防重。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FavoriteServiceImpl implements FavoriteService {

    private final ImageFavoriteMapper imageFavoriteMapper;
    private final ImageMapper imageMapper;
    private final CosUtil cosUtil;

    /**
     * 幂等切换收藏状态：已收藏直接删除（不校验图片状态，允许清理失效残留）；
     * 未收藏则要求图片存在、未删除且已过审，插入撞唯一键视为并发重复收藏按成功处理。
     *
     * @param imageId 目标图片 ID
     * @param userId 当前登录用户 ID
     * @return 切换后的收藏状态
     */
    @Override
    public FavoriteToggleVo toggleFavorite(Long imageId, Long userId) {
        ThrowUtils.throwIf(imageId == null || imageId <= 0, ErrorCode.VALIDATION_FAILED, "图片 ID 非法");
        ImageFavorite existing = imageFavoriteMapper.selectOne(Wrappers.<ImageFavorite>lambdaQuery()
                .eq(ImageFavorite::getUserId, userId)
                .eq(ImageFavorite::getImageId, imageId));
        FavoriteToggleVo vo = new FavoriteToggleVo();
        if (existing != null) {
            // 取消收藏走物理删除，单条写 autocommit，无需事务
            imageFavoriteMapper.deleteById(existing.getId());
            vo.setFavorited(false);
            log.info("Favorite removed, userId={}, imageId={}", userId, imageId);
            return vo;
        }
        // 仅新增收藏时校验可见性，与公共图库口径一致：存在、未删除、已过审、不属于任何空间；VIP 只限下载不限收藏
        Image image = imageMapper.selectById(imageId);
        ThrowUtils.throwIf(image == null, ErrorCode.RESOURCE_NOT_FOUND, "图片不存在");
        ThrowUtils.throwIf(image.getSpaceId() != null, ErrorCode.ACCESS_DENIED, "空间内图片不支持收藏");
        ThrowUtils.throwIf(!Objects.equals(image.getAuditStatus(), ImageConstant.AUDIT_STATUS_APPROVED),
                ErrorCode.ACCESS_DENIED, "图片未通过审核，无法收藏");
        ImageFavorite favorite = new ImageFavorite();
        favorite.setUserId(userId);
        favorite.setImageId(imageId);
        // 冗余收藏时的名称快照，图片删除或下架后收藏列表仍能展示原标题
        favorite.setImageName(image.getName());
        try {
            imageFavoriteMapper.insert(favorite);
        } catch (DuplicateKeyException e) {
            // 并发双击触发唯一键冲突，说明另一请求已收藏成功，幂等返回已收藏
            log.warn("Duplicate favorite insert treated as success, userId={}, imageId={}", userId, imageId);
        }
        vo.setFavorited(true);
        log.info("Favorite added, userId={}, imageId={}", userId, imageId);
        return vo;
    }

    /**
     * 分页查询我的收藏：单条 LEFT JOIN 联表 SQL 一次取回收藏关系、图片卡片字段与上传者摘要。
     * 收藏关系不因图片失效而过滤，每页条数与 total 稳定；已删除或未过审的图片
     * 降级为仅含快照标题的占位项（available=false），恢复过审后自动恢复正常展示。
     *
     * @param request 分页参数
     * @param userId 当前登录用户 ID
     * @return 收藏图片分页结果，含失效图片的降级占位项
     */
    @Override
    public FavoriteImagePageVo pageMyFavorites(FavoriteQueryRequest request, Long userId) {
        Page<FavoriteImageRow> rowPage = imageFavoriteMapper.selectMyFavoritePage(
                new Page<>(request.getPage(), request.getPageSize()), userId);
        List<FavoriteImageVo> records = rowPage.getRecords().stream().map(this::toFavoriteVo).toList();
        log.info("My favorites queried, userId={}, page={}, pageSize={}, total={}",
                userId, request.getPage(), request.getPageSize(), rowPage.getTotal());
        return new FavoriteImagePageVo(records, rowPage.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 将联表查询行投影为收藏列表项：可用图片补齐缩略图地址与上传者摘要，
     * 失效图片仅保留 ID、快照标题与收藏时间，不暴露被驳回内容。
     *
     * @param row 联表查询行
     * @return 收藏列表项
     */
    private FavoriteImageVo toFavoriteVo(FavoriteImageRow row) {
        FavoriteImageVo vo = new FavoriteImageVo();
        vo.setId(row.getImageId());
        vo.setFavorited(true);
        vo.setFavoritedAt(row.getFavoritedAt());
        boolean available = Boolean.TRUE.equals(row.getAvailable());
        vo.setAvailable(available);
        // SQL 已用 COALESCE 处理：可用时取图片当前名称，失效时回退收藏快照
        vo.setName(row.getImageName());
        if (!available) {
            // 失效降级投影：仅保留 ID、标题与收藏时间，不暴露缩略图与被驳回内容
            return vo;
        }
        vo.setCategories(row.getCategories());
        vo.setThumbnailUrl(StringUtils.hasText(row.getThumbnailObjectKey())
                ? cosUtil.getObjectUrl(row.getThumbnailObjectKey())
                : null);
        vo.setWidth(row.getWidth());
        vo.setHeight(row.getHeight());
        vo.setVipOnly(row.getVipOnly());
        if (row.getUploaderId() != null) {
            vo.setUploader(new ImageUploaderVo(row.getUploaderId(),
                    row.getUploaderDisplayName(), row.getUploaderAvatarUrl()));
        }
        return vo;
    }

    /**
     * 批量查询已收藏图片 ID 集合，一次覆盖索引 IN 查询完成本页收藏态回填。
     *
     * @param userId 当前登录用户 ID，未登录为空时直接返回空集合
     * @param imageIds 本页图片 ID 集合
     * @return 已收藏的图片 ID 集合
     */
    @Override
    public Set<Long> findFavoritedImageIds(Long userId, List<Long> imageIds) {
        if (userId == null || imageIds == null || imageIds.isEmpty()) {
            return Collections.emptySet();
        }
        return new HashSet<>(imageFavoriteMapper.selectFavoritedImageIds(userId, imageIds));
    }
}