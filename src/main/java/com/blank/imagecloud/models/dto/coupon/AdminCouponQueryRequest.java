package com.blank.imagecloud.models.dto.coupon;

import com.blank.imagecloud.constant.CouponConstant;
import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/** 管理员优惠券列表的可选筛选条件，与分页参数一起通过 URL 查询参数提交。 */
@Getter
@Setter
@Schema(description = "管理员优惠券分页查询条件")
public class AdminCouponQueryRequest extends PageRequest {

    /** 按优惠券模板主键精确匹配。 */
    @Positive
    @Schema(description = "可选优惠券模板 ID，精确匹配", example = "7")
    private Long id;

    /** 按券码片段进行包含匹配。 */
    @Size(max = CouponConstant.CODE_MAX_LENGTH)
    @Schema(description = "可选券码片段，最多 32 个字符，按字面包含匹配", example = "2026Q1")
    private String code;

    /** 按优惠券名称片段进行包含匹配。 */
    @Size(max = CouponConstant.NAME_MAX_LENGTH)
    @Schema(description = "可选名称片段，最多 32 个字符，按字面包含匹配", example = "满减")
    private String name;

    /** 优惠形式精确匹配。 */
    @Schema(description = "可选优惠形式，精确匹配，AMOUNT 满减券，DISCOUNT 折扣券",
            allowableValues = {"AMOUNT", "DISCOUNT"})
    private String couponType;

    /** 适用业务精确匹配。 */
    @Schema(description = "可选适用业务，精确匹配，ALL 通用，CAPACITY_PACK 空间扩容，VIP 会员",
            allowableValues = {"ALL", "CAPACITY_PACK", "VIP"})
    private String applyScope;

    /** 模板状态精确匹配。 */
    @Schema(description = "可选模板状态，精确匹配，DRAFT 草稿，ACTIVE 生效，DISABLED 已停用",
            allowableValues = {"DRAFT", "ACTIVE", "DISABLED"})
    private String status;

    /** 创建时间的包含式下限。 */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    @Schema(description = "可选创建时间下限，包含边界，使用无时区的 ISO 8601 本地日期时间",
            type = "string", format = "local-date-time", example = "2026-01-01T00:00:00")
    private LocalDateTime createdAtStart;

    /** 创建时间的包含式上限。 */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    @Schema(description = "可选创建时间上限，包含边界，使用无时区的 ISO 8601 本地日期时间",
            type = "string", format = "local-date-time", example = "2026-03-31T23:59:59")
    private LocalDateTime createdAtEnd;

    /**
     * 规整券码搜索条件，空白表示未指定条件。
     *
     * @param code 前端提交的可选券码片段
     */
    public void setCode(String code) {
        this.code = code == null || code.isBlank() ? null : code.strip();
    }

    /**
     * 规整名称搜索条件，空白表示未指定条件。
     *
     * @param name 前端提交的可选名称片段
     */
    public void setName(String name) {
        this.name = name == null || name.isBlank() ? null : name.strip();
    }
}
