package com.blank.imagecloud.controller;

import com.blank.imagecloud.annotation.AuthCheck;
import com.blank.imagecloud.common.CurrentUserContext;
import com.blank.imagecloud.common.ResultUtil;
import com.blank.imagecloud.constant.PlatformRole;
import com.blank.imagecloud.models.vo.analytics.UserAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminAnalyticsOverviewVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminGalleryAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminSpaceAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUploadAnalyticsVo;
import com.blank.imagecloud.models.vo.analytics.admin.AdminUserAnalyticsVo;
import com.blank.imagecloud.response.Response;
import com.blank.imagecloud.service.AnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 提供数据看板统计接口，包含个人维度与管理端全局维度。 */
@Tag(name = "数据分析")
@RestController
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    /**
     * 返回当前登录用户的上传、审核、收藏与 AI 使用统计。
     *
     * @param days 趋势统计天数，取值 1 到 365，默认 30
     * @param response 用于设置禁止缓存的响应头
     * @return 个人数据看板
     */
    @GetMapping(value = "/api/analytics/me", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取个人数据分析",
            description = "统计当前登录用户的图片、审核、收藏与 AI 使用情况，趋势覆盖指定天数。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4001 表示统计区间无效。")
    public Response<UserAnalyticsVo> getMyAnalytics(
            @Parameter(description = "趋势统计天数，1 到 365", example = "30")
            @RequestParam(value = "days", defaultValue = "30") int days,
            HttpServletResponse response) {
        UserAnalyticsVo result = analyticsService.getUserAnalytics(CurrentUserContext.requireUserId(), days);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 返回管理端全局概览，包含用户、图片、公共图库、空间与 AI 使用统计。
     *
     * @param days 趋势统计天数，取值 1 到 365，默认 30
     * @param refresh 为 true 时跳过读缓存并重新计算
     * @param response 用于设置禁止缓存的响应头
     * @return 管理端全局概览
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/api/admin/analytics/overview", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取管理端全局概览",
            description = "统计全平台用户、图片、公共图库、空间与 AI 使用情况，结果缓存十分钟。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4001 表示统计区间无效。")
    public Response<AdminAnalyticsOverviewVo> getAdminOverview(
            @Parameter(description = "趋势统计天数，1 到 365", example = "30")
            @RequestParam(value = "days", defaultValue = "30") int days,
            @Parameter(description = "为 true 时跳过读缓存并重新计算", example = "false")
            @RequestParam(value = "refresh", defaultValue = "false") boolean refresh,
            HttpServletResponse response) {
        AdminAnalyticsOverviewVo result = analyticsService.getAdminAnalyticsOverview(days, refresh);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 返回管理端公共图库统计，包含规模、审核、趋势、构成与榜单。
     *
     * @param days 趋势统计天数，取值 1 到 365，默认 30
     * @param refresh 为 true 时跳过读缓存并重新计算
     * @param response 用于设置禁止缓存的响应头
     * @return 公共图库统计
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/api/admin/analytics/gallery", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取管理端公共图库统计",
            description = "统计公共图库规模、审核、构成与榜单，结果缓存十分钟。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4001 表示统计区间无效。")
    public Response<AdminGalleryAnalyticsVo> getAdminGallery(
            @Parameter(description = "趋势统计天数，1 到 365", example = "30")
            @RequestParam(value = "days", defaultValue = "30") int days,
            @Parameter(description = "为 true 时跳过读缓存并重新计算", example = "false")
            @RequestParam(value = "refresh", defaultValue = "false") boolean refresh,
            HttpServletResponse response) {
        AdminGalleryAnalyticsVo result = analyticsService.getAdminGalleryAnalytics(days, refresh);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 返回管理端空间统计，包含规模、容量利用率、增长趋势与用量排行。
     *
     * @param days 趋势统计天数，取值 1 到 365，默认 30
     * @param refresh 为 true 时跳过读缓存并重新计算
     * @param response 用于设置禁止缓存的响应头
     * @return 空间统计
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/api/admin/analytics/spaces", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取管理端空间统计",
            description = "统计空间规模、容量利用率与用量排行，结果缓存十分钟。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4001 表示统计区间无效。")
    public Response<AdminSpaceAnalyticsVo> getAdminSpaces(
            @Parameter(description = "趋势统计天数，1 到 365", example = "30")
            @RequestParam(value = "days", defaultValue = "30") int days,
            @Parameter(description = "为 true 时跳过读缓存并重新计算", example = "false")
            @RequestParam(value = "refresh", defaultValue = "false") boolean refresh,
            HttpServletResponse response) {
        AdminSpaceAnalyticsVo result = analyticsService.getAdminSpaceAnalytics(days, refresh);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 返回管理端用户统计，包含规模、角色状态、增长趋势与上传集中度。
     *
     * @param days 趋势统计天数，取值 1 到 365，默认 30
     * @param refresh 为 true 时跳过读缓存并重新计算
     * @param response 用于设置禁止缓存的响应头
     * @return 用户统计
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/api/admin/analytics/users", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取管理端用户统计",
            description = "统计用户规模、角色状态、增长趋势与上传集中度，结果缓存十分钟。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4001 表示统计区间无效。")
    public Response<AdminUserAnalyticsVo> getAdminUsers(
            @Parameter(description = "趋势统计天数，1 到 365", example = "30")
            @RequestParam(value = "days", defaultValue = "30") int days,
            @Parameter(description = "为 true 时跳过读缓存并重新计算", example = "false")
            @RequestParam(value = "refresh", defaultValue = "false") boolean refresh,
            HttpServletResponse response) {
        AdminUserAnalyticsVo result = analyticsService.getAdminUserAnalytics(days, refresh);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 返回管理端上传行为统计，包含趋势、时段、来源、格式与大小。
     *
     * @param days 趋势统计天数，取值 1 到 365，默认 30
     * @param refresh 为 true 时跳过读缓存并重新计算
     * @param response 用于设置禁止缓存的响应头
     * @return 上传行为统计
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/api/admin/analytics/uploads", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取管理端上传行为统计",
            description = "统计全平台上传趋势、时段分布、来源、格式与大小，结果缓存十分钟。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4001 表示统计区间无效。")
    public Response<AdminUploadAnalyticsVo> getAdminUploads(
            @Parameter(description = "趋势统计天数，1 到 365", example = "30")
            @RequestParam(value = "days", defaultValue = "30") int days,
            @Parameter(description = "为 true 时跳过读缓存并重新计算", example = "false")
            @RequestParam(value = "refresh", defaultValue = "false") boolean refresh,
            HttpServletResponse response) {
        AdminUploadAnalyticsVo result = analyticsService.getAdminUploadAnalytics(days, refresh);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }
}
