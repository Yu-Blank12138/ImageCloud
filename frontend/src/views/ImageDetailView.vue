<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import UserTime from '../components/UserTime.vue'
import { findGalleryImage } from '../images/galleryCache'

const route = useRoute()
// 详情直接复用图库列表缓存的数据，刷新或直接打开链接时无法还原，展示引导返回图库。
const image = computed(() => findGalleryImage(String(route.params.id)))
const downloadable = computed(() => image.value !== null && image.value.vipOnly !== 1)
// 上传者摘要随图库列表返回，展示昵称与头像；账号已注销时不再提供主页入口。
const uploaderName = computed(() => {
  const uploader = image.value?.uploader
  if (!uploader) return '已注销用户'
  return uploader.displayName?.trim() || '未命名用户'
})
const authorInitial = computed(() => Array.from(uploaderName.value)[0]?.toUpperCase() ?? 'U')
// 详情可能从公共图库或我的图库进入，返回入口随来源切换。
const fromMine = computed(() => route.query.from === 'workspace')
const backTarget = computed(() => ({ name: fromMine.value ? 'workspace' : 'explore' }))
const backLabel = computed(() => (fromMine.value ? '我的图库' : '公共图库'))

// 放大预览：点击图片右上角标记打开原图遮罩，Esc 或点击任一位置关闭。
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
    <RouterLink class="back" :to="backTarget">
      <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
        <path d="M10 3.5 5.5 8l4.5 4.5" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"
          stroke-linejoin="round" />
      </svg>
      {{ backLabel }}
    </RouterLink>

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
        <span class="icon-tool" title="收藏功能暂未开放">
          <svg width="17" height="17" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M4 2.6h8v10.8L8 10.4l-4 3z" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round" />
          </svg>
        </span>
        <span class="icon-tool" title="加入图集功能暂未开放">
          <svg width="17" height="17" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M8 3v10M3 8h10" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
          </svg>
        </span>
        <a v-if="downloadable" class="download" :href="image.originalUrl" target="_blank" rel="noopener noreferrer"
          download>
          <svg width="15" height="15" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M8 2.5v7m0 0 2.8-2.8M8 9.5 5.2 6.7M3 12.5h10" stroke="currentColor" stroke-width="1.5"
              stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          下载
        </a>
        <span v-else class="download is-locked" title="VIP 专属图片不提供下载" aria-disabled="true">
          <svg width="15" height="15" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <rect x="3.5" y="7" width="9" height="6.5" rx="1.4" stroke="currentColor" stroke-width="1.4" />
            <path d="M5.8 7V5.2a2.2 2.2 0 0 1 4.4 0V7" stroke="currentColor" stroke-width="1.4" />
          </svg>
          下载
        </span>
      </div>
    </header>

    <figure class="stage">
      <div class="stage-media">
        <img :src="image.originalUrl" :alt="image.name" />
        <span v-if="image.vipOnly" class="vip">VIP 专享</span>
        <button class="zoom" type="button" title="放大查看原图" aria-label="放大查看原图" @click="expanded = true">
          <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M6 2H2v4M10 2h4v4M6 14H2v-4M10 14h4v-4" stroke="currentColor" stroke-width="1.4"
              stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
      </div>
    </figure>

    <section class="about">
      <p class="featured">收录于 <strong>{{ image.category || '未分类' }}</strong></p>
      <p class="meta">
        <span>发布于</span>
        <UserTime :value="image.createdAt" inline />
        <span class="dot">·</span><span>{{ image.width }} × {{ image.height }}</span>
        <span class="dot">·</span><span>{{ image.format.toUpperCase() }}</span>
        <span class="dot">·</span><span>{{ formatFileSize(image.fileSize) }}</span>
      </p>
      <h1>{{ image.name }}</h1>
      <p v-if="image.description" class="description">{{ image.description }}</p>
      <ul v-if="image.tags.length" class="tags">
        <li v-for="tag in image.tags" :key="tag">{{ tag }}</li>
      </ul>
      <p class="license">许可信息、收藏与分享功能暂未开放。</p>
    </section>

    <section class="related">
      <div class="related-head">
        <h2>相关图片</h2>
        <p>相关推荐尚未开放，敬请期待。</p>
      </div>
      <div class="related-grid" aria-hidden="true">
        <div v-for="n in 3" :key="n" class="related-placeholder">未开发</div>
      </div>
    </section>
    <Teleport to="body">
      <div v-if="expanded" class="lightbox" role="dialog" aria-modal="true" aria-label="原图预览"
        @click="closeExpanded">
        <button type="button" class="lightbox-close" aria-label="关闭预览" @click.stop="closeExpanded">
          <svg width="18" height="18" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="m4 4 8 8M12 4l-8 8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
          </svg>
        </button>
        <img :src="image.originalUrl" :alt="image.name" />
      </div>
    </Teleport>
  </main>

  <main v-else class="detail missing">
    <h1>图片信息不可用</h1>
    <p>图片详情复用图库列表数据，刷新或直接打开链接后无法还原。</p>
    <RouterLink class="download" :to="{ name: 'explore' }">返回公共图库</RouterLink>
  </main>
