import { shallowRef, triggerRef } from 'vue'
import { registerAccessTokenRefresher } from '../api/http'
import {
  fetchSession,
  isInvalidSessionError,
  refreshSession as requestRefreshedAccessToken,
  revokeSession,
  type LoginResult,
} from './api'

type LoginUser = LoginResult['user']
type ProfileTimeFields = 'editTime' | 'updateTime'

interface Session extends Omit<LoginResult, 'user' | 'refreshToken' | 'refreshExpiresIn'> {
  // 旧版会话可能缺少资料时间，恢复时保留缺失状态。
  user: Omit<LoginUser, ProfileTimeFields> & Partial<Pick<LoginUser, ProfileTimeFields>>
  expiresAt: number
}

type SessionStatus = 'active' | 'anonymous' | 'unavailable'

interface LocalSession {
  data: Session
  verified: boolean
  verification?: Promise<SessionStatus>
  logout?: Promise<boolean>
}

/** 刷新令牌独立存放在 localStorage，关闭浏览器后仍可恢复同一浏览器的登录。 */
interface RefreshRecord {
  token: string
  expiresAt: number
}

const storageKey = 'imagecloud.auth.session'
const refreshStorageKey = 'imagecloud.auth.refresh'
/** 提前刷新访问令牌的提前量，避免操作正好落在过期瞬间。 */
const refreshAheadMs = 120_000
const stored = restoreSession()
const currentSession = shallowRef<LocalSession | null>(stored ? { data: stored, verified: false } : null)
let refreshTimer: ReturnType<typeof setTimeout> | undefined
let refreshTask: Promise<SessionStatus> | null = null

function restoreSession(): Session | null {
  try {
    const saved = JSON.parse(sessionStorage.getItem(storageKey) ?? 'null') as Session | null
    return typeof saved?.accessToken === 'string' && saved.accessToken && Number.isFinite(saved.expiresAt)
      ? saved
      : null
  } catch {
    return null
  }
}

function persistSession(data: Session) {
  try {
    sessionStorage.setItem(storageKey, JSON.stringify(data))
  } catch {
    // 浏览器可能禁用会话存储，当前页面仍可使用内存会话。
  }
}

function restoreRefresh(): RefreshRecord | null {
  try {
    const saved = JSON.parse(localStorage.getItem(refreshStorageKey) ?? 'null') as RefreshRecord | null
    return typeof saved?.token === 'string' && saved.token && Number.isFinite(saved.expiresAt)
      && saved.expiresAt > Date.now()
      ? saved
      : null
  } catch {
    return null
  }
}

function persistRefresh(record: RefreshRecord) {
  try {
    localStorage.setItem(refreshStorageKey, JSON.stringify(record))
  } catch {
    // 存储不可用时本次登录只在当前页面有效。
  }
}

function clearRefresh() {
  try {
    localStorage.removeItem(refreshStorageKey)
  } catch {
    // 存储不可用时无需额外处理。
  }
}

function clearSession() {
  currentSession.value = null
  if (refreshTimer) {
    clearTimeout(refreshTimer)
    refreshTimer = undefined
  }
  clearRefresh()
  try {
    sessionStorage.removeItem(storageKey)
  } catch {
    // 存储不可用时，仍立即清除内存会话。
  }
}

export function startSession(result: LoginResult) {
  if (
    !result.accessToken ||
    result.tokenType !== 'Bearer' ||
    !Number.isFinite(result.expiresIn) ||
    result.expiresIn <= 0 ||
    !result.refreshToken ||
    !Number.isFinite(result.refreshExpiresIn) ||
    result.refreshExpiresIn <= 0
  ) {
    throw new Error('服务器未返回有效的登录凭证，请重试。')
  }

  // 刚登录的结果可以直接用于当前页面，刷新后再向服务端确认。
  const data: Session = {
    accessToken: result.accessToken,
    tokenType: result.tokenType,
    expiresIn: result.expiresIn,
    user: result.user,
    expiresAt: Date.now() + result.expiresIn * 1000,
  }
  currentSession.value = { data, verified: true }
  persistSession(data)
  persistRefresh({ token: result.refreshToken, expiresAt: Date.now() + result.refreshExpiresIn * 1000 })
  scheduleRefresh()
}

export function getActiveSession() {
  if (!currentSession.value?.verified) return null
  const data = currentSession.value.data
  if (data.expiresAt > Date.now()) return data
  // 访问令牌过期但仍有刷新令牌时保留会话数据，由请求层或定时任务静默刷新。
  if (restoreRefresh()) return data
  clearSession()
  return null
}

export function invalidateSession(accessToken: string) {
  // 受保护接口的失效响应只清理该请求使用的会话。
  if (currentSession.value?.data.accessToken !== accessToken) return false
  clearSession()
  return true
}

