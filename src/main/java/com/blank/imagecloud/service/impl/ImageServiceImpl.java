package com.blank.imagecloud.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.constant.ImageConstant;
import com.blank.imagecloud.constant.UserConstant;
import com.blank.imagecloud.models.dto.image.ImageQueryRequest;
import com.blank.imagecloud.models.dto.image.MyImageQueryRequest;
import com.blank.imagecloud.models.entity.UserAccount;
import com.blank.imagecloud.models.vo.image.ImagePageVo;
import com.blank.imagecloud.models.vo.image.ImageUploaderVo;
import com.blank.imagecloud.models.vo.image.ImageVo;
import com.blank.imagecloud.models.vo.image.MyImagePageVo;
import com.blank.imagecloud.models.vo.image.MyImageVo;
import com.blank.imagecloud.service.UserService;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.mapper.ImageMapper;
import com.blank.imagecloud.models.vo.image.ImageUploadResultVo;
import com.blank.imagecloud.models.dto.image.AdminImageAuditRequest;
import com.blank.imagecloud.models.dto.image.ImageCreateRequest;
import com.blank.imagecloud.models.dto.image.AdminImageQueryRequest;
import com.blank.imagecloud.models.dto.image.AdminImageUpdateRequest;
import com.blank.imagecloud.models.dto.image.ImageImportItem;
import com.blank.imagecloud.models.dto.image.ImageUploadMetaRequest;
import com.blank.imagecloud.models.dto.image.UploaderThumbnailRow;
import com.blank.imagecloud.models.dto.image.UserImageUpdateRequest;
import com.blank.imagecloud.models.entity.Image;
import com.blank.imagecloud.models.vo.image.AdminImagePageVo;
import com.blank.imagecloud.models.vo.image.AdminImageVo;
import com.blank.imagecloud.models.vo.image.ImageUploadVo;
import com.blank.imagecloud.service.ImageService;
import com.blank.imagecloud.utils.CosUtil;
import com.blank.imagecloud.utils.ImageNameUtil;
import com.blank.imagecloud.utils.TextUtils;
import com.blank.imagecloud.utils.manager.CosManager;
import com.blank.imagecloud.utils.ImageUploadSignature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/** 实现用户图片上传、待审核创建以及管理员图片管理。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImageServiceImpl implements ImageService {
    private final ImageMapper imageMapper;
    private final CosManager cosManager;
    private final CosUtil cosUtil;
    private final ImageUploadSignature imageUploadSignature;
    private final UserService userService;
    /** 按管理员暂存的审核队列打散种子，仅用于翻页时保持顺序稳定。 */
    private final Map<Long, Long> shuffleSeeds = new ConcurrentHashMap<>();

    /**
     * 独立上传文件，返回原图、压缩图访问地址及图片属性。
     *
     * @param operatorId 已通过账号鉴权的上传者 ID
     * @param file 待上传的图片文件
     * @return 原图、压缩图访问地址及数据万象识别的图片属性
     */
    @Override
    public ImageUploadResultVo uploadImage(Long operatorId, MultipartFile file) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ImageUploadVo uploaded = cosManager.uploadImage(file, ImageConstant.DEFAULT_STORAGE_PREFIX);
        ImageUploadResultVo response = new ImageUploadResultVo();
        response.setImageUrl(cosUtil.getObjectUrl(uploaded.getOriginalObjectKey()));
        response.setThumbnailUrl(cosUtil.getObjectUrl(uploaded.getThumbnailObjectKey()));
        // 规整回传属性后签名，服务端校验上传者、URL 和图片属性的绑定关系。
        ImageUploadMetaRequest meta = BeanUtil.copyProperties(uploaded, ImageUploadMetaRequest.class);
        BeanUtil.copyProperties(meta, response);
        response.setSignature(imageUploadSignature.sign(operatorId, response.getImageUrl(), meta));
        log.info("User uploaded image: operatorId={}, objectKey={}", operatorId, uploaded.getOriginalObjectKey());
        return response;
    }

    /**
     * 根据已上传图片 URL 与上传响应回传的属性，以单条插入保存图片信息。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param request 图片元数据、上传接口返回的 URL 及图片属性
     */
    @Override
    public void createByAdmin(Long operatorId, ImageCreateRequest request) {
        saveImage(operatorId, request, true);
    }

    /**
     * 校验用户上传签名，创建未审核图片，审核人、审核时间及审核信息初始为空。
     *
     * @param operatorId 当前登录用户 ID
     * @param request 用户提交的图片信息及上传签名，spaceId 可为空
     */
    @Override
    public void createByUser(Long operatorId, ImageCreateRequest request) {
        // 按请求记录空间归属，spaceId 为空表示图片没有所属空间。
        saveImage(operatorId, request, false);
    }

    /**
     * 保存管理员批量导入的图片，跳过前端上传签名校验，审核字段按管理员操作生成。
     * 来源地址仅由导入流程写入，普通上传保持为空。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID，作为上传者和审核人
     * @param item 已完成对象存储转存的图片信息与来源地址
     * @return 新图片 ID
     */
    @Override
    public Long createByImport(Long operatorId, ImageImportItem item) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(item == null, ErrorCode.VALIDATION_FAILED);
        String name = TextUtils.stripToNull(item.getName());
        String sourceUrl = TextUtils.stripToNull(item.getSourceUrl());
        ImageNameUtil.validate(name);
        ThrowUtils.throwIf(sourceUrl == null || sourceUrl.length() > ImageConstant.SOURCE_URL_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED, "图片来源地址不合法");
        ThrowUtils.throwIf(!StringUtils.hasText(item.getOriginalObjectKey())
                        || !StringUtils.hasText(item.getThumbnailObjectKey())
                        || !StringUtils.hasText(item.getFormat())
                        || !StringUtils.hasText(item.getOriginalFilename()),
                ErrorCode.VALIDATION_FAILED, "导入图片缺少存储信息");
        ThrowUtils.throwIf(item.getFileSize() == null || item.getFileSize() <= 0
                        || item.getWidth() == null || item.getWidth() <= 0
                        || item.getHeight() == null || item.getHeight() <= 0,
                ErrorCode.VALIDATION_FAILED, "导入图片属性不合法");

        Image image = new Image();
        image.setSpaceId(null);
        image.setUploaderId(operatorId);
        image.setName(name);
        image.setDescription(TextUtils.truncateByCodePoints(TextUtils.stripToNull(item.getDescription()),
                ImageConstant.DESCRIPTION_MAX_LENGTH));
        image.setCategory(TextUtils.truncateByCodePoints(TextUtils.stripToNull(item.getCategory()),
                ImageConstant.CATEGORY_MAX_LENGTH));
        image.setTags(normalizeTags(item.getTags()));
        image.setOriginalFilename(item.getOriginalFilename());
        image.setSourceUrl(sourceUrl);
        image.setOriginalObjectKey(item.getOriginalObjectKey());
        image.setThumbnailObjectKey(item.getThumbnailObjectKey());
        image.setFormat(item.getFormat());
        image.setFileSize(item.getFileSize());
        image.setWidth(item.getWidth());
        image.setHeight(item.getHeight());
        image.setVipOnly(ImageConstant.VIP_ONLY_DISABLED);
        image.setViewCount(0);
        Image audit = buildAuditSnapshot(operatorId, true);
        image.setAuditStatus(audit.getAuditStatus());
        image.setAuditMessage(audit.getAuditMessage());
        image.setAuditorId(audit.getAuditorId());
        image.setAuditTime(audit.getAuditTime());
        // 单条插入使用数据库自动提交，创建时间与初始编辑时间由数据库维护。
        ThrowUtils.throwIf(imageMapper.insert(image) != 1, ErrorCode.INTERNAL_ERROR);
        log.info("Admin imported image: operatorId={}, imageId={}, sourceUrl={}",
                operatorId, image.getId(), sourceUrl);
        return image.getId();
    }

    /**
     * 复用图片组装与单条插入流程，审核策略由公共方法按操作者角色确定。
     *
     * @param operatorId 当前上传用户 ID
     * @param request 已校验的图片信息及上传属性
     * @param adminOperation 管理员创建时为 true，用户创建时为 false
     */
    private void saveImage(Long operatorId, ImageCreateRequest request, boolean adminOperation) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null || !StringUtils.hasText(request.getImageUrl()), ErrorCode.VALIDATION_FAILED);
        // 两个创建入口均校验上传者和上传属性的签名，审核策略仍由各自入口确定。
        imageUploadSignature.verify(operatorId, request.getImageUrl(), request.getImageMeta(), request.getSignature());
        ImageUploadVo uploaded = resolveUploadedImage(request.getImageUrl(), request.getImageMeta());
        Image image = new Image();
        BeanUtil.copyProperties(request, image, CopyOptions.create().ignoreNullValue()
                .setIgnoreProperties("tags", "imageUrl", "imageMeta", "signature"));
        ImageNameUtil.validate(image.getName());
        BeanUtil.copyProperties(uploaded, image);
        image.setTags(normalizeTags(request.getTags()));
        image.setUploaderId(operatorId);
        image.setVipOnly(request.getVipOnly() == null ? ImageConstant.VIP_ONLY_DISABLED : request.getVipOnly());
        image.setViewCount(0);
        Image audit = buildAuditSnapshot(operatorId, adminOperation);
        image.setAuditStatus(audit.getAuditStatus());
        image.setAuditMessage(audit.getAuditMessage());
        image.setAuditorId(audit.getAuditorId());
        image.setAuditTime(audit.getAuditTime());
        // 上传与审核字段按入口生成，单条插入使用自动提交，初始审计时间由数据库维护。
        ThrowUtils.throwIf(imageMapper.insert(image) != 1, ErrorCode.INTERNAL_ERROR);
        log.info("User created image: operatorId={}, imageId={}, auditStatus={}", operatorId, image.getId(), image.getAuditStatus());
    }

    /**
     * 按操作者角色生成审核字段：管理员操作自动通过并写入审核信息，普通用户操作回到待审核并清空审核痕迹。
     *
     * @param operatorId 当前操作者 ID，管理员场景作为审核人
     * @param adminOperation 是否为管理员操作
     * @return 仅包含审核字段的图片快照，插入时直接使用，更新时逐项写入以覆盖旧值
     */
    private Image buildAuditSnapshot(Long operatorId, boolean adminOperation) {
        Image snapshot = new Image();
        if (adminOperation) {
            snapshot.setAuditStatus(ImageConstant.AUDIT_STATUS_APPROVED);
            snapshot.setAuditMessage(ImageConstant.AUDIT_MESSAGE_ADMIN_AUTO_APPROVED);
            snapshot.setAuditorId(operatorId);
            snapshot.setAuditTime(LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS));
        } else {
            snapshot.setAuditStatus(ImageConstant.AUDIT_STATUS_PENDING);
            snapshot.setAuditMessage(null);
            snapshot.setAuditorId(null);
            snapshot.setAuditTime(null);
        }
        return snapshot;
    }

    /**
     * 通过 MyBatis-Plus 按 ID 逻辑删除图片，保留对象存储中的原图和压缩图。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param id 目标图片 ID
     */
    @Override
    public void deleteByAdmin(Long operatorId, Long id) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        // 逻辑删除沿用全局配置，单条更新使用自动提交。
        int deleted = imageMapper.deleteById(id);
        ThrowUtils.throwIf(deleted == 0, ErrorCode.RESOURCE_NOT_FOUND);
        log.info("Admin deleted image: operatorId={}, imageId={}", operatorId, id);
    }

    /**
     * 读取图片记录，并补全详情中的访问地址。
     *
     * @param id 目标图片 ID
     * @return 管理员可见的图片详情
     */
    @Override
    public AdminImageVo getAdminImage(Long id) {
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        Image image = imageMapper.selectById(id);
        ThrowUtils.throwIf(image == null, ErrorCode.RESOURCE_NOT_FOUND);
        return toAdminImageVo(image);
    }

    /**
     * 按条件分页查询图片，条件同时生效，默认按图片 ID 倒序，shuffle 时按当前管理员打散。
     *
     * @param viewerId 当前管理员 ID，仅用于生成按人、按天稳定的打散种子
     * @param request 筛选条件与分页参数
     * @return 包含图片详情列表、总数和分页参数的结果
     */
    @Override
    public AdminImagePageVo pageAdminImages(Long viewerId, AdminImageQueryRequest request) {
        ThrowUtils.throwIf(viewerId == null || viewerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        validateCreatedAtRange(request.getCreatedAtStart(), request.getCreatedAtEnd());
        // name 与 category 为字面包含匹配，显式转义下划线，搜索值通过占位参数绑定。
        var query = Wrappers.<Image>lambdaQuery()
                .eq(request.getId() != null, Image::getId, request.getId())
                .eq(request.getSpaceId() != null, Image::getSpaceId, request.getSpaceId())
                .eq(request.getUploaderId() != null, Image::getUploaderId, request.getUploaderId())
                .eq(request.getAuditStatus() != null, Image::getAuditStatus, request.getAuditStatus())
                .eq(request.getVipOnly() != null, Image::getVipOnly, request.getVipOnly())
                .apply(request.getName() != null, "name LIKE {0} ESCAPE '!'",
                        containsPattern(request.getName()))
                .apply(request.getCategory() != null, "category LIKE {0} ESCAPE '!'",
                        containsPattern(request.getCategory()))
                .ge(request.getCreatedAtStart() != null, Image::getCreatedAt,
                        request.getCreatedAtStart())
                .le(request.getCreatedAtEnd() != null, Image::getCreatedAt,
                        request.getCreatedAtEnd());
        if (Boolean.TRUE.equals(request.getShuffle())) {
            // 打散种子完全由服务端生成并暂存：刷新时换种子重新排队，其余请求复用同一颗，避免翻页重复或漏图。
            long seed = resolveShuffleSeed(viewerId, request.getReshuffle());
            query.last("ORDER BY RAND(" + seed + ")");
        } else {
            query.orderByDesc(Image::getId);
        }
        Page<Image> result = imageMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        return new AdminImagePageVo(result.getRecords().stream().map(this::toAdminImageVo).toList(),
                result.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 读取当前管理员的打散种子：刷新时重新随机并暂存，其余请求复用，保证翻页与审核后重新加载的顺序稳定。
     *
     * @param viewerId 当前管理员 ID
     * @param reshuffle 是否重新生成种子
     * @return 可直接用于 RAND 排序的非负种子
     */
    private long resolveShuffleSeed(Long viewerId, Boolean reshuffle) {
        if (Boolean.TRUE.equals(reshuffle)) {
            long seed = ThreadLocalRandom.current().nextLong(Integer.MAX_VALUE);
            shuffleSeeds.put(viewerId, seed);
            return seed;
        }
        // 首次进入或服务重启后没有种子时补一颗，后续请求沿用同一顺序。
        return shuffleSeeds.computeIfAbsent(viewerId,
                key -> ThreadLocalRandom.current().nextLong(Integer.MAX_VALUE));
    }

    /**
     * 按图片条件查询已审核图片，空间名称筛选待接入空间服务。
     *
     * @param viewerId 当前登录用户 ID
     * @param request 已校验的筛选条件与分页参数
     * @return 不含管理字段的用户图片分页结果
     */
    @Override
    public ImagePageVo pageImages(Long viewerId, ImageQueryRequest request) {
        ThrowUtils.throwIf(viewerId == null || viewerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        validateCreatedAtRange(request.getCreatedAtStart(), request.getCreatedAtEnd());
        UserAccount viewer = userService.findAccountForAuthentication(viewerId);
        ThrowUtils.throwIf(viewer == null || !UserConstant.STATUS_ACTIVE.equals(viewer.getStatus()),
                ErrorCode.INVALID_ACCESS_TOKEN);
        // TODO(space): 接入空间服务，按 spaceName 查询当前用户可访问的空间 ID 集合，并限定 image.space_id。
        // 接入后替换以下临时分支，无匹配空间时返回空页；当前不能静默忽略空间筛选条件。
        ThrowUtils.throwIf(request.getSpaceName() != null, ErrorCode.SERVICE_UNAVAILABLE,
                "空间名称查询尚未接入空间服务");
        // 到期当天仍可查看，管理员沿用平台权限规则；客户端筛选不能放宽此范围。
        boolean vipAccess = hasVipAccess(viewer);
        var query = Wrappers.<Image>lambdaQuery()
                .eq(Image::getAuditStatus, ImageConstant.AUDIT_STATUS_APPROVED)
                .eq(!vipAccess, Image::getVipOnly, ImageConstant.VIP_ONLY_DISABLED)
                .eq(request.getVipOnly() != null, Image::getVipOnly, request.getVipOnly())
                .eq(request.getCategory() != null, Image::getCategory, request.getCategory())
                .eq(request.getFormat() != null, Image::getFormat, request.getFormat())
                .apply(request.getName() != null, "name LIKE {0} ESCAPE '!'", containsPattern(request.getName()))
                .ge(request.getCreatedAtStart() != null, Image::getCreatedAt, request.getCreatedAtStart())
                .le(request.getCreatedAtEnd() != null, Image::getCreatedAt, request.getCreatedAtEnd());
        // 标签按 JSON 数组元素精确匹配，参数绑定同时支持引号、反斜线等特殊字符。
        for (String tag : normalizeTags(request.getTags())) {
            query.apply("JSON_CONTAINS(tags, JSON_QUOTE({0}))", tag);
        }
        query.orderByDesc(Image::getId);
        Page<Image> result = imageMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        // 复用地址组装逻辑，再投影到独立的公开字段白名单，管理信息不会进入响应。
        // 上传者昵称与头像用一次批量查询回填，避免列表逐条查询用户。
        Map<Long, UserAccount> uploaders = new HashMap<>();
        for (UserAccount account : userService.findPublicAccountsByIds(result.getRecords().stream()
                .map(Image::getUploaderId).filter(Objects::nonNull).distinct().toList())) {
            uploaders.put(account.getId(), account);
        }
        List<ImageVo> records = result.getRecords().stream().map(image -> {
            ImageVo vo = BeanUtil.copyProperties(toAdminImageVo(image), ImageVo.class);
            UserAccount uploader = uploaders.get(image.getUploaderId());
            if (uploader != null) {
                vo.setUploader(new ImageUploaderVo(uploader.getId(), uploader.getDisplayName(),
                        uploader.getAvatarUrl()));
            }
            return vo;
        }).toList();
        return new ImagePageVo(records, result.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 判断用户是否具备 VIP 图片查看权限，管理员默认具备，VIP 在到期当天仍可查看。
     *
     * @param viewer 已通过登录校验的用户账号
     * @return 可查看 VIP 图片时为 true
     */
    private boolean hasVipAccess(UserAccount viewer) {
        return UserConstant.ROLE_ADMIN.equals(viewer.getPlatformRole())
                || (UserConstant.ROLE_VIP.equals(viewer.getPlatformRole()) && viewer.getVipExpiresAt() != null
                && !viewer.getVipExpiresAt().isBefore(LocalDate.now()));
    }

    /**
     * 分页查询当前用户自己上传的图片，审核状态与审核信息仅对本人可见。
     *
     * @param ownerId 当前登录用户 ID，同时作为上传者筛选条件
     * @param request 名称、分类、审核状态与分页参数
     * @return 图片信息列表、本人图片总数与分页参数
     */
    @Override
    public MyImagePageVo pageMyImages(Long ownerId, MyImageQueryRequest request) {
        ThrowUtils.throwIf(ownerId == null || ownerId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        var query = Wrappers.<Image>lambdaQuery()
                .eq(Image::getUploaderId, ownerId)
                .eq(request.getAuditStatus() != null, Image::getAuditStatus, request.getAuditStatus())
                .eq(request.getCategory() != null, Image::getCategory, request.getCategory())
                .apply(request.getName() != null, "name LIKE {0} ESCAPE '!'", containsPattern(request.getName()))
                .orderByDesc(Image::getId);
        Page<Image> result = imageMapper.selectPage(new Page<>(request.getPage(), request.getPageSize()), query);
        // 复用地址组装逻辑，再投影到包含审核状态的本人物图片字段白名单。
        List<MyImageVo> records = result.getRecords().stream()
                .map(image -> BeanUtil.copyProperties(toAdminImageVo(image), MyImageVo.class)).toList();
        return new MyImagePageVo(records, result.getTotal(), request.getPage(), request.getPageSize());
    }

    /**
     * 校验管理员和用户查询共用的包含式创建时间范围。
     *
     * @param start 可选的本地时间下限
     * @param end 可选的本地时间上限
     */
    private static void validateCreatedAtRange(LocalDateTime start, LocalDateTime end) {
        ThrowUtils.throwIf(start != null && end != null && start.isAfter(end),
                ErrorCode.VALIDATION_FAILED, "创建时间下限不能晚于上限");
    }

    /**
     * 局部更新元数据，提供上传 URL 时同时替换图片，管理员编辑刷新 edit_time。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param request 携带目标图片 ID 与可更新字段，省略或 null 表示保留
     */
    @Override
    public void updateByAdmin(Long operatorId, AdminImageUpdateRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        Long id = request == null ? null : request.getId();
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        // 空字符串清空说明、分类，以及空数组清空标签，均属于有效更新；目标 ID 不计入可更新字段。
        ThrowUtils.throwIf(BeanUtil.isEmpty(request, "id"),
                ErrorCode.VALIDATION_FAILED, "至少提交一个可更新字段");
        Image update = new Image();
        update.setId(id);
        BeanUtil.copyProperties(request, update,
                CopyOptions.create().ignoreNullValue().setIgnoreProperties("tags", "imageUrl", "imageMeta"));
        // 仅校验本次提交的名称，未提交时保持数据库原值。
        if (request.getName() != null) {
            ImageNameUtil.validate(request.getName());
        }
        if (request.getTags() != null) {
            update.setTags(normalizeTags(request.getTags()));
        }
        if (request.getImageUrl() != null) {
            ThrowUtils.throwIf(!StringUtils.hasText(request.getImageUrl()), ErrorCode.VALIDATION_FAILED);
            BeanUtil.copyProperties(resolveUploadedImage(request.getImageUrl(), request.getImageMeta()), update);
        } else {
            ThrowUtils.throwIf(request.getImageMeta() != null, ErrorCode.VALIDATION_FAILED,
                    "提交图片属性时必须同时提交图片 URL");
        }
        // 管理员修改后自动通过并记录审核信息；同一条 SQL 保存数据并用数据库当前本地时间刷新编辑时间。
        Image audit = buildAuditSnapshot(operatorId, true);
        ThrowUtils.throwIf(imageMapper.update(update, Wrappers.<Image>lambdaUpdate()
                        .eq(Image::getId, id)
                        .setSql("edit_time = CURRENT_TIMESTAMP(3)")
                        .set(Image::getAuditStatus, audit.getAuditStatus())
                        .set(Image::getAuditMessage, audit.getAuditMessage())
                        .set(Image::getAuditorId, audit.getAuditorId())
                        .set(Image::getAuditTime, audit.getAuditTime())) != 1,
                ErrorCode.RESOURCE_NOT_FOUND);
    }

    /**
     * 局部更新本人上传的图片，可选地通过上传 URL 替换图片，保存后图片回到待审核。
     *
     * @param operatorId 当前登录用户 ID，同时用于校验图片归属
     * @param request 携带目标图片 ID 与可更新字段，省略或 null 表示保留
     */
    @Override
    public void updateByUser(Long operatorId, UserImageUpdateRequest request) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        Long id = request == null ? null : request.getId();
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        // 空字符串清空说明、分类，以及空数组清空标签，均属于有效更新；目标 ID 不计入可更新字段。
        ThrowUtils.throwIf(BeanUtil.isEmpty(request, "id"),
                ErrorCode.VALIDATION_FAILED, "至少提交一个可更新字段");
        Image existing = imageMapper.selectById(id);
        ThrowUtils.throwIf(existing == null, ErrorCode.RESOURCE_NOT_FOUND);
        ThrowUtils.throwIf(!operatorId.equals(existing.getUploaderId()), ErrorCode.ACCESS_DENIED,
                "只能修改自己上传的图片");
        Image update = new Image();
        update.setId(id);
        BeanUtil.copyProperties(request, update, CopyOptions.create().ignoreNullValue()
                .setIgnoreProperties("tags", "imageUrl", "imageMeta", "signature"));
        // 仅校验本次提交的名称，未提交时保持数据库原值。
        if (request.getName() != null) {
            ImageNameUtil.validate(request.getName());
        }
        if (request.getTags() != null) {
            update.setTags(normalizeTags(request.getTags()));
        }
        if (request.getImageUrl() != null) {
            ThrowUtils.throwIf(!StringUtils.hasText(request.getImageUrl()), ErrorCode.VALIDATION_FAILED);
            // 用户替换图片必须携带上传签名，只有管理员入口信任直传的 URL。
            ThrowUtils.throwIf(!StringUtils.hasText(request.getSignature()), ErrorCode.VALIDATION_FAILED,
                    "替换图片时必须提交上传签名");
            imageUploadSignature.verify(operatorId, request.getImageUrl(), request.getImageMeta(),
                    request.getSignature());
            BeanUtil.copyProperties(resolveUploadedImage(request.getImageUrl(), request.getImageMeta()), update);
        } else {
            ThrowUtils.throwIf(request.getImageMeta() != null || StringUtils.hasText(request.getSignature()),
                    ErrorCode.VALIDATION_FAILED, "提交图片属性或上传签名时必须同时提交图片 URL");
        }
        // 用户编辑后重新进入待审核，审核信息、审核人和审核时间显式置空；更新条件同时校验图片归属。
        Image audit = buildAuditSnapshot(operatorId, false);
        int updated = imageMapper.update(update, Wrappers.<Image>lambdaUpdate()
                .eq(Image::getId, id)
                .eq(Image::getUploaderId, operatorId)
                .setSql("edit_time = CURRENT_TIMESTAMP(3)")
                .set(Image::getAuditStatus, audit.getAuditStatus())
                .set(Image::getAuditMessage, audit.getAuditMessage())
                .set(Image::getAuditorId, audit.getAuditorId())
                .set(Image::getAuditTime, audit.getAuditTime()));
        ThrowUtils.throwIf(updated != 1, ErrorCode.RESOURCE_NOT_FOUND);
        log.info("User updated image: operatorId={}, imageId={}", operatorId, id);
    }

    /**
     * 删除本人上传的图片，先按归属校验再逻辑删除，避免越权删除他人图片。
     *
     * @param operatorId 当前登录用户 ID，同时用于校验图片归属
     * @param id 目标图片 ID
     */
    @Override
    public void deleteByUser(Long operatorId, Long id) {
        ThrowUtils.throwIf(operatorId == null || operatorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        Image existing = imageMapper.selectById(id);
        ThrowUtils.throwIf(existing == null, ErrorCode.RESOURCE_NOT_FOUND);
        ThrowUtils.throwIf(!operatorId.equals(existing.getUploaderId()), ErrorCode.ACCESS_DENIED,
                "只能删除自己上传的图片");
        // 逻辑删除沿用全局配置，单条更新使用自动提交。
        int deleted = imageMapper.deleteById(id);
        ThrowUtils.throwIf(deleted == 0, ErrorCode.RESOURCE_NOT_FOUND);
        log.info("User deleted image: operatorId={}, imageId={}", operatorId, id);
    }

    /**
     * 解析原图 URL 并合并上传响应回传的图片属性，保存图片时不再访问对象存储。
     * URL 校验归属并推导对象键，创建入口已对上传属性完成签名校验。
     *
     * @param imageUrl 上传接口返回的原图 URL
     * @param meta 上传接口随 URL 返回的图片属性
     * @return 包含对象键和图片属性的上传信息
     */
    private ImageUploadVo resolveUploadedImage(String imageUrl, ImageUploadMetaRequest meta) {
        ImageUploadVo uploaded = cosManager.parseUploadedImageUrl(imageUrl);
        ThrowUtils.throwIf(meta == null, ErrorCode.VALIDATION_FAILED, "缺少图片属性，请重新调用上传接口");
        uploaded.setWidth(meta.getWidth());
        uploaded.setHeight(meta.getHeight());
        uploaded.setFormat(meta.getFormat());
        uploaded.setFileSize(meta.getFileSize());
        // 原始文件名可省略，缺失时回退为对象键中的文件名。
        uploaded.setOriginalFilename(StringUtils.hasText(meta.getOriginalFilename())
                ? meta.getOriginalFilename() : StringUtils.getFilename(uploaded.getOriginalObjectKey()));
        return uploaded;
    }

    /**
     * 审核图片，以提交前读到的审核状态作为条件更新，避免多位管理员同时审核时互相覆盖。
     *
     * @param auditorId 已通过管理员鉴权的审核人 ID
     * @param request 目标图片 ID、审核结论、提交前审核状态和审核信息
     */
    @Override
    public void auditByAdmin(Long auditorId, AdminImageAuditRequest request) {
        ThrowUtils.throwIf(auditorId == null || auditorId <= 0, ErrorCode.INVALID_ACCESS_TOKEN);
        ThrowUtils.throwIf(request == null, ErrorCode.VALIDATION_FAILED);
        Long id = request.getId();
        Integer auditStatus = request.getAuditStatus();
        Integer expectedAuditStatus = request.getExpectedAuditStatus();
        ThrowUtils.throwIf(id == null || id <= 0, ErrorCode.VALIDATION_FAILED);
        ThrowUtils.throwIf(auditStatus == null
                        || (auditStatus != ImageConstant.AUDIT_STATUS_APPROVED
                        && auditStatus != ImageConstant.AUDIT_STATUS_REJECTED),
                ErrorCode.VALIDATION_FAILED, "审核结论只能是通过或不通过");
        ThrowUtils.throwIf(expectedAuditStatus == null || expectedAuditStatus < 0 || expectedAuditStatus > 2,
                ErrorCode.VALIDATION_FAILED, "提交前审核状态不合法");
        String auditMessage = StringUtils.hasText(request.getAuditMessage())
                ? request.getAuditMessage().strip() : null;
        ThrowUtils.throwIf(auditStatus == ImageConstant.AUDIT_STATUS_REJECTED && auditMessage == null,
                ErrorCode.VALIDATION_FAILED, "审核不通过时必须填写审核信息");
        // 通过时清空历史审核信息，避免驳回原因残留；逻辑删除条件由 MyBatis-Plus 自动追加。
        // 以提交前读到的审核状态作为更新条件，状态已被他人改变时更新不到任何行。
        LocalDateTime auditTime = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        int updated = imageMapper.update(Wrappers.<Image>lambdaUpdate()
                .eq(Image::getId, id)
                .eq(Image::getAuditStatus, expectedAuditStatus)
                .set(Image::getAuditStatus, auditStatus)
                .set(Image::getAuditMessage,
                        auditStatus == ImageConstant.AUDIT_STATUS_APPROVED ? null : auditMessage)
                .set(Image::getAuditorId, auditorId)
                .set(Image::getAuditTime, auditTime));
        if (updated != 1) {
            // 更新未命中时区分「记录不存在或已删除」与「已被其他管理员处理」，前端据此刷新队列。
            Image current = imageMapper.selectById(id);
            ThrowUtils.throwIf(current == null, ErrorCode.RESOURCE_NOT_FOUND);
            log.warn("Audit conflict: auditorId={}, imageId={}, expectedAuditStatus={}, currentAuditStatus={}",
                    auditorId, id, expectedAuditStatus, current.getAuditStatus());
            ThrowUtils.throwException(ErrorCode.CONFLICT, "该图片已被审核，或被其他管理员处理，请刷新后重试");
        }
        log.info("Admin audited image: auditorId={}, imageId={}, auditStatus={}", auditorId, id, auditStatus);
    }

    /**
     * 批量读取多个用户各自最新审核通过的图片压缩图地址。
     *
     * @param uploaderIds 图片上传者 ID 集合
     * @param limitPerUser 每个用户最多返回的图片数量
     * @return 用户 ID 到按创建时间倒序的长期压缩图地址的映射
     */
    @Override
    public Map<Long, List<String>> listLatestApprovedThumbnailUrls(Collection<Long> uploaderIds, int limitPerUser) {
        ThrowUtils.throwIf(limitPerUser <= 0, ErrorCode.VALIDATION_FAILED);
        if (uploaderIds == null || uploaderIds.isEmpty()) {
            return Map.of();
        }
        // 数据库按用户分组各取最新若干张，Java 侧只负责拼接长期地址并按用户归类。
        List<UploaderThumbnailRow> rows = imageMapper.selectLatestApprovedThumbnails(uploaderIds, limitPerUser);
        Map<Long, List<String>> result = new HashMap<>();
        for (UploaderThumbnailRow row : rows) {
            result.computeIfAbsent(row.getUploaderId(), key -> new ArrayList<>())
                    .add(cosUtil.getObjectUrl(row.getThumbnailObjectKey()));
        }
        return result;
    }

    /**
     * 查询给定来源地址中已经导入且未逻辑删除的图片地址，供批量导入去重使用。
     *
     * @param sourceUrls 候选来源地址集合
     * @return 已存在的来源地址集合，入参为空时返回空集合
     */
    @Override
    public Set<String> findImportedSourceUrls(Collection<String> sourceUrls) {
        if (sourceUrls == null || sourceUrls.isEmpty()) {
            return Set.of();
        }
        // 逻辑删除条件由 MyBatis-Plus 自动追加，已删除图片不阻止重新导入。
        List<Image> rows = imageMapper.selectList(Wrappers.<Image>lambdaQuery()
                .select(Image::getSourceUrl)
                .in(Image::getSourceUrl, sourceUrls));
        return rows.stream()
                .map(Image::getSourceUrl)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * 将对象键补全为前端可直接访问的长期地址，并组装管理视角详情。
     *
     * @param image 已读出的图片实体
     * @return 包含完整图片地址和审核信息的详情
     */
    private AdminImageVo toAdminImageVo(Image image) {
        AdminImageVo vo = new AdminImageVo();
        // 同名字段及本地日期时间直接拷贝，图片地址按对象键拼接长期访问地址。
        BeanUtil.copyProperties(image, vo, CopyOptions.create().setIgnoreNullValue(true));
        vo.setOriginalUrl(cosUtil.getObjectUrl(image.getOriginalObjectKey()));
        vo.setThumbnailUrl(StringUtils.hasText(image.getThumbnailObjectKey())
                ? cosUtil.getObjectUrl(image.getThumbnailObjectKey())
                : null);
        return vo;
    }

    /**
     * 去除标签首尾空白、过滤空标签并去重，无标签时返回空列表。
     *
     * @param tags 调用方提交的标签列表，可为空
     * @return 可直接写入 JSON 列的标签列表
     */
    private static List<String> normalizeTags(List<String> tags) {
        if (tags == null) {
            return List.of();
        }
        return tags.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    /**
     * 将名称或分类片段转换为字面包含匹配参数，转义 SQL LIKE 的特殊字符。
     *
     * @param value 已规整的搜索片段，为 null 时表示未指定条件
     * @return 包含前后通配符的转义参数，未指定条件时返回 null
     */
    private static String containsPattern(String value) {
        return value == null ? null : "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
