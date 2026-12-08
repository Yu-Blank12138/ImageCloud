package com.blank.imagecloud.utils.manager.ai;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.constant.AiEditConstant;
import com.blank.imagecloud.constant.AiEditProvider;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.models.dto.other.ai.AiEditPollResult;
import com.blank.imagecloud.models.dto.other.ai.AiEditSubmitResult;
import com.blank.imagecloud.models.dto.other.ai.AiImageEditCommand;
import com.blank.imagecloud.utils.CosUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/**
 * 腾讯云数据万象智能抠图适配器。
 * 复用现有 COS 密钥，通过 ci-process=AIPicMatting 同步取得透明底 PNG 并转存到临时目录。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CosCiMattingProvider implements AiImageEditProvider {

    /** 数据万象通用抠图处理参数。 */
    private static final String CI_PROCESS = "AIPicMatting";

    private final CosUtil cosUtil;

    @Override
    public AiEditProvider type() {
        return AiEditProvider.COS_CI;
    }

    @Override
    public AiEditSubmitResult submit(AiImageEditCommand command) {
        String resultObjectKey = AiEditConstant.RESULT_PREFIX + "matting_" + UUID.randomUUID() + ".png";
        try (InputStream processed = cosUtil.downloadWithCiProcess(command.getInputObjectKey(), CI_PROCESS)) {
            ThrowUtils.throwIf(processed == null, ErrorCode.AI_EDIT_PROVIDER_ERROR, "抠图结果为空");
            byte[] content = processed.readAllBytes();
            ThrowUtils.throwIf(content.length == 0, ErrorCode.AI_EDIT_PROVIDER_ERROR, "抠图结果为空");
            try (InputStream inputStream = new ByteArrayInputStream(content)) {
                cosUtil.uploadStream(inputStream, content.length, MediaType.IMAGE_PNG_VALUE, resultObjectKey);
            }
        } catch (IOException exception) {
            log.error("Failed to read COS CI matting result", exception);
            ThrowUtils.throwException(ErrorCode.AI_EDIT_PROVIDER_ERROR, "抠图处理失败，请稍后重试");
        }
        return AiEditSubmitResult.completed(cosUtil.getObjectUrl(resultObjectKey));
    }

    @Override
    public AiEditPollResult poll(String providerTaskId) {
        throw new UnsupportedOperationException("抠图任务同步完成，不支持轮询");
    }
}