export async function ensureSession(refresh = false): Promise<SessionStatus> {
  const session = currentSession.value
  if (!session) return refreshAccessToken()
  if (session.verified && !refresh) {
    if (session.data.expiresAt > Date.now()) return 'active'
    return refreshAccessToken()
  }

  // 同一令牌的并发导航共用验证请求，失败后允许重新发起。
  session.verification ??= verifyStoredSession(session).finally(() => {
    session.verification = undefined
  })
  return session.verification
}

async function verifyStoredSession(session: LocalSession): Promise<SessionStatus> {
  try {
    const result = await fetchSession(session.data.accessToken)
    // 注销或重新登录后，旧请求不能把已替换的会话写回存储。
    if (currentSession.value !== session) return ensureSession()

    const expiresAt = Date.parse(result.expiresAt)
    if (!Number.isFinite(expiresAt) || !result.user) return 'unavailable'
    if (expiresAt <= Date.now()) return refreshAccessToken()

    session.data = { ...session.data, user: result.user, expiresAt }
    session.verified = true
    triggerRef(currentSession)
    persistSession(session.data)
    scheduleRefresh()
    return 'active'
  } catch (error) {
    if (currentSession.value !== session) return ensureSession()
    if (!isInvalidSessionError(error)) return 'unavailable'
    return refreshAccessToken()
  }
}

/**
 * 使用保存的刷新令牌换取新的访问令牌，并发调用共用同一次刷新。
 *
 * @returns 刷新后的会话状态
 */
export function refreshAccessToken(): Promise<SessionStatus> {
  refreshTask ??= performRefresh().finally(() => {
    refreshTask = null
  })
  return refreshTask
}

async function performRefresh(): Promise<SessionStatus> {
  const record = restoreRefresh()
  if (!record) return getActiveSession() ? 'active' : 'anonymous'

  try {
    const result = await requestRefreshedAccessToken(record.token)
    if (
      !result.accessToken ||
      result.tokenType !== 'Bearer' ||
      !Number.isFinite(result.expiresIn) ||
      result.expiresIn <= 0 ||
      !result.user
    ) {
      return 'unavailable'
    }
    const data: Session = {
      accessToken: result.accessToken,
      tokenType: result.tokenType,
      expiresIn: result.expiresIn,
      user: result.user,
      expiresAt: Date.now() + result.expiresIn * 1000,
    }
    currentSession.value = { data, verified: true }
    persistSession(data)
    scheduleRefresh()
    return 'active'
  } catch (error) {
    if (!isInvalidSessionError(error)) return 'unavailable'
    clearSession()
    return 'anonymous'
  }
}

function scheduleRefresh() {
  if (refreshTimer) clearTimeout(refreshTimer)
  const session = currentSession.value
  if (!session || !restoreRefresh()) return
  const delay = Math.max(5_000, session.data.expiresAt - Date.now() - refreshAheadMs)
  refreshTimer = setTimeout(async () => {
    const status = await refreshAccessToken()
    // 网络或服务暂不可用时稍后重试，已失效的刷新令牌由 performRefresh 清理。
    if (status === 'unavailable' && currentSession.value) {
      refreshTimer = setTimeout(() => { void refreshAccessToken() }, 60_000)
    }
  }, delay)
}

export async function logoutSession(): Promise<boolean> {
  const session = currentSession.value
  if (!session) {
    clearSession()
    return true
  }

  // 暂时性失败保留会话，结束本次请求后用户可再次退出。
  session.logout ??= logoutCurrentSession(session).finally(() => {
    session.logout = undefined
  })
  return session.logout
}

async function logoutCurrentSession(session: LocalSession): Promise<boolean> {
  try {
    await revokeSession(session.data.accessToken)
  } catch (error) {
    if (currentSession.value === session && !isInvalidSessionError(error)) throw error
  }

  if (currentSession.value === session) clearSession()
  return currentSession.value === null
}

// 请求层遇到访问令牌失效时回调这里，刷新成功后自动重放原请求。
registerAccessTokenRefresher(async (failedAccessToken) => {
  const session = currentSession.value
  if (session?.data.accessToken && session.data.accessToken !== failedAccessToken) {
    return session.data.accessToken
  }
  const status = await refreshAccessToken()
  return status === 'active' ? currentSession.value?.data.accessToken ?? null : null
})

// 其他标签页退出登录后同步清理本页会话，避免继续使用已注销的刷新令牌。
if (typeof window !== 'undefined') {
  window.addEventListener('storage', (event) => {
    if (event.key === refreshStorageKey && !event.newValue && currentSession.value) clearSession()
  })
}
