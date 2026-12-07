import { ApiError, bearerOptions, requestJson, requireData } from '../api/http'

export type AiEditFeature = 'EXPAND' | 'MATTING' | 'INPAINT'
export type AiEditStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELED'

export interface AiEditTask {
  id: string
  feature: AiEditFeature
  featureLabel: string
  status: AiEditStatus
  resultUrl?: string
  prompt?: string
  pointsCost: number
  errorMessage?: string
  createdAt: string
  finishedAt?: string
}

export interface AiEditFeatureCost {
  feature: AiEditFeature
  label: string
  points: number
  remainingTimes: number
}

export interface AiEditQuota {
  monthlyPoints: number
  usedPoints: number
  remainingPoints: number
  available: boolean
  features: AiEditFeatureCost[]
}

/** AI 改图接口的业务码提示，仅映射本模块会出现的错误。 */
export const aiEditMessages: Record<number, string> = {
  4030: 'AI 改图仅对 VIP 会员和管理员开放。',
  4095: '已有 AI 改图任务进行中，请等待完成或取消后再试。',
  4130: '单张图片不能超过 20MB。',
  4150: '图片格式不支持，请选择 JPG、PNG、WebP、BMP 或 TIFF。',
  4220: '图片未通过内容审核，请更换图片后重试。',
  4290: '本月 AI 改图额度不足。',
  5030: '服务暂时不可用，请稍后重试。',
  5031: 'AI 改图服务暂时不可用，请稍后重试。',
}

/**
 * 查询当月额度与各功能可生成次数。
 *
 * @param token 访问令牌
 * @param signal 取消信号
 * @returns 额度信息
 */
export async function fetchAiQuota(token: string, signal?: AbortSignal) {
  return requireData(await requestJson<AiEditQuota>('/api/ai/quota', bearerOptions(token, signal), aiEditMessages))
}

/**
 * 提交 AI 改图任务，文件与参数通过 multipart 一次性提交。
 *
 * @param input 功能、原图、涂抹图与参数
 * @param signal 取消信号
 * @returns 新建任务
 */
export async function submitAiEdit(input: {
  token: string
  feature: AiEditFeature
  file: File
  mask?: File | null
  prompt?: string
  expandDirection?: string
  expandScale?: number
}, signal?: AbortSignal) {
  const body = new FormData()
  body.append('file', input.file)
  body.append('feature', input.feature)
  if (input.mask) body.append('mask', input.mask)
  if (input.prompt) body.append('prompt', input.prompt)
  if (input.expandDirection) body.append('expandDirection', input.expandDirection)
  if (input.expandScale != null) body.append('expandScale', String(input.expandScale))
  const options = bearerOptions(input.token, signal)
  // 大图上传与网络波动需要更长时间，覆盖默认的 10 秒超时。
  options.signal = signal
    ? AbortSignal.any([signal, AbortSignal.timeout(120_000)])
    : AbortSignal.timeout(120_000)
  return requireData(await requestJson<AiEditTask>('/api/ai/tasks', {
    ...options, method: 'POST', body,
  }, aiEditMessages))
}

/**
 * 查询任务状态与结果地址。
 *
 * @param token 访问令牌
 * @param id 任务 ID
 * @param signal 取消信号
 * @returns 最新任务状态
 */
export async function fetchAiTask(token: string, id: string, signal?: AbortSignal) {
  return requireData(await requestJson<AiEditTask>(
    `/api/ai/tasks/${encodeURIComponent(id)}`, bearerOptions(token, signal), aiEditMessages))
}

/**
 * 订阅任务进度，后端在状态变化时推送，任务结束后连接自动关闭。
 *
 * @param token 访问令牌
 * @param id 任务 ID
 * @param onTask 收到新状态时的回调
 * @param signal 用于取消订阅的中止信号
 */