</template>

<style scoped>
.detail { max-width: 1360px; margin: auto; padding: clamp(20px, 3vw, 40px) clamp(20px, 4vw, 56px) 64px; color: var(--ink); }

.back {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--muted);
  font-size: 0.82rem;
  text-decoration: none;
  transition: color 0.16s ease;
}
.back:hover { color: var(--ink); }

.bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-top: 16px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--line);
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
  border-radius: 9px;
  background: var(--surface);
  color: var(--muted);
  cursor: not-allowed;
}

.download {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 38px;
  padding: 0 16px;
  border: 1px solid var(--ink);
  border-radius: 9px;
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.82rem;
  font-weight: 600;
  text-decoration: none;
  transition: background 0.16s ease, color 0.16s ease;
}
.download:hover { background: var(--accent); border-color: var(--accent); color: #fff; }
.download.is-locked { border-color: var(--line); background: var(--surface-muted); color: var(--muted); cursor: not-allowed; }

.stage { display: flex; justify-content: center; margin: 28px 0 0; }
.stage-media { position: relative; display: inline-block; max-width: 100%; }
.stage-media img {
  display: block;
  max-width: 100%;
  max-height: calc(100vh - 220px);
  width: auto;
  height: auto;
  border-radius: 4px;
  background: var(--surface-muted);
}

.vip,
.zoom {
  position: absolute;
  border-radius: 8px;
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
  border-radius: 4px;
  box-shadow: 0 30px 80px rgb(0 0 0 / 45%);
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

.about { max-width: 880px; margin: 34px auto 0; }
.featured { margin: 0; color: var(--muted); font-size: 0.82rem; }
.featured strong { color: var(--ink); font-weight: 600; }
.meta { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 8px 0 0; color: var(--faint); font-size: 0.78rem; }
.dot { color: var(--line-strong); }

.about h1 {
  margin: 18px 0 0;
  font-family: var(--font-display);
  font-size: clamp(1.7rem, 3vw, 2.5rem);
  font-weight: 600;
  letter-spacing: 0.01em;
  line-height: 1.25;
  overflow-wrap: anywhere;
}
.description { margin: 14px 0 0; color: var(--muted); font-size: 0.94rem; line-height: 1.8; white-space: pre-wrap; }

.tags { display: flex; flex-wrap: wrap; gap: 8px; margin: 20px 0 0; padding: 0; list-style: none; }
.tags li { padding: 5px 12px; border-radius: 999px; background: var(--surface-muted); color: var(--muted); font-size: 0.76rem; }
.license { margin: 22px 0 0; color: var(--faint); font-size: 0.76rem; }

.related { margin-top: 56px; }
.related-head { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 8px; }
.related-head h2 { margin: 0; font-family: var(--font-display); font-size: 1.45rem; font-weight: 600; }
.related-head p { margin: 0; color: var(--faint); font-size: 0.78rem; }

.related-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; margin-top: 18px; }
.related-placeholder {
  display: grid;
  place-items: center;
  aspect-ratio: 4 / 3;
  border: 1px dashed var(--line-strong);
  border-radius: 8px;
  color: var(--faint);
  font-size: 0.78rem;
  letter-spacing: 0.08em;
}

.missing { display: grid; justify-items: center; gap: 12px; padding-top: clamp(60px, 12vw, 140px); text-align: center; }
.missing h1 { margin: 0; font-family: var(--font-display); font-size: 1.8rem; font-weight: 600; }
.missing p { margin: 0; color: var(--muted); font-size: 0.88rem; }
.missing .download { margin-top: 6px; }

@media (max-width: 720px) {
  .related-grid { grid-template-columns: 1fr; }
  .stage-media img { max-height: calc(100vh - 260px); }
}
</style>
