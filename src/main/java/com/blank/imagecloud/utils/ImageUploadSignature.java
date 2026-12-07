package com.blank.imagecloud.utils;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.models.dto.image.ImageUploadMetaRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Base64;

/** 对用户上传结果签名并验签，复用现有 RSA 密钥保护上传属性与用户的绑定关系。 */
@Component
@RequiredArgsConstructor
public class ImageUploadSignature {
    private final RSAKey jwtSigningKey;
    private final ObjectMapper objectMapper;

    /**
     * 为上传者、原图 URL 与规范化图片属性生成签名。
     *
     * @param userId 当前上传者 ID
     * @param imageUrl 原图完整访问地址
     * @param meta 上传阶段识别并规范化的图片属性
     * @return 可原样随创建请求提交的 URL 安全 Base64 签名
     */
    public String sign(Long userId, String imageUrl, ImageUploadMetaRequest meta) {
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(jwtSigningKey.toRSAPrivateKey());
            signer.update(payload(userId, imageUrl, meta));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
        } catch (GeneralSecurityException | JOSEException | IOException exception) {
            throw new IllegalStateException("Failed to sign image upload result", exception);
        }
    }

    /**
     * 校验当前用户提交的上传结果，拒绝缺失、被修改或属于其他用户的上传属性。
     *
     * @param userId 当前登录用户 ID
     * @param imageUrl 请求中的原图访问地址
     * @param meta 请求中的规范化图片属性
     * @param signature 上传接口返回的签名
     */
    public void verify(Long userId, String imageUrl, ImageUploadMetaRequest meta, String signature) {
        ThrowUtils.throwIf(userId == null || !StringUtils.hasText(imageUrl) || meta == null
                || !StringUtils.hasText(signature), ErrorCode.VALIDATION_FAILED, "缺少完整的上传结果及签名");
        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(jwtSigningKey.toRSAPublicKey());
            verifier.update(payload(userId, imageUrl, meta));
            ThrowUtils.throwIf(!verifier.verify(Base64.getUrlDecoder().decode(signature)),
                    ErrorCode.VALIDATION_FAILED, "上传结果校验失败，请重新上传");
        } catch (IllegalArgumentException | SignatureException exception) {
            ThrowUtils.throwException(ErrorCode.VALIDATION_FAILED, "上传结果签名无效，请重新上传");
        } catch (GeneralSecurityException | JOSEException | IOException exception) {
            throw new IllegalStateException("Failed to verify image upload result", exception);
        }
    }

    /**
     * 按固定字段顺序序列化签名内容，数组中的用途标识用于区分其他 RSA 签名场景。
     *
     * @param userId 上传者 ID
     * @param imageUrl 原图访问地址
     * @param meta 规范化图片属性
     * @return 确定顺序的签名字节
     * @throws IOException 序列化失败时抛出
     */
    private byte[] payload(Long userId, String imageUrl, ImageUploadMetaRequest meta) throws IOException {
        return objectMapper.writeValueAsBytes(new Object[]{"image-upload", userId, imageUrl,
                meta.getWidth(), meta.getHeight(), meta.getFormat(), meta.getFileSize(), meta.getAve(),
                meta.getOriginalFilename()});
    }
}
