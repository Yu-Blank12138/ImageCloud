package com.blank.imagecloud.controller;

import com.blank.imagecloud.annotation.AuthCheck;
import com.blank.imagecloud.common.CurrentUserContext;
import com.blank.imagecloud.common.ResultUtil;
import com.blank.imagecloud.constant.PlatformRole;
import com.blank.imagecloud.models.dto.coupon.AdminCouponCreateRequest;
import com.blank.imagecloud.models.dto.coupon.AdminCouponQueryRequest;
import com.blank.imagecloud.models.dto.coupon.AdminCouponUpdateRequest;
import com.blank.imagecloud.models.dto.coupon.CouponClaimRequest;
import com.blank.imagecloud.models.dto.coupon.CouponOfferQueryRequest;
import com.blank.imagecloud.models.dto.coupon.MyCouponQueryRequest;
import com.blank.imagecloud.models.vo.coupon.AdminCouponPageVo;
import com.blank.imagecloud.models.vo.coupon.CouponClaimResultVo;
import com.blank.imagecloud.models.vo.coupon.CouponClaimVo;
import com.blank.imagecloud.models.vo.coupon.CouponOfferPageVo;
import com.blank.imagecloud.models.vo.coupon.CouponVo;
import com.blank.imagecloud.models.vo.coupon.MyCouponPageVo;
import com.blank.imagecloud.response.Response;
import com.blank.imagecloud.service.CouponService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录用户可查看活动、抢券及查询本人结果，模板管理仅对管理员开放。
 */
@Tag(name = "优惠券管理")
@RestController
@RequestMapping("/api/coupons")
@RequiredArgsConstructor
public class CouponController {

    private final CouponService couponService;

    /**
     * 查看活动规则及当前用户在该模板下已占用的名额。
     *
     * @param couponId 目标优惠券模板 ID
     * @param response 用于禁止缓存个人领取数据的响应
     * @return 当前活动库存和本人领取情况
     */
    @GetMapping("/{couponId}")
    @Operation(summary = "查看抢券活动", description = "展示库存已扣除排队中的预占，领取资格由提交时判断。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 成功，4040 活动不存在，5030 服务暂不可用。")
    public Response<CouponClaimVo> getActivity(@Parameter(description = "优惠券模板 ID") @Positive @PathVariable Long couponId,
                                               HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(couponService.getActivity(couponId, CurrentUserContext.requireUserId()));
    }

    /**
     * 以当前登录用户身份提交领取请求，网络重试须复用原请求标识。
     *
     * @param couponId 目标优惠券模板 ID
     * @param request 本次领取的幂等标识
     * @return 异步受理状态或已存在的领取结果
     */
    @PostMapping(value = "/{couponId}/claim", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "抢优惠券", description = "CONFIRMING 和 PENDING 需继续查询，只有 SUCCESS 表示已发券。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 返回当前状态，4096 已抢完，"
            + "4097 达到个人上限，4098 未开始，4099 已结束或停用，4291 请求过于频繁，5030 服务暂不可用。")
    public Response<CouponClaimResultVo> claim(@Parameter(description = "优惠券模板 ID") @Positive @PathVariable Long couponId,
                                               @Valid @RequestBody CouponClaimRequest request) {
        return ResultUtil.ok(couponService.claim(couponId, CurrentUserContext.requireUserId(), request.getRequestId()));
    }

