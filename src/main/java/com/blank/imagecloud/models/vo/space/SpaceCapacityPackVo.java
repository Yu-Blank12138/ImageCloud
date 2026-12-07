package com.blank.imagecloud.models.vo.space;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 空间容量扩展包记录。 */
@Getter
@Setter
@Schema(description = "空间容量扩展包记录")
public class SpaceCapacityPackVo {

    @Schema(description = "记录 ID", example = "10")
    Long id;

    @Schema(description = "套餐编码", example = "PACK_50G")
    String packCode;

    @Schema(description = "本次扩容字节数", example = "53687091200")
    Long capacityBytesDelta;

    @Schema(description = "下单时价格快照，单位分", example = "4500")
    Integer priceCents;

    @Schema(description = "状态，COMPLETED 已完成", example = "COMPLETED")
    String status;

    @Schema(description = "创建时间，使用本地日期时间", type = "string", format = "local-date-time")
    LocalDateTime createdAt;
}
