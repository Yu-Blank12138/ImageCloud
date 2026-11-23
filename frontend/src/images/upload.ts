import { bearerOptions, requestJson } from '../api/http'
import { imageId, type ImageFields } from './admin'
import { imageUploadMessages, type UploadedImageMeta, type SignedImageUpload } from './imageUpload'
export { uploadImage as uploadUserImage } from './imageUpload'
export type { SignedImageUpload } from './imageUpload'
import { imagePayload, type imageDraft } from './form'

export type UserImageRequest = Omit<ImageFields, 'spaceId' | 'name' | 'imageUrl' | 'imageMeta'> & {
  spaceId?: string | null
  name: string
  imageUrl: string
  imageMeta: UploadedImageMeta
  signature: string
}
/** 查询参数只能是单个正数 Long；无参数时创建无空间图片。 */
export function uploadSpaceContext(value: unknown) {
  if (value === undefined) return { spaceId: '', error: '' }
  if (typeof value !== 'string' || !/^\d{1,19}$/.test(value) || !imageId(value)) {
    return { spaceId: '', error: '空间参数无效，请从有效的空间入口重新进入上传页。' }
  }
  return { spaceId: value, error: '' }
}

export function userImagePayload(draft: ReturnType<typeof imageDraft>, upload: SignedImageUpload): UserImageRequest {
  if (!upload.signature) throw new Error('请重新上传图片后提交。')
  const fields = imagePayload(draft, null, upload)
  return { ...fields, name: draft.name.trim(), imageUrl: upload.imageUrl, imageMeta: fields.imageMeta!, signature: upload.signature }
}

export async function submitUserImage(fields: UserImageRequest, token: string, signal: AbortSignal) {
  // API 调用也校验归属，禁止 Number 舍入或非法值被静默省略。
  if (fields.spaceId != null && (typeof fields.spaceId !== 'string' || !imageId(fields.spaceId))) {
    throw new Error('空间 ID 必须是有效的正数 Long 字符串。')
  }
  if (!fields.signature) throw new Error('缺少上传签名，请重新上传图片后提交。')
  const options = bearerOptions(token, signal)
  const headers = new Headers(options.headers)
  headers.set('Content-Type', 'application/json')
  // code-only 成功代表进入审核队列，不能据此判断已公开。
  await requestJson<void>('/api/images/create', {
    ...options, headers, method: 'POST', body: JSON.stringify(fields),
  }, imageUploadMessages)
}
