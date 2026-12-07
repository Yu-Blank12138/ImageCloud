package com.blank.imagecloud.models.vo.space;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

/** 可购买的容量扩展包套餐。 */
@Getter
@Setter
@Schema(description = "容量扩展包套餐")
public class SpaceCapacityPackCatalogVo {

    @Schema(description = "套餐编码，购买时原样提交", example = "PACK_50G")
    String code;

    @Schema(description = "套餐展示名称", example = "50 GB 扩展包")
    String displayName;

    @Schema(description = "扩容字节数", example = "53687091200")
    Long capacityBytes;

    @Schema(description = "价格，单位分", example = "4500")
    Integer priceCents;
}
