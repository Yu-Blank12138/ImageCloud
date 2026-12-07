<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ApiError } from '../api/http'
import { getActiveSession, invalidateSession } from '../auth/session'
import { isInvalidSessionError } from '../auth/api'
import { consumeDeletedGalleryImages, fetchImageDetail, rememberGalleryImage, searchGalleryImages, searchImages, type GalleryFilters, type GalleryImage } from '../images/search'
import { isFavorite, rememberFavoriteState, rememberFavoriteStates, toggleFavorite } from '../images/favorites'
import { IMAGE_CATEGORIES } from '../images/categories'
import { useAutoDismiss } from '../utils/autoDismiss'
import PageHeader from '../components/PageHeader.vue'

const PAGE_SIZE = 24

// 分类页签由前端固定维护，与后端分类闭集一致，后端按分类数组包含该值匹配。
const CATEGORIES = IMAGE_CATEGORIES

// KeepAlive 依赖组件名匹配，显式声明以免页面被重新挂载后重复请求。
defineOptions({ name: 'GalleryView' })

const router = useRouter()
const route = useRoute()
const images = ref<GalleryImage[]>([])
const total = ref(0)
const page = ref(1)
const busy = ref(false)
const error = ref('')
const notice = ref('')
// 收藏成功提示展示 2 秒后自动消失。
useAutoDismiss(notice)
// 正在提交收藏的图片 ID，避免同一张图重复点击产生并发切换。
const favoriteBusy = ref(new Set<string>())
const activeCategory = ref('')

/** 公共图库高级筛选条件；分类仍由上方页签控制，避免两处入口互相覆盖。 */
interface AdvancedFilters {
  sortBy: 'latest' | 'hottest'
  format: string
  vipOnly: boolean
  tags: string[]
  createdAtStart: string
  createdAtEnd: string
}

/** 不含任何条件的初始筛选，展开筛选面板时作为重置基准。 */
function emptyFilters(): AdvancedFilters {
  return { sortBy: 'latest', format: '', vipOnly: false, tags: [], createdAtStart: '', createdAtEnd: '' }
}

// 已生效条件与面板草稿分离：关闭面板时丢弃未应用的改动。
const appliedFilters = ref<AdvancedFilters>(emptyFilters())
const draftFilters = ref<AdvancedFilters>(emptyFilters())
const filterOpen = ref(false)
const tagDraft = ref('')
// 排序只作用于具体分类；精选按服务端每 30 分钟轮换的全局种子随机展示。
const SORT_OPTIONS = [
  { value: 'latest', label: '最新' },
  { value: 'hottest', label: '最热' },
] as const
// 图片格式与上传支持范围一致，服务端按小写精确匹配。
const FORMAT_OPTIONS = [
  { value: '', label: '全部' },
  { value: 'jpeg', label: 'JPEG' },
  { value: 'png', label: 'PNG' },
  { value: 'webp', label: 'WebP' },
  { value: 'gif', label: 'GIF' },
  { value: 'bmp', label: 'BMP' },
  { value: 'tiff', label: 'TIFF' },
] as const
// 徽标只统计生效的分组数量，而不是具体条件个数。
const activeFilterCount = computed(() => {
  const filters = appliedFilters.value
  return (filters.sortBy !== 'latest' ? 1 : 0) + (filters.format ? 1 : 0) + (filters.vipOnly ? 1 : 0) +
    (filters.tags.length ? 1 : 0) + (filters.createdAtStart || filters.createdAtEnd ? 1 : 0)
})
// 起止日期倒置时禁止应用，避免后端按空区间查询。
const dateRangeInvalid = computed(() => {
  const filters = draftFilters.value
  return Boolean(filters.createdAtStart && filters.createdAtEnd && filters.createdAtStart > filters.createdAtEnd)
})
const failedIds = ref(new Set<string>())
const session = computed(() => getActiveSession())
// 只使用服务端给出的权益标记，到期当天的判定也由服务端完成。
const vipVisible = computed(() => session.value?.user.platformRole === 'ADMIN' || session.value?.user.vipActive === true)
// 访问令牌静默刷新不应重载列表，仅在账号身份或权益变化时重新查询。
const accessKey = computed(() => [session.value?.user.id, session.value?.user.platformRole, session.value?.user.vipActive].join('|'))
const hasMore = computed(() => images.value.length < total.value)
// 公共图库与搜索结果共用同一套瀑布流，按路由区分浏览和关键词检索。
const isSearch = computed(() => route.name === 'search')
// 关键词由顶栏搜索框写入路由参数，刷新或分享链接后仍保留搜索结果。
const keyword = computed(() => {
  const raw = route.query.keyword
  return isSearch.value && typeof raw === 'string' ? raw.trim().slice(0, 64) : ''
})

