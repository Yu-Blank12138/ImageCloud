<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ApiError } from '../api/http'
import { getActiveSession, invalidateSession } from '../auth/session'
import { isInvalidSessionError } from '../auth/api'
import { consumeDeletedGalleryImages, fetchImageDetail, rememberGalleryImage, searchGalleryImages, searchImages, type GalleryImage } from '../images/search'
import { IMAGE_CATEGORIES } from '../images/categories'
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
const activeCategory = ref('')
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
  const filters = activeCategory.value ? { category: activeCategory.value } : {}
  // 搜索结果页按相关度检索，不叠加分类；公共图库按分类浏览。
  const fetchPage = (target: number) => isSearch.value
    ? searchGalleryImages(keyword.value, '', target, PAGE_SIZE, currentSession.accessToken, controller.signal)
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
  failedIds.value = new Set()
  if (session.value) void load(1)
}, { immediate: true, flush: 'sync' })

// 在公共图库与搜索结果页之间切换、或提交新关键词时重查第一页；从详情返回不打断已恢复的列表。
watch(() => (isSearch.value ? `search|${keyword.value}` : `explore|${activeCategory.value}`), (key) => {
  if (!['explore', 'search'].includes(String(route.name)) || !session.value || key === loadedKey) return
  void load(1)
})

// 进入详情前记录当前滚动位置，从详情返回时恢复到刚才点击的位置。
let savedScrollTop = 0

onBeforeRouteLeave((to) => {
  savedScrollTop = to.name === 'image-detail' ? window.scrollY : 0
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
  if (savedScrollTop) {
    const top = savedScrollTop
    savedScrollTop = 0
    void nextTick(() => window.scrollTo(0, top))
  }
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
    <p class="scope" role="status">
      {{ isSearch ? (busy && !images.length ? '正在搜索…' : `共 ${total} 张相关图片`) : '所有图片均可浏览，VIP 专属图片下载需要有效 VIP 权益。' }}
    </p>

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
      {{ keyword ? `没有找到与「${keyword}」相关的图片。` : activeCategory ? `「${activeCategory}」分类下还没有图片。` : '当前可见范围内还没有图片。' }}
    </p>

    <section v-if="images.length" class="masonry" aria-label="公共图片列表">
      <article v-for="image in images" :key="image.id" class="tile">
        <div class="tile-media" :style="{ aspectRatio: aspectRatio(image) }" role="link" tabindex="0"
          :aria-label="`查看图片详情：${image.name}`" @click="openDetail(image)" @keydown.enter="openDetail(image)">
          <img v-if="!failedIds.has(image.id) && image.thumbnailUrl" :src="image.thumbnailUrl" :alt="image.name"
            loading="lazy" @error="markFailed(image.id)" />
          <div v-else class="tile-fallback">图片暂不可预览</div>
          <span v-if="image.vipOnly" class="vip">VIP</span>
          <div class="tile-tools" aria-hidden="true">
            <span class="tool" title="收藏功能暂未开放">
              <svg width="16" height="16" viewBox="0 0 16 16" fill="none">
                <path d="M4 2.6h8v10.8L8 10.4l-4 3z" stroke="currentColor" stroke-width="1.4"
                  stroke-linejoin="round" />
              </svg>
            </span>
            <span class="tool" title="加入图集功能暂未开放">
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
.scope { margin: 0 0 6px; color: var(--faint); font-size: 0.78rem; }

.discovery {
  margin: 18px 0 6px;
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
  border-radius: 8px;
  background: rgb(255 255 255 / 92%);
  color: #23272e;
  cursor: not-allowed;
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
}
</style>
