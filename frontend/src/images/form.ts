import { imageId, type AdminImage, type ImageFields, type UploadedImage } from './admin'

const HAN_PATTERN = /[\u3400-\u4dbf\u4e00-\u9fff]/g

/** 统计文本中的汉字数量，与后端中文上限规则保持一致。 */
export function countHanCharacters(value: string) {
  return (value.match(HAN_PATTERN) ?? []).length
}

export function imageDraft(image?: AdminImage) {
  return {
    name: image?.name ?? '',
    spaceId: image?.spaceId == null ? '' : String(image.spaceId),
    description: image?.description ?? '',
    // 分类为闭集多选，未选择时由后端写入「其它」。
    categories: image?.categories ?? [],
    // 一行一个标签，保留标签内的逗号。
    tags: image?.tags.join('\n') ?? '',
    vipOnly: image?.vipOnly === 1,
  }
}

export function imagePayload(draft: ReturnType<typeof imageDraft>, baseline: AdminImage | null, upload: UploadedImage | null): ImageFields {
  const name = draft.name.trim()
  if (!name || name.length > 64) throw new Error('图片名称必填，最多 64 个字符。')
  if (countHanCharacters(name) > 10) throw new Error('图片名称中的中文最多 10 个字。')
  if (draft.description.length > 256) throw new Error('图片说明最多 256 个字符。')
  if (draft.categories.length > 5) throw new Error('图片分类最多选择 5 个。')
  if (draft.categories.some(category => category.length > 16)) throw new Error('图片分类最多 16 个字符。')
  const tags = [...new Set(draft.tags.split(/\r?\n/).map(value => value.trim()).filter(Boolean))]
  if (tags.some(tag => tag.length > 20)) throw new Error('每个标签最多 20 个字符。')
  const unchangedSpace = baseline?.spaceId != null && draft.spaceId === String(baseline.spaceId)
  const spaceId = !unchangedSpace && draft.spaceId.trim() ? imageId(draft.spaceId) : undefined
  if (spaceId === null) throw new Error('空间 ID 必须是有效正整数。')
  if (baseline?.spaceId != null && !unchangedSpace && !spaceId) throw new Error('当前接口不支持清空已有空间，请保留或填写新的空间 ID。')
  if (baseline?.spaceId != null && typeof baseline.spaceId === 'number' && !Number.isSafeInteger(baseline.spaceId)) {
    if (draft.spaceId !== String(baseline.spaceId)) throw new Error('原空间 ID 无法精确表示，暂无法修改归属。')
  }
  if (!baseline && !upload) throw new Error('请先上传图片，再保存图片信息。')
  if (!baseline && !upload?.signature) throw new Error('缺少上传签名，请重新上传图片后创建。')
  const fields: ImageFields = {}
  // 创建必须携带同次上传签名；局部更新沿用现有契约。
  if (!baseline && upload) fields.signature = upload.signature
  // 只复制改动字段；原图 URL 使用上传响应原文，绝不规整或重新编码。
  if (upload) {
    fields.imageUrl = upload.imageUrl
    // 属性在上传阶段已由后端识别，随保存请求回传，服务端无需再次读取 COS。
    fields.imageMeta = {
      width: upload.width,
      height: upload.height,
      format: upload.format,
      fileSize: upload.fileSize,
      originalFilename: upload.originalFilename,
      ave: upload.ave ?? null,
    }
  }
  if (!baseline || name !== baseline.name) fields.name = name
  if (spaceId && (!baseline || draft.spaceId !== String(baseline.spaceId ?? ''))) fields.spaceId = spaceId
  if (!baseline || draft.description !== (baseline.description ?? '')) fields.description = draft.description
  if (!baseline || JSON.stringify(draft.categories) !== JSON.stringify(baseline.categories ?? [])) fields.categories = draft.categories
  if (!baseline || JSON.stringify(tags) !== JSON.stringify(baseline.tags)) fields.tags = tags
  const vipOnly = draft.vipOnly ? 1 : 0
  if (!baseline || vipOnly !== baseline.vipOnly) fields.vipOnly = vipOnly
  if (!Object.keys(fields).length) throw new Error('请先修改图片信息。')
  return fields
}
