package com.blank.imagecloud.models.dto.other.favorite;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/** 我的收藏联表查询行，承载收藏关系、图片卡片字段与上传者摘要；图片失效时图片侧字段为空。 */
@Getter
@Setter
public class FavoriteImageRow {

    /** 被收藏图片 ID，取自收藏关系，图片失效时仍有值。 */
    private Long imageId;

    /** 收藏时的图片名称快照，图片失效后用于占位展示。 */
    private String imageName;

    /** 收藏时间。 */
    private LocalDateTime favoritedAt;

    /** 图片是否仍可见（未删除且已过审），联表命中且过审时为 true。 */
    private Boolean available;

    /** 图片当前分类列表，JSON 列经类型处理器转换，失效时为空。 */
    private List<String> categories;

    /** 展示用缩略图对象键，服务层拼接为访问地址，失效时为空。 */
    private String thumbnailObjectKey;

    /** 原图宽度，单位像素，失效时为空。 */
    private Integer width;

    /** 原图高度，单位像素，失效时为空。 */
    private Integer height;

    /** VIP 下载限制，0 无限制，1 仅有效 VIP 可下载，失效时为空。 */
    private Integer vipOnly;

    /** 上传者用户 ID，仅 active 账号回填，账号注销或失效时为空。 */
    private Long uploaderId;

    /** 上传者昵称，账号注销或失效时为空。 */
    private String uploaderDisplayName;

    /** 上传者头像地址，账号注销或失效时为空。 */
    private String uploaderAvatarUrl;
}