    /**
     * 在登录用户和模板范围内查询原申请，禁止读取其他用户的结果。
     *
     * @param couponId 目标模板 ID
     * @param requestId 提交时使用的请求标识
     * @param response 用于禁止缓存个人结果的响应
     * @return 当前进度或最终发券结果
     */
    @GetMapping("/{couponId}/claims/{requestId}")
    @Operation(summary = "查询本人抢券结果", security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 返回领取状态，4040 本人无该请求，5030 服务暂不可用。")
    public Response<CouponClaimResultVo> getClaimResult(
            @Parameter(description = "优惠券模板 ID") @Positive @PathVariable Long couponId,
            @Parameter(description = "领取请求标识") @Pattern(regexp = CouponClaimRequest.REQUEST_ID_PATTERN)
            @PathVariable String requestId, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(couponService.getClaimResult(couponId, CurrentUserContext.requireUserId(), requestId));
    }

    /**
     * 分页查询领券中心当前可领取的优惠券模板。
     *
     * @param request URL 中的分页参数
     * @param response 用于禁止缓存个人视图的响应
     * @return 含缓存库存与本人已领取数量的分页结果
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询领券中心",
            description = "只返回生效中、处于领取窗口且有效期未结束的模板，默认按模板 ID 倒序；"
                    + "剩余数量取缓存库存，包含尚在排队的预占，缓存不可用时回退数据库计数。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，4001 分页参数不合法。")
    public Response<CouponOfferPageVo> pageOffers(
            @Valid @ModelAttribute @ParameterObject CouponOfferQueryRequest request,
            HttpServletResponse response) {
        CouponOfferPageVo pageResult = couponService.pageOffers(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(pageResult);
    }

    /**
     * 分页查询本人已领取的优惠券，归属用户取自登录态。
     *
     * @param request URL 中的状态筛选与分页参数
     * @param response 用于禁止缓存个人券数据的响应
     * @return 本人的优惠券分页结果
     */
    @GetMapping(value = "/mine", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询我的优惠券",
            description = "user_id 取自登录态；UNUSED 仅含未过期券，EXPIRED 含未使用但已过期的券，不传状态则不过滤。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，4001 分页或状态参数不合法。")
    public Response<MyCouponPageVo> pageMyCoupons(
            @Valid @ModelAttribute @ParameterObject MyCouponQueryRequest request,
            HttpServletResponse response) {
        MyCouponPageVo pageResult = couponService.pageMyCoupons(CurrentUserContext.requireUserId(), request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(pageResult);
    }

    /**
     * 发布优惠券模板，发布人取自当前登录管理员。
     *
     * @param request 券码、名称、优惠规则、发行量与有效期
     * @return 创建后的模板详情
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PostMapping(value = "/admin/create", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员发布优惠券", description = "创建优惠券模板，发布人取自登录态，券码不可重复。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<CouponVo> createCoupon(@Valid @RequestBody AdminCouponCreateRequest request) {
        return ResultUtil.ok(couponService.createByAdmin(CurrentUserContext.requireUserId(), request));
    }

    /**
     * 按 ID 返回优惠券模板详情。
     *
     * @param id 目标模板 ID
     * @param response 用于设置缓存控制响应头的 Servlet 响应
     * @return 模板详情
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/admin/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "按 ID 获取优惠券详情", description = "返回模板的优惠规则、有效期、领取与核销计数。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<CouponVo> getCoupon(@Parameter(description = "目标优惠券模板 ID", example = "7")
                                        @PathVariable("id") Long id, HttpServletResponse response) {
        CouponVo coupon = couponService.getAdminCoupon(id);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(coupon);
    }

    /**
     * 按条件分页查询优惠券模板。
     *
     * @param request URL 中的筛选条件和分页参数
     * @param response 用于设置缓存控制响应头的 Servlet 响应
     * @return 包含模板详情、总数和分页参数的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @GetMapping(value = "/admin", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员分页查询优惠券",
            description = "按券码、名称、优惠形式、适用业务、状态与创建时间分页查询，默认按模板 ID 倒序。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<AdminCouponPageVo> pageCoupons(
            @Valid @ModelAttribute @ParameterObject AdminCouponQueryRequest request,
            HttpServletResponse response) {
        AdminCouponPageVo pageResult = couponService.pageAdminCoupons(request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ResultUtil.ok(pageResult);
    }

    /**
     * 局部修改优惠券模板，目标 ID 由请求体指定。
     *
     * @param request 目标模板 ID 与本次修改的字段
     * @return 表示修改成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @PatchMapping(value = "/admin", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员修改优惠券",
            description = "省略字段保持原值，切换模式会清空另一模式字段。调整发行量、限领或时间规则前须先停用，待在途领取完成后编辑。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<Void> updateCoupon(@Valid @RequestBody AdminCouponUpdateRequest request) {
        couponService.updateByAdmin(request);
        return ResultUtil.ok();
    }

    /**
     * 按 ID 逻辑删除优惠券模板。
     *
     * @param id 目标模板 ID
     * @return 表示删除成功的业务响应
     */
    @AuthCheck(PlatformRole.ADMIN)
    @DeleteMapping(value = "/admin/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "管理员删除优惠券", description = "按 ID 逻辑删除优惠券模板，仍有在途领取时返回冲突。",
            security = @SecurityRequirement(name = AuthController.BEARER_AUTH_SCHEME))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true, description = "业务码 200 表示成功，其余返回对应业务错误码。")
    public Response<Void> deleteCoupon(@Parameter(description = "目标优惠券模板 ID", example = "7")
                                       @PathVariable("id") Long id) {
        couponService.deleteByAdmin(id);
        return ResultUtil.ok();
    }
}
