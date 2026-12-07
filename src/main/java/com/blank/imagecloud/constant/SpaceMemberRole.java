package com.blank.imagecloud.constant;

/** 空间成员角色，存储在 space_member.role，取值顺序即权限由高到低。 */
public enum SpaceMemberRole {
    /** 空间所有者，可管理成员、修改空间信息、购买扩容。 */
    OWNER,
    /** 编辑者，可上传、编辑、删除空间内图片。 */
    EDITOR,
    /** 查看者，仅可查看与下载空间内图片。 */
    VIEWER
}
