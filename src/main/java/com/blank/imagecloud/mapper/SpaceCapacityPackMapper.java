package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.entity.SpaceCapacityPackRecord;
import org.apache.ibatis.annotations.Mapper;

/** 空间容量扩展包记录数据访问接口，查询与写入均只涉及 space_capacity_pack 表。 */
@Mapper
public interface SpaceCapacityPackMapper extends BaseMapper<SpaceCapacityPackRecord> {
}
