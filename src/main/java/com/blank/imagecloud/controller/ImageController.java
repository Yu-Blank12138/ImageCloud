package com.blank.imagecloud.controller;

import com.blank.imagecloud.annotation.AuthCheck;
import com.blank.imagecloud.common.CurrentUserContext;
import com.blank.imagecloud.common.ResultUtil;

import com.blank.imagecloud.constant.PlatformRole;
import com.blank.imagecloud.models.dto.image.AdminImageAuditRequest;
import com.blank.imagecloud.models.dto.image.AdminImageImportRequest;
import com.blank.imagecloud.models.dto.image.FavoriteQueryRequest;
import com.blank.imagecloud.models.dto.image.ImageCreateRequest;
import com.blank.imagecloud.models.dto.image.ImageQueryRequest;
import com.blank.imagecloud.models.dto.image.ImageSearchRequest;
import com.blank.imagecloud.models.vo.image.FavoriteImagePageVo;
import com.blank.imagecloud.models.vo.image.FavoriteToggleVo;
import com.blank.imagecloud.models.vo.image.ImageDetailVo;
import com.blank.imagecloud.models.vo.image.ImagePageVo;
import com.blank.imagecloud.models.vo.image.AdminImageVo;
import com.blank.imagecloud.models.dto.image.AdminImageQueryRequest;
import com.blank.imagecloud.models.dto.image.AdminImageUpdateRequest;
import com.blank.imagecloud.models.dto.image.MyImageQueryRequest;
import com.blank.imagecloud.models.dto.image.SpaceImageQueryRequest;
import com.blank.imagecloud.models.dto.image.UserImageUpdateRequest;
import com.blank.imagecloud.models.vo.image.MyImagePageVo;
import com.blank.imagecloud.models.vo.image.AdminImagePageVo;
import com.blank.imagecloud.models.vo.image.ImageUploadResultVo;
import com.blank.imagecloud.models.vo.image.RelatedImagePageVo;
import com.blank.imagecloud.models.vo.user.UserAvatarUploadVo;
import com.blank.imagecloud.response.Response;
import com.blank.imagecloud.service.BatchImageImportService;
import com.blank.imagecloud.service.FavoriteService;
import com.blank.imagecloud.service.ImageService;
import com.blank.imagecloud.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 统一提供用户头像、用户图片上传和管理员图片管理接口。
 * 用户侧接口绑定登录态，管理员侧接口额外要求管理员角色。
 */
@Tag(name = "图片管理")
@RestController
@RequestMapping("/api/images")
@RequiredArgsConstructor
public class ImageController {
    private final ImageService imageService;
    private final UserService userService;
    private final BatchImageImportService batchImageImportService;
    private final FavoriteService favoriteService;