export async function streamAiTask(token: string, id: string, onTask: (task: AiEditTask) => void,
                                   signal: AbortSignal) {
  const response = await fetch(`/api/ai/tasks/${encodeURIComponent(id)}/events`, {
    headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream' },
    cache: 'no-store',
    signal,
  }).catch(() => {
    throw new Error('无法连接服务器，请稍后重试。')
  })

  const contentType = response.headers.get('Content-Type') ?? ''
  // 鉴权和任务归属校验失败时会返回普通 JSON，需要单独解析。
  if (!response.ok || contentType.includes('application/json') || !response.body) {
    const result = (await response.json().catch(() => null)) as { code?: number; message?: string } | null
    const code = result?.code
    throw new ApiError(code, (code != null ? aiEditMessages[code] : undefined)
      ?? result?.message ?? '订阅任务进度失败，请稍后重试。')
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    buffer = buffer.replace(/\r\n/g, '\n')
    let boundary = buffer.indexOf('\n\n')
    while (boundary >= 0) {
      const frame = buffer.slice(0, boundary)
      buffer = buffer.slice(boundary + 2)
      const data = frame.split('\n')
        .filter(line => line.startsWith('data:'))
        .map(line => line.slice(5).trimStart())
      if (data.length) {
        const task = JSON.parse(data.join('\n')) as AiEditTask
        onTask(task)
        if (task.status === 'SUCCEEDED' || task.status === 'FAILED' || task.status === 'CANCELED') {
          return
        }
      }
      boundary = buffer.indexOf('\n\n')
    }
  }
}

/**
 * 取消进行中的任务。
 *
 * @param token 访问令牌
 * @param id 任务 ID
 * @param signal 取消信号
 */
export async function cancelAiTask(token: string, id: string, signal?: AbortSignal) {
  await requestJson<void>(`/api/ai/tasks/${encodeURIComponent(id)}/cancel`, {
    ...bearerOptions(token, signal), method: 'POST',
  }, aiEditMessages)
}

/** 模型允许的最小边长，过小的图片会被厂商拒绝。 */
const MIN_EDGE = 512
/** 模型允许的最大边长。 */
const MAX_EDGE = 4096
/** 模型允许的最大文件体积。 */
const MAX_BYTES = 10 * 1024 * 1024

/**
 * 让图片满足模型的尺寸与体积限制。
 * 原图符合条件时完全不处理，直接复用，避免无谓的画质损失。
 * 需要重编码时保持输入格式：JPEG 仍输出 JPEG，PNG 仍输出 PNG，其他格式统一转 PNG 以保证抠图可用。
 *
 * @param file 用户选择的原始文件
 * @returns 可提交的文件、预览地址与尺寸
 */
export async function prepareAiImage(file: File) {
  const bitmap = await createImageBitmap(file)
  const width = bitmap.width
  const height = bitmap.height
  const longest = Math.max(width, height)
  const shortest = Math.min(width, height)
  const reusable = (file.type === 'image/jpeg' || file.type === 'image/png')
    && file.size <= MAX_BYTES
    && longest <= MAX_EDGE
    && shortest >= MIN_EDGE
  if (reusable) {
    bitmap.close()
    return { file, url: URL.createObjectURL(file), width, height }
  }

  let scale = 1
  if (longest > MAX_EDGE) {
    scale = MAX_EDGE / longest
  } else if (shortest < MIN_EDGE) {
    scale = MIN_EDGE / shortest
  }
  const targetWidth = Math.max(1, Math.round(width * scale))
  const targetHeight = Math.max(1, Math.round(height * scale))
  const canvas = document.createElement('canvas')
  canvas.width = targetWidth
  canvas.height = targetHeight
  const context = canvas.getContext('2d')
  if (!context) throw new Error('浏览器无法处理该图片，请更换后重试。')
  context.drawImage(bitmap, 0, 0, targetWidth, targetHeight)
  bitmap.close()

  let type = file.type === 'image/jpeg' ? 'image/jpeg' : 'image/png'
  let blob = await encode(canvas, type)
  // PNG 体积可能偏大，超过模型上限时退回 JPEG 保证能提交。
  if (type === 'image/png' && blob.size > MAX_BYTES) {
    type = 'image/jpeg'
    blob = await encode(canvas, type)
  }
  const extension = type === 'image/jpeg' ? '.jpg' : '.png'
  const compressed = new File([blob], file.name.replace(/\.[^.]+$/, '') + extension, { type })
  return { file: compressed, url: URL.createObjectURL(compressed), width: targetWidth, height: targetHeight }
}

/**
 * 把画布编码为指定格式。
 *
 * @param canvas 已完成绘制的画布
 * @param type MIME 类型
 * @returns 编码后的图片数据
 */
function encode(canvas: HTMLCanvasElement, type: string) {
  return new Promise<Blob>((resolve, reject) => {
    canvas.toBlob(value => value ? resolve(value) : reject(new Error('图片处理失败，请重试。')), type, 0.92)
  })
}