let request: AbortController | undefined
let generation = 0
let disposed = false
// 当前列表实际对应的路由模式，用于区分“切换了浏览/搜索”和“从详情返回时路由短暂变化”。
let loadedKey = ''
// 底部哨兵与无限滚动观察器：滑到底部自动加载下一页。
const sentinel = ref<HTMLElement | null>(null)
let observer: IntersectionObserver | undefined
// 哨兵随列表出现时注册观察，列表清空（切换分类）时自动解除。
watch(sentinel, () => armSentinel())

/**
 * 读取指定页的公开图片，首屏替换、翻页追加；筛选变化时取消上一次请求。
 *
 * @param target 目标页码，从 1 开始
 */
async function load(target: number) {
  if (disposed) return
  const currentSession = getActiveSession()
  if (!currentSession) { await router.replace({ name: 'login' }); return }
  // 搜索结果页缺少关键词时回到分类浏览，避免向后端提交空关键词。
  if (isSearch.value && !keyword.value) { await router.replace({ name: 'explore' }); return }
  request?.abort()
  const controller = new AbortController()
  const current = ++generation
  const key = accessKey.value
  request = controller
  busy.value = true
  error.value = ''
  // 只有真正拿到新数据才允许重新注册自动加载，失败或令牌变化时暂停，避免底部持续重试。
  let succeeded = false
  const before = images.value.length
  if (target <= 1) { images.value = []; total.value = 0 }
  loadedKey = isSearch.value ? `search|${keyword.value}` : `explore|${activeCategory.value}`
  // 高级筛选只作用于分类浏览；关键词搜索结果保持原有相关度检索。
  const advanced = appliedFilters.value
  const filters: GalleryFilters = isSearch.value ? {} : {
    category: activeCategory.value || undefined,
    format: advanced.format || undefined,
    tags: advanced.tags.length ? [...advanced.tags] : undefined,
    vipOnly: advanced.vipOnly ? 1 : undefined,
    sortBy: advanced.sortBy,
    createdAtStart: advanced.createdAtStart ? `${advanced.createdAtStart}T00:00:00` : undefined,
    createdAtEnd: advanced.createdAtEnd ? `${advanced.createdAtEnd}T23:59:59` : undefined,
  }
  const fetchPage = (target: number) => isSearch.value
    ? searchGalleryImages(keyword.value, filters, 'relevance', target, PAGE_SIZE, currentSession.accessToken, controller.signal)
    : searchImages(filters, target, PAGE_SIZE, currentSession.accessToken, controller.signal)
  try {
    let value = await fetchPage(target)
    // 并发删除导致末页移动时，继续回退到当前有效页。
    while (!controller.signal.aborted && value.page > Math.max(1, Math.ceil(value.total / value.pageSize))) {
      value = await fetchPage(Math.max(1, Math.ceil(value.total / value.pageSize)))
    }
    if (disposed || current !== generation || controller.signal.aborted || key !== accessKey.value) return
    page.value = value.page
    total.value = value.total
    images.value = target <= 1 ? value.records : mergeRecords(images.value, value.records)
    // 列表回填的收藏态写入共享覆盖层，详情页进入时可直接读取正确初始态。
    rememberFavoriteStates(images.value)
    // 翻页没有新增记录时视为无进展，停止自动加载，防止重复请求同一页。
    succeeded = target <= 1 || images.value.length > before
  } catch (failure) {
    if (disposed || current !== generation || controller.signal.aborted || key !== accessKey.value) return
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(currentSession.accessToken)) {
        await router.replace({ name: 'login' })
      } else {
        // 令牌已被其他请求刷新，本次请求作废，提示手动重试而不是自动重发。
        error.value = '登录状态已更新，请点击重试。'
      }
    } else {
      error.value = failure instanceof ApiError ? failure.message : (failure instanceof Error ? failure.message : '查询失败，请稍后重试。')
    }
  } finally {
    if (current === generation) {
      busy.value = false
      request = undefined
      // 等新卡片渲染后再重新观察底部哨兵，短列表也能继续自动加载直到填满视口。
      if (succeeded) {
        await nextTick()
        armSentinel()
      }
    }
  }
}

/**
 * 观察列表底部的哨兵元素，进入视口附近时自动加载下一页。
 * 每次加载前先解除观察，避免同一位置连续触发重复请求。
 */
function armSentinel() {
  observer?.disconnect()
  const element = sentinel.value
  // 请求失败时暂停自动加载，改由用户点击错误提示上的重试，避免在底部无限重试。
  if (!element || busy.value || !hasMore.value || error.value) return
  observer = new IntersectionObserver((entries) => {
    if (!entries[0]?.isIntersecting || busy.value || !hasMore.value) return
    observer?.disconnect()
    void load(page.value + 1)
  }, { rootMargin: '320px 0px' })
  observer.observe(element)
}

