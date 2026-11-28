package com.blank.imagecloud.utils;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.CosConfig;
import com.blank.imagecloud.exception.ErrorCode;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.exception.CosClientException;
import com.qcloud.cos.model.GetObjectRequest;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.ciModel.persistence.PicOperations;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 封装 COS 客户端的通用对象操作，包括流式上传、流式下载和长期访问地址拼接。
 * 仅处理存储层交互，不包含图片后缀、大小等业务规则。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CosUtil {

    private final COSClient cosClient;
    private final CosConfig cosConfig;

    /**
     * 执行底层流式上传并关闭输入流，相同对象键会覆盖已有对象。
     *
     * @param file 待上传的非空文件，调用方负责业务层面的格式与大小校验
     * @param objectKey 存储桶内的完整对象键，例如 images/uuid.jpg
     * @param operations 需要同步执行的图片处理参数，可为空表示普通对象上传
     * @return SDK 上传结果，供调用方读取数据万象处理信息
     */
    public PutObjectResult uploadFile(MultipartFile file, String objectKey, PicOperations operations) {
        ThrowUtils.throwIf(file == null || file.isEmpty(), ErrorCode.VALIDATION_FAILED, "上传文件不能为空");
        ThrowUtils.throwIf(!StringUtils.hasText(objectKey), ErrorCode.VALIDATION_FAILED, "对象键不能为空");
        requireBucket();

        ObjectMetadata metadata = new ObjectMetadata();
        // 已知长度可避免 SDK 为计算长度而将整个文件缓冲到内存。
        metadata.setContentLength(file.getSize());
        // 使用 ASCII 编码保存原文件名，后续提交 URL 时可从对象元数据恢复中文文件名。
        metadata.addUserMetadata("original-filename", Base64.getUrlEncoder().encodeToString(
                file.getOriginalFilename().getBytes(StandardCharsets.UTF_8)));
        metadata.setContentType(StringUtils.hasText(file.getContentType())
                ? file.getContentType() : MediaType.APPLICATION_OCTET_STREAM_VALUE);

        PutObjectResult result = null;
        try (InputStream inputStream = file.getInputStream()) {
            PutObjectRequest request = new PutObjectRequest(cosConfig.getBucket(), objectKey, inputStream, metadata);
            if (operations != null) {
                request.setPicOperations(operations);
            }
            result = cosClient.putObject(request);
        } catch (IOException | CosClientException exception) {
            log.error("Failed to upload file to COS, objectKey={}", objectKey, exception);
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, "文件上传失败，请稍后重试");
        }
        return result;
    }

    /**
     * 获取指定对象的下载输入流，由调用方读取并在结束时关闭以释放 COS 连接。
     * 接口调用方应先校验权限并设置下载响应头，再通过 try-with-resources 将流写入响应体。
     * 流读取阶段的 IOException 由调用方处理，包括客户端断开连接的情况。
     *
     * @param objectKey 存储桶内的完整对象键，例如 images/uuid.jpg
     * @return 已打开的 COS 对象输入流，调用方负责关闭
     */
    public InputStream downloadFile(String objectKey) {
        ThrowUtils.throwIf(!StringUtils.hasText(objectKey), ErrorCode.VALIDATION_FAILED, "对象键不能为空");
        requireBucket();

        InputStream inputStream = null;
        try {
            GetObjectRequest request = new GetObjectRequest(cosConfig.getBucket(), objectKey);
            // 将流的生命周期交给调用方，确保写入 HTTP 响应时连接仍然有效。
            inputStream = cosClient.getObject(request).getObjectContent();
        } catch (CosClientException exception) {
            log.error("Failed to download file from COS, objectKey={}", objectKey, exception);
            ThrowUtils.throwException(ErrorCode.SERVICE_UNAVAILABLE, "文件下载失败，请稍后重试");
        }
        return inputStream;
    }

    /**
     * 获取指定对象的长期访问地址。存储桶为公有读，地址不包含签名参数，可长期直接使用。
     *
     * @param objectKey 存储桶内的完整对象键，例如 images/uuid.jpg
     * @return 可直接访问的 HTTPS 地址
     */
    public String getObjectUrl(String objectKey) {
        ThrowUtils.throwIf(!StringUtils.hasText(objectKey), ErrorCode.VALIDATION_FAILED, "对象键不能为空");
        requireBucket();
        return cosClient.getObjectUrl(cosConfig.getBucket(), objectKey).toExternalForm();
    }

    /**
     * 拼接指定对象的限宽预览地址，由数据万象按需缩放并转为 WebP，不生成新的对象。
     * 原图宽度小于上限时不会放大，仅返回原尺寸的 WebP。
     *
     * @param objectKey 存储桶内的完整对象键，例如 images/uuid.jpg
     * @param maxWidth 预览图最大宽度，单位像素，必须大于零
     * @return 带图片处理参数的 HTTPS 地址
     */
    public String getPreviewUrl(String objectKey, int maxWidth) {
        ThrowUtils.throwIf(maxWidth <= 0, ErrorCode.VALIDATION_FAILED, "预览宽度必须大于零");
        return getObjectUrl(objectKey) + "?imageMogr2/thumbnail/" + maxWidth + "x/format/webp/quality/80";
    }

    /**
     * 校验存储桶配置存在，避免以空桶名调用 COS 客户端。
     */
    private void requireBucket() {
        ThrowUtils.throwIf(!StringUtils.hasText(cosConfig.getBucket()), ErrorCode.INTERNAL_ERROR, "COS 存储桶未配置");
    }
}
