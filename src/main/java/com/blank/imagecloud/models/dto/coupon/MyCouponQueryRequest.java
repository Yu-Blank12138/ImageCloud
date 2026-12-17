package com.blank.imagecloud.models.dto.coupon;

import com.blank.imagecloud.models.dto.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/**
 * 本人优惠券列表的查询条件，归属用户由登录态决定，不从请求参数接收。
 */
@Getter
@Setter
@Schema(description = "我的优惠券分页查询条件")
public class MyCouponQueryRequest extends PageRequest {

    /** 券状态筛选，空表示不按状态过滤。 */
    @Schema(description = "可选券状态筛选，UNUSED 未使用且未过期，USED 已使用，"
            + "EXPIRED 已过期（含未使用但已过有效期的券）",
            allowableValues = {"UNUSED", "USED", "EXPIRED"}, example = "UNUSED")
    private String status;

    /**
     * 规整状态筛选条件，空白表示不按状态过滤。
     *
     * @param status 前端提交的可选券状态
     */
    public void setStatus(String status) {
        this.status = status == null || status.isBlank() ? null : status.strip();
    }
}
