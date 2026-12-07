package com.blank.imagecloud.constant;

import lombok.Getter;

/**
 * 可购买的容量扩展包套餐，容量增量与价格在购买时快照写入扩展包记录。
 * 当前未接入真实支付，下单即视为支付完成。
 */
@Getter
public enum SpaceCapacityPack {

    /** 10 GB 扩展包。 */
    PACK_10G("10 GB 扩展包", 10 * SpaceConstant.GIGABYTE, 1000),

    /** 50 GB 扩展包。 */
    PACK_50G("50 GB 扩展包", 50 * SpaceConstant.GIGABYTE, 4500),

    /** 100 GB 扩展包。 */
    PACK_100G("100 GB 扩展包", 100 * SpaceConstant.GIGABYTE, 8000);

    /** 套餐展示名称。 */
    private final String displayName;

    /** 扩容字节数。 */
    private final long capacityBytes;

    /** 价格，单位分。 */
    private final int priceCents;

    SpaceCapacityPack(String displayName, long capacityBytes, int priceCents) {
        this.displayName = displayName;
        this.capacityBytes = capacityBytes;
        this.priceCents = priceCents;
    }

    /**
     * 按套餐编码查找套餐，编码区分大小写。
     *
     * @param code 套餐编码，可能为空
     * @return 匹配的套餐，无匹配或编码为空时返回 null
     */
    public static SpaceCapacityPack fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (SpaceCapacityPack pack : values()) {
            if (pack.name().equals(code)) {
                return pack;
            }
        }
        return null;
    }
}
