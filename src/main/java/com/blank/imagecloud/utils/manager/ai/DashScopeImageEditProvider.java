package com.blank.imagecloud.utils.manager.ai;

import com.blank.imagecloud.common.ThrowUtils;
import com.blank.imagecloud.config.AiEditProperties;
import com.blank.imagecloud.constant.AiEditFeature;
import com.blank.imagecloud.constant.AiEditProvider;
import com.blank.imagecloud.constant.AiEditTaskStatus;
import com.blank.imagecloud.exception.ErrorCode;
import com.blank.imagecloud.models.dto.other.ai.AiEditPollResult;
import com.blank.imagecloud.models.dto.other.ai.AiEditSubmitResult;
import com.blank.imagecloud.models.dto.other.ai.AiImageEditCommand;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 阿里云百炼万相通用图像编辑适配器。
 * 扩图与局部消除共用同一异步任务接口，提交后轮询 /api/v1/tasks/{taskId} 获取结果。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DashScopeImageEditProvider implements AiImageEditProvider {

    /** 创建异步任务的接口路径。 */
    private static final String CREATE_PATH = "/api/v1/services/aigc/image2image/image-synthesis";

    /** 查询异步任务结果的接口路径。 */
    private static final String TASK_PATH = "/api/v1/tasks/{taskId}";

    private final AiEditProperties properties;

    @Override
    public AiEditProvider type() {
        return AiEditProvider.DASHSCOPE;
    }

    @Override
    public AiEditSubmitResult submit(AiImageEditCommand command) {
        ThrowUtils.throwIf(!StringUtils.hasText(properties.getDashscopeApiKey()),
                ErrorCode.AI_EDIT_PROVIDER_ERROR, "未配置百炼 API Key");
        ThrowUtils.throwIf(command.getFeature() == AiEditFeature.MATTING,
                ErrorCode.AI_EDIT_PROVIDER_ERROR, "抠图功能不支持百炼模型");

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("function", functionName(command.getFeature()));
        input.put("prompt", command.getPrompt());
        input.put("base_image_url", command.getBaseImageUrl());
        if (command.getFeature() == AiEditFeature.INPAINT) {
            ThrowUtils.throwIf(!StringUtils.hasText(command.getMaskImageUrl()),
                    ErrorCode.VALIDATION_FAILED, "缺少涂抹区域");
            input.put("mask_image_url", command.getMaskImageUrl());
        }

        Map<String, Object> parameters = new LinkedHashMap<>();
        if (command.getFeature() == AiEditFeature.EXPAND) {
            parameters.put("top_scale", command.getTopScale());
            parameters.put("bottom_scale", command.getBottomScale());
            parameters.put("left_scale", command.getLeftScale());
            parameters.put("right_scale", command.getRightScale());
        }
        parameters.put("n", 1);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getImageEditModel());
        body.put("input", input);
        body.put("parameters", parameters);

        try {
            JsonNode response = restClient().post().uri(CREATE_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getDashscopeApiKey())
                    .header("X-DashScope-Async", "enable")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            String taskId = response == null ? null : response.path("output").path("task_id").asText("");
            ThrowUtils.throwIf(!StringUtils.hasText(taskId),
                    ErrorCode.AI_EDIT_PROVIDER_ERROR, "模型未返回任务 ID");
            return AiEditSubmitResult.pending(taskId);
        } catch (RestClientResponseException exception) {
            log.error("DashScope submit failed, status={}, body={}",
                    exception.getStatusCode(), exception.getResponseBodyAsString());
            ThrowUtils.throwException(ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 服务提交失败，请稍后重试");
            return null;
        } catch (Exception exception) {
            log.error("DashScope submit failed unexpectedly", exception);
            ThrowUtils.throwException(ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 服务连接失败，请稍后重试");
            return null;
        }
    }

    @Override
    public AiEditPollResult poll(String providerTaskId) {
        ThrowUtils.throwIf(!StringUtils.hasText(providerTaskId),
                ErrorCode.AI_EDIT_PROVIDER_ERROR, "缺少模型任务 ID");
        AiEditPollResult result = new AiEditPollResult();
        try {
            JsonNode response = restClient().get().uri(TASK_PATH, providerTaskId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getDashscopeApiKey())
                    .retrieve()
                    .body(JsonNode.class);
            JsonNode output = response == null ? null : response.path("output");
            String taskStatus = output == null ? "" : output.path("task_status").asText("");
            switch (taskStatus) {
                case "SUCCEEDED" -> {
                    String url = output.path("results").path(0).path("url").asText("");
                    if (!StringUtils.hasText(url)) {
                        result.setStatus(AiEditTaskStatus.FAILED);
                        result.setErrorCode("EMPTY_RESULT");
                        result.setErrorMessage("模型未返回结果图");
                    } else {
                        result.setStatus(AiEditTaskStatus.SUCCEEDED);
                        result.setResultUrl(url);
                    }
                }
                case "FAILED", "CANCELED", "UNKNOWN" -> {
                    result.setStatus(AiEditTaskStatus.FAILED);
                    result.setErrorCode(output.path("code").asText("PROVIDER_FAILED"));
                    result.setErrorMessage(output.path("message").asText("AI 生成失败"));
                }
                default -> result.setStatus(AiEditTaskStatus.RUNNING);
            }
            return result;
        } catch (RestClientResponseException exception) {
            log.error("DashScope poll failed, taskId={}, status={}", providerTaskId, exception.getStatusCode());
            ThrowUtils.throwException(ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 任务查询失败，请稍后重试");
            return null;
        } catch (Exception exception) {
            log.error("DashScope poll failed unexpectedly, taskId={}", providerTaskId, exception);
            ThrowUtils.throwException(ErrorCode.AI_EDIT_PROVIDER_ERROR, "AI 任务查询失败，请稍后重试");
            return null;
        }
    }

    /**
     * 把功能类型映射为万相 function 参数。
     *
     * @param feature 功能类型
     * @return 厂商功能名称
     */
    private String functionName(AiEditFeature feature) {
        return switch (feature) {
            case EXPAND -> "expand";
            case INPAINT -> "description_edit_with_mask";
            case MATTING -> throw new IllegalArgumentException("抠图不使用百炼模型");
        };
    }

    /**
     * 创建带超时的百炼客户端，避免网络异常长时间阻塞工作线程。
     *
     * @return RestClient 实例
     */
    private RestClient restClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(60_000);
        return RestClient.builder()
                .baseUrl(properties.getDashscopeBaseUrl())
                .requestFactory(factory)
                .build();
    }
}
