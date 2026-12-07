<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { ApiError } from '../api/http'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import { fetchMyFavorites, toggleFavorite, type FavoriteImage } from '../images/favorites'
import { rememberGalleryImage } from '../images/search'
import { useAutoDismiss } from '../utils/autoDismiss'
import PageHeader from '../components/PageHeader.vue'
import UserTime from '../components/UserTime.vue'

// 收藏页每次进入都重新拉取，失效状态与新增收藏能即时反映。
const PAGE_SIZE = 24

const router = useRouter()
const images = ref<FavoriteImage[]>([])
const total = ref(0)
const page = ref(1)
const busy = ref(false)
const error = ref('')
const notice = ref('')
// 移除收藏成功提示展示 2 秒后自动消失。
useAutoDismiss(notice)
const failedIds = ref(new Set<string>())
// 正在移除收藏的图片 ID，避免同一张图重复提交。
const removingIds = ref(new Set<string>())
const session = computed(() => getActiveSession())
const accessKey = computed(() => session.value?.accessToken ?? '')
const hasMore = computed(() => images.value.length < total.value)

let request: AbortController | undefined
let generation = 0
let disposed = false
// 底部哨兵与无限滚动观察器：滑到底部自动加载下一页。
const sentinel = ref<HTMLElement | null>(null)
let observer: IntersectionObserver | undefined
watch(sentinel, () => armSentinel())

/**
 * 读取指定页的收藏图片，首屏替换、翻页追加，失败时停止自动加载。
 *
 * @param target 目标页码，从 1 开始
 */
async function load(target: number) {
  if (disposed) return
  const currentSession = getActiveSession()
  if (!currentSession) { await router.replace({ name: 'login' }); return }
  request?.abort()
  const controller = new AbortController()
  const current = ++generation
  const token = currentSession.accessToken
  request = controller
  busy.value = true
  error.value = ''
  // 只有真正拿到新数据才允许重新注册自动加载，失败时暂停，避免底部持续重试。
  let succeeded = false
  const before = images.value.length
  if (target <= 1) { images.value = []; total.value = 0 }
  try {
    const value = await fetchMyFavorites(target, PAGE_SIZE, token, controller.signal)
    if (disposed || current !== generation || controller.signal.aborted) return
    page.value = value.page
    total.value = value.total
    images.value = target <= 1 ? value.records : mergeRecords(images.value, value.records)
    succeeded = target <= 1 || images.value.length > before
  } catch (failure) {
    if (disposed || current !== generation || controller.signal.aborted) return
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(token)) {
        await router.replace({ name: 'login' })
      } else {
        error.value = '登录状态已更新，请点击重试。'
      }
    } else {
      error.value = failure instanceof ApiError ? failure.message : (failure instanceof Error ? failure.message : '收藏加载失败，请稍后重试。')
    }
  } finally {
    if (current === generation) {
      busy.value = false
      request = undefined
      if (succeeded) {
        await nextTick()
        armSentinel()
      }
    }
  }
}

/**
 * 观察列表底部的哨兵元素，进入视口附近时自动加载下一页。
 */
function armSentinel() {
  observer?.disconnect()
  const element = sentinel.value
  if (!element || busy.value || !hasMore.value || error.value) return
  observer = new IntersectionObserver((entries) => {
    if (!entries[0]?.isIntersecting || busy.value || !hasMore.value) return
    observer?.disconnect()
    void load(page.value + 1)
  }, { rootMargin: '320px 0px' })
  observer.observe(element)
}

function mergeRecords(current: FavoriteImage[], incoming: FavoriteImage[]) {
  const seen = new Set(current.map(item => item.id))
  return [...current, ...incoming.filter(item => !seen.has(item.id))]
}

function aspectRatio(image: FavoriteImage) {
  return image.width > 0 && image.height > 0 ? `${image.width} / ${image.height}` : '4 / 3'
}

function markFailed(id: string) {
  failedIds.value = new Set(failedIds.value).add(id)
}

/**
 * 移除一条收藏：服务端返回取消结果后从当前列表移除并扣减总数。
 * 失效图片同样可通过该操作清理收藏关系。
 *
 * @param image 被移除的收藏图片
 */
async function removeFavorite(image: FavoriteImage) {
  const currentSession = getActiveSession()
  if (!currentSession) { await router.replace({ name: 'login' }); return }
  if (removingIds.value.has(image.id)) return
  notice.value = ''
  error.value = ''
  removingIds.value = new Set(removingIds.value).add(image.id)
  try {
    const favorited = await toggleFavorite(image.id, currentSession.accessToken)
    // 列表中的记录本就处于已收藏状态，正常情况下返回 false 表示已取消。
    if (favorited) return
    images.value = images.value.filter(item => item.id !== image.id)
    total.value = Math.max(0, total.value - 1)
    notice.value = '已移除收藏'
    await nextTick()
    armSentinel()
  } catch (failure) {
    error.value = failure instanceof ApiError ? failure.message : (failure instanceof Error ? failure.message : '移除收藏失败，请稍后重试。')
  } finally {
    const pending = new Set(removingIds.value)
    pending.delete(image.id)
    removingIds.value = pending
  }
}