function mergeRecords(current: GalleryImage[], incoming: GalleryImage[]) {
  const seen = new Set(current.map(item => item.id))
  return [...current, ...incoming.filter(item => !seen.has(item.id))]
}

function selectCategory(category: string) {
  const next = category.trim()
  if (next === activeCategory.value) return
  activeCategory.value = next
  void load(1)
}

/** 展开或收起筛选面板，展开时把已生效条件复制为草稿。 */
function toggleFilters() {
  if (filterOpen.value) {
    closeFilters()
    return
  }
  draftFilters.value = { ...appliedFilters.value, tags: [...appliedFilters.value.tags] }
  tagDraft.value = ''
  filterOpen.value = true
}

/** 关闭面板并丢弃尚未应用的草稿改动。 */
function closeFilters() {
  filterOpen.value = false
  tagDraft.value = ''
}

/** 重置草稿条件，已生效的列表保持不变。 */
function resetDraft() {
  draftFilters.value = emptyFilters()
  tagDraft.value = ''
}

/** 应用草稿条件并回到第一页；日期倒置时保持面板打开。 */
function applyFilters() {
  if (dateRangeInvalid.value) return
  appliedFilters.value = { ...draftFilters.value, tags: [...draftFilters.value.tags] }
  closeFilters()
  void load(1)
}

/** 把输入框中的标签按空白或逗号拆分后加入草稿，忽略重复与超长标签。 */
function commitTagDraft() {
  const candidates = tagDraft.value.split(/[,，;；\s]+/).map(tag => tag.trim()).filter(Boolean)
  if (!candidates.length) return
  const tags = [...draftFilters.value.tags]
  for (const tag of candidates) {
    if (tags.length >= 6) break
    if (tag.length > 16 || tags.includes(tag)) continue
    tags.push(tag)
  }
  draftFilters.value = { ...draftFilters.value, tags }
  tagDraft.value = ''
}

/** 回车或逗号确认标签输入。 */
function handleTagKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' || event.key === ',' || event.key === '，') {
    event.preventDefault()
    commitTagDraft()
  }
}

/** 从草稿中移除指定标签。 */
function removeTag(tag: string) {
  draftFilters.value = { ...draftFilters.value, tags: draftFilters.value.tags.filter(item => item !== tag) }
}

function markFailed(id: string) {
  failedIds.value = new Set(failedIds.value).add(id)
}

function aspectRatio(image: GalleryImage) {
  return image.width > 0 && image.height > 0 ? `${image.width} / ${image.height}` : '4 / 3'
}

/**
 * 进入图片详情；详情数据由详情页按 ID 重新加载。
 *
 * @param image 被点击的图片
 */
function openDetail(image: GalleryImage) {
  // 详情页先用卡片已有的缩略图与尺寸占位，避免图片加载期间整块区域空白。
  rememberGalleryImage(image)
  void router.push({ name: 'image-detail', params: { id: image.id } })
}

/**
 * 判断当前用户是否可以下载该图片：普通图片直接可下载，VIP 图片需要有效 VIP 或管理员。
 *
 * @param image 列表中的图片
 * @returns 可下载时为 true
 */
function canDownload(image: GalleryImage) {
  return image.vipOnly !== 1 || vipVisible.value
}

/**
 * 读取图片当前收藏态：优先使用本次会话内的最新结果，否则回退到列表回填值。
 *
 * @param image 列表中的图片
 * @returns 是否已收藏
 */
function favoriteOf(image: GalleryImage) {
  return isFavorite(image.id, image.favorited)
}

/**
 * 切换卡片收藏状态：先乐观更新图标，请求失败时回滚并提示。
 *
 * @param image 被操作的图片
 */
async function toggleImageFavorite(image: GalleryImage) {
  const currentSession = getActiveSession()
  if (!currentSession) { await router.replace({ name: 'login' }); return }
  if (favoriteBusy.value.has(image.id)) return
  const previous = favoriteOf(image)
  notice.value = ''
  favoriteBusy.value = new Set(favoriteBusy.value).add(image.id)
  rememberFavoriteState(image.id, !previous)
  try {
    const result = await toggleFavorite(image.id, currentSession.accessToken)
    rememberFavoriteState(image.id, result)
    notice.value = result ? '已加入收藏' : '已取消收藏'
  } catch (failure) {
    rememberFavoriteState(image.id, previous)
    error.value = failure instanceof ApiError ? failure.message : (failure instanceof Error ? failure.message : '收藏操作失败，请稍后重试。')
  } finally {
    const pending = new Set(favoriteBusy.value)
    pending.delete(image.id)
    favoriteBusy.value = pending
  }
}

