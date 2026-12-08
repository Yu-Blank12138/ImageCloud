package com.blank.imagecloud.service;

import com.blank.imagecloud.models.dto.image.ImageCreateRequest;
import com.blank.imagecloud.models.dto.image.ImageQueryRequest;
import com.blank.imagecloud.models.dto.image.ImageSearchRequest;
import com.blank.imagecloud.models.dto.image.MyImageQueryRequest;
import com.blank.imagecloud.models.dto.image.SpaceImageQueryRequest;
import com.blank.imagecloud.models.vo.image.ImageDetailVo;
import com.blank.imagecloud.models.vo.image.ImagePageVo;
import com.blank.imagecloud.models.vo.image.ImageUploadResultVo;
import com.blank.imagecloud.models.vo.image.MyImagePageVo;
import com.blank.imagecloud.models.dto.image.AdminImageAuditRequest;
import com.blank.imagecloud.models.dto.image.AdminImageQueryRequest;
import com.blank.imagecloud.models.dto.image.AdminImageUpdateRequest;
import com.blank.imagecloud.models.dto.other.importer.ImageImportItem;
import com.blank.imagecloud.models.dto.image.UserImageUpdateRequest;
import com.blank.imagecloud.models.vo.image.AdminImagePageVo;
import com.blank.imagecloud.models.vo.image.AdminImageVo;
import com.blank.imagecloud.models.vo.image.ImageVo;
import com.blank.imagecloud.models.vo.image.RelatedImagePageVo;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 定义用户上传、创建和管理员图片管理的业务操作。 */
public interface ImageService {

    /**
     * 独立上传图片，返回后续提交所需的访问地址和图片属性。
     * 提供空间 ID 时先校验空间写入权限与剩余容量，避免把必然失败的图片上传到对象存储。
     *
     * @param operatorId 当前登录用户 ID
     * @param file 图片文件
     * @param spaceId 目标空间 ID，为空表示准备上传到公共图库
     * @return 原图、压缩图访问地址及数据万象识别的图片属性
     */
    ImageUploadResultVo uploadImage(Long operatorId, MultipartFile file, Long spaceId);

    /**
     * 校验共用上传接口返回的签名后保存图片，审核状态直接置为通过。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID，作为上传者和审核人
     * @param request 图片元数据，空间 ID 可为空
     */
    void createByAdmin(Long operatorId, ImageCreateRequest request);

    /**
     * 校验用户上传结果并创建未审核图片，审核字段由服务端初始化。
     *
     * @param operatorId 当前登录用户 ID
     * @param request 图片信息及上传结果签名，spaceId 为空表示无所属空间，提供时记录空间归属
     */
    void createByUser(Long operatorId, ImageCreateRequest request);

    /**
     * 保存管理员批量导入的图片，绕过前端上传签名，来源地址写入 source_url，审核直接通过。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID，作为上传者和审核人
     * @param item 已完成对象存储转存的图片信息与来源地址
     * @return 新图片 ID
     */
    Long createByImport(Long operatorId, ImageImportItem item);

    /**
     * 查询给定来源地址中已经导入且未逻辑删除的图片地址，用于批量导入去重。
     *
     * @param sourceUrls 候选来源地址集合，为空时直接返回空集合
     * @return 已存在的来源地址集合
     */
    Set<String> findImportedSourceUrls(Collection<String> sourceUrls);

    /**
     * 按 ID 逻辑删除图片，不删除对象存储中的原图和压缩图。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param id 目标图片 ID
     */
    void deleteByAdmin(Long operatorId, Long id);

    /**
     * 读取管理员可见的图片详情，并将对象键补全为可访问地址。
     *
     * @param id 目标图片 ID
     * @return 包含图片元数据、审核信息和短期访问地址的详情
     */
    AdminImageVo getAdminImage(Long id);

    /**
     * 按条件分页查询管理员可见的图片详情，默认按图片 ID 倒序，shuffle 时按当前管理员打散。
     *
     * @param viewerId 当前管理员 ID，仅在打散排序时用于生成按人、按天稳定的随机种子
     * @param request 筛选条件与分页参数
     * @return 包含图片详情列表、总数和分页参数的结果
     */
    AdminImagePageVo pageAdminImages(Long viewerId, AdminImageQueryRequest request);

    /**
     * 分页查询当前用户可见的已审核图片，按图片 ID 倒序。
     *
     * @param viewerId 当前登录用户 ID，用于判断有效 VIP 权益
     * @param request 筛选条件与分页参数
     * @return 用户图片信息列表、可见总数与分页参数
     */
    ImagePageVo pageImages(Long viewerId, ImageQueryRequest request);