/**
 * 进入图片详情：复用卡片已有缩略图与尺寸，返回时回到收藏页。
 *
 * @param image 被点击的可用收藏图片
 */
function openDetail(image: FavoriteImage) {
  if (!image.available) return
  rememberGalleryImage({ ...image, favorited: true })
  void router.push({ name: 'image-detail', params: { id: image.id }, query: { from: 'favorites' } })
}

watch(accessKey, () => {
  generation++
  request?.abort()
  request = undefined
  busy.value = false
  images.value = []
  total.value = 0
  error.value = ''
  failedIds.value = new Set()
  if (session.value) void load(1)
}, { immediate: true, flush: 'sync' })

onBeforeUnmount(() => {
  disposed = true
  generation++
  request?.abort()
  observer?.disconnect()
})
</script>

<template>
  <main class="favorites-page">
    <PageHeader title="我的收藏" kicker="MY FAVORITES" section="我的空间" watermark="藏"
      description="把喜欢的作品收进这里，随时回看；已失效的作品会保留位置并标注。" />

    <p class="scope" role="status">{{ busy && !images.length ? '正在读取收藏…' : `共 ${total} 件收藏` }}</p>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>

    <section v-if="!images.length && busy" class="masonry" aria-hidden="true">
      <div v-for="n in 9" :key="n" class="skeleton-tile"></div>
    </section>

    <div v-if="error" class="error" role="alert">
      {{ error }} <button type="button" :disabled="busy" @click="load(images.length ? page + 1 : 1)">重试</button>
    </div>

    <section v-if="!images.length && !busy && !error" class="empty" role="status">
      <span class="empty-mark" aria-hidden="true">
        <svg width="30" height="30" viewBox="0 0 24 24" fill="none">
          <path d="M6 3.8h12v16.4L12 15.6l-6 4.6z" stroke="currentColor" stroke-width="1.4"
            stroke-linejoin="round" />
        </svg>
      </span>
      <h2>还没有收藏作品</h2>
      <p>在公共图库或图片详情中点击收藏，作品就会出现在这里。</p>
      <RouterLink class="primary-btn" :to="{ name: 'explore' }">去公共图库看看</RouterLink>
    </section>

    <section v-if="images.length" class="masonry" aria-label="我的收藏列表">
      <article v-for="image in images" :key="image.id" class="tile">
        <div v-if="image.available" class="tile-media" :style="{ aspectRatio: aspectRatio(image) }" role="link"
          tabindex="0" :aria-label="`查看图片详情：${image.name}`" @click="openDetail(image)"
          @keydown.enter="openDetail(image)">
          <img v-if="!failedIds.has(image.id) && image.thumbnailUrl" :src="image.thumbnailUrl" :alt="image.name"
            loading="lazy" @error="markFailed(image.id)" />
          <div v-else class="tile-fallback">图片暂不可预览</div>
          <span v-if="image.vipOnly === 1" class="vip">VIP</span>
          <button type="button" class="tile-favorite is-on" title="取消收藏" aria-label="取消收藏"
            :disabled="removingIds.has(image.id)" @click.stop="removeFavorite(image)">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
              <path d="M4 2.6h8v10.8L8 10.4l-4 3z" stroke="currentColor" stroke-width="1.4"
                stroke-linejoin="round" />
            </svg>
          </button>
          <div class="tile-overlay">
            <span class="tile-category">{{ image.categories.join(' · ') || '未分类' }}</span>
            <h2>{{ image.name }}</h2>
          </div>
        </div>

        <div v-else class="tile-media is-gone">
          <span class="gone-badge">已失效</span>
          <div class="gone-body">
            <p class="gone-name">{{ image.name || '已删除的图片' }}</p>
            <p class="gone-time">收藏于 <UserTime :value="image.favoritedAt" inline /></p>
            <button type="button" class="gone-remove" :disabled="removingIds.has(image.id)"
              @click="removeFavorite(image)">
              {{ removingIds.has(image.id) ? '移除中…' : '移除收藏' }}
            </button>
          </div>
        </div>
      </article>
    </section>

    <div v-if="images.length" ref="sentinel" class="sentinel" aria-live="polite">
      <span v-if="busy">正在加载更多…</span>
      <span v-else-if="!hasMore">已显示全部 {{ total }} 件收藏</span>
    </div>
  </main>
</template>

<style scoped>
.favorites-page { max-width: 1600px; margin: auto; padding: clamp(24px, 3vw, 44px); color: var(--ink); }
.scope { margin: 0 0 6px; color: var(--faint); font-size: 0.78rem; }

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