    /**
     * 返回指定用户当前头像的公开原图地址，供前端点击头像后加载。
     *
     * @param id 目标用户 ID
     * @return data 为原图固定 URL 的业务响应
     */
    @GetMapping(value = "/avatars/{id}/original", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取用户头像原图", description = "返回用户头像原图的固定公开地址。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<String> getOriginalAvatar(
            @Parameter(description = "目标用户 ID", example = "42") @PathVariable("id") Long id) {
        return ResultUtil.ok(userService.getOriginalAvatarUrl(id));
    }

    /**
     * 上传登录用户的图像并返回前端可展示的访问地址。
     *
     * @param file multipart 表单中的图像文件
     * @param response 用于设置缓存控制响应头的响应
     * @return 包含压缩头像和原图固定 URL 的业务响应
     */
    @PostMapping(value = "/avatars", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "上传用户图像", description = "上传本人头像，返回压缩图与原图的固定地址，最多 20MB。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<UserAvatarUploadVo> uploadOwnImage(
            @Parameter(description = "图像文件，支持 jpg、jpeg、png、webp、gif、bmp、tif、tiff",
                    required = true, schema = @Schema(type = "string", format = "binary"))
            @RequestPart("file") MultipartFile file, HttpServletResponse response) {
        UserAvatarUploadVo uploaded = userService.uploadOwnImage(CurrentUserContext.requireUserId(), file);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(uploaded);
    }

    /**
     * 为登录用户及管理员共用上传入口，返回地址、图片属性及服务端签名。
     *
     * @param file 不超过 20MB 的图片文件
     * @param response 用于设置上传响应的缓存策略
     * @return 上传地址、图片属性和 signature
     */
    @PostMapping(value = "/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "共用图片上传", description = "登录用户和管理员共用，上传 file 后，将 imageUrl、图片属性和 signature 用于各自创建图片。"
            + "指定 spaceId 时会先校验空间写入权限与剩余容量。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 成功，4000/4001 参数无效，4010/4012 登录态无效，4030 无空间写入权限，"
                    + "4093 空间容量不足，4130 文件过大，4150 格式不支持，5030 云服务不可用。")
    public Response<ImageUploadResultVo> uploadImage(
            @Parameter(description = "图片文件，最多 20MB", required = true, schema = @Schema(type = "string", format = "binary"))
            @RequestPart("file") MultipartFile file,
            @Parameter(description = "可选目标空间 ID，提供时校验空间写入权限与剩余容量", example = "1")
            @RequestParam(value = "spaceId", required = false) Long spaceId,
            HttpServletResponse response) {
        ImageUploadResultVo uploaded = imageService.uploadImage(CurrentUserContext.requireUserId(), file, spaceId);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(uploaded);
    }

    /**
     * user上传图片记录
     *
     * @param request 图片信息，imageMeta 与 signature 须对应本用户的上传结果
     * @return 表示保存成功的业务响应
     */
    @PostMapping(value = "/create", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "用户创建待审核图片",
            description = "提交 imageUrl、imageMeta、signature 与图片名称等信息，审核状态固定为 0，审核人及审核时间为空。"
                    + "spaceId 省略或为 null 表示无所属空间，提供时保存为图片所属空间 ID。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 成功，4000/4001 参数或上传签名无效，4010/4012 登录态无效。")
    public Response<Void> createUserImage(@Valid @RequestBody ImageCreateRequest request) {
        imageService.createByUser(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 用户局部更新本人上传的图片，保存后重新进入待审核。
     *
     * @param request 携带目标图片 ID 与本次提交字段，至少包含一个非空值字段
     * @return 表示更新成功的业务响应
     */
    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "用户局部更新图片",
            description = "仅能修改本人上传的图片，局部更新元数据，可携带上传签名替换图片；"
                    + "保存后审核状态重置为 0，审核信息、审核人和审核时间清空。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4000/4001 参数或上传签名无效，4010/4012 登录态无效，4030 非本人图片，4040 图片不存在。")
    public Response<Void> updateUserImage(@Valid @RequestBody UserImageUpdateRequest request) {
        imageService.updateByUser(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 删除本人上传的图片。
     *
     * @param id 目标图片 ID
     * @return 表示删除成功的业务响应
     */
    @DeleteMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "用户删除本人图片",
            description = "仅能删除本人上传的图片，按 ID 逻辑删除记录，对象存储中的文件保留。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4001 参数无效，4010/4012 登录态无效，4030 非本人图片，4040 图片不存在。")
    public Response<Void> deleteUserImage(@Parameter(description = "目标图片 ID", example = "7")
                                          @PathVariable("id") Long id) {
        imageService.deleteByUser(CurrentUserContext.requireUserId(), id);
        return ResultUtil.ok();
    }

    /**
     * 校验共用上传接口返回的签名，创建审核通过的管理员图片记录。
     *
     * @param request 图片元数据及上传接口返回的 imageUrl、imageMeta 和 signature
     * @return 表示创建成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PostMapping(value = "/admin/create", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员添加图片", description = "提交共用上传接口返回的 imageUrl、imageMeta、signature，验签后创建图片，审核直接通过。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<Void> createAdminImage(@Valid @RequestBody ImageCreateRequest request) {
        imageService.createByAdmin(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 按关键词批量抓取 Unsplash 免费图片并入库，抓取与入库进度通过 SSE 推送。
     *
     * @param request 搜索关键词与本次导入数量
     * @return 推送 progress 与 done 事件的 SSE 连接
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PostMapping(value = "/admin/import", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "管理员批量导入 Unsplash 图片",
            description = "按关键词抓取免费图片并入库，progress 事件推送百分比，done 事件返回成功与失败数量；"
                    + "同一管理员同时只允许一个导入任务，重复提交返回冲突。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", description = "SSE 流；进度与结果以 progress、done、error 事件返回。")
    public SseEmitter importImages(@Valid @RequestBody AdminImageImportRequest request) {
        return batchImageImportService.importFromUnsplash(CurrentUserContext.requireUserId(), request);
    }

    /**
     * 按条件分页返回用户可见的已审核图片，管理字段不进入响应。
     *
     * @param request JSON 筛选条件及分页参数
     * @param response 用于禁止缓存因用户权益不同而变化的结果
     * @return 图片列表、可见总数及分页参数的业务响应
     */
    @PostMapping(value = "/search", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "用户条件查询图片", description = "仅返回审核通过且不属于任何空间的公共图片；VIP 仅限制原图下载，不影响列表可见性。"
            + "空间内图片默认私有，请通过空间接口查询。"
            + "不支持图片 ID、空间 ID、上传者 ID、上传者昵称或账号筛选。"
            + "所有条件同时生效，分类及格式精确匹配，标签全部匹配，默认按图片 ID 倒序。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4001 参数无效；登录态无效时返回认证错误码。")
    public Response<ImagePageVo> searchImages(@Valid @RequestBody ImageQueryRequest request,
                                              HttpServletResponse response) {
        ImagePageVo result = imageService.pageImages(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 按关键词分页搜索公共图库，支持按相关度或最新时间排序。
     *
     * @param request 关键词、筛选条件与分页参数
     * @param response 用于禁止缓存因用户权益不同而变化的结果
     * @return 图片列表、命中总数及分页参数的业务响应
     */
    @PostMapping(value = "/gallery/search", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "公共图库关键词搜索", description = "按 keyword 在标签、分类、名称与说明间按相关度召回，"
            + "仅返回审核通过且不属于任何空间的公共图片；VIP 仅限制原图下载，不影响列表可见性。"
            + "分类、标签、格式与创建时间范围作为过滤条件同时生效，vipOnly 只是可选的展示筛选。"
            + "sort 支持 relevance（默认，综合相关度）与 latest（最新优先）。"
            + "空间内图片默认私有，请通过空间接口查询。"
            + "索引不可用时降级为名称、说明与标签的模糊匹配。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4001 参数无效；登录态无效时返回认证错误码。")
    public Response<ImagePageVo> searchGalleryImages(@Valid @RequestBody ImageSearchRequest request,
                                                     HttpServletResponse response) {
        ImagePageVo result = imageService.pageSearchImages(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 按 ID 返回公共图片详情，未通过审核的图片仅上传者本人可见。
     * 无下载权益时不返回原图地址，只返回限宽预览地址。
     *
     * @param id 目标图片 ID
     * @param response 用于禁止缓存随用户权益变化的详情
     * @return 图片详情及当前用户的下载权益标记
     */
    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取公共图片详情",
            description = "已审核公共图片对所有登录用户可见；空间图片仅空间所有者与成员可见；"
                    + "未审核或未通过仅上传者本人可见。"
                    + "无下载权益时 originalUrl 为空，仅返回限宽预览地址 previewUrl。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4001 图片 ID 无效；4040 图片不存在或当前用户不可见；登录态无效返回认证错误码。")
    public Response<ImageDetailVo> getImageDetail(@Parameter(description = "目标图片 ID", example = "7")
                                                  @PathVariable("id") Long id, HttpServletResponse response) {
        ImageDetailVo image = imageService.getImageDetail(CurrentUserContext.requireUserId(), id);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(image);
    }

    /**
     * 分页查询与目标图片相关的已审核图片。
     *
     * @param id 目标图片 ID
     * @param page 页码，从 1 开始
     * @param pageSize 每页条数，默认 10，最大 10
     * @param response 用于禁止缓存随审核结果变化的相关推荐
     * @return 相关图片分页结果
     */
    @GetMapping(value = "/{id}/related", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取相关图片",
            description = "按标签、分类、名称、说明的相关程度分页返回已审核图片，累计最多 30 张。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4001 参数无效；4040 图片不存在或当前用户不可见。")
    public Response<RelatedImagePageVo> getRelatedImages(@Parameter(description = "目标图片 ID", example = "7")
                                                         @PathVariable("id") Long id,
                                                         @Parameter(description = "页码，从 1 开始", example = "1")
                                                         @RequestParam(value = "page", defaultValue = "1") int page,
                                                         @Parameter(description = "每页条数，默认 10，最大 10", example = "10")
                                                         @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
                                                         HttpServletResponse response) {
        RelatedImagePageVo related = imageService.getRelatedImages(CurrentUserContext.requireUserId(), id, page, pageSize);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(related);
    }

    /**
     * 分页查询空间内图片，空间所有者与成员可查看全部成员上传的图片。
     *
     * @param request 目标空间与分页参数
     * @param response 用于禁止缓存空间私有内容
     * @return 空间内图片分页结果
     */
    @PostMapping(value = "/space", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询空间内图片", description = "仅空间所有者与成员可查看，返回卡片渲染字段。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4040 空间不存在或无权查看。")
    public Response<ImagePageVo> pageSpaceImages(@Valid @RequestBody SpaceImageQueryRequest request,
                                                 HttpServletResponse response) {
        ImagePageVo result = imageService.pageSpaceImages(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 分页查询当前登录用户自己上传的图片，包含待审核、已通过和未通过记录。
     *
     * @param request 名称、分类、审核状态与分页参数
     * @param response 用于禁止缓存随审核状态变化的个人结果
     * @return 本人图片列表、总数及分页参数的业务响应
     */
    @PostMapping(value = "/mine", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询我上传的图片",
            description = "仅返回当前登录用户上传的图片，包含待审核、已通过和未通过记录；"
                    + "可按名称片段、分类、审核状态筛选，按图片 ID 倒序。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4001 参数无效；登录态无效时返回认证错误码。")
    public Response<MyImagePageVo> pageMyImages(@Valid @RequestBody MyImageQueryRequest request,
                                                HttpServletResponse response) {
        MyImagePageVo result = imageService.pageMyImages(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 切换当前用户对指定图片的收藏状态，已收藏则取消，未收藏则新增。
     *
     * @param id 目标图片 ID
     * @return 切换后的收藏状态
     */
    @PostMapping(value = "/{id}/favorite", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "切换图片收藏状态", description = "已收藏则取消，未收藏则收藏；仅已过审图片可新增收藏。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4001 图片 ID 无效；4030 图片未过审；4040 图片不存在；登录态无效返回认证错误码。")
    public Response<FavoriteToggleVo> toggleFavorite(@Parameter(description = "目标图片 ID", example = "7")
                                                     @PathVariable("id") Long id) {
        return ResultUtil.ok(favoriteService.toggleFavorite(id, CurrentUserContext.requireUserId()));
    }

    /**
     * 分页查询当前登录用户收藏的图片，按收藏时间倒序。
     *
     * @param request 分页参数
     * @param response 用于禁止缓存随收藏行为变化的个人结果
     * @return 收藏图片列表、总数及分页参数的业务响应
     */
    @PostMapping(value = "/favorites", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询我的收藏图片", description = "按收藏时间倒序分页返回本人收藏的图片，"
            + "失效图片保留并以 available=false 的占位项展示快照标题。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功；4001 参数无效；登录态无效时返回认证错误码。")
    public Response<FavoriteImagePageVo> pageMyFavorites(@Valid @RequestBody FavoriteQueryRequest request,
                                                         HttpServletResponse response) {
        FavoriteImagePageVo result = favoriteService.pageMyFavorites(request, CurrentUserContext.requireUserId());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 按 ID 逻辑删除图片。
     *
     * @param id 目标图片 ID
     * @return 表示删除成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @DeleteMapping(value = "/admin/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员逻辑删除图片", description = "按 ID 逻辑删除图片记录，对象存储中的文件保留。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<Void> deleteImage(@Parameter(description = "目标图片 ID", example = "7")
                                      @PathVariable("id") Long id) {
        imageService.deleteByAdmin(CurrentUserContext.requireUserId(), id);
        return ResultUtil.ok();
    }

    /**
     * 按 ID 返回管理员可见的图片详情。
     *
     * @param id 目标图片 ID
     * @param response 用于设置缓存控制响应头的 Servlet 响应
     * @return 包含图片元数据、审核信息和长期访问地址的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/admin/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "按 ID 获取管理员图片详情", description = "返回图片元数据、审核信息和图片固定访问地址。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<AdminImageVo> getImage(@Parameter(description = "目标图片 ID", example = "7")
                                           @PathVariable("id") Long id, HttpServletResponse response) {
        AdminImageVo image = imageService.getAdminImage(id);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(image);
    }

    /**
     * 绑定图片查询对象，并按条件筛选和分页读取管理员可见的图片详情。
     *
     * @param request URL 中的图片筛选条件和分页参数
     * @param response 用于设置缓存控制响应头的 Servlet 响应
     * @return 包含图片详情、总数和分页参数的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/admin", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员分页查询图片",
            description = "按条件分页查询图片，默认按图片 ID 倒序；shuffle 为 true 时由服务端按当前管理员打散顺序。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<AdminImagePageVo> pageImages(
            @Valid @ModelAttribute @ParameterObject AdminImageQueryRequest request,
            HttpServletResponse response) {
        AdminImagePageVo pageResult = imageService.pageAdminImages(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(pageResult);
    }

    /**
     * 使用 JSON 局部更新图片，可通过独立上传得到的 URL 替换图片。
     *
     * @param request 携带目标图片 ID 与本次提交字段，至少包含一个非空值字段
     * @return 表示更新成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PatchMapping(value = "/admin", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员局部更新图片", description = "局部更新图片元数据，可选替换图片，目标 ID 由请求体指定。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<Void> updateImage(@Valid @RequestBody AdminImageUpdateRequest request) {
        imageService.updateByAdmin(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 审核图片，审核人取自当前登录态。
     *
     * @param request 目标图片 ID、审核结论和审核信息
     * @return 表示审核成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PatchMapping(value = "/admin/audit", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员审核图片", description = "审核图片，审核人取自登录态，支持改判。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<Void> auditImage(@Valid @RequestBody AdminImageAuditRequest request) {
        imageService.auditByAdmin(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }
}