/**
 * 列表卡片下载：先读取详情获取原图地址，再由浏览器触发下载。
 * 列表不再下发原图地址，详情接口会按当前用户权益决定是否返回。
 *
 * @param image 列表中的图片
 */
async function downloadImage(image: GalleryImage) {
  const currentSession = getActiveSession()
  if (!currentSession || !canDownload(image)) return
  try {
    const detail = await fetchImageDetail(image.id, currentSession.accessToken)
    if (!detail.originalUrl) {
      error.value = '当前账户暂时无法下载该图片。'
      return
    }
    const link = document.createElement('a')
    link.href = detail.originalUrl
    link.target = '_blank'
    link.rel = 'noopener noreferrer'
    link.download = ''
    link.click()
  } catch (failure) {
    error.value = failure instanceof ApiError ? failure.message : (failure instanceof Error ? failure.message : '下载失败，请稍后重试。')
  }
}

watch(accessKey, () => {
  generation++
  request?.abort()
  request = undefined
  busy.value = false
  images.value = []
  total.value = 0
  error.value = ''
  activeCategory.value = ''
  appliedFilters.value = emptyFilters()
  draftFilters.value = emptyFilters()
  filterOpen.value = false
  tagDraft.value = ''
  failedIds.value = new Set()
  if (session.value) void load(1)
}, { immediate: true, flush: 'sync' })

// 在公共图库与搜索结果页之间切换、或提交新关键词时重查第一页；从详情返回不打断已恢复的列表。
watch(() => (isSearch.value ? `search|${keyword.value}` : `explore|${activeCategory.value}`), (key) => {
  if (!['explore', 'search'].includes(String(route.name)) || !session.value || key === loadedKey) return
  void load(1)
})

// 进入搜索结果页后筛选面板不再可见，收起以免留下悬空状态。
watch(isSearch, (search) => {
  if (search) closeFilters()
})

// 进入详情前记录当前滚动位置，从详情返回时恢复到刚才点击的位置。
let savedScrollTop = 0
// 记录上次离开的目标，用于区分「从详情返回」与「从其他页面重新进入」。
let returningFromDetail = false
// KeepAlive 首次激活由 accessKey 监听负责加载，这里不再重复请求。
let activatedOnce = false

onBeforeRouteLeave((to) => {
  returningFromDetail = to.name === 'image-detail'
  savedScrollTop = returningFromDetail ? window.scrollY : 0
})

/**
 * 管理端在详情页删除图片并返回时，从缓存的列表中移除对应卡片，保持当前位置不跳动。
 */
function removeDeletedTiles() {
  const removed = consumeDeletedGalleryImages()
  if (!removed.size) return
  const before = images.value.length
  images.value = images.value.filter(item => !removed.has(item.id))
  // 卡片确实从当前列表移除时同步扣减总数，避免底部判断一直认为还有更多数据。
  total.value = Math.max(0, total.value - (before - images.value.length))
  if (before !== images.value.length) {
    const nextFailed = new Set(failedIds.value)
    removed.forEach(id => nextFailed.delete(id))
    failedIds.value = nextFailed
    void nextTick(armSentinel)
  }
}

onActivated(() => {
  removeDeletedTiles()
  const firstActivation = !activatedOnce
  activatedOnce = true
  if (savedScrollTop) {
    const top = savedScrollTop
    savedScrollTop = 0
    void nextTick(() => window.scrollTo(0, top))
  } else if (!firstActivation && !returningFromDetail && !isSearch.value && !activeCategory.value) {
    // 精选按随机种子排序：每次从其他页面重新进入都重查首屏，让用户看到新一批作品；
    // 从详情返回与首次挂载不重查，避免打断已恢复的列表。
    window.scrollTo(0, 0)
    void load(1)
  }
  returningFromDetail = false
  // 缓存实例重新激活后重新注册哨兵，避免观察器在离开期间失效导致不再自动加载。
  void nextTick(armSentinel)
})

onBeforeUnmount(() => {
  disposed = true
  generation++
  request?.abort()
  observer?.disconnect()
})
</script>