.tile-favorite {
  position: absolute;
  top: 10px;
  right: 10px;
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: rgb(255 255 255 / 92%);
  color: var(--accent);
  cursor: pointer;
  opacity: 0;
  transform: translateY(-4px);
  transition: opacity 0.18s ease, transform 0.18s ease, background 0.16s ease;
}
.tile-favorite:hover:not(:disabled) { background: #fff; }
.tile-favorite:disabled { opacity: 0.6; cursor: default; }

.tile-overlay {
  position: absolute;
  inset: auto 0 0;
  display: grid;
  gap: 2px;
  padding: 38px 52px 12px 14px;
  background: linear-gradient(to top, rgb(10 12 16 / 78%), rgb(10 12 16 / 0%));
  color: #fff;
  opacity: 0;
  transform: translateY(6px);
  transition: opacity 0.22s ease, transform 0.22s ease;
}
.tile-category { color: rgb(255 255 255 / 72%); font-size: 0.66rem; letter-spacing: 0.12em; text-transform: uppercase; }
.tile-overlay h2 { margin: 0; font-family: var(--font-display); font-size: 1.02rem; font-weight: 600; letter-spacing: 0.01em; overflow-wrap: anywhere; }

.tile-media:hover .tile-favorite,
.tile-media:focus-visible .tile-favorite { opacity: 1; transform: none; }
.tile-media:hover .tile-overlay,
.tile-media:focus-visible .tile-overlay { opacity: 1; transform: none; }

/* 失效卡片：虚线占位块保留收藏位置，只展示快照标题与收藏时间。 */
.tile-media.is-gone {
  display: grid;
  place-items: center;
  aspect-ratio: 4 / 3;
  border: 1px dashed var(--line-strong);
  background:
    repeating-linear-gradient(135deg, rgb(17 19 24 / 2%) 0 1px, transparent 1px 10px);
  cursor: default;
}
.gone-badge {
  position: absolute;
  top: 10px;
  left: 10px;
  padding: 3px 8px;
  border-radius: 999px;
  background: var(--surface);
  color: var(--faint);
  font-size: 0.62rem;
  font-weight: 600;
  letter-spacing: 0.12em;
}
.gone-body { display: grid; justify-items: center; gap: 8px; padding: 18px; text-align: center; }
.gone-name { margin: 0; max-width: 100%; overflow: hidden; color: var(--muted); font-family: var(--font-display); font-size: 0.95rem; font-weight: 600; text-overflow: ellipsis; white-space: nowrap; }
.gone-time { margin: 0; color: var(--faint); font-size: 0.72rem; }
.gone-remove {
  margin-top: 2px;
  padding: 5px 12px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 0.74rem;
  cursor: pointer;
  transition: border-color 0.16s ease, color 0.16s ease;
}
.gone-remove:hover:not(:disabled) { border-color: var(--ink); color: var(--ink); }
.gone-remove:disabled { opacity: 0.55; cursor: default; }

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

/* 空态：延续收藏页的留白与虚线占位语言，给出回到图库的入口。 */
.empty {
  display: grid;
  justify-items: center;
  gap: 12px;
  margin-top: 10px;
  padding: clamp(48px, 9vw, 96px) clamp(20px, 5vw, 56px);
  border: 1px dashed var(--line-strong);
  border-radius: 16px;
  background:
    repeating-linear-gradient(135deg, rgb(17 19 24 / 2%) 0 1px, transparent 1px 10px);
  text-align: center;
}
.empty-mark {
  display: grid;
  place-items: center;
  width: 64px;
  height: 64px;
  border: 1px solid var(--line);
  border-radius: 50%;
  background: var(--surface);
  color: var(--accent);
}
.empty h2 { margin: 0; font-family: var(--font-display); font-size: clamp(1.15rem, 1.8vw, 1.4rem); font-weight: 600; letter-spacing: 0.04em; }
.empty p { max-width: 34em; margin: 0; color: var(--muted); font-size: 0.88rem; line-height: 1.7; }
.empty .primary-btn {
  display: inline-flex;
  align-items: center;
  min-height: 42px;
  margin-top: 4px;
  padding: 0 20px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.84rem;
  font-weight: 600;
  letter-spacing: 0.02em;
  text-decoration: none;
  transition: background 0.16s ease, border-color 0.16s ease, transform 0.16s ease;
}
.empty .primary-btn:hover { border-color: var(--accent); background: var(--accent); transform: translateY(-1px); }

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
.skeleton-tile:nth-child(3n + 1) { aspect-ratio: 3 / 4; }
.skeleton-tile:nth-child(3n + 2) { aspect-ratio: 1 / 1; }
.skeleton-tile:nth-child(3n) { aspect-ratio: 4 / 3; }

:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }

@keyframes shimmer { to { background-position: -200% 0; } }

@media (max-width: 860px) { .masonry { columns: 2; } }
@media (max-width: 560px) { .masonry { columns: 1; } }

@media (hover: none) {
  .tile-overlay,
  .tile-favorite { opacity: 1; transform: none; }
}

@media (prefers-reduced-motion: reduce) {
  .tile-media img,
  .tile-overlay,
  .tile-favorite { transition: none; }
  .skeleton-tile { animation: none; }
}
</style>