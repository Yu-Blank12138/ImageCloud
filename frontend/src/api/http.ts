interface ApiResponse<T> {
  code: number
  data?: T
  message?: string
}

export class ApiError extends Error {
  constructor(readonly code: number | undefined, message: string) {
    super(message)
  }
}

type ErrorMessages = Partial<Record<number, string>>
const invalidResult = '服务器未返回有效结果，请稍后重试。'

type AccessTokenRefresher = (failedAccessToken: string) => Promise<string | null>
let accessTokenRefresher: AccessTokenRefresher | null = null

/**
 * 注册访问令牌失效时的刷新函数，由认证模块提供以避免请求层与会话模块相互依赖。
 *
 * @param refresher 接收失效令牌并返回新令牌的回调，无法刷新时返回 null
 */
export function registerAccessTokenRefresher(refresher: AccessTokenRefresher) {
  accessTokenRefresher = refresher
}

export async function requestJson<T>(path: string, options: RequestInit, errorMessages: ErrorMessages) {
  return attemptRequest<T>(path, options, errorMessages, true)
}

/**
 * 发送请求并在访问令牌失效时尝试刷新一次后重放，其余错误直接抛出。
 *
 * @param path 请求路径
 * @param options 请求配置
 * @param errorMessages 业务码到提示文案的映射
 * @param allowRefresh 是否允许在 4012 时刷新令牌后重试
 * @returns 业务响应中的数据字段
 */
async function attemptRequest<T>(path: string, options: RequestInit, errorMessages: ErrorMessages,
                                  allowRefresh: boolean): Promise<T | undefined> {
  // 请求使用同源路径，开发环境由 Vite 转发给 Spring Boot。
  const headers = new Headers(options.headers)
  headers.set('Accept', 'application/json')
  const response = await fetch(path, { ...options, headers }).catch(() => {
    throw new Error('无法连接服务器，请稍后重试。')
  })

  // HTTP 200 也可能包含业务错误，必须先判断响应体的 code。
  const result = (await response.json().catch(() => null)) as ApiResponse<T> | null
  if (!response.ok || result?.code !== 200) {
    if (allowRefresh && result?.code === 4012 && path !== '/api/auth/refresh' && accessTokenRefresher) {
      const authorization = headers.get('Authorization')
      if (authorization?.startsWith('Bearer ')) {
        const replacement = await accessTokenRefresher(authorization.slice(7)).catch(() => null)
        if (replacement) {
          const retryHeaders = new Headers(headers)
          retryHeaders.set('Authorization', `Bearer ${replacement}`)
          return attemptRequest<T>(path, { ...options, headers: retryHeaders }, errorMessages, false)
        }
      }
    }
    const message = result ? errorMessages[result.code] ?? result.message : undefined
    throw new ApiError(result?.code, message || invalidResult)
  }
  return result.data
}

export function requireData<T>(data: T | undefined): T {
  if (data == null) throw new Error(invalidResult)
  return data
}

export function bearerOptions(accessToken: string, signal?: AbortSignal): RequestInit {
  // 调用方可在离开页面时取消等待，同时为认证请求保留超时。
  const timeout = AbortSignal.timeout(10_000)
  return {
    headers: { Authorization: `Bearer ${accessToken}` },
    cache: 'no-store',
    signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
  }
}
