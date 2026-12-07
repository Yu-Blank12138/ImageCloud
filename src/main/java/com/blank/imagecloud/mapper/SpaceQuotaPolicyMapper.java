package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.entity.SpaceQuotaPolicy;
import org.apache.ibatis.annotations.Mapper;

/** 空间配额策略数据访问接口，缺少角色记录时由业务层回退到代码默认值。 */
@Mapper
public interface SpaceQuotaPolicyMapper extends BaseMapper<SpaceQuotaPolicy> {
}
