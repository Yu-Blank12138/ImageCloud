import { ApiError, bearerOptions, requestJson, requireData } from '../api/http'

import type { ProfileFields } from '../profile/fields'

interface Credentials {
  account: string
  password: string
}

interface Registration extends Credentials {
  displayName?: string
}

interface RegisteredAccount {
  /** 用户主键，接口以字符串返回以避免雪花 ID 精度丢失。 */
  id: string
  account: string
}

export interface LoginResult {
  accessToken: string
  tokenType: 'Bearer'
  expiresIn: number
  /** 用于换取新访问令牌的刷新令牌。 */
  refreshToken: string
  /** 刷新令牌有效期，单位为秒。 */
  refreshExpiresIn: number
  user: RegisteredAccount & ProfileFields & {
    displayName?: string
    platformRole: 'USER' | 'VIP' | 'ADMIN'
    /** VIP 到期日期，格式 YYYY-MM-DD，到期当天仍然有效。 */
    vipExpiresAt?: string
    vipActive: boolean
    // 业务时间保留无时区原文及秒小数，历史 editTime 可能为 null。
    editTime: string | null
    updateTime: string
  }
}

export interface RefreshResult {
  accessToken: string
  tokenType: 'Bearer'
  expiresIn: number
  user: LoginResult['user']
}

interface SessionResult {
  user: LoginResult['user']
  // 根级到期时间属于令牌协议时间，必须按绝对时间解析。
  expiresAt: string
}

const errorMessages: Partial<Record<number, string>> = {
  4000: '请求格式有误，请检查后重试。',
  4001: '请检查填写的内容是否符合表单要求。',
  4010: '登录状态已失效，请重新登录。',
  4011: '账号或密码错误。',
  4012: '登录状态已失效，请重新登录。',
  4090: '该账号已被注册。',
  5030: '认证服务暂时不可用，请稍后重试。',
}

async function submit<T>(action: 'login' | 'register', fields: Registration, signal: AbortSignal) {
  const data = await requestJson<T>(
    `/api/auth/${action}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(fields),
      signal,
    },
    errorMessages,
  )
  return requireData(data)
}

export function register(fields: Registration, signal: AbortSignal) {
  return submit<RegisteredAccount>('register', fields, signal)
}

export function login(fields: Credentials, signal: AbortSignal) {
  return submit<LoginResult>('login', fields, signal)
}

export async function fetchSession(accessToken: string) {
  const data = await requestJson<SessionResult>(
    '/api/auth/session', bearerOptions(accessToken), errorMessages,
  )
  return requireData(data)
}

/**
 * 使用刷新令牌换取新的访问令牌，刷新令牌本身保持不变。
 *
 * @param refreshToken 登录时保存的刷新令牌
 * @returns 新访问令牌与最新用户资料
 */
export async function refreshSession(refreshToken: string) {
  const data = await requestJson<RefreshResult>(
    '/api/auth/refresh',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
      cache: 'no-store',
    },
    errorMessages,
  )
  return requireData(data)
}

export async function revokeSession(accessToken: string) {
  // 注销成功只要求业务码为 200，请求和成功响应均无须数据字段。
  await requestJson<void>(
    '/api/auth/logout', { ...bearerOptions(accessToken), method: 'POST' }, errorMessages,
  )
}

export function isInvalidSessionError(error: unknown) {
  return error instanceof ApiError && (error.code === 4010 || error.code === 4012)
}
