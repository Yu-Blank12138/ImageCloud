package com.blank.imagecloud.utils.manager;

import cn.hutool.core.bean.BeanUtil;
import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.CosConfig;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.models.vo.image.ImageUploadVo;
import com.blank.imagecloud.utils.CosUtil;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.CIObject;
import com.qcloud.cos.model.ciModel.persistence.CIUploadResult;
import com.qcloud.cos.model.ciModel.persistence.ImageInfo;
import com.qcloud.cos.model.ciModel.persistence.PicOperations;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 封装图片上传业务：校验图片规则、生成对象键、调用数据万象生成展示图并解析上传结果。
 * 通用对象上传、下载和地址拼接委托给 {@link CosUtil}。
 */
@Component
@RequiredArgsConstructor
public class CosManager {

    /**
     * 本项目图片上传大小上限为 20MB。
     */
    private static final long MAX_UPLOAD_SIZE = 20L * 1024 * 1024;

    /**
     * 允许上传的图片文件后缀，统一转为小写后校验。
     */
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "tif", "tiff");

    /**
     * 展示图转换为 WebP，质量取原图质量和 80 的较小值。
     */
    private static final String COMPRESSION_RULE = "imageMogr2/format/webp/quality/80";

    private final CosUtil cosUtil;
    private final CosConfig cosConfig;

    /**
     * 上传原图并由数据万象同步生成展示用压缩图，取得云端识别的原图信息。
     * 校验文件后缀，在指定前缀下生成 yyyyMMdd_uuid.后缀 的对象键，日期使用服务器本地日期。
     * 调用方负责上传权限，图片格式、宽高等信息以数据万象返回结果为准。
     * 云端写入成功但原图信息或压缩结果缺失、无效时抛出业务异常。
     *
     * @param file 待上传的非空文件，大小不超过 20MB
     * @param uploadPrefix 存储前缀，例如 avatars/、images/ 或 spaces/1/，可省略末尾斜杠
     * @return 原图和压缩图对象键、原图大小及数据万象识别的原图基础信息
     */
    public ImageUploadVo uploadImage(MultipartFile file, String uploadPrefix) {
        ThrowUtils.throwIf(file == null || file.isEmpty(), ErrorCode.VALIDATION_FAILED, "上传文件不能为空");
        ThrowUtils.throwIf(!StringUtils.hasText(uploadPrefix), ErrorCode.VALIDATION_FAILED, "存储前缀不能为空");
        ThrowUtils.throwIf(file.getSize() > MAX_UPLOAD_SIZE, ErrorCode.PAYLOAD_TOO_LARGE, "上传图片大小不能超过 20MB");
        ThrowUtils.throwIf(!StringUtils.hasText(cosConfig.getBucket()), ErrorCode.INTERNAL_ERROR, "COS 存储桶未配置");

        String extension = StringUtils.getFilenameExtension(file.getOriginalFilename());
        extension = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        ThrowUtils.throwIf(!IMAGE_EXTENSIONS.contains(extension), ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                "仅支持 jpg、jpeg、png、webp、gif、bmp、tif、tiff 图片后缀");

        ThrowUtils.throwIf(file.getOriginalFilename().length() > 255,
                ErrorCode.VALIDATION_FAILED, "原始文件名不能超过 255 个字符");
        String filename = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "_" + UUID.randomUUID();
        String prefix = uploadPrefix.endsWith("/") ? uploadPrefix : uploadPrefix + "/";
        String originalObjectKey = prefix + filename + "." + extension;
        String thumbnailObjectKey = prefix + filename + "_compressed.webp";

        PicOperations operations = new PicOperations();
        operations.setIsPicInfo(1);
        PicOperations.Rule compression = new PicOperations.Rule();
        compression.setBucket(cosConfig.getBucket());
        // 以 / 开头表示桶内绝对路径，确保空间等多级前缀下的结果位置一致。
        compression.setFileId("/" + thumbnailObjectKey);
        compression.setRule(COMPRESSION_RULE);
        operations.setRules(List.of(compression));
        PutObjectResult uploadResult = cosUtil.uploadFile(file, originalObjectKey, operations);
        CIUploadResult ciResult = uploadResult.getCiUploadResult();
        ThrowUtils.throwIf(ciResult == null || ciResult.getOriginalInfo() == null
                        || ciResult.getOriginalInfo().getImageInfo() == null,
                ErrorCode.SERVICE_UNAVAILABLE, "数据万象未返回图片信息");

        ImageInfo imageInfo = ciResult.getOriginalInfo().getImageInfo();
        ThrowUtils.throwIf(imageInfo.getWidth() <= 0 || imageInfo.getHeight() <= 0
                        || !StringUtils.hasText(imageInfo.getFormat()),
                ErrorCode.SERVICE_UNAVAILABLE, "数据万象返回的图片信息无效");

        ThrowUtils.throwIf(ciResult.getProcessResults() == null
                        || ciResult.getProcessResults().getObjectList() == null
                        || ciResult.getProcessResults().getObjectList().isEmpty(),
                ErrorCode.SERVICE_UNAVAILABLE, "数据万象未返回压缩图");
        CIObject compressed = ciResult.getProcessResults().getObjectList().get(0);
        ThrowUtils.throwIf(compressed == null || !thumbnailObjectKey.equals(compressed.getKey())
                        || !"webp".equalsIgnoreCase(compressed.getFormat())
                        || compressed.getSize() == null || compressed.getSize() <= 0,
                ErrorCode.SERVICE_UNAVAILABLE, "数据万象返回的压缩图无效");

        ImageUploadVo result = BeanUtil.copyProperties(imageInfo, ImageUploadVo.class);
        result.setOriginalObjectKey(originalObjectKey);
        result.setThumbnailObjectKey(compressed.getKey());
        result.setOriginalFilename(file.getOriginalFilename());
        result.setFileSize(file.getSize());
        result.setFormat(imageInfo.getFormat().toLowerCase(Locale.ROOT));
        return result;
    }

    /**
     * 解析本项目图片存储路径下的原图 URL，推导原图和压缩图对象键。
     * 仅做地址校验与字符串推导，不访问对象存储；图片属性由上传响应回传给前端再随保存提交。
     *
     * @param imageUrl 本项目图片存储路径下的原图 URL
     * @return 仅包含原图、压缩图对象键的上传信息
     */
    public ImageUploadVo parseUploadedImageUrl(String imageUrl) {
        ThrowUtils.throwIf(!StringUtils.hasText(imageUrl), ErrorCode.VALIDATION_FAILED, "图片 URL 不能为空");
        URI uri = null;
        try {
            uri = URI.create(imageUrl);
        } catch (IllegalArgumentException exception) {
            ThrowUtils.throwException(ErrorCode.VALIDATION_FAILED, "图片 URL 格式无效");
        }
        String path = uri.getPath();
        ThrowUtils.throwIf(!"https".equalsIgnoreCase(uri.getScheme()) || path == null
                        || !path.matches("/images/[a-zA-Z0-9_-]+\\.(jpg|jpeg|png|webp|gif|bmp|tif|tiff)"),
                ErrorCode.VALIDATION_FAILED, "请使用图片上传接口返回的原图 URL");
        String objectKey = path.substring(1);
        URI expected = URI.create(cosUtil.getObjectUrl(objectKey));
        ThrowUtils.throwIf(!expected.getHost().equalsIgnoreCase(uri.getHost()) || expected.getPort() != uri.getPort()
                        || uri.getUserInfo() != null,
                ErrorCode.VALIDATION_FAILED, "图片 URL 不属于当前存储桶");
        ImageUploadVo result = new ImageUploadVo();
        result.setOriginalObjectKey(objectKey);
        result.setThumbnailObjectKey(objectKey.substring(0, objectKey.lastIndexOf('.')) + "_compressed.webp");
        return result;
    }
}
