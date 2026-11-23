import { computed, shallowRef, triggerRef, watch } from 'vue'
import { getActiveSession, invalidateSession } from '../auth/session'
import { isInvalidSessionError } from '../auth/api'
import { fetchAvatar, type AvatarUpload } from './api'

interface AvatarState {
  /** 草稿所属账号，访问令牌刷新不改变归属。 */
  userId: string
  savedUrl: string | null
  draft?: AvatarUpload
  error: string
  readGeneration: number
  read?: Promise<boolean>
}

// 保存值与上传草稿分开，按当前账号隔离，异步查询和上传均不能覆盖新会话。
const state = shallowRef<AvatarState | null>(null)
export const avatarDraft = computed(() => state.value?.draft)
export const avatarPreviewUrl = computed(() => state.value?.draft?.avatarUrl ?? state.value?.savedUrl ?? undefined)
export const hasAvatarDraft = computed(() => Boolean(state.value?.draft))
export const avatarError = computed(() => state.value?.error ?? '')

watch(() => getActiveSession()?.user.id, (userId) => {
  if (!userId) { state.value = null; return }
  // 令牌静默刷新不改变账号，无需重新拉取头像。
  state.value = { userId, savedUrl: null, error: '', readGeneration: 0 }
  void refreshAvatar()
}, { immediate: true, flush: 'sync' })

export function setAvatarPreview(upload: AvatarUpload) {
  const current = state.value
  // 上传期间可能发生令牌刷新，只要账号未变就保留草稿。
  if (!current || getActiveSession()?.user.id !== current.userId) return
  // 草稿仅保留头像双地址，保存时不透传上传响应中的其他字段。
  current.draft = { avatarUrl: upload.avatarUrl, avatarOriginalUrl: upload.avatarOriginalUrl }
  triggerRef(state)
}

export function discardAvatarDraft() {
  if (!state.value) return
  state.value.draft = undefined
  triggerRef(state)
}

export async function refreshAvatar(clearDraft = false): Promise<boolean> {
  const avatar = state.value
  const session = getActiveSession()
  if (!avatar || !session || avatar.userId !== session.user.id) return false
  // Java Long 以可确认准确的 ID 请求，不使用浏览器已经舍入的数字。
  const id = session.user.id
  if (typeof id === 'number' && !Number.isSafeInteger(id)) {
    avatar.error = '无法确认当前账号的准确 ID，请稍后重试。'
    triggerRef(state)
    return false
  }
  // 保存后必须新发查询；旧响应及旧请求的清理逻辑不能覆盖本轮回读。
  if (clearDraft || !avatar.read) {
    const generation = ++avatar.readGeneration
    const read = readAvatar(avatar, String(id), generation).finally(() => {
      if (avatar.read === read) avatar.read = undefined
    })
    avatar.read = read
  }
  const generation = avatar.readGeneration
  const loaded = await avatar.read
  if (loaded && state.value === avatar && generation === avatar.readGeneration && clearDraft) {
    avatar.draft = undefined
    triggerRef(state)
  }
  return loaded
}

async function readAvatar(avatar: AvatarState, id: string, generation: number) {
  try {
    const token = getActiveSession()?.accessToken
    if (!token) return false
    const url = await fetchAvatar(id, token)
    if (state.value !== avatar || generation !== avatar.readGeneration || getActiveSession()?.user.id !== avatar.userId) return false
    avatar.savedUrl = url
    avatar.error = ''
    triggerRef(state)
    return true
  } catch (error) {
    if (state.value !== avatar || generation !== avatar.readGeneration) return false
    if (isInvalidSessionError(error)) {
      const token = getActiveSession()?.accessToken
      if (token) invalidateSession(token)
    } else {
      avatar.error = error instanceof Error ? error.message : '头像加载失败，请重试。'
      triggerRef(state)
    }
    return false
  }
}
