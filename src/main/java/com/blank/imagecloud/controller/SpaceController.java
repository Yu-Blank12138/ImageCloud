package com.blank.imagecloud.controller;

import com.blank.imagecloud.annotation.AuthCheck;
import com.blank.imagecloud.common.CurrentUserContext;
import com.blank.imagecloud.common.ResultUtil;
import com.blank.imagecloud.constant.PlatformRole;
import com.blank.imagecloud.models.dto.space.AdminSpaceCapacityUpdateRequest;
import com.blank.imagecloud.models.dto.space.AdminSpacePackGrantRequest;
import com.blank.imagecloud.models.dto.space.AdminSpaceQueryRequest;
import com.blank.imagecloud.models.dto.space.AdminSpaceQuotaPolicyUpdateRequest;
import com.blank.imagecloud.models.dto.space.SpaceCreateRequest;
import com.blank.imagecloud.models.dto.space.SpaceMemberAddRequest;
import com.blank.imagecloud.models.dto.space.SpaceMemberUpdateRequest;
import com.blank.imagecloud.models.dto.space.SpacePackPurchaseRequest;
import com.blank.imagecloud.models.dto.space.SpaceUpdateRequest;
import com.blank.imagecloud.models.vo.space.AdminSpacePageVo;
import com.blank.imagecloud.models.vo.space.SpaceCapacityPackCatalogVo;
import com.blank.imagecloud.models.vo.space.SpaceCapacityPackVo;
import com.blank.imagecloud.models.vo.space.SpaceMemberVo;
import com.blank.imagecloud.models.vo.space.SpaceQuotaPolicyVo;
import com.blank.imagecloud.models.vo.space.SpaceVo;
import com.blank.imagecloud.response.Response;
import com.blank.imagecloud.service.SpaceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 提供空间、空间成员、容量扩展包以及管理员空间配额管理接口。 */
@Tag(name = "空间管理")
@RestController
@RequiredArgsConstructor
public class SpaceController {

    private final SpaceService spaceService;

