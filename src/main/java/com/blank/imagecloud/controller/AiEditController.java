package com.blank.imagecloud.controller;

import com.blank.imagecloud.annotation.AuthCheck;
import com.blank.imagecloud.common.CurrentUserContext;
import com.blank.imagecloud.common.ResultUtil;
import com.blank.imagecloud.constant.AiEditFeature;
import com.blank.imagecloud.constant.PlatformRole;
import com.blank.imagecloud.models.dto.other.AiEditRequest;
import com.blank.imagecloud.models.vo.ai.AiEditQuotaVo;
import com.blank.imagecloud.models.vo.ai.AiEditTaskVo;
import com.blank.imagecloud.response.Response;
import com.blank.imagecloud.service.AiEditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 提供 AI 改图的任务提交、状态查询、取消与额度查询接口。
 * 图片只写入临时目录，不进入图库、不扣空间容量；提交任务要求 VIP 或管理员身份。
 */
@Tag(name = "AI 改图")
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiEditController {

    private final AiEditService aiEditService;

    /**
     * 提交 AI 改图任务并立即返回任务状态，生成过程异步执行。
     *
     * @param file 待处理的原图，最多 20MB
     * @param feature 功能类型，EXPAND 扩图、MATTING 抠图、INPAINT 局部消除
     * @param mask 涂抹图，仅局部消除必填，白色为待编辑区域
     * @param prompt 提示词，扩图与消除可为空
     * @param expandDirection 扩图方向，ALL、HORIZONTAL 或 VERTICAL
     * @param expandScale 扩图比例，范围 1.05 到 2.0
     * @param response 用于设置缓存控制响应头
     * @return 新建任务的状态
     */
    @PostMapping(value = "/tasks", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "提交 AI 改图任务",
            description = "上传原图与参数后异步生成，结果只在临时目录保留 24 小时，不进入图库。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 成功，4030 无权限，4095 已有任务进行中，4220 内容违规，"
                    + "4290 额度不足，4130 文件过大，4150 格式不支持，5031 AI 服务不可用。")
    @AuthCheck(PlatformRole.VIP)
    public Response<AiEditTaskVo> submit(
            @Parameter(description = "待处理图片，最多 20MB", required = true,
                    schema = @Schema(type = "string", format = "binary"))
            @RequestPart("file") MultipartFile file,
            @Parameter(description = "功能类型", required = true) @RequestParam("feature") AiEditFeature feature,
            @Parameter(description = "涂抹图，仅局部消除必填",
                    schema = @Schema(type = "string", format = "binary"))
            @RequestPart(value = "mask", required = false) MultipartFile mask,
            @Parameter(description = "提示词，最多 800 个字符") @RequestParam(value = "prompt", required = false) String prompt,
            @Parameter(description = "扩图方向，ALL、HORIZONTAL 或 VERTICAL")
            @RequestParam(value = "expandDirection", required = false) String expandDirection,
            @Parameter(description = "扩图比例，范围 1.05 到 2.0")
            @RequestParam(value = "expandScale", required = false) Double expandScale,
            HttpServletResponse response) {
        AiEditRequest request = new AiEditRequest();
        request.setFeature(feature);
        request.setFile(file);
        request.setMask(mask);
        request.setPrompt(prompt);
        request.setExpandDirection(expandDirection);
        request.setExpandScale(expandScale);
        AiEditTaskVo task = aiEditService.submit(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(task);
    }

    /**
     * 查询本人发起的任务状态与结果地址。
     *
     * @param id 任务 ID
     * @param response 用于设置缓存控制响应头
     * @return 任务状态
     */
    @GetMapping(value = "/tasks/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询 AI 改图任务",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<AiEditTaskVo> getTask(
            @Parameter(description = "任务 ID", example = "1") @PathVariable("id") Long id,
            HttpServletResponse response) {
        AiEditTaskVo task = aiEditService.getTask(CurrentUserContext.requireUserId(), id);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(task);
    }

    /**
     * 以 SSE 订阅任务进度，状态变化时推送一次，任务结束后连接自动关闭。
     *
     * @param id 任务 ID
     * @return SSE 连接
     */
    @GetMapping(value = "/tasks/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "订阅 AI 改图任务进度",
            description = "连接建立后先推送当前状态，随后每次状态变化推送一次，任务结束自动关闭。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", description = "事件流，data 为任务状态 JSON。")
    public SseEmitter streamTask(
            @Parameter(description = "任务 ID", example = "1") @PathVariable("id") Long id) {
        return aiEditService.streamTask(CurrentUserContext.requireUserId(), id);
    }

    /**
     * 取消本人进行中的任务，失败与取消不计入月度点数。
     *
     * @param id 任务 ID
     * @return 表示取消成功的响应
     */
    @PostMapping(value = "/tasks/{id}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "取消 AI 改图任务",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> cancel(
            @Parameter(description = "任务 ID", example = "1") @PathVariable("id") Long id) {
        aiEditService.cancel(CurrentUserContext.requireUserId(), id);
        return ResultUtil.ok();
    }

    /**
     * 查询当月可用额度与各功能可生成次数，普通用户返回不可用状态。
     *
     * @param response 用于设置缓存控制响应头
     * @return 额度信息
     */
    @GetMapping(value = "/quota", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询 AI 改图额度",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<AiEditQuotaVo> getQuota(HttpServletResponse response) {
        AiEditQuotaVo quota = aiEditService.getQuota(CurrentUserContext.requireUserId());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(quota);
    }
}