<template>
  <main class="gallery-page">
    <PageHeader :title="isSearch ? (keyword || '图片搜索') : '公共图库'"
      :kicker="isSearch ? 'SEARCH RESULTS' : 'PUBLIC GALLERY'" section="发现"
      :watermark="isSearch ? '索' : '览'"
      :description="isSearch ? `按相关度展示与「${keyword}」有关的公开图片。` : '一张一张地看，按分类探索感兴趣的作品。'" />
    <div class="gallery-meta">
      <p class="scope" role="status">
        {{ isSearch ? (busy && !images.length ? '正在搜索…' : `共 ${total} 张相关图片`) : '所有图片均可浏览，VIP 专属图片下载需要有效 VIP 权益。' }}
      </p>
      <div v-if="!isSearch" class="filter-anchor">
        <button type="button" class="filter-trigger"
          :class="{ 'is-active': activeFilterCount > 0, 'is-open': filterOpen }"
          :aria-expanded="filterOpen" aria-controls="gallery-filter-panel" @click="toggleFilters">
          <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M2.5 3.5h11l-4.2 5v4l-2.6 1.2V8.5L2.5 3.5Z" stroke="currentColor" stroke-width="1.4"
              stroke-linejoin="round" />
          </svg>
          筛选
          <span v-if="activeFilterCount" class="filter-count">{{ activeFilterCount }}</span>
        </button>
        <div v-if="filterOpen" class="filter-scrim" aria-hidden="true" @pointerdown="closeFilters"></div>
        <div v-if="filterOpen" id="gallery-filter-panel" class="filter-panel" role="dialog" aria-label="筛选图片">
          <header>
            <h3>筛选条件</h3>
            <button type="button" class="filter-reset" @click="resetDraft">重置</button>
          </header>
          <section>
            <p class="filter-label">排序方式</p>
            <div class="filter-chips">
              <button v-for="option in SORT_OPTIONS" :key="option.value" type="button"
                :class="{ 'is-active': draftFilters.sortBy === option.value }"
                @click="draftFilters.sortBy = option.value">{{ option.label }}</button>
            </div>
            <p v-if="!activeCategory" class="filter-hint is-muted">精选按每 30 分钟轮换，排序只作用于具体分类。</p>
          </section>
          <section>
            <p class="filter-label">图片格式</p>
            <div class="filter-chips">
              <button v-for="option in FORMAT_OPTIONS" :key="option.value" type="button"
                :class="{ 'is-active': draftFilters.format === option.value }"
                @click="draftFilters.format = option.value">{{ option.label }}</button>
            </div>
          </section>
          <section>
            <p class="filter-label">访问限制</p>
            <div class="filter-chips">
              <button type="button" :class="{ 'is-active': !draftFilters.vipOnly }"
                @click="draftFilters.vipOnly = false">全部</button>
              <button type="button" :class="{ 'is-active': draftFilters.vipOnly }"
                @click="draftFilters.vipOnly = true">仅 VIP 专属</button>
            </div>
          </section>
          <section>
            <p class="filter-label">发布时间</p>
            <div class="filter-dates">
              <input v-model="draftFilters.createdAtStart" type="date" aria-label="开始日期" />
              <span>至</span>
              <input v-model="draftFilters.createdAtEnd" type="date" aria-label="结束日期" />
            </div>
            <p v-if="dateRangeInvalid" class="filter-hint">开始日期不能晚于结束日期。</p>
          </section>
          <section>
            <p class="filter-label">标签（全部匹配）</p>
            <div v-if="draftFilters.tags.length" class="filter-tags">
              <span v-for="tag in draftFilters.tags" :key="tag">
                {{ tag }}
                <button type="button" :aria-label="`移除标签 ${tag}`" @click="removeTag(tag)">×</button>
              </span>
            </div>
            <input v-model="tagDraft" class="filter-tag-input" type="text" maxlength="16"
              placeholder="输入标签后按回车，最多 6 个" aria-label="添加标签" @keydown="handleTagKeydown" />
          </section>
          <footer>
            <button type="button" class="filter-cancel" @click="closeFilters">取消</button>
            <button type="button" class="filter-apply" :disabled="dateRangeInvalid" @click="applyFilters">应用筛选</button>
          </footer>
        </div>
      </div>
    </div>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>

    <div v-if="!isSearch" class="discovery">
      <nav class="categories" aria-label="图片分类">
        <button type="button" :class="{ active: !activeCategory }" @click="selectCategory('')">精选</button>
        <button v-for="item in CATEGORIES" :key="item" type="button"
          :class="{ active: activeCategory === item }" @click="selectCategory(item)">
          {{ item }}
        </button>
      </nav>
    </div>

    <section v-if="!images.length && busy" class="masonry" aria-hidden="true">
      <div v-for="n in 10" :key="n" class="skeleton-tile"></div>
    </section>

    <div v-if="error" class="error" role="alert">
      {{ error }} <button type="button" :disabled="busy" @click="load(images.length ? page + 1 : 1)">重试</button>
    </div>

    <p v-if="!images.length && !busy && !error" class="empty" role="status">
      {{ keyword ? `没有找到与「${keyword}」相关的图片。` : activeFilterCount ? '当前筛选条件下没有图片，试试放宽条件。' : activeCategory ? `「${activeCategory}」分类下还没有图片。` : '当前可见范围内还没有图片。' }}
    </p>

    <section v-if="images.length" class="masonry" aria-label="公共图片列表">
      <article v-for="image in images" :key="image.id" class="tile">
        <div class="tile-media" :style="{ aspectRatio: aspectRatio(image) }" role="link" tabindex="0"
          :aria-label="`查看图片详情：${image.name}`" @click="openDetail(image)" @keydown.enter="openDetail(image)">
          <img v-if="!failedIds.has(image.id) && image.thumbnailUrl" :src="image.thumbnailUrl" :alt="image.name"
            loading="lazy" @error="markFailed(image.id)" />
          <div v-else class="tile-fallback">图片暂不可预览</div>
          <span v-if="image.vipOnly" class="vip">VIP</span>
          <div class="tile-tools">
            <button type="button" class="tool is-action" :class="{ 'is-on': favoriteOf(image) }"
              :title="favoriteOf(image) ? '取消收藏' : '收藏'" :aria-label="favoriteOf(image) ? '取消收藏' : '收藏'"
              :aria-pressed="favoriteOf(image)" :disabled="favoriteBusy.has(image.id)"
              @click.stop="toggleImageFavorite(image)">
              <svg width="16" height="16" viewBox="0 0 16 16" :fill="favoriteOf(image) ? 'currentColor' : 'none'">
                <path d="M4 2.6h8v10.8L8 10.4l-4 3z" stroke="currentColor" stroke-width="1.4"
                  stroke-linejoin="round" />
              </svg>
            </button>
            <span class="tool" title="加入图集功能暂未开放" aria-hidden="true">
              <svg width="16" height="16" viewBox="0 0 16 16" fill="none">
                <path d="M8 3v10M3 8h10" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
              </svg>
            </span>
          </div>
          <div class="tile-overlay">
            <span class="tile-category">{{ image.categories.join(' · ') || '未分类' }}</span>
            <h2>{{ image.name }}</h2>
          </div>
          <button v-if="canDownload(image)" class="tile-download" type="button" @click.stop="downloadImage(image)">
            <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <path d="M8 2.5v7m0 0 2.8-2.8M8 9.5 5.2 6.7M3 12.5h10" stroke="currentColor" stroke-width="1.5"
                stroke-linecap="round" stroke-linejoin="round" />
            </svg>
            下载
          </button>
          <span v-else class="tile-download is-locked" title="VIP 专属图片需要有效 VIP 权益才能下载" @click.stop>
            <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <rect x="3.5" y="7" width="9" height="6.5" rx="1.4" stroke="currentColor" stroke-width="1.4" />
              <path d="M5.8 7V5.2a2.2 2.2 0 0 1 4.4 0V7" stroke="currentColor" stroke-width="1.4" />
            </svg>
            下载
          </span>
        </div>
      </article>
    </section>

    <div v-if="images.length" ref="sentinel" class="sentinel" aria-live="polite">
      <span v-if="busy">正在加载更多…</span>
      <span v-else-if="!hasMore">已显示全部 {{ total }} 张</span>
    </div>
  </main>
