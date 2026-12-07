import { bearerOptions, requestJson, requireData } from '../api/http'

export interface UploadedImage {
  imageUrl: string
  thumbnailUrl: string
  originalFilename: string | null
  fileSize: number
  format: string
  width: number
  height: number
  ave: string | null
  signature?: string
}
/** 上传接口返回的图片属性，保存图片时原样回传，避免后端再次访问对象存储。 */
export interface UploadedImageMeta {
  width: number
  height: number
  format: string
  fileSize: number
  originalFilename: string | null
  ave: string | null
}
export interface SignedImageUpload extends UploadedImage { signature: string }

export const imageUploadMessages = {
  4000: '请求格式有误，请检查后重新上传。',
  4001: '上传信息校验失败，请重新上传图片后提交。',
  4030: '当前账号没有上传权限。',
  4040: '目标空间不存在或无权访问，请重新选择上传空间。',
  4093: '目标空间容量不足，请清理图片或扩容后再上传。',
  4130: '单张图片不能超过 20MB。',
  4150: '图片格式不支持，请选择 JPG、PNG、WebP、GIF、BMP 或 TIFF。',
  5030: '服务暂时不可用，请稍后重试。',
}

export function validateImageFile(file: File) {
  if (!file.size) throw new Error('请选择非空图片。')
  if (file.size > 20 * 1024 * 1024) throw new Error(imageUploadMessages[4130])
  if (!/\.(jpg|jpeg|png|webp|gif|bmp|tif|tiff)$/i.test(file.name)) throw new Error(imageUploadMessages[4150])
}

export async function uploadImage(file: File, token: string, signal: AbortSignal, spaceId?: string | null) {
  validateImageFile(file)
  const body = new FormData()
  body.append('file', file)
  // 指定空间时随文件一并提交，服务端可在上传阶段提前校验写入权限与剩余容量。
  if (spaceId) body.append('spaceId', spaceId)
  // 使用浏览器生成 multipart boundary；上传超时独立于普通 JSON 请求。
  const options = bearerOptions(token)
  options.signal = AbortSignal.any([signal, AbortSignal.timeout(120_000)])
  const data = requireData(await requestJson<SignedImageUpload>('/api/images/uploads', {
    ...options, method: 'POST', body,
  }, imageUploadMessages))
  if (!data.signature || !data.imageUrl || !data.thumbnailUrl ||
    !(typeof data.originalFilename === 'string' || data.originalFilename === null) ||
    !Number.isSafeInteger(data.fileSize) || data.fileSize <= 0 ||
    !Number.isInteger(data.width) || data.width <= 0 || !Number.isInteger(data.height) || data.height <= 0 || !data.format) {
    throw new Error('上传结果不完整，请重新上传。')
  }
  // 上传响应整体作为草稿，不使用浏览器文件属性推算或替换签名字段。
  return Object.freeze(data)
}
