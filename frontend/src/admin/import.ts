import { ApiError } from '../api/http'

/** 批量导入阶段，与后端 progress 事件的 phase 字段保持一致。 */
export type ImportPhase = 'SEARCH' | 'DETAIL' | 'IMPORT' | 'DONE'

export interface ImportFailure {
  index: number
  name: string | null
  reason: string
}

export interface ImportProgress {
  phase: ImportPhase
  percent: number
  processed: number
  total: number
  succeeded: number
  failed: number
  message: string | null
  failures: ImportFailure[] | null
}

export interface ImportHandlers {
  onProgress: (progress: ImportProgress) => void
  onDone: (progress: ImportProgress) => void
}

const messages: Partial<Record<number, string>> = {
  4001: '请检查查询关键词和导入数量。',
  4010: '请先登录。',
  4012: '登录已失效，请重新登录。',
  4030: '当前账号没有图片管理权限。',
  4090: '已有导入任务正在进行，请等待完成后重试。',
  5030: 'Unsplash 抓取暂时不可用，请稍后重试。',
}

/**
 * 发起批量导入并以流式方式读取 SSE 事件，逐条回调进度与结束结果。
 *
 * @param query 搜索关键词
 * @param count 本次导入数量
 * @param accessToken 当前访问令牌
 * @param handlers 进度与结束事件回调
 * @param signal 离开弹窗时用于中止连接
 */
export async function importUnsplashImages(query: string, count: number, accessToken: string,
                                           handlers: ImportHandlers, signal: AbortSignal) {
  const response = await fetch('/api/images/admin/import', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${accessToken}`,
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
    },
    body: JSON.stringify({ query, count }),
    cache: 'no-store',
    signal,
  }).catch(() => {
    throw new Error('无法连接服务器，请稍后重试。')
  })

  const contentType = response.headers.get('Content-Type') ?? ''
  // 参数校验、权限和任务冲突会在建立流之前返回普通 JSON，需要单独解析。
  if (!response.ok || contentType.includes('application/json') || !response.body) {
    const result = (await response.json().catch(() => null)) as { code?: number; message?: string } | null
    const code = result?.code
    throw new ApiError(code, (code != null ? messages[code] : undefined) ?? result?.message ?? '导入请求失败，请稍后重试。')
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
      handleFrame(frame, handlers)
      boundary = buffer.indexOf('\n\n')
    }
  }
}

/**
 * 解析单个 SSE 事件帧，按事件名分发进度、结束或错误。
 *
 * @param frame 以空行分隔的事件文本
 * @param handlers 进度与结束事件回调
 */
function handleFrame(frame: string, handlers: ImportHandlers) {
  let event = 'message'
  const data: string[] = []
  for (const line of frame.split('\n')) {
    if (line.startsWith('event:')) event = line.slice(6).trim()
    else if (line.startsWith('data:')) data.push(line.slice(5).trimStart())
  }
  if (!data.length) return
  let payload: ImportProgress
  try {
    payload = JSON.parse(data.join('\n')) as ImportProgress
  } catch {
    return
  }
  if (event === 'done') handlers.onDone(payload)
  else if (event === 'error') throw new Error(payload.message || '导入任务异常结束，请稍后重试。')
  else handlers.onProgress(payload)
}