</template>

<style scoped>
.gallery-page { max-width: 1600px; margin: auto; padding: clamp(24px, 3vw, 44px); color: var(--ink); }
.gallery-meta { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 8px; }
.scope { margin: 0; color: var(--faint); font-size: 0.78rem; }

.discovery {
  margin: 14px 0 6px;
  border-bottom: 1px solid var(--line);
}

.categories { display: flex; flex: 1 1 auto; gap: 22px; overflow-x: auto; scrollbar-width: none; }
.categories::-webkit-scrollbar { display: none; }

.categories button {
  position: relative;
  flex: none;
  padding: 10px 0 12px;
  border: 0;
  background: none;
  color: var(--muted);
  font: inherit;
  font-size: 0.86rem;
  letter-spacing: 0.01em;
  cursor: pointer;
  white-space: nowrap;
  transition: color 0.16s ease;
}

.categories button:hover { color: var(--ink); }
.categories button.active { color: var(--ink); font-weight: 600; }
.categories button.active::after { content: ''; position: absolute; right: 0; bottom: -1px; left: 0; height: 2px; background: var(--ink); }

/* 筛选入口与浮层：沿用冷瓷白与钴蓝强调，桌面为锚定浮层，窄屏收为底部卡片。 */
.filter-anchor { position: relative; z-index: 31; flex: none; }

.filter-trigger {
  position: relative;
  /* 高于遮罩层，保持按钮本身可再次点击收起面板。 */
  z-index: 32;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--line-strong);
  border-radius: 999px;
  background: var(--surface);
  color: var(--ink-soft);
  font: inherit;
  font-size: 0.78rem;
  cursor: pointer;
  transition: border-color 0.16s ease, background 0.16s ease, color 0.16s ease;
}

