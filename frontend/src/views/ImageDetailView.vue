<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import UserTime from '../components/UserTime.vue'
import CategoryPicker from '../components/CategoryPicker.vue'
import TagInput from '../components/TagInput.vue'
import { ApiError } from '../api/http'
import { getActiveSession, invalidateSession } from '../auth/session'
import { isInvalidSessionError } from '../auth/api'
import { deleteImage, fetchImage, imageId, saveImage, type AdminImage, type ImageFields } from '../images/admin'
import { deleteMyImage, updateMyImage } from '../images/mine'
import { IMAGE_CATEGORIES, MAX_IMAGE_CATEGORIES } from '../images/categories'
import { imageDraft, imagePayload } from '../images/form'
import { fetchImageDetail, fetchRelatedImages, readGalleryImageSnapshot, rememberDeletedGalleryImage, type GalleryImage, type ImageDetail } from '../images/search'
import { isFavorite, rememberFavoriteState, toggleFavorite } from '../images/favorites'
import { useAutoDismiss } from '../utils/autoDismiss'

const route = useRoute()
const router = useRouter()
const image = ref<ImageDetail | null>(null)
// 图库卡片快照：详情接口返回前即可提供缩略图与原始比例，减少等待期空白。
const snapshot = ref<GalleryImage | null>(readGalleryImageSnapshot(String(route.params.id)))
// previewUrl 加载完成前先展示模糊缩略图，完成后淡入正式预览图。
const previewLoaded = ref(false)
const loading = ref(true)
const error = ref('')
let request: AbortController | undefined

// 相关图片按页懒加载：区块进入视口才开始请求，每次追加 10 条，最多 30 条。
const RELATED_PAGE_SIZE = 10
const RELATED_TOTAL_MAX = 30
const related = ref<GalleryImage[]>([])
const relatedLoading = ref(false)
const relatedError = ref('')
const relatedPage = ref(0)
const relatedHasMore = ref(true)
const relatedSentinel = ref<HTMLElement | null>(null)
let relatedRequest: AbortController | undefined
let relatedObserver: IntersectionObserver | null = null

// 管理员操作：详情页复用图片管理接口直接编辑或删除当前图片，仅管理员可见。
const session = ref(getActiveSession())
const isAdmin = computed(() => session.value?.user.platformRole === 'ADMIN')
// 管理员可管理任意图片；空间所有者与编辑者只能管理所属空间图片。
const canManageImage = computed(() => isAdmin.value || image.value?.editable === true)
const adminImage = ref<AdminImage | null>(null)
const draft = reactive(imageDraft())
const adminBusy = ref('')
const adminError = ref('')
const editDialog = ref<HTMLDialogElement | null>(null)
const deleteDialog = ref<HTMLDialogElement | null>(null)
let adminRequest: AbortController | undefined

// 收藏态：优先取本次会话共享的最新结果，其次复用进入详情前的图库卡片快照。
const favoriteState = ref(false)
const favoriteBusy = ref(false)
const actionError = ref('')
const notice = ref('')
// 收藏成功提示展示 2 秒后自动消失。
useAutoDismiss(notice)

// 按原始宽高比撑出图片区域，避免预览图加载完成后页面高度跳动。
const stageStyle = computed(() => {
  const width = image.value?.width || snapshot.value?.width || 0
  const height = image.value?.height || snapshot.value?.height || 0
  if (!width || !height) return {}
  return {
    '--stage-ratio': String(width / height),
    '--stage-max-width': `${width}px`,
  }
})

// 是否展示可点击的下载按钮，以服务端按权益下发的原图地址为准。
const downloadable = computed(() => image.value?.downloadable === true && Boolean(image.value.originalUrl))
// 上传者摘要随详情返回，展示昵称与头像；账号已注销时不再提供主页入口。
const uploaderName = computed(() => {
  const uploader = image.value?.uploader
  if (!uploader) return '已注销用户'
  return uploader.displayName?.trim() || '未命名用户'
})
const authorInitial = computed(() => Array.from(uploaderName.value)[0]?.toUpperCase() ?? 'U')
// 用图片 ID 尾号生成档案编号，作为详情页的版式装饰元素。
const plateNumber = computed(() => (image.value?.id ? image.value.id.slice(-4).toUpperCase() : '—'))
// 详情可能从公共图库、我的图库、我的收藏或空间进入，返回入口与展示内容随来源切换。
const fromMine = computed(() => route.query.from === 'workspace')
const fromFavorites = computed(() => route.query.from === 'favorites')
// 空间内查看图片时使用精简展示：不请求相关图片、不提供收藏入口，返回空间详情。
const isSpace = computed(() => route.query.from === 'space')
const spaceQueryId = computed(() => String(route.query.spaceId ?? ''))
const spaceQueryName = computed(() => String(route.query.spaceName ?? ''))
const backTarget = computed(() => (isSpace.value && spaceQueryId.value
  ? { name: 'space-detail', params: { id: spaceQueryId.value } }
  : (fromFavorites.value
    ? { name: 'my-favorites' }
    : { name: fromMine.value ? 'workspace' : 'explore' })))
const backLabel = computed(() => (isSpace.value
  ? (spaceQueryName.value || '空间详情')
  : (fromFavorites.value ? '我的收藏' : (fromMine.value ? '我的图库' : '公共图库'))))

// 分享仅对公共图库图片开放；空间图片依赖成员可见性，不生成分享链接。
const shareDialog = ref<HTMLDialogElement | null>(null)
const shareQrDataUrl = ref('')
const shareBusy = ref(false)
const shareNotice = ref('')
const shareNoticeError = ref(false)
useAutoDismiss(shareNotice)
const canShare = computed(() => image.value != null && image.value.spaceId == null && !isSpace.value)
// 分享链接始终指向当前站点的详情路由，兼容部署在子路径的情况。
const shareUrl = computed(() => {
  if (!image.value) return ''
  return window.location.origin
    + router.resolve({ name: 'image-detail', params: { id: image.value.id } }).href
})
// 分享文案带上名称与说明；二维码只编码链接，避免描述影响识别密度。
const shareText = computed(() => {
  if (!image.value) return ''
  const description = (image.value.description ?? '').replace(/\s+/g, ' ').trim()
  const title = description ? `${image.value.name} · ${description}` : image.value.name
  return `${title}\n${shareUrl.value}`
})

/** 打开分享弹窗并按需生成二维码。 */
async function openShare() {
  if (!canShare.value) return
  shareNotice.value = ''
  shareDialog.value?.showModal()
  if (shareQrDataUrl.value) return
  shareBusy.value = true
  try {
    const QRCode = await import('qrcode')
    shareQrDataUrl.value = await QRCode.toDataURL(shareUrl.value, {
      width: 480,
      margin: 1,
      errorCorrectionLevel: 'M',
    })
  } catch {
    shareNoticeError.value = true
    shareNotice.value = '二维码生成失败，请重试。'
  } finally {
    shareBusy.value = false
  }
}

/** 关闭分享弹窗。 */
function closeShare() {
  shareDialog.value?.close()
}