    /**
     * 查询当前用户可访问的空间，个人空间不存在时自动创建。
     *
     * @param response 用于禁止缓存随配额变化的空间列表
     * @return 空间列表
     */
    @GetMapping(value = "/api/spaces", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询我的空间列表", description = "返回个人空间与被邀请的团队空间，个人空间自动创建。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<List<SpaceVo>> listSpaces(HttpServletResponse response) {
        List<SpaceVo> spaces = spaceService.listAccessibleSpaces(CurrentUserContext.requireUserId());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(spaces);
    }

    /**
     * 查询单个空间详情。
     *
     * @param id 目标空间 ID
     * @param response 用于禁止缓存随配额变化的详情
     * @return 空间详情
     */
    @GetMapping(value = "/api/spaces/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "获取空间详情", description = "仅所有者与成员可见。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，4040 空间不存在。")
    public Response<SpaceVo> getSpace(@Parameter(description = "目标空间 ID", example = "1")
                                      @PathVariable("id") Long id, HttpServletResponse response) {
        SpaceVo space = spaceService.getSpace(CurrentUserContext.requireUserId(), id);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(space);
    }

    /**
     * 创建团队空间，数量受当前平台角色限制。
     *
     * @param request 空间名称
     * @return 创建成功的空间详情
     */
    @PostMapping(value = "/api/spaces", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "创建团队空间", description = "数量由平台角色配额决定，同所有者下名称不可重复。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4090 名称冲突，4094 可创建数量已达上限。")
    public Response<SpaceVo> createSpace(@Valid @RequestBody SpaceCreateRequest request) {
        return ResultUtil.ok(spaceService.createTeamSpace(CurrentUserContext.requireUserId(), request));
    }

    /**
     * 修改团队空间名称。
     *
     * @param request 目标空间 ID 与新名称
     * @return 表示修改成功的业务响应
     */
    @PatchMapping(value = "/api/spaces", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "修改空间名称", description = "仅所有者可操作，个人空间名称不可修改。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> renameSpace(@Valid @RequestBody SpaceUpdateRequest request) {
        spaceService.renameSpace(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 删除团队空间。
     *
     * @param id 目标空间 ID
     * @return 表示删除成功的业务响应
     */
    @DeleteMapping(value = "/api/spaces/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "删除团队空间", description = "仅所有者可操作，空间内仍有图片时返回冲突。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true,
            description = "业务码 200 表示成功，4030 无权操作，4090 空间内仍有图片。")
    public Response<Void> deleteSpace(@Parameter(description = "目标空间 ID", example = "1")
                                      @PathVariable("id") Long id) {
        spaceService.deleteTeamSpace(CurrentUserContext.requireUserId(), id);
        return ResultUtil.ok();
    }

    /**
     * 查询空间成员列表。
     *
     * @param id 目标空间 ID
     * @return 成员列表
     */
    @GetMapping(value = "/api/spaces/{id}/members", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询空间成员", description = "所有者与成员可查看。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<List<SpaceMemberVo>> listMembers(@Parameter(description = "目标空间 ID", example = "1")
                                                     @PathVariable("id") Long id) {
        return ResultUtil.ok(spaceService.listMembers(CurrentUserContext.requireUserId(), id));
    }

    /**
     * 向团队空间添加成员。
     *
     * @param request 目标空间、被添加用户与角色
     * @return 表示添加成功的业务响应
     */
    @PostMapping(value = "/api/spaces/members", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "添加空间成员", description = "仅空间所有者可操作。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> addMember(@Valid @RequestBody SpaceMemberAddRequest request) {
        spaceService.addMember(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 修改空间成员角色。
     *
     * @param request 目标空间、目标成员与新角色
     * @return 表示修改成功的业务响应
     */
    @PatchMapping(value = "/api/spaces/members", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "修改空间成员角色", description = "仅空间所有者可操作，所有者角色不可修改。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> updateMemberRole(@Valid @RequestBody SpaceMemberUpdateRequest request) {
        spaceService.updateMemberRole(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 移除空间成员。
     *
     * @param id 目标空间 ID
     * @param userId 被移除的成员用户 ID
     * @return 表示移除成功的业务响应
     */
    @DeleteMapping(value = "/api/spaces/{id}/members/{userId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "移除空间成员", description = "仅空间所有者可操作，成员上传的图片保留在空间内。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> removeMember(@Parameter(description = "目标空间 ID", example = "1")
                                       @PathVariable("id") Long id,
                                       @Parameter(description = "被移除的成员用户 ID", example = "42")
                                       @PathVariable("userId") Long userId) {
        spaceService.removeMember(CurrentUserContext.requireUserId(), id, userId);
        return ResultUtil.ok();
    }

    /**
     * 查询可购买的容量扩展包套餐。
     *
     * @return 套餐列表
     */
    @GetMapping(value = "/api/spaces/pack-catalog", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询扩容套餐目录", security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<List<SpaceCapacityPackCatalogVo>> listPackCatalog() {
        return ResultUtil.ok(spaceService.listCapacityPackCatalog());
    }

    /**
     * 购买空间容量扩展包，当前为模拟支付，下单即到账。
     *
     * @param request 目标空间与套餐编码
     * @return 表示购买成功的业务响应
     */
    @PostMapping(value = "/api/spaces/packs", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "购买容量扩展包", description = "仅空间所有者可操作，模拟支付下单即到账。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> purchasePack(@Valid @RequestBody SpacePackPurchaseRequest request) {
        spaceService.purchaseCapacityPack(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }

    /**
     * 查询空间扩容记录。
     *
     * @param id 目标空间 ID
     * @return 扩容记录列表
     */
    @GetMapping(value = "/api/spaces/{id}/packs", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询空间扩容记录", security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<List<SpaceCapacityPackVo>> listPacks(@Parameter(description = "目标空间 ID", example = "1")
                                                         @PathVariable("id") Long id) {
        return ResultUtil.ok(spaceService.listCapacityPacks(CurrentUserContext.requireUserId(), id));
    }

    /**
     * 管理员查询各平台角色的空间配额策略。
     *
     * @return 配额策略列表
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/api/admin/spaces/quota-policies", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员查询空间配额策略",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<List<SpaceQuotaPolicyVo>> listQuotaPolicies() {
        return ResultUtil.ok(spaceService.listQuotaPolicies());
    }

    /**
     * 管理员修改平台角色的空间配额策略。
     *
     * @param request 角色与新的配额数值
     * @return 表示修改成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PatchMapping(value = "/api/admin/spaces/quota-policies", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员修改空间配额策略",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> updateQuotaPolicy(@Valid @RequestBody AdminSpaceQuotaPolicyUpdateRequest request) {
        spaceService.updateQuotaPolicy(request);
        return ResultUtil.ok();
    }

    /**
     * 管理员分页查询空间。
     *
     * @param request 筛选条件与分页参数
     * @param response 用于禁止缓存空间列表
     * @return 空间分页结果
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/api/admin/spaces", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员分页查询空间", description = "支持所有者、空间类型与名称筛选，按空间 ID 倒序。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<AdminSpacePageVo> pageSpaces(
            @Valid @ModelAttribute @ParameterObject AdminSpaceQueryRequest request,
            HttpServletResponse response) {
        AdminSpacePageVo result = spaceService.pageAdminSpaces(request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(result);
    }

    /**
     * 管理员覆盖单个空间的容量上限。
     *
     * @param request 目标空间与覆盖值，空值表示清除覆盖
     * @return 表示修改成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PatchMapping(value = "/api/admin/spaces/capacity", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员覆盖空间容量上限",
            description = "提交 -1 表示不限，提交 null 表示清除覆盖。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> updateSpaceCapacity(@Valid @RequestBody AdminSpaceCapacityUpdateRequest request) {
        spaceService.updateSpaceCapacity(request);
        return ResultUtil.ok();
    }

    /**
     * 管理员手工为空间发放扩容容量。
     *
     * @param request 目标空间与扩容字节数
     * @return 表示发放成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PostMapping(value = "/api/admin/spaces/packs", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员发放空间扩容",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功。")
    public Response<Void> grantCapacity(@Valid @RequestBody AdminSpacePackGrantRequest request) {
        spaceService.grantCapacity(CurrentUserContext.requireUserId(), request);
        return ResultUtil.ok();
    }
}