.filter-trigger:hover { border-color: var(--ink-soft); color: var(--ink); }
.filter-trigger.is-active,
.filter-trigger.is-open { border-color: var(--accent); background: var(--accent-soft); color: var(--accent); }

.filter-count {
  display: inline-grid;
  place-items: center;
  min-width: 17px;
  height: 17px;
  padding: 0 4px;
  border-radius: 999px;
  background: var(--accent);
  color: var(--on-accent);
  font-size: 0.62rem;
  font-weight: 700;
}

.filter-scrim { position: fixed; inset: 0; z-index: 30; }

.filter-panel {
  position: absolute;
  top: calc(100% + 12px);
  right: 0;
  z-index: 40;
  width: min(376px, calc(100vw - 32px));
  max-height: min(72vh, 620px);
  overflow-y: auto;
  padding: 18px 20px 16px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 26px 64px rgb(17 19 24 / 18%);
  animation: filter-pop 0.16s ease both;
}

@keyframes filter-pop {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: none; }
}

.filter-panel header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
}

.filter-panel h3 { margin: 0; font-family: var(--font-display); font-size: 1.05rem; font-weight: 600; }
.filter-reset { padding: 0; border: 0; background: none; color: var(--muted); font: inherit; font-size: 0.74rem; cursor: pointer; transition: color 0.16s ease; }
.filter-reset:hover { color: var(--accent); }

.filter-panel section { padding: 13px 0; border-bottom: 1px dashed var(--line); }
.filter-panel section:last-of-type { border-bottom: 0; }
.filter-label { margin: 0 0 9px; color: var(--faint); font-size: 0.64rem; letter-spacing: 0.18em; }

.filter-chips { display: flex; flex-wrap: wrap; gap: 8px; }
.filter-chips button {
  padding: 6px 12px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface);
  color: var(--muted);
  font: inherit;
  font-size: 0.76rem;
  cursor: pointer;
  transition: border-color 0.16s ease, background 0.16s ease, color 0.16s ease;
}
.filter-chips button:hover { border-color: var(--line-strong); color: var(--ink); }
.filter-chips button.is-active { border-color: var(--accent); background: var(--accent-soft); color: var(--accent); font-weight: 600; }

.filter-dates { display: flex; align-items: center; gap: 8px; }
.filter-dates span { color: var(--faint); font-size: 0.74rem; }
.filter-dates input {
  flex: 1;
  min-width: 0;
  height: 34px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.78rem;
  color-scheme: light;
}

.filter-hint { margin: 7px 0 0; color: var(--warn); font-size: 0.7rem; }
.filter-hint.is-muted { color: var(--faint); }

.filter-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.filter-tags span { display: inline-flex; align-items: center; gap: 4px; padding: 4px 6px 4px 10px; border-radius: 999px; background: var(--accent-soft); color: var(--accent); font-size: 0.74rem; }
.filter-tags button { padding: 2px; border: 0; background: none; color: inherit; font-size: 0.86rem; line-height: 1; cursor: pointer; }

.filter-tag-input {
  width: 100%;
  height: 34px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.78rem;
}

.filter-panel footer { display: flex; justify-content: flex-end; gap: 10px; padding-top: 15px; }
.filter-cancel { height: 36px; padding: 0 14px; border: 1px solid var(--line-strong); border-radius: var(--control-radius); background: var(--surface); color: var(--ink-soft); font: inherit; font-size: 0.78rem; cursor: pointer; }
.filter-apply { height: 36px; padding: 0 18px; border: 1px solid var(--accent); border-radius: var(--control-radius); background: var(--accent); color: var(--on-accent); font: inherit; font-size: 0.78rem; font-weight: 600; cursor: pointer; transition: opacity 0.16s ease; }
.filter-apply:disabled { opacity: 0.5; cursor: not-allowed; }

.masonry { columns: 3; column-gap: 16px; margin-top: 22px; }
.tile { break-inside: avoid; margin-bottom: 14px; }

.tile-media { position: relative; overflow: hidden; border-radius: 8px; background: var(--surface-muted); cursor: pointer; }
.tile-media img { display: block; width: 100%; height: 100%; object-fit: cover; transition: transform 0.6s cubic-bezier(0.22, 0.61, 0.36, 1); }
.tile-media:hover img { transform: scale(1.035); }
.tile-media:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }

.tile-fallback { display: grid; place-items: center; height: 100%; color: var(--faint); font-size: 0.78rem; }