/** 通过临时链接触发二维码图片下载，避免直接使用超链接时继承链接的下划线样式。 */
function downloadQr() {
  if (!shareQrDataUrl.value || !image.value) return
  const link = document.createElement('a')
  link.href = shareQrDataUrl.value
  link.download = `image-${image.value.id}-qrcode.png`
  document.body.appendChild(link)
  link.click()
  link.remove()
}

/** 复制分享文案，非安全上下文下回退到临时文本框。 */
async function copyShareText() {
  try {
    await navigator.clipboard.writeText(shareText.value)
    shareNoticeError.value = false
    shareNotice.value = '分享文案已复制'
    return
  } catch {
    const textarea = document.createElement('textarea')
    textarea.value = shareText.value
    textarea.style.position = 'fixed'
    textarea.style.opacity = '0'
    document.body.appendChild(textarea)
    textarea.select()
    const copied = document.execCommand('copy')
    document.body.removeChild(textarea)
    shareNoticeError.value = !copied
    shareNotice.value = copied ? '分享文案已复制' : '复制失败，请手动选择内容复制。'
  }
}

/**
 * 按路由中的图片 ID 加载详情，切换图片或离开页面时取消上一次请求。
 */
async function load() {
  const currentSession = getActiveSession()
  if (!currentSession) {
    await router.replace({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  session.value = currentSession
  request?.abort()
  const controller = new AbortController()
  request = controller
  loading.value = true
  error.value = ''
  image.value = null
  previewLoaded.value = false
  related.value = []
  relatedError.value = ''
  relatedLoading.value = false
  relatedPage.value = 0
  relatedHasMore.value = true
  relatedRequest?.abort()
  snapshot.value = readGalleryImageSnapshot(String(route.params.id))
  try {
    image.value = await fetchImageDetail(String(route.params.id), currentSession.accessToken, controller.signal)
    // 收藏态取自本次会话共享结果，直接打开详情时回退到图库卡片快照。
    favoriteState.value = isFavorite(String(route.params.id), snapshot.value?.favorited ?? false)
    actionError.value = ''
    // 空间内详情不展示相关图片，跳过观察器挂载，避免无意义请求。
    if (!isSpace.value) {
      await nextTick()
      setupRelatedObserver()
    }
  } catch (failure) {
    if (controller.signal.aborted) return
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(currentSession.accessToken)) {
        await router.replace({ name: 'login', query: { redirect: route.fullPath } })
      } else {
        error.value = '登录状态已更新，请重试。'
      }
      return
    }
    error.value = failure instanceof ApiError
      ? failure.message
      : (failure instanceof Error ? failure.message : '加载图片详情失败，请稍后重试。')
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

watch(() => route.params.id, () => { void load() }, { immediate: true })

/**
 * 监听相关图片区块底部的哨兵元素，接近视口时自动加载下一页。
 * 每次详情切换后重建观察器，避免沿用上一张图片的观察目标。
 */
function setupRelatedObserver() {
  relatedObserver?.disconnect()
  relatedObserver = null
  const target = relatedSentinel.value
  if (!target) return
  relatedObserver = new IntersectionObserver((entries) => {
    if (entries.some((entry) => entry.isIntersecting)) void loadRelatedPage()
  }, { rootMargin: '240px' })
  relatedObserver.observe(target)
}

/**
 * 追加一页相关图片，失败时保留已有结果并展示提示。
 */
async function loadRelatedPage() {
  if (relatedLoading.value || !relatedHasMore.value) return
  if (related.value.length >= RELATED_TOTAL_MAX) {
    relatedHasMore.value = false
    return
  }
  const currentSession = getActiveSession()
  if (!currentSession) return
  relatedLoading.value = true
  relatedError.value = ''
  relatedRequest?.abort()
  const controller = new AbortController()
  relatedRequest = controller
  try {
    const result = await fetchRelatedImages(
      String(route.params.id), currentSession.accessToken, controller.signal,
      relatedPage.value + 1, RELATED_PAGE_SIZE,
    )
    if (controller.signal.aborted) return
    related.value = [...related.value, ...result.records].slice(0, RELATED_TOTAL_MAX)
    relatedPage.value = result.page
    relatedHasMore.value = result.hasMore && related.value.length < RELATED_TOTAL_MAX
  } catch {
    if (controller.signal.aborted) return
    // 失败后停止自动加载，避免观察器反复触发同一请求。
    relatedError.value = '相关图片加载失败。'
    relatedHasMore.value = false
  } finally {
    if (!controller.signal.aborted) relatedLoading.value = false
  }
  // 追加后哨兵可能仍在视口内，重建观察器会立刻拿到当前交集状态，从而继续填充下一页。
  if (relatedHasMore.value) {
    await nextTick()
    setupRelatedObserver()
  }
}

/**
 * 相关图片按原始比例排布，缺少尺寸信息时退回 4:3。
 *
 * @param item 相关图片卡片
 * @returns 用于瀑布流卡片的宽高比
 */
function relatedRatio(item: GalleryImage) {
  return item.width > 0 && item.height > 0 ? `${item.width} / ${item.height}` : '4 / 3'
}

/**
 * 打开相关图片详情，沿用当前详情路由并保留来源参数。
 *
 * @param id 被点击的图片 ID
 */
function openRelated(id: string) {
  if (!route.name) return
  void router.push({ name: route.name, params: { id }, query: route.query })
}

/**
 * 切换当前图片的收藏状态：先乐观更新按钮，失败时回滚并提示。
 */
async function toggleCurrentFavorite() {
  const currentSession = getActiveSession()
  if (!currentSession || !image.value || favoriteBusy.value) return
  const id = String(image.value.id)
  const previous = favoriteState.value
  favoriteBusy.value = true
  actionError.value = ''
  notice.value = ''
  favoriteState.value = !previous
  rememberFavoriteState(id, !previous)
  try {
    favoriteState.value = await toggleFavorite(id, currentSession.accessToken)
    notice.value = favoriteState.value ? '已加入收藏' : '已取消收藏'
  } catch (failure) {
    favoriteState.value = previous
    rememberFavoriteState(id, previous)
    actionError.value = failure instanceof ApiError
      ? failure.message
      : (failure instanceof Error ? failure.message : '收藏操作失败，请稍后重试。')
  } finally {
    favoriteBusy.value = false
  }
}

/**
 * 打开编辑弹窗：管理员读取管理详情，空间管理者直接复用当前详情快照。
 */
async function openEdit() {
  if (!canManageImage.value || adminBusy.value || !image.value) return
  const currentSession = getActiveSession()
  if (!currentSession) {
    await router.replace({ name: 'login' })
    return
  }
  const id = imageId(image.value.id)
  if (!id) {
    adminError.value = '图片 ID 无法精确表示，暂无法操作该记录。'
    return
  }
  adminError.value = ''
  // 非管理员的编辑者来自空间，详情字段已足够构造编辑快照，无需调用管理员接口。
  if (!isAdmin.value) {
    const detail = image.value
    const baseline: AdminImage = {
      id: detail.id,
      spaceId: detail.spaceId,
      uploaderId: detail.uploader?.id ?? '',
      name: detail.name,
      description: detail.description,
      categories: detail.categories,
      tags: detail.tags,
      originalFilename: '',
      originalUrl: detail.originalUrl ?? '',
      thumbnailUrl: detail.previewUrl,
      format: detail.format,
      fileSize: detail.fileSize,
      width: detail.width,
      height: detail.height,
      vipOnly: detail.vipOnly,
      viewCount: detail.viewCount,
      auditStatus: 1,
      auditMessage: null,
      auditorId: null,
      auditTime: null,
      createdAt: detail.createdAt,
      editTime: null,
      updateTime: detail.createdAt,
    }
    adminImage.value = baseline
    Object.assign(draft, imageDraft(baseline))
    if (!editDialog.value?.open) editDialog.value?.showModal()
    return
  }
  adminRequest?.abort()
  const controller = new AbortController()
  adminRequest = controller
  adminBusy.value = 'load'
  try {
    const loaded = await fetchImage(id, currentSession.accessToken, controller.signal)
    adminImage.value = loaded
    Object.assign(draft, imageDraft(loaded))
    if (!editDialog.value?.open) editDialog.value?.showModal()
  } catch (failure) {
    if (!controller.signal.aborted) {
      adminError.value = failure instanceof Error ? failure.message : '加载图片信息失败，请稍后重试。'
    }
  } finally {
    if (!controller.signal.aborted) adminBusy.value = ''
  }
}

/** 关闭编辑弹窗；请求进行中时保持打开，避免状态与提交结果错位。 */
function closeEdit() {
  if (!adminBusy.value) editDialog.value?.close()
}

/**
 * 提交管理员的图片修改，成功后重新加载公共详情以刷新展示。
 */
async function submitEdit() {
  const target = adminImage.value
  if (!target || adminBusy.value) return
  const currentSession = getActiveSession()
  if (!currentSession) {
    await router.replace({ name: 'login' })
    return
  }
  adminError.value = ''
  let payload: ImageFields
  try {
    payload = imagePayload(draft, target, null)
  } catch (failure) {
    adminError.value = failure instanceof Error ? failure.message : '请检查图片信息。'
    return
  }
  const controller = new AbortController()
  adminBusy.value = 'save'
  try {
    if (isAdmin.value) {
      await saveImage(target.id, payload, currentSession.accessToken, controller.signal)
    } else {
      await updateMyImage(target.id, payload, currentSession.accessToken, controller.signal)
    }
    editDialog.value?.close()
    await load()
  } catch (failure) {
    adminError.value = failure instanceof Error ? failure.message : '保存失败，请稍后重试。'
  } finally {
    adminBusy.value = ''
  }
}

/** 打开删除确认弹窗。 */
function openDelete() {
  if (!canManageImage.value || adminBusy.value || !image.value) return
  adminError.value = ''
  if (!deleteDialog.value?.open) deleteDialog.value?.showModal()
}

/** 关闭删除确认弹窗；删除请求进行中时保持打开。 */
function closeDelete() {
  if (!adminBusy.value) deleteDialog.value?.close()
}

/**
 * 逻辑删除当前图片，成功后返回进入详情前的图库页面。
 */
async function confirmDelete() {
  if (!image.value || adminBusy.value) return
  const currentSession = getActiveSession()
  if (!currentSession) {
    await router.replace({ name: 'login' })
    return
  }
  const id = imageId(image.value.id)
  if (!id) {
    adminError.value = '图片 ID 无法精确表示，暂无法操作该记录。'
    return
  }
  adminError.value = ''
  const controller = new AbortController()
  adminBusy.value = 'delete'
  try {
    if (isAdmin.value) {
      await deleteImage(id, currentSession.accessToken, controller.signal)
    } else {
      await deleteMyImage(id, currentSession.accessToken, controller.signal)
    }
    deleteDialog.value?.close()
    // 图库列表被 KeepAlive 缓存，记录删除结果，返回后移除对应卡片。
    rememberDeletedGalleryImage(String(image.value.id))
    await router.replace(backTarget.value)
  } catch (failure) {
    adminError.value = failure instanceof Error ? failure.message : '删除失败，请稍后重试。'
  } finally {
    adminBusy.value = ''
  }
}

// 放大预览：点击图片右上角标记打开预览遮罩，Esc 或点击任一位置关闭。
const expanded = ref(false)

function closeExpanded() {
  expanded.value = false
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') closeExpanded()
}

// 详情页从顶部开始展示，返回图库时再由图库恢复离开前的滚动位置。
onMounted(() => {
  window.scrollTo(0, 0)
  window.addEventListener('keydown', onKeydown)
})

// 预览打开时锁定背景滚动，避免遮罩后页面仍在滚动。
watch(expanded, (value) => { document.body.style.overflow = value ? 'hidden' : '' })

onBeforeUnmount(() => {
  request?.abort()
  adminRequest?.abort()
  relatedRequest?.abort()
  relatedObserver?.disconnect()
  relatedObserver = null
  window.removeEventListener('keydown', onKeydown)
  document.body.style.overflow = ''
})

/**
 * 将字节数格式化为便于阅读的文件大小。
 *
 * @param bytes 文件字节数
 * @returns 带单位的文件大小，未知时返回占位符
 */
function formatFileSize(bytes: number) {
  if (!bytes) return '—'
  if (bytes < 1024) return `${bytes} B`
  const kb = bytes / 1024
  if (kb < 1024) return `${kb.toFixed(kb < 10 ? 1 : 0)} KB`
  return `${(kb / 1024).toFixed(1)} MB`
}
</script>

<template>
  <main v-if="image" class="detail">
    <nav class="topbar">
      <RouterLink class="back" :to="backTarget">
        <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <path d="M10 3.5 5.5 8l4.5 4.5" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"
            stroke-linejoin="round" />
        </svg>
        {{ backLabel }}
      </RouterLink>
      <span class="plate-no">{{ isSpace ? 'SPACE · 空间图片' : `PLATE ${plateNumber}` }}</span>
    </nav>

    <header class="bar">
      <component :is="image.uploader ? RouterLink : 'div'" class="author" :class="{ 'is-removed': !image.uploader }"
        :to="image.uploader ? { name: 'public-profile', params: { id: image.uploader.id } } : undefined">
        <span class="avatar">
          <img v-if="image.uploader?.avatarUrl" :src="image.uploader.avatarUrl" :alt="uploaderName" />
          <template v-else>{{ authorInitial }}</template>
        </span>
        <span class="author-text">
          <strong>{{ uploaderName }}</strong>
          <span>{{ image.uploader ? '查看其主页' : '该账号已注销' }}</span>
        </span>
      </component>
      <div class="actions">
        <template v-if="canManageImage">
          <button type="button" class="icon-tool is-action" title="编辑图片" aria-label="编辑图片"
            :disabled="Boolean(adminBusy)" @click="openEdit">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <path d="M10.4 2.6l3 3-8 8H2.4v-3l8-8z" stroke="currentColor" stroke-width="1.4"
                stroke-linejoin="round" />
            </svg>
          </button>
          <button type="button" class="icon-tool is-action is-danger" title="删除图片" aria-label="删除图片"
            :disabled="Boolean(adminBusy)" @click="openDelete">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <path d="M2.8 4.2h10.4M6.2 4.2V2.8h3.6v1.4M4.2 4.2l.6 8.2h6.4l.6-8.2M6.4 6.6v3.6M9.6 6.6v3.6"
                stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>
        </template>
        <button v-if="!isSpace" type="button" class="icon-tool is-action" :class="{ 'is-on': favoriteState }"
          :title="favoriteState ? '取消收藏' : '收藏'" :aria-label="favoriteState ? '取消收藏' : '收藏'"
          :aria-pressed="favoriteState" :disabled="favoriteBusy" @click="toggleCurrentFavorite">
          <svg width="17" height="17" viewBox="0 0 16 16" :fill="favoriteState ? 'currentColor' : 'none'"
            aria-hidden="true">
            <path d="M4 2.6h8v10.8L8 10.4l-4 3z" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round" />
          </svg>
        </button>
        <span v-if="!isSpace" class="icon-tool" title="加入图集功能暂未开放">
          <svg width="17" height="17" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M8 3v10M3 8h10" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
          </svg>
        </span>
        <button v-if="canShare" type="button" class="icon-tool is-action" title="分享图片" aria-label="分享图片"
          @click="openShare">
          <svg width="17" height="17" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <circle cx="11.6" cy="4.2" r="1.8" stroke="currentColor" stroke-width="1.3" />
            <circle cx="4.4" cy="8" r="1.8" stroke="currentColor" stroke-width="1.3" />
            <circle cx="11.6" cy="11.8" r="1.8" stroke="currentColor" stroke-width="1.3" />
            <path d="M6.1 7.2 9.9 5M6.1 8.8 9.9 11" stroke="currentColor" stroke-width="1.3"
              stroke-linecap="round" />
          </svg>
        </button>
        <a v-if="downloadable" class="download" :href="image.originalUrl ?? undefined" target="_blank"
          rel="noopener noreferrer" download>
          <svg width="15" height="15" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M8 2.5v7m0 0 2.8-2.8M8 9.5 5.2 6.7M3 12.5h10" stroke="currentColor" stroke-width="1.5"
              stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          下载
        </a>
        <span v-else class="download is-locked" title="VIP 专属图片需开通有效 VIP 后下载" aria-disabled="true">
          <svg width="15" height="15" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <rect x="3.5" y="7" width="9" height="6.5" rx="1.4" stroke="currentColor" stroke-width="1.4" />
            <path d="M5.8 7V5.2a2.2 2.2 0 0 1 4.4 0V7" stroke="currentColor" stroke-width="1.4" />
          </svg>
          下载
        </span>
      </div>
    </header>

    <p v-if="actionError || notice" class="action-bar" role="status">
      <span v-if="actionError" class="action-error">{{ actionError }}</span>
      <span v-else class="action-notice">{{ notice }}</span>
    </p>

    <p v-if="adminError" class="admin-alert" role="alert">{{ adminError }}</p>

    <figure class="stage">
      <div class="stage-mat">
        <div class="stage-media" :style="stageStyle">
          <img v-if="snapshot?.thumbnailUrl" class="stage-placeholder" :src="snapshot.thumbnailUrl" alt=""
            aria-hidden="true" />
          <img class="stage-photo" :class="{ 'is-ready': previewLoaded }" :src="image.previewUrl" :alt="image.name"
            decoding="async" fetchpriority="high" @load="previewLoaded = true" @error="previewLoaded = true" />
          <span v-if="image.vipOnly === 1" class="vip">VIP 专享</span>
          <button class="zoom" type="button" title="放大查看原图" aria-label="放大查看原图" @click="expanded = true">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <path d="M6 2H2v4M10 2h4v4M6 14H2v-4M10 14h4v-4" stroke="currentColor" stroke-width="1.4"
                stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>
        </div>
      </div>
      <figcaption class="stage-caption">
        <span>{{ image.format.toUpperCase() }} · {{ formatFileSize(image.fileSize) }}</span>
        <span>{{ image.width }} × {{ image.height }} PX</span>
      </figcaption>
    </figure>

    <section class="about">
      <div class="about-main">
        <p class="eyebrow">{{ isSpace ? '空间馆藏' : '收录于' }} <strong>{{ image.categories.join(' / ') || '未分类' }}</strong></p>
        <h1>{{ image.name }}</h1>
        <p v-if="image.description" class="description">{{ image.description }}</p>
        <ul v-if="image.tags.length" class="tags">
          <li v-for="tag in image.tags" :key="tag">{{ tag }}</li>
        </ul>
      </div>
      <aside class="about-side">
        <h2 class="side-title">图像档案</h2>
        <dl class="specs">
          <div>
            <dt>发布于</dt>
            <dd><UserTime :value="image.createdAt" inline /></dd>
          </div>
          <div>
            <dt>尺寸</dt>
            <dd>{{ image.width }} × {{ image.height }}</dd>
          </div>
          <div>
            <dt>格式</dt>
            <dd>{{ image.format.toUpperCase() }}</dd>
          </div>
          <div>
            <dt>体积</dt>
            <dd>{{ formatFileSize(image.fileSize) }}</dd>
          </div>
          <div v-if="!isSpace">
            <dt>浏览</dt>
            <dd>{{ image.viewCount.toLocaleString('zh-CN') }}</dd>
          </div>
        </dl>
        <p v-if="!isSpace" class="license">
          {{ image.spaceId == null ? '可通过分享按钮生成链接与二维码，对方需登录后查看。' : '空间图片仅空间成员可见，不支持分享。' }}
        </p>
      </aside>
    </section>

    <section v-if="!isSpace" class="related">
      <div class="related-head">
        <h2>相关图片</h2>
        <p v-if="related.length">{{ related.length }} 幅相近作品</p>
        <p v-else-if="relatedLoading">正在检索</p>
      </div>
      <div v-if="related.length" class="related-masonry" aria-label="相关图片列表">
        <article v-for="item in related" :key="item.id" class="related-tile">
          <div class="related-media" :style="{ aspectRatio: relatedRatio(item) }" role="link" tabindex="0"
            :aria-label="`查看图片详情：${item.name}`" @click="openRelated(item.id)"
            @keydown.enter="openRelated(item.id)">
            <img v-if="item.thumbnailUrl" :src="item.thumbnailUrl" :alt="item.name" loading="lazy" />
            <span v-else class="related-fallback">图片暂不可预览</span>
            <span v-if="item.vipOnly === 1" class="related-vip">VIP</span>
            <div class="related-overlay">
              <span class="related-category">{{ item.categories.join(' · ') || '未分类' }}</span>
              <h3>{{ item.name }}</h3>
            </div>
          </div>
        </article>
      </div>
      <div v-else-if="relatedLoading" class="related-masonry" aria-hidden="true">
        <div v-for="n in 6" :key="n" class="related-placeholder">检索中</div>
      </div>
      <div v-if="relatedHasMore && !relatedLoading" ref="relatedSentinel" class="related-more-wrap">
        <button type="button" class="related-more" @click="loadRelatedPage()">
          {{ related.length ? '加载更多' : '加载相关图片' }}
        </button>
      </div>
      <p v-if="relatedError" class="related-empty">{{ relatedError }}</p>
      <p v-else-if="!related.length && !relatedLoading && !relatedHasMore" class="related-empty">该图片暂无相近的作品。</p>
    </section>
    <Teleport to="body">
      <div v-if="expanded" class="lightbox" role="dialog" aria-modal="true" aria-label="图片预览"
        @click="closeExpanded">
        <button type="button" class="lightbox-close" aria-label="关闭预览" @click.stop="closeExpanded">
          <svg width="18" height="18" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="m4 4 8 8M12 4l-8 8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
          </svg>
        </button>
        <img :src="image.previewUrl" :alt="image.name" />
      </div>
    </Teleport>

    <dialog ref="editDialog" class="admin-dialog is-editor" aria-labelledby="admin-edit-title"
      @cancel.prevent="closeEdit">
      <form class="edit-form" @submit.prevent="submitEdit">
        <header class="edit-head">
          <div>
            <p class="edit-eyebrow">Archive · Edit</p>
            <h2 id="admin-edit-title">编辑图片</h2>
          </div>
          <button type="button" class="edit-close" aria-label="关闭编辑" :disabled="Boolean(adminBusy)"
            @click="closeEdit">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <path d="m4 4 8 8M12 4l-8 8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
            </svg>
          </button>
        </header>

        <div class="edit-body">
          <aside class="edit-preview">
            <div class="preview-mat">
              <img v-if="adminImage?.thumbnailUrl" :src="adminImage.thumbnailUrl" :alt="draft.name" />
              <span v-else class="preview-empty">暂无预览</span>
            </div>
            <p class="preview-plate">PLATE {{ plateNumber }}</p>
            <dl v-if="adminImage" class="preview-specs">
              <div>
                <dt>尺寸</dt>
                <dd>{{ adminImage.width }} × {{ adminImage.height }}</dd>
              </div>
              <div>
                <dt>格式</dt>
                <dd>{{ adminImage.format.toUpperCase() }}</dd>
              </div>
              <div>
                <dt>体积</dt>
                <dd>{{ formatFileSize(adminImage.fileSize) }}</dd>
              </div>
              <div>
                <dt>编号</dt>
                <dd>{{ image.id }}</dd>
              </div>
            </dl>
          </aside>

          <div class="edit-fields">
            <section class="edit-section">
              <h3>基本资料</h3>
              <label class="admin-field">
                <span>名称</span>
                <input v-model="draft.name" maxlength="64" required />
              </label>
              <div class="admin-field">
                <span>分类</span>
                <CategoryPicker v-model="draft.categories" :options="IMAGE_CATEGORIES" :max="MAX_IMAGE_CATEGORIES"
                  :disabled="Boolean(adminBusy)" />
              </div>
            </section>

            <section class="edit-section">
              <h3>文字信息</h3>
              <label class="admin-field">
                <span>说明</span>
                <textarea v-model="draft.description" maxlength="256" rows="3"></textarea>
              </label>
              <div class="admin-field">
                <span>标签</span>
                <TagInput v-model="draft.tags" :disabled="Boolean(adminBusy)" />
              </div>
            </section>

            <section class="edit-section">
              <h3>归档设置</h3>
              <label class="admin-field">
                <span>空间 ID</span>
                <input v-model="draft.spaceId" inputmode="numeric" placeholder="留空表示不属于任何空间" />
              </label>
              <label class="admin-check">
                <input v-model="draft.vipOnly" type="checkbox" />
                仅有效 VIP 可查看
              </label>
            </section>

            <p v-if="adminError" class="admin-alert" role="alert">{{ adminError }}</p>
          </div>
        </div>

        <footer class="edit-foot">
          <span class="foot-note">保存后立即更新公共图库展示</span>
          <div class="admin-actions">
            <button type="button" class="ghost-button" :disabled="Boolean(adminBusy)" @click="closeEdit">取消</button>
            <button type="submit" class="primary-button" :disabled="Boolean(adminBusy) || !adminImage">
              {{ adminBusy === 'save' ? '保存中…' : '保存图片' }}
            </button>
          </div>
        </footer>
      </form>
    </dialog>

    <dialog ref="deleteDialog" class="admin-dialog is-narrow" aria-labelledby="admin-delete-title"
      @cancel.prevent="closeDelete">
      <div class="admin-form">
        <h2 id="admin-delete-title">删除《{{ image.name }}》？</h2>
        <p class="admin-note">{{ isSpace
          ? '删除后图片会从当前空间移除并释放对应容量，且无法恢复。'
          : '删除后图片会从图库、审核队列和公开页面中移除，且无法恢复。' }}</p>
        <p v-if="adminError" class="admin-alert" role="alert">{{ adminError }}</p>
        <div class="admin-actions">
          <button type="button" class="ghost-button" autofocus :disabled="Boolean(adminBusy)"
            @click="closeDelete">取消</button>
          <button type="button" class="danger-button" :disabled="Boolean(adminBusy)" @click="confirmDelete">
            {{ adminBusy === 'delete' ? '删除中…' : '删除图片' }}
          </button>
        </div>
      </div>
    </dialog>

    <dialog ref="shareDialog" class="admin-dialog is-narrow" aria-labelledby="share-title"
      @cancel.prevent="closeShare">
      <div class="admin-form">
        <h2 id="share-title">分享《{{ image.name }}》</h2>
        <p class="admin-note">对方打开链接或扫描二维码后需登录，登录成功会回到当前详情页。</p>
        <label class="share-field">
          <span>分享文案</span>
          <textarea :value="shareText" readonly rows="4" @focus="($event.target as HTMLTextAreaElement).select()" />
        </label>
        <div v-if="shareBusy" class="share-qr is-loading">正在生成二维码…</div>
        <img v-else-if="shareQrDataUrl" class="share-qr" :src="shareQrDataUrl" alt="图片分享二维码" />
        <p v-if="shareNotice" class="share-notice" :class="{ 'is-error': shareNoticeError }" role="status">
          {{ shareNotice }}
        </p>
        <div class="admin-actions">
          <button v-if="shareQrDataUrl" type="button" class="ghost-button" @click="downloadQr">下载二维码</button>
          <button type="button" class="ghost-button" @click="closeShare">关闭</button>
          <button type="button" class="primary-button" @click="copyShareText">复制分享文案</button>
        </div>
      </div>
    </dialog>
  </main>

  <main v-else-if="loading" class="detail missing">
    <h1>正在加载图片详情</h1>
    <p>正在读取图片信息，请稍候。</p>
  </main>

  <main v-else class="detail missing">
    <h1>图片信息不可用</h1>
    <p>{{ error || '图片不存在或当前账户无权查看。' }}</p>
    <RouterLink class="download" :to="{ name: 'explore' }">返回公共图库</RouterLink>
  </main>
</template>

<style scoped>
/* 详情页采用展签式排版：细线分栏、衬线标题与档案编号，让图片成为版面主体。 */
.detail { max-width: 1280px; margin: auto; padding: clamp(18px, 2.6vw, 34px) clamp(18px, 4vw, 56px) 72px; color: var(--ink); }

.topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--line);
}

.back {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--muted);
  font-size: 0.72rem;
  font-weight: 600;
  letter-spacing: 0.16em;
  text-transform: uppercase;
  text-decoration: none;
  transition: color 0.16s ease;
}
.back svg { transition: transform 0.18s ease; }
.back:hover { color: var(--ink); }
.back:hover svg { transform: translateX(-3px); }
.plate-no { color: var(--faint); font-size: 0.66rem; letter-spacing: 0.22em; font-variant-numeric: tabular-nums; }

.bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-top: 18px;
}

.author { display: inline-flex; align-items: center; gap: 10px; color: inherit; text-decoration: none; }
.avatar {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border-radius: 50%;
  overflow: hidden;
  background: var(--ink);
  color: var(--on-accent);
  font-family: var(--font-display);
  font-size: 0.82rem;
  letter-spacing: 0.04em;
}
.avatar img { width: 100%; height: 100%; object-fit: cover; }
.author-text { display: grid; gap: 1px; }
.author-text strong { font-size: 0.86rem; font-weight: 600; }
.author-text span { color: var(--faint); font-size: 0.74rem; }
.author:hover .author-text strong { text-decoration: underline; text-underline-offset: 3px; }
/* 账号已注销时不提供跳转，也不显示悬浮下划线。 */
.author.is-removed { cursor: default; }
.author.is-removed:hover .author-text strong { text-decoration: none; }

.actions { display: flex; align-items: center; gap: 8px; }
.icon-tool {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--muted);
  cursor: not-allowed;
}
/* 管理员编辑/删除按钮是真实操作入口，需要可点击并给出悬停与危险态反馈。 */
.icon-tool.is-action { cursor: pointer; transition: color 0.16s ease, border-color 0.16s ease; }
.icon-tool.is-action:hover:not(:disabled) { color: var(--ink); border-color: var(--ink); }
.icon-tool.is-action:disabled { opacity: 0.55; cursor: default; }
.icon-tool.is-action.is-danger { color: #b42318; }
.icon-tool.is-action.is-danger:hover:not(:disabled) { border-color: #b42318; }
/* 已收藏时用强调色描金标记，与卡片上的收藏按钮保持一致。 */
.icon-tool.is-action.is-on { color: var(--accent); border-color: var(--accent); }
.icon-tool.is-action.is-on:hover:not(:disabled) { border-color: var(--accent); color: var(--accent); }

.action-bar {
  display: flex;
  align-items: center;
  min-height: 30px;
  margin: 14px 0 0;
  font-size: 0.8rem;
}
.action-notice {
  display: inline-flex;
  align-items: center;
  padding: 0 12px;
  min-height: 28px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}
.action-error { color: #b42318; }

.admin-alert {
  margin: 14px 0 0;
  padding: 10px 13px;
  border-radius: 10px;
  background: #fef3f2;
  color: #b42318;
  font-size: 0.8rem;
  line-height: 1.5;
}

.share-field {
  display: grid;
  gap: 6px;
  margin: 16px 0 0;
}
.share-field span {
  color: var(--muted);
  font-size: 0.76rem;
}
.share-field textarea {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-muted);
  color: var(--ink-soft);
  font: inherit;
  font-size: 0.8rem;
  line-height: 1.6;
  resize: vertical;
}
.share-qr {
  display: block;
  width: 200px;
  height: 200px;
  margin: 16px auto 0;
  padding: 8px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: #fff;
}
.share-qr.is-loading {
  display: grid;
  place-items: center;
  color: var(--muted);
  font-size: 0.76rem;
}
.share-notice {
  margin: 12px 0 0;
  padding: 9px 12px;
  border-radius: 10px;
  background: var(--accent-soft);
  color: var(--accent);
  font-size: 0.78rem;
}
.share-notice.is-error {
  background: #fef3f2;
  color: #b42318;
}

.admin-dialog {
  width: min(calc(100% - 32px), 620px);
  max-height: min(88svh, 820px);
  padding: 0;
  border: 1px solid var(--line-strong);
  border-radius: 3px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 70px 130px -50px rgb(17 19 24 / 55%);
}
.admin-dialog.is-narrow { width: min(calc(100% - 32px), 430px); }
.admin-dialog::backdrop { background: rgb(17 19 24 / 46%); backdrop-filter: blur(3px); }
.admin-form { display: grid; gap: 16px; padding: clamp(20px, 3vw, 32px); overflow: auto; max-height: inherit; }
.admin-form h2 {
  margin: 0;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
  font-family: var(--font-display);
  font-size: clamp(1.3rem, 2.4vw, 1.6rem);
  font-weight: 600;
  letter-spacing: 0.01em;
}
.admin-field { display: grid; gap: 7px; }
.admin-field > span { color: var(--faint); font-size: 0.66rem; font-weight: 600; letter-spacing: 0.16em; }
.admin-field input,
.admin-field select,
.admin-field textarea {
  width: 100%;
  min-height: 40px;
  padding: 9px 12px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.84rem;
  letter-spacing: normal;
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}
.admin-field input:focus,
.admin-field select:focus,
.admin-field textarea:focus { outline: none; border-color: var(--accent); box-shadow: 0 0 0 3px var(--accent-soft); }
.admin-field textarea { resize: vertical; line-height: 1.55; }
.admin-field select { padding: 6px; }
.admin-field option { padding: 6px 8px; border-radius: 6px; }
.admin-check { display: inline-flex; align-items: center; gap: 8px; color: var(--ink-soft); font-size: 0.8rem; }
.admin-note { margin: 0; color: var(--muted); font-size: 0.84rem; line-height: 1.7; }
.admin-actions { display: flex; justify-content: flex-end; gap: 10px; padding-top: 18px; border-top: 1px solid var(--line); }
.ghost-button, .primary-button, .danger-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 38px;
  padding: 0 16px;
  border-radius: var(--control-radius);
  font-size: 0.82rem;
  font-weight: 600;
  text-decoration: none;
  cursor: pointer;
}
.ghost-button { border: 1px solid var(--line); background: transparent; color: var(--muted); }
.ghost-button:hover:not(:disabled) { color: var(--ink); border-color: var(--ink); }
.primary-button { border: 1px solid var(--ink); background: var(--ink); color: var(--on-accent); }
.primary-button:hover:not(:disabled) { background: var(--accent); border-color: var(--accent); }
.danger-button { border: 1px solid #b42318; background: #b42318; color: #fff; }
.danger-button:hover:not(:disabled) { background: #912018; border-color: #912018; }
.ghost-button:disabled, .primary-button:disabled, .danger-button:disabled { opacity: 0.55; cursor: default; }

/* 编辑弹窗按档案卡排版：左侧装裱预览与规格，右侧分组字段，底部固定操作栏。 */
.admin-dialog.is-editor { width: min(calc(100% - 40px), 940px); max-height: min(90svh, 860px); overflow: hidden; }
.edit-form { display: flex; flex-direction: column; max-height: inherit; }

.edit-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: clamp(18px, 2.6vw, 28px) clamp(20px, 3vw, 32px) 16px;
  border-bottom: 1px solid var(--line);
}
.edit-eyebrow { margin: 0 0 6px; color: var(--faint); font-size: 0.64rem; letter-spacing: 0.22em; text-transform: uppercase; }
.edit-head h2 {
  margin: 0;
  font-family: var(--font-display);
  font-size: clamp(1.4rem, 2.4vw, 1.8rem);
  font-weight: 600;
  letter-spacing: 0.01em;
}
.edit-close {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  transition: color 0.16s ease, border-color 0.16s ease;
}
.edit-close:hover:not(:disabled) { color: var(--ink); border-color: var(--ink); }
.edit-close:disabled { opacity: 0.5; cursor: default; }

.edit-body {
  display: grid;
  grid-template-columns: minmax(0, 280px) minmax(0, 1fr);
  gap: clamp(20px, 3vw, 36px);
  flex: 1;
  min-height: 0;
  padding: clamp(20px, 3vw, 32px);
  overflow: auto;
}

.edit-preview { display: grid; align-content: start; gap: 12px; }
.preview-mat {
  position: relative;
  display: grid;
  place-items: center;
  padding: 10px;
  border: 1px solid var(--line);
  background: var(--surface);
  box-shadow: 0 18px 40px -34px rgb(17 19 24 / 45%);
}
.preview-mat img { display: block; width: 100%; max-height: 320px; object-fit: contain; }
.preview-empty {
  display: grid;
  place-items: center;
  width: 100%;
  aspect-ratio: 4 / 3;
  color: var(--faint);
  font-size: 0.72rem;
  letter-spacing: 0.16em;
}
.preview-plate { margin: 0; color: var(--faint); font-size: 0.64rem; letter-spacing: 0.22em; }
.preview-specs { display: grid; margin: 0; }
.preview-specs > div {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 0;
  border-bottom: 1px dashed var(--line);
}
.preview-specs dt { color: var(--faint); font-size: 0.66rem; letter-spacing: 0.12em; }
.preview-specs dd {
  max-width: 150px;
  margin: 0;
  overflow: hidden;
  color: var(--ink-soft);
  font-size: 0.74rem;
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.edit-fields { display: grid; align-content: start; gap: clamp(18px, 2.6vw, 26px); }
.edit-section { display: grid; gap: 14px; }
.edit-section h3 {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0;
  color: var(--faint);
  font-size: 0.66rem;
  font-weight: 600;
  letter-spacing: 0.2em;
}
.edit-section h3::after { content: ''; flex: 1; height: 1px; background: var(--line); }

.edit-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 16px clamp(20px, 3vw, 32px);
  border-top: 1px solid var(--line);
  background: var(--surface);
}
.edit-foot .admin-actions { padding-top: 0; border-top: 0; }
.foot-note { color: var(--faint); font-size: 0.7rem; letter-spacing: 0.06em; }

.download {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 38px;
  padding: 0 16px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.82rem;
  font-weight: 600;
  text-decoration: none;
  transition: background 0.16s ease, color 0.16s ease;
}
.download:hover { background: var(--accent); border-color: var(--accent); color: #fff; }
.download.is-locked { border-color: var(--line); background: var(--surface-muted); color: var(--muted); cursor: not-allowed; }

.stage { margin: clamp(22px, 3.2vw, 40px) 0 0; }

/* 白色卡纸 + 细角标模拟装裱底板，图片居中成为版面焦点。 */
.stage-mat {
  position: relative;
  display: flex;
  justify-content: center;
  padding: clamp(10px, 2vw, 26px);
  border: 1px solid var(--line);
  background: var(--surface);
  box-shadow: 0 24px 60px -42px rgb(17 19 24 / 40%);
}
.stage-mat::before,
.stage-mat::after {
  content: '';
  position: absolute;
  width: 10px;
  height: 10px;
  border-color: var(--line-strong);
  border-style: solid;
  pointer-events: none;
}
.stage-mat::before { top: 7px; left: 7px; border-width: 1px 0 0 1px; }
.stage-mat::after { right: 7px; bottom: 7px; border-width: 0 1px 1px 0; }

/* 依据原始比例与可用高度反推宽度，使占位区与最终图片尺寸一致，加载完成不跳动。 */
.stage-media {
  position: relative;
  display: block;
  width: min(100%, var(--stage-max-width, 100%), calc((100vh - 250px) * var(--stage-ratio, 1.5)));
  aspect-ratio: var(--stage-ratio, 1.5);
  overflow: hidden;
  background: var(--surface-sunken);
}
.stage-media > img { position: absolute; inset: 0; width: 100%; height: 100%; }
/* 缩略图铺满并模糊，作为正式预览图到达前的占位。 */
.stage-placeholder { object-fit: cover; filter: blur(18px); transform: scale(1.05); }
.stage-photo { object-fit: contain; opacity: 0; filter: blur(6px); transition: opacity 0.4s ease, filter 0.5s ease; }
.stage-photo.is-ready { opacity: 1; filter: blur(0); }

.stage-caption {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 8px;
  margin-top: 10px;
  color: var(--faint);
  font-size: 0.66rem;
  letter-spacing: 0.16em;
  font-variant-numeric: tabular-nums;
}

.vip,
.zoom {
  position: absolute;
  border-radius: var(--control-radius);
  font-size: 0.68rem;
  font-weight: 600;
  letter-spacing: 0.06em;
  backdrop-filter: blur(8px);
}
.vip { top: 12px; left: 12px; padding: 4px 9px; background: rgb(10 12 16 / 62%); color: #fff; }
.zoom {
  top: 12px;
  right: 12px;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  padding: 0;
  border: 0;
  background: rgb(255 255 255 / 92%);
  color: #23272e;
  cursor: zoom-in;
  transition: background 0.16s ease, transform 0.16s ease;
}
.zoom:hover { background: #fff; transform: scale(1.04); }

/* 放大预览遮罩：点击任意位置或按 Esc 关闭。 */
.lightbox {
  position: fixed;
  inset: 0;
  z-index: 120;
  display: grid;
  place-items: center;
  padding: 4vh 4vw;
  background: rgb(10 12 16 / 90%);
  cursor: zoom-out;
}

.lightbox img {
  max-width: 100%;
  max-height: 92vh;
  width: auto;
  height: auto;
  border-radius: 2px;
  box-shadow: 0 40px 100px rgb(0 0 0 / 55%);
}

.lightbox-close {
  position: absolute;
  top: 20px;
  right: 24px;
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  padding: 0;
  border: 1px solid rgb(255 255 255 / 24%);
  border-radius: 999px;
  background: rgb(255 255 255 / 12%);
  color: #fff;
  cursor: pointer;
  transition: background 0.16s ease;
}

.lightbox-close:hover { background: rgb(255 255 255 / 24%); }

.about {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(230px, 300px);
  gap: clamp(24px, 4vw, 64px);
  margin-top: clamp(30px, 4.4vw, 56px);
  padding-top: clamp(22px, 3vw, 34px);
  border-top: 1px solid var(--line);
}
.eyebrow {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0;
  color: var(--faint);
  font-size: 0.68rem;
  font-weight: 600;
  letter-spacing: 0.18em;
}
.eyebrow::before { content: ''; width: 26px; height: 1px; background: var(--line-strong); }
.eyebrow strong { color: var(--accent); font-weight: 600; letter-spacing: 0.1em; }

.about h1 {
  margin: 16px 0 0;
  font-family: var(--font-display);
  font-size: clamp(1.9rem, 3.6vw, 3rem);
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.16;
  overflow-wrap: anywhere;
}
.description { margin: 16px 0 0; max-width: 64ch; color: var(--ink-soft); font-size: 0.95rem; line-height: 1.9; white-space: pre-wrap; }

.tags { display: flex; flex-wrap: wrap; gap: 8px; margin: 22px 0 0; padding: 0; list-style: none; }
.tags li {
  padding: 5px 12px;
  border: 1px solid var(--line);
  border-radius: 999px;
  color: var(--muted);
  font-size: 0.73rem;
  letter-spacing: 0.04em;
}

.about-side { padding-left: clamp(18px, 2.4vw, 32px); border-left: 1px solid var(--line); }
.side-title { margin: 0 0 12px; font-family: var(--font-display); font-size: 1.05rem; font-weight: 600; letter-spacing: 0.02em; }
.specs { display: grid; margin: 0; }
.specs > div {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 0;
  border-bottom: 1px dashed var(--line);
}
.specs dt { color: var(--faint); font-size: 0.68rem; letter-spacing: 0.14em; }
.specs dd { margin: 0; color: var(--ink-soft); font-size: 0.8rem; font-variant-numeric: tabular-nums; }
.license { margin: 18px 0 0; color: var(--faint); font-size: 0.7rem; line-height: 1.7; }

.related { margin-top: clamp(48px, 6vw, 84px); }
.related-head { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 8px; }
.related-head h2 { margin: 0; font-family: var(--font-display); font-size: clamp(1.3rem, 2.4vw, 1.7rem); font-weight: 600; }
.related-head p { margin: 0; color: var(--faint); font-size: 0.66rem; letter-spacing: 0.16em; }

/* 相关图片沿用公共图库的瀑布流：按原始比例排布，鼠标悬停时叠出分类与名称。 */
.related-masonry { columns: 3; column-gap: 16px; margin-top: 22px; }
.related-tile { break-inside: avoid; margin-bottom: 14px; }
.related-placeholder {
  display: grid;
  place-items: center;
  aspect-ratio: 4 / 3;
  margin-bottom: 14px;
  break-inside: avoid;
  border-radius: 8px;
  background-image: linear-gradient(160deg, var(--surface) 0%, var(--surface-muted) 100%);
  color: var(--faint);
  font-size: 0.7rem;
  letter-spacing: 0.2em;
}

.related-media {
  position: relative;
  overflow: hidden;
  border-radius: 8px;
  background: var(--surface-muted);
  cursor: pointer;
}
.related-media img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 0.6s cubic-bezier(0.22, 0.61, 0.36, 1);
}
.related-media:hover img { transform: scale(1.035); }
.related-media:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }

.related-fallback { display: grid; place-items: center; height: 100%; color: var(--faint); font-size: 0.78rem; }

.related-vip {
  position: absolute;
  top: 10px;
  left: 10px;
  padding: 3px 8px;
  border-radius: 999px;
  background: rgb(10 12 16 / 62%);
  color: #fff;
  font-size: 0.64rem;
  font-weight: 600;
  letter-spacing: 0.08em;
  backdrop-filter: blur(6px);
}

.related-overlay {
  position: absolute;
  inset: auto 0 0;
  display: grid;
  gap: 2px;
  padding: 38px 14px 12px;
  background: linear-gradient(to top, rgb(10 12 16 / 78%), rgb(10 12 16 / 0%));
  color: #fff;
  opacity: 0;
  transform: translateY(6px);
  transition: opacity 0.22s ease, transform 0.22s ease;
}
.related-category { color: rgb(255 255 255 / 72%); font-size: 0.66rem; letter-spacing: 0.12em; text-transform: uppercase; }
.related-overlay h3 { margin: 0; font-family: var(--font-display); font-size: 1rem; font-weight: 600; letter-spacing: 0.01em; overflow-wrap: anywhere; }

.related-media:hover .related-overlay,
.related-media:focus-visible .related-overlay { opacity: 1; transform: none; }

.related-empty { margin: 20px 0 0; color: var(--faint); font-size: 0.8rem; }
/* 分页哨兵：进入视口自动追加下一页，同时保留按钮作为键盘与无障碍入口。 */
.related-more-wrap { display: grid; justify-items: center; margin-top: 22px; }
.related-more {
  padding: 8px 20px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink-soft);
  font: inherit;
  font-size: 0.78rem;
  letter-spacing: 0.08em;
  cursor: pointer;
  transition: border-color 0.18s ease, color 0.18s ease;
}
.related-more:hover { border-color: var(--ink-soft); color: var(--ink); }
.related-more:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }

.missing { display: grid; justify-items: center; gap: 12px; padding-top: clamp(60px, 12vw, 140px); text-align: center; }
.missing h1 { margin: 0; font-family: var(--font-display); font-size: 1.8rem; font-weight: 600; }
.missing p { margin: 0; color: var(--muted); font-size: 0.88rem; }
.missing .download { margin-top: 6px; }

/* 入场编排：顶栏、作者行、展台与档案依次上浮，形成一次完整的版面落位。 */
.topbar,
.bar,
.stage,
.about,
.related { animation: rise 0.62s cubic-bezier(0.22, 0.61, 0.36, 1) both; }
.bar { animation-delay: 0.05s; }
.stage { animation-delay: 0.1s; }
.about { animation-delay: 0.18s; }
.related { animation-delay: 0.26s; }

@keyframes rise {
  from { opacity: 0; transform: translateY(12px); }
  to { opacity: 1; transform: none; }
}

@media (prefers-reduced-motion: reduce) {
  .topbar,
  .bar,
  .stage,
  .about,
  .related { animation: none; }
  .stage-photo { transition: none; }
}

@media (max-width: 960px) {
  .about { grid-template-columns: minmax(0, 1fr); }
  .about-side { padding-left: 0; padding-top: 20px; border-left: 0; border-top: 1px solid var(--line); }
}

@media (max-width: 760px) {
  .admin-dialog.is-editor { width: calc(100% - 24px); }
  .edit-body { grid-template-columns: minmax(0, 1fr); }
  .edit-preview { grid-template-columns: 104px minmax(0, 1fr); align-items: start; }
  .preview-mat { padding: 6px; }
  .preview-mat img { max-height: 120px; }
  .preview-plate { align-self: end; }
  .preview-specs { display: none; }
  .foot-note { display: none; }
}

@media (max-width: 860px) {
  .related-masonry { columns: 2; }
}

@media (max-width: 720px) {
  .stage-media { width: min(100%, var(--stage-max-width, 100%), calc((100vh - 260px) * var(--stage-ratio, 1.5))); }
  .plate-no { display: none; }
}

@media (max-width: 560px) {
  .related-masonry { columns: 1; }
}
</style>
