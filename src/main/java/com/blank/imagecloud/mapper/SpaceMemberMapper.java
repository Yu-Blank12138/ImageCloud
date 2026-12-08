package com.blank.imagecloud.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.blank.imagecloud.models.dto.other.space.SpaceMemberRow;
import com.blank.imagecloud.models.entity.SpaceMember;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 空间成员数据访问接口，成员列表通过只读联表查询带出昵称与头像。 */
@Mapper
public interface SpaceMemberMapper extends BaseMapper<SpaceMember> {

    /**
     * 查询空间成员列表，所有者置顶，其余按加入时间升序。
     *
     * @param spaceId 空间 ID
     * @return 带昵称与头像的成员行
     */
    List<SpaceMemberRow> selectMemberRows(@Param("spaceId") Long spaceId);
}