    /**
     * 分页搜索公共图库图片，按关键词相关度或创建时间排序。
     *
     * <p>关键词在标签、分类、名称与说明间召回，其余筛选条件同时生效；
     * ES 不可用时降级为名称、说明与标签的模糊匹配。仅返回审核通过的图片。</p>
     *
     * @param viewerId 当前登录用户 ID，用于校验登录态
     * @param request 关键词、筛选条件与分页参数
     * @return 图片列表、命中总数与分页参数
     */
    ImagePageVo pageSearchImages(Long viewerId, ImageSearchRequest request);

    /**
     * 读取公共图片详情：已审核图片对所有登录用户可见，未审核或未通过仅上传者本人可见。
     * 当前用户无下载权益时不返回原图地址，只返回限宽预览地址。
     *
     * @param viewerId 当前登录用户 ID
     * @param id 目标图片 ID
     * @return 按当前用户可见范围与下载权益组装的图片详情
     */
    ImageDetailVo getImageDetail(Long viewerId, Long id);

    /**
     * 分页查询与目标图片相关的已审核图片，按标签、分类、名称、说明的相关度倒序返回。
     * 目标图片对当前用户不可见时按资源不存在处理。
     *
     * @param viewerId 当前登录用户 ID
     * @param id 目标图片 ID
     * @param page 页码，从 1 开始，累计最多返回 30 条
     * @param pageSize 每页条数，取值范围为 1 到 10
     * @return 相关图片分页结果
     */
    RelatedImagePageVo getRelatedImages(Long viewerId, Long id, int page, int pageSize);

    /**
     * 分页查询空间内图片，空间所有者与成员可查看全部成员上传的图片。
     *
     * @param viewerId 当前登录用户 ID
     * @param request 目标空间与分页参数
     * @return 空间内图片分页结果
     */
    ImagePageVo pageSpaceImages(Long viewerId, SpaceImageQueryRequest request);

    /**
     * 分页查询当前用户自己上传的图片，包含待审核、已通过和未通过记录，按图片 ID 倒序。
     *
     * @param ownerId 当前登录用户 ID，同时作为上传者筛选条件
     * @param request 名称、分类、审核状态与分页参数
     * @return 图片信息列表、本人图片总数与分页参数
     */
    MyImagePageVo pageMyImages(Long ownerId, MyImageQueryRequest request);

    /**
     * 批量读取多个用户各自最新审核通过的图片压缩图地址，供用户搜索预览使用。
     *
     * @param uploaderIds 图片上传者 ID 集合，为空时直接返回空映射
     * @param limitPerUser 每个用户最多返回的图片数量，必须大于零
     * @return 用户 ID 到按创建时间倒序的长期压缩图地址的映射，没有可用图片的用户不在映射中
     */
    Map<Long, List<String>> listLatestApprovedThumbnailUrls(Collection<Long> uploaderIds, int limitPerUser);

    /**
     * 局部更新图片元数据，可选地通过上传 URL 替换图片。
     * 省略的字段保持原值；提交 imageUrl 时使用上传响应回传的图片属性。
     * 目标图片 ID 由请求体 DTO 携带，修改类接口不在路径上单独传 ID。
     *
     * @param operatorId 已通过管理员鉴权的当前用户 ID
     * @param request 本次提交的目标 ID 与可更新字段
     */
    void updateByAdmin(Long operatorId, AdminImageUpdateRequest request);

    /**
     * 局部更新本人上传的图片，可选地通过上传 URL 替换图片。
     * 省略的字段保持原值；保存后图片回到待审核状态，审核信息、审核人和审核时间清空。
     *
     * @param operatorId 当前登录用户 ID，同时用于校验图片归属
     * @param request 本次提交的目标 ID 与可更新字段
     */
    void updateByUser(Long operatorId, UserImageUpdateRequest request);

    /**
     * 删除本人上传的图片，非本人图片不做任何改动。
     * 仅逻辑删除图片记录，不删除对象存储中的原图和压缩图。
     *
     * @param operatorId 当前登录用户 ID，同时用于校验图片归属
     * @param id 目标图片 ID
     */
    void deleteByUser(Long operatorId, Long id);

    /**
     * 审核图片，写入审核结论、审核人、审核时间和审核信息，允许对已审核图片改判。
     * 审核人取自登录态；不通过时必须提交审核信息，通过时清空历史审核信息。
     *
     * @param auditorId 已通过管理员鉴权的审核人 ID
     * @param request 目标图片 ID、审核结论和审核信息
     */
    void auditByAdmin(Long auditorId, AdminImageAuditRequest request);

    /**
     * 消费 Redis 中暂存的图片浏览量增量并批量累加到 image 表。
     * 通过分布式锁保证多实例部署时同一轮仅一个实例执行；
     * 在数量与时间双重预算内渐进式处理，剩余增量留待下一轮，最终全部消化。
     */
    void flushViewCountDeltas();
}