.vip {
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

.tile-tools {
  position: absolute;
  top: 10px;
  right: 10px;
  display: flex;
  gap: 7px;
  opacity: 0;
  transform: translateY(-4px);
  transition: opacity 0.18s ease, transform 0.18s ease;
}
.tool {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: rgb(255 255 255 / 92%);
  color: #23272e;
  cursor: not-allowed;
}
/* 收藏按钮是真实操作入口，需要可点击，并在已收藏时用强调色标记。 */
.tool.is-action { cursor: pointer; transition: color 0.16s ease, background 0.16s ease; }
.tool.is-action:hover:not(:disabled) { background: #fff; }
.tool.is-action:disabled { opacity: 0.6; cursor: default; }
.tool.is-on { color: var(--accent); }

.notice {
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  margin: 8px 0 0;
  padding: 0 12px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent);
  font-size: 0.76rem;
  font-weight: 600;
}

.tile-overlay {
  position: absolute;
  inset: auto 0 0;
  display: grid;
  gap: 2px;
  padding: 38px 96px 12px 14px;
  background: linear-gradient(to top, rgb(10 12 16 / 78%), rgb(10 12 16 / 0%));
  color: #fff;
  opacity: 0;
  transform: translateY(6px);
  transition: opacity 0.22s ease, transform 0.22s ease;
}

.tile-download {
  position: absolute;
  right: 10px;
  bottom: 10px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 0 12px;
  border: 0;
  border-radius: 8px;
  background: rgb(255 255 255 / 94%);
  color: #20242a;
  font-family: inherit;
  font-size: 0.76rem;
  font-weight: 600;
  text-decoration: none;
  cursor: pointer;
  opacity: 0;
  transition: opacity 0.18s ease, background 0.18s ease;
}
.tile-download:hover { background: #fff; }
.tile-download.is-locked { color: var(--muted); cursor: not-allowed; }

.tile-media:hover .tile-tools,
.tile-media:hover .tile-download,
.tile-media:focus-visible .tile-tools,
.tile-media:focus-visible .tile-download { opacity: 1; transform: none; }

.tile-media:hover .tile-overlay,
.tile-media:focus-visible .tile-overlay { opacity: 1; transform: none; }
.tile-category { color: rgb(255 255 255 / 72%); font-size: 0.66rem; letter-spacing: 0.12em; text-transform: uppercase; }
.tile-overlay h2 { margin: 0; font-family: var(--font-display); font-size: 1.02rem; font-weight: 600; letter-spacing: 0.01em; overflow-wrap: anywhere; }

.error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin: 18px 0;
  padding: 12px 14px;
  border: 1px solid #f4c7c3;
  border-radius: 10px;
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 0.82rem;
}
.error button { padding: 4px 10px; border: 1px solid currentcolor; border-radius: 6px; background: transparent; color: inherit; font: inherit; font-size: 0.78rem; cursor: pointer; }

.empty { padding: clamp(48px, 9vw, 96px) 12px; color: var(--muted); font-size: 0.9rem; text-align: center; }

/* 无限滚动：底部哨兵进入视口附近时自动加载，仅展示加载或结束状态。 */
.sentinel {
  display: flex;
  justify-content: center;
  min-height: 42px;
  margin: 26px 0 6px;
  color: var(--faint);
  font-size: 0.8rem;
}

.skeleton-tile {
  break-inside: avoid;
  margin-bottom: 14px;
  border-radius: 8px;
  background: linear-gradient(100deg, var(--surface-muted) 20%, #f6f8fb 40%, var(--surface-muted) 60%);
  background-size: 200% 100%;
  animation: shimmer 1.2s linear infinite;
}
.skeleton-tile:nth-child(4n + 1) { aspect-ratio: 3 / 4; }
.skeleton-tile:nth-child(4n + 2) { aspect-ratio: 1 / 1; }
.skeleton-tile:nth-child(4n + 3) { aspect-ratio: 4 / 5; }
.skeleton-tile:nth-child(4n) { aspect-ratio: 5 / 4; }

:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }

@keyframes shimmer { to { background-position: -200% 0; } }

@media (max-width: 860px) { .masonry { columns: 2; } }
@media (max-width: 560px) {
  .masonry { columns: 1; }
  /* 窄屏把浮层固定到视口底部，避免被页签行右边缘挤出屏幕。 */
  .filter-panel { position: fixed; top: auto; right: 12px; bottom: 12px; left: 12px; width: auto; max-height: 76vh; }
}

@media (hover: none) {
  .tile-overlay,
  .tile-tools,
  .tile-download { opacity: 1; transform: none; }
}

@media (prefers-reduced-motion: reduce) {
  .tile-media img,
  .tile-overlay,
  .tile-tools,
  .tile-download { transition: none; }
  .skeleton-tile { animation: none; }
  .filter-panel { animation: none; }
}
</style>
