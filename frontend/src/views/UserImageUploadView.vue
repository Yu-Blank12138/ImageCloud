<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { getActiveSession, invalidateSession } from '../auth/session'
import { isInvalidSessionError } from '../auth/api'
import { imageDraft } from '../images/form'
import { IMAGE_CATEGORIES, MAX_IMAGE_CATEGORIES } from '../images/categories'
import { submitUserImage, uploadUserImage, uploadSpaceContext, userImagePayload, type SignedImageUpload } from '../images/upload'
import { validateImageFile } from '../images/imageUpload'
import { fetchSpaces, type Space } from '../spaces/api'
import { formatBytes, isUnlimited } from '../spaces/format'
import AdminImagePreview from '../components/AdminImagePreview.vue'
import CategoryPicker from '../components/CategoryPicker.vue'
import ImageEditorDialog from '../components/ImageEditorDialog.vue'
import TagInput from '../components/TagInput.vue'
import PageHeader from '../components/PageHeader.vue'

const router = useRouter()
const route = useRoute()
const draft = reactive(imageDraft())
const uploaded = shallowRef<SignedImageUpload | null>(null)
const busy = ref('')
const error = ref('')
const saved = ref(false)
const previewVersion = ref(0)
const showOriginal = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)
// 选中文件后先进入编辑弹窗，确认编辑结果后才真正上传。
const editingFile = shallowRef<File | null>(null)
const previewSrc = computed(() => showOriginal.value ? uploaded.value?.imageUrl : uploaded.value?.thumbnailUrl)
let request: AbortController | undefined
let generation = 0
let disposed = false

// 上传空间：空字符串表示公共图库，其余为目标空间 ID。
const spaces = ref<Space[]>([])
const spacesLoading = ref(true)
const spacesError = ref('')
const selectedSpaceId = ref('')
const pickerOpen = ref(false)
const pickerRoot = ref<HTMLElement | null>(null)
const spaceNotice = ref('')
let spacesRequest: AbortController | undefined

const initialSpaceContext = uploadSpaceContext(route.query.spaceId)
if (!initialSpaceContext.error) selectedSpaceId.value = initialSpaceContext.spaceId
else spaceNotice.value = initialSpaceContext.error

const personalSpace = computed(() => spaces.value.find(space => space.spaceType === 'PERSONAL') ?? null)
const teamSpaces = computed(() => spaces.value.filter(space => space.spaceType === 'TEAM' && space.myRole !== 'VIEWER'))
const readOnlySpaces = computed(() => spaces.value.filter(space => space.spaceType === 'TEAM' && space.myRole === 'VIEWER'))
const selectedSpace = computed(() => spaces.value.find(space => space.id === selectedSpaceId.value) ?? null)
const destinationMark = computed(() => {
  if (!selectedSpace.value) return '公'
  return selectedSpace.value.spaceType === 'PERSONAL' ? '个' : '队'
})
const destinationName = computed(() => {
  if (selectedSpace.value) return selectedSpace.value.name
  if (selectedSpaceId.value && spacesLoading.value) return '正在读取空间…'
  return '公共图库'
})
const destinationMeta = computed(() => {
  const space = selectedSpace.value
  if (!space) {
    return selectedSpaceId.value && spacesLoading.value ? '正在确认空间权限…' : 'Public gallery · 审核通过后公开展示'
  }
  const kind = space.spaceType === 'PERSONAL' ? '个人空间' : `团队空间 · ${roleLabel(space)}`
  return `${kind} · ${spaceUsage(space)}`
})
const destinationNote = computed(() => selectedSpace.value
  ? '空间内图片无需审核，提交后直接在空间图库中展示。'
  : '提交后进入审核队列，审核通过后展示在公共图库。')
const destinationWarn = computed(() => {
  const space = selectedSpace.value
  if (!space || isUnlimited(space.capacityLimitBytes)) return false
  return space.capacityLimitBytes - space.usedBytes < 20 * 1024 * 1024
})
const resultTitle = computed(() => selectedSpace.value ? `已发布到「${selectedSpace.value.name}」` : '已提交，等待审核')
const resultText = computed(() => selectedSpace.value
  ? '空间内图片无需审核，已直接展示在空间图库中。'
  : '审核通过后将在公共图库中展示，可在「我的图库」查看审核进度。')

/** 空间成员角色文案。 */
function roleLabel(space: Space) {
  if (space.myRole === 'OWNER') return '所有者'
  return space.myRole === 'EDITOR' ? '可编辑' : '只读'
}

/** 空间容量与图片数量摘要。 */
function spaceUsage(space: Space) {
  const limit = isUnlimited(space.capacityLimitBytes) ? '不限' : formatBytes(space.capacityLimitBytes)
  return `${space.imageCount} 张图片 · 已用 ${formatBytes(space.usedBytes)} / ${limit}`
}

/** 拉取当前用户可写入的空间；个人空间由服务端自动创建。 */
async function loadSpaces() {
  const session = getActiveSession()
  if (!session) return
  spacesRequest?.abort()
  const controller = new AbortController()
  spacesRequest = controller
  spacesLoading.value = true
  spacesError.value = ''
  try {
    const list = await fetchSpaces(session.accessToken, controller.signal)
    if (controller.signal.aborted) return
    spaces.value = list
    // 目标空间必须可写：不存在或只有只读权限时回退到公共图库。
    if (selectedSpaceId.value) {
      const target = list.find(space => space.id === selectedSpaceId.value)
      if (!target || target.myRole === 'VIEWER') {
        selectedSpaceId.value = ''
        spaceNotice.value = '目标空间不可写入，已切换为公共图库。'
      }
    }
  } catch (failure) {
    if (controller.signal.aborted) return
    spacesError.value = failure instanceof Error ? failure.message : '空间列表加载失败，请重试。'
    if (selectedSpaceId.value) {
      selectedSpaceId.value = ''
      spaceNotice.value = '空间列表加载失败，已切换为公共图库。'
    }
  } finally {
    if (spacesRequest === controller) {
      spacesLoading.value = false
      spacesRequest = undefined
    }
  }
}

/** 选择目标空间并收起下拉。 */
function chooseSpace(id: string) {
  if (busy.value || saved.value) return
  selectedSpaceId.value = id
  pickerOpen.value = false
  spaceNotice.value = ''
}

/** 点击浮层外部时收起空间下拉。 */
function onDocumentPointerDown(event: PointerEvent) {
  if (pickerOpen.value && pickerRoot.value && !pickerRoot.value.contains(event.target as Node)) pickerOpen.value = false
}

/** Esc 收起空间下拉，不影响页面其他状态。 */
function onDocumentKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') pickerOpen.value = false
}

function discard() {
  generation++
  request?.abort()
  request = undefined
  uploaded.value = null
  Object.assign(draft, imageDraft())
  busy.value = ''; error.value = ''; saved.value = false; showOriginal.value = false
  if (fileInput.value) fileInput.value.value = ''
}

// 切换账号或退出登录时销毁草稿，令牌静默刷新不影响正在填写的内容。
watch(() => getActiveSession()?.user.id, discard, { flush: 'sync' })

// 选定空间后同步到地址栏，刷新或分享链接时仍能恢复目标空间。
watch(selectedSpaceId, (id) => {
  const current = typeof route.query.spaceId === 'string' ? route.query.spaceId : ''
  if (current === id) return
  void router.replace({ name: 'image-upload', query: id ? { spaceId: id } : {} })
})

// 从空间页等入口跳入时，跟随地址栏参数切换目标空间。
watch(() => route.query.spaceId, (value) => {
  const context = uploadSpaceContext(value)
  if (context.error) {
    spaceNotice.value = context.error
    return
  }
  if (context.spaceId !== selectedSpaceId.value) selectedSpaceId.value = context.spaceId
})

onMounted(() => {
  document.addEventListener('pointerdown', onDocumentPointerDown)
  document.addEventListener('keydown', onDocumentKeydown)
  if (initialSpaceContext.error) void router.replace({ name: 'image-upload' })
  void loadSpaces()
})

onBeforeRouteLeave(() => { discard() })
onBeforeUnmount(() => {
  disposed = true
  spacesRequest?.abort()
  document.removeEventListener('pointerdown', onDocumentPointerDown)
  document.removeEventListener('keydown', onDocumentKeydown)
  discard()
})

async function run<T>(kind: string, action: (token: string, signal: AbortSignal) => Promise<T>, apply: (value: T) => void) {
  if (busy.value || saved.value || disposed) return
  const session = getActiveSession()
  if (!session) { discard(); await router.replace({ name: 'login' }); return }
  const sessionUserId = session.user.id
  const controller = new AbortController()
  const current = ++generation
  request = controller
  busy.value = kind
  error.value = ''
  try {
    const value = await action(session.accessToken, controller.signal)
    if (disposed || current !== generation || controller.signal.aborted || getActiveSession()?.user.id !== sessionUserId) return
    apply(value)
  } catch (failure) {
    if (disposed || current !== generation || controller.signal.aborted || getActiveSession()?.user.id !== sessionUserId) return
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(session.accessToken)) await router.replace({ name: 'login' })
    } else {
      error.value = failure instanceof Error ? failure.message : '请求失败，请重试。'
      // 保存失败后要求重新上传，只保留用户填写的文本。
      if (kind === 'save') {
        uploaded.value = null
        error.value += ' 请重新选择图片上传后再提交，已填写的信息会保留。'
      }
    }
  } finally {
    if (current === generation) { busy.value = ''; request = undefined }
  }
}

function selectFile(event: Event) {
  if (busy.value || saved.value) return
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  try {
    validateImageFile(file)
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '无法读取所选图片。'
    return
  }
  error.value = ''
  uploaded.value = null
  editingFile.value = file
}

/** 编辑弹窗确认后开始上传，取消则不会触发任何上传请求。 */
async function uploadEditedFile(file: File) {
  editingFile.value = null
  uploaded.value = null
  // 上传时带上目标空间，容量或权限不足会在上传阶段直接返回，避免产生无用对象。
  await run('upload', (token, signal) => uploadUserImage(file, token, signal, selectedSpaceId.value || null), value => {
    uploaded.value = value
    previewVersion.value++
  })
}

async function submit() {
  if (busy.value || saved.value || !uploaded.value) return
  let payload
  try { payload = userImagePayload({ ...draft, spaceId: selectedSpaceId.value }, uploaded.value) }
  catch (failure) { error.value = (failure as Error).message; return }
  await run('save', (token, signal) => submitUserImage(payload, token, signal), () => {
    uploaded.value = null
    saved.value = true
    Object.assign(draft, imageDraft())
  })
}
</script>

<template>
  <main class="upload-page">
    <PageHeader title="上传图片" kicker="UPLOAD" section="我的空间" watermark="影">
      <template #description><p>{{ destinationNote }}</p></template>
    </PageHeader>

    <section ref="pickerRoot" class="destination" :class="{ 'is-open': pickerOpen }">
      <div class="destination-band" aria-hidden="true"><span>{{ destinationMark }}</span></div>
      <button
        type="button" class="destination-trigger" :aria-expanded="pickerOpen"
        :disabled="Boolean(busy) || saved" @click="pickerOpen = !pickerOpen"
      >
        <span class="dest-eyebrow">UPLOAD TO · 上传空间</span>
        <span class="dest-name">{{ destinationName }}</span>
        <span class="dest-meta" :class="{ 'is-warn': destinationWarn }">{{ destinationMeta }}</span>
        <span class="dest-change">
          {{ pickerOpen ? '收起选项' : '更换空间' }}
          <svg width="12" height="12" viewBox="0 0 16 16" fill="none" aria-hidden="true" :class="{ 'is-open': pickerOpen }">
            <path d="m4 6 4 4 4-4" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </span>
      </button>

      <div v-if="pickerOpen" class="picker-panel" aria-label="选择上传空间">
        <p v-if="spacesLoading" class="picker-status" role="status">正在加载可用空间…</p>
        <template v-else>
          <div class="picker-group">
            <p class="picker-heading"><span>公共图库</span><span>PUBLIC</span></p>
            <button
              type="button" class="option-row" :class="{ 'is-selected': !selectedSpaceId }"
              :aria-pressed="!selectedSpaceId" @click="chooseSpace('')"
            >
              <span class="option-mark" aria-hidden="true">公</span>
              <span class="option-body">
                <span class="option-name">公共图库</span>
                <span class="option-meta">提交后进入审核，通过后公开展示</span>
              </span>
              <span class="option-check" aria-hidden="true">{{ !selectedSpaceId ? '✓' : '' }}</span>
            </button>
          </div>

          <div v-if="personalSpace" class="picker-group">
            <p class="picker-heading"><span>个人空间</span><span>PERSONAL</span></p>
            <button
              type="button" class="option-row" :class="{ 'is-selected': selectedSpaceId === personalSpace.id }"
              :aria-pressed="selectedSpaceId === personalSpace.id" @click="chooseSpace(personalSpace.id)"
            >
              <span class="option-mark" aria-hidden="true">个</span>
              <span class="option-body">
                <span class="option-name">{{ personalSpace.name }}</span>
                <span class="option-meta">{{ spaceUsage(personalSpace) }}</span>
              </span>
              <span class="option-tag">本人</span>
              <span class="option-check" aria-hidden="true">{{ selectedSpaceId === personalSpace.id ? '✓' : '' }}</span>
            </button>
          </div>

          <div v-if="teamSpaces.length" class="picker-group">
            <p class="picker-heading"><span>团队空间 · 可管理</span><span>TEAM</span></p>
            <button
              v-for="space in teamSpaces" :key="space.id" type="button" class="option-row"
              :class="{ 'is-selected': selectedSpaceId === space.id }"
              :aria-pressed="selectedSpaceId === space.id" @click="chooseSpace(space.id)"
            >
              <span class="option-mark" aria-hidden="true">队</span>
              <span class="option-body">
                <span class="option-name">{{ space.name }}</span>
                <span class="option-meta">{{ spaceUsage(space) }}</span>
              </span>
              <span class="option-tag">{{ roleLabel(space) }}</span>
              <span class="option-check" aria-hidden="true">{{ selectedSpaceId === space.id ? '✓' : '' }}</span>
            </button>
          </div>

          <div v-if="readOnlySpaces.length" class="picker-group">
            <p class="picker-heading"><span>团队空间 · 只读</span><span>VIEW ONLY</span></p>
            <button
              v-for="space in readOnlySpaces" :key="space.id" type="button" class="option-row" disabled
              title="只读空间无法上传图片"
            >
              <span class="option-mark" aria-hidden="true">读</span>
              <span class="option-body">
                <span class="option-name">{{ space.name }}</span>
                <span class="option-meta">只读成员无法上传，请联系空间所有者</span>
              </span>
              <span class="option-tag">只读</span>
            </button>
          </div>

          <p v-if="!personalSpace && !teamSpaces.length && !readOnlySpaces.length" class="picker-status">
            还没有可用的空间，图片将进入公共图库。
          </p>
        </template>
      </div>
    </section>

    <p v-if="spaceNotice" class="notice" role="status">{{ spaceNotice }}</p>
    <p v-if="spacesError" class="notice error" role="alert">
      {{ spacesError }}
      <button type="button" class="inline-action" @click="loadSpaces">重新加载空间</button>
    </p>

    <section v-if="saved" class="result" role="status">
      <span class="result-mark" aria-hidden="true">✓</span>
      <p class="result-kicker">SUBMITTED</p>
      <h2>{{ resultTitle }}</h2>
      <p class="result-text">{{ resultText }}</p>
      <div class="result-actions">
        <button type="button" class="primary" @click="discard">继续上传</button>
        <RouterLink class="ghost" :to="{ name: 'workspace' }">返回我的图库</RouterLink>
      </div>
    </section>

    <div v-else class="workbench">
      <section class="panel stage">
        <div class="panel-head">
          <span class="panel-index">01</span>
          <h2 class="panel-title">选择图片</h2>
          <span class="panel-state">{{ uploaded ? '已就绪' : busy === 'upload' ? '上传中' : '待选择' }}</span>
        </div>

        <div class="frame" :class="{ 'is-empty': !previewSrc }">
          <AdminImagePreview
            v-if="previewSrc" :key="previewVersion" :src="previewSrc" :alt="draft.name || '图片预览'"
            @retry="previewVersion++"
          />
          <div v-else-if="busy === 'upload'" class="frame-state">
            <span class="spinner" aria-hidden="true"></span>
            <span>正在上传图片…</span>
          </div>
          <div v-else class="frame-empty">
            <span class="frame-glyph" aria-hidden="true">＋</span>
            <p>还没有选择图片</p>
            <small>支持 JPG、PNG、WebP、GIF、BMP、TIFF，单张不超过 20MB</small>
          </div>
          <template v-if="previewSrc">
            <span class="corner tl" aria-hidden="true"></span>
            <span class="corner tr" aria-hidden="true"></span>
            <span class="corner bl" aria-hidden="true"></span>
            <span class="corner br" aria-hidden="true"></span>
          </template>
        </div>

        <div class="stage-actions">
          <label class="pick" :class="{ 'is-busy': Boolean(busy) || saved }">
            {{ uploaded ? '更换图片' : '选择图片' }}
            <input
              ref="fileInput" type="file" accept=".jpg,.jpeg,.png,.webp,.gif,.bmp,.tif,.tiff"
              :disabled="Boolean(busy) || saved" @change="selectFile"
            />
          </label>
          <button
            v-if="uploaded" type="button" class="ghost" :disabled="Boolean(busy)"
            @click="showOriginal = !showOriginal"
          >
            {{ showOriginal ? '查看压缩图' : '查看原图' }}
          </button>
        </div>

        <dl v-if="uploaded" class="file-meta">
          <div><dt>文件</dt><dd>{{ uploaded.originalFilename || '未命名文件' }}</dd></div>
          <div><dt>尺寸</dt><dd>{{ uploaded.width }} × {{ uploaded.height }}</dd></div>
          <div><dt>格式</dt><dd>{{ uploaded.format }}</dd></div>
          <div><dt>大小</dt><dd>{{ formatBytes(uploaded.fileSize) }}</dd></div>
        </dl>
        <p class="fineprint">上传后会同时保存原图与压缩图，提交前可随时更换。</p>
      </section>

      <form class="panel form-panel" @submit.prevent="submit">
        <div class="panel-head">
          <span class="panel-index">02</span>
          <h2 class="panel-title">作品档案</h2>
          <span class="panel-state">* 必填</span>
        </div>

        <fieldset :disabled="Boolean(busy)">
          <div class="field">
            <label class="field-label" for="image-name">名称 <small>最多 64 字符 / 10 个汉字</small></label>
            <input id="image-name" v-model="draft.name" maxlength="64" required placeholder="为这张图片命名" />
          </div>
          <div class="field">
            <label class="field-label" for="image-desc">说明 <small>最多 256 字符</small></label>
            <textarea id="image-desc" v-model="draft.description" maxlength="256" rows="4" placeholder="补充拍摄地点、故事或使用场景" />
          </div>
          <div class="field">
            <span class="field-label">分类 <small>最多 5 个，未选则归入「其它」</small></span>
            <CategoryPicker
              v-model="draft.categories" :options="IMAGE_CATEGORIES"
              :max="MAX_IMAGE_CATEGORIES" :disabled="Boolean(busy)"
            />
          </div>
          <div class="field">
            <span class="field-label">标签 <small>回车添加，便于检索</small></span>
            <TagInput v-model="draft.tags" :disabled="Boolean(busy)" />
          </div>
          <label class="vip-toggle">
            <input v-model="draft.vipOnly" type="checkbox" />
            <span class="vip-box" aria-hidden="true"></span>
            <span class="vip-copy">
              <strong>仅有效 VIP 可查看</strong>
              <small>开启后普通用户无法查看原图</small>
            </span>
          </label>
        </fieldset>

        <p v-if="error" class="error" role="alert">{{ error }}</p>

        <div class="submit-bar">
          <p class="submit-note">{{ destinationNote }}</p>
          <div class="submit-actions">
            <button type="button" class="ghost" :disabled="Boolean(busy)" @click="discard">取消并清空</button>
            <button type="submit" class="primary" :disabled="Boolean(busy) || !uploaded">
              {{ busy === 'save' ? '正在提交…' : '提交' }}
            </button>
          </div>
        </div>
      </form>
    </div>

    <ImageEditorDialog
      v-if="editingFile" :file="editingFile"
      @confirm="uploadEditedFile" @cancel="editingFile = null"
    />
  </main>
</template>

<style scoped>
.upload-page {
  position: relative;
  max-width: 1180px;
  margin: 0 auto;
  padding: clamp(20px, 3vw, 44px);
}

/* 顶部淡入的冷蓝晕染，为版面增加一点暗房灯箱的层次，不干扰阅读。 */
.upload-page::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 340px;
  background: radial-gradient(64% 100% at 18% 0%, rgb(37 99 235 / 7%), transparent 72%);
  pointer-events: none;
}

.upload-page > * {
  position: relative;
}

/* 上传空间：浅色档案卡风格，用钴蓝印章块标出目标，与冷瓷白底色保持统一。 */
.destination {
  position: relative;
  /* 入场动画会形成层叠上下文，显式设置低于顶栏（z-index: 20）的层级，避免浮层被下方工作台盖住。 */
  z-index: 15;
  display: flex;
  margin-bottom: 14px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background-color: var(--surface);
  background-image:
    repeating-linear-gradient(115deg, rgb(17 19 24 / 2%) 0 1px, transparent 1px 10px),
    radial-gradient(130% 180% at 100% 0%, rgb(37 99 235 / 11%), transparent 58%),
    linear-gradient(118deg, #ffffff 0%, #f6f8fc 100%);
  color: var(--ink);
  box-shadow: 0 14px 34px rgb(17 19 24 / 7%);
  transition: border-color 0.18s ease, box-shadow 0.18s ease;
  animation: rise 0.5s cubic-bezier(0.2, 0.7, 0.2, 1) both;
}

.destination:hover,
.destination.is-open {
  border-color: var(--accent);
  box-shadow: 0 18px 40px rgb(37 99 235 / 12%);
}

/* 左侧竖向钴蓝细线作为装订线，把选择条与下方工作台区分开。 */
.destination::before {
  content: '';
  position: absolute;
  top: 14px;
  bottom: 14px;
  left: 0;
  width: 3px;
  border-radius: 0 999px 999px 0;
  background: linear-gradient(180deg, var(--accent), #7ea2f4);
}

.destination-band {
  display: grid;
  place-items: center;
  flex: 0 0 86px;
  border-right: 1px dashed var(--line-strong);
}

/* 目的地印章：钴蓝方块 + 衬线汉字，是整条选择栏唯一的高饱和色块。 */
.destination-band span {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 10px;
  background: var(--accent);
  color: var(--on-accent);
  font-family: var(--font-display);
  font-size: 1.25rem;
  letter-spacing: 0;
  box-shadow: 0 6px 14px rgb(37 99 235 / 26%);
}

.destination-trigger {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  grid-template-rows: auto auto auto;
  align-content: center;
  gap: 3px 22px;
  flex: 1;
  min-width: 0;
  padding: 20px 24px;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.destination-trigger:disabled {
  cursor: default;
}

.dest-eyebrow {
  grid-column: 1;
  color: var(--faint);
  font-size: 0.62rem;
  letter-spacing: 0.24em;
}

.dest-name {
  grid-column: 1;
  overflow: hidden;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: clamp(1.25rem, 2.1vw, 1.6rem);
  font-weight: 600;
  line-height: 1.2;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dest-meta {
  grid-column: 1;
  overflow: hidden;
  color: var(--muted);
  font-size: 0.76rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dest-meta.is-warn {
  color: var(--warn);
}

.dest-change {
  display: inline-flex;
  grid-column: 2;
  grid-row: 1 / 4;
  align-items: center;
  align-self: center;
  gap: 8px;
  padding: 9px 14px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink-soft);
  font-size: 0.76rem;
  transition: background 0.16s ease, border-color 0.16s ease, color 0.16s ease;
}

.destination-trigger:hover:not(:disabled) .dest-change,
.destination.is-open .dest-change {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent);
}

.dest-change svg {
  transition: transform 0.18s ease;
}

.dest-change svg.is-open {
  transform: rotate(180deg);
}

/* 空间选择浮层：按公共图库、个人空间、团队空间分组，只读空间保留展示但不可选。 */
.picker-panel {
  position: absolute;
  z-index: 30;
  top: calc(100% + 10px);
  right: 0;
  left: 0;
  max-height: min(440px, 62vh);
  padding: 10px;
  overflow: auto;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 28px 60px rgb(17 19 24 / 22%);
  animation: pop-in 0.18s ease both;
}

.picker-group + .picker-group {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--line-soft);
}

.picker-heading {
  display: flex;
  justify-content: space-between;
  margin: 6px 10px;
  color: var(--faint);
  font-size: 0.62rem;
  letter-spacing: 0.2em;
}

.picker-heading span:last-child {
  letter-spacing: 0.16em;
}

.option-row {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid transparent;
  border-radius: 9px;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: background 0.14s ease, border-color 0.14s ease;
}

.option-row:hover:not(:disabled) {
  background: var(--surface-muted);
}

.option-row.is-selected {
  border-color: var(--accent);
  background: var(--accent-soft);
}

.option-row:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.option-mark {
  display: grid;
  place-items: center;
  flex: 0 0 34px;
  width: 34px;
  height: 34px;
  border-radius: 8px;
  background: var(--surface-muted);
  color: var(--ink-soft);
  font-family: var(--font-display);
  font-size: 0.95rem;
}

.option-row.is-selected .option-mark {
  background: var(--accent);
  color: var(--on-accent);
}

.option-body {
  display: grid;
  flex: 1;
  gap: 2px;
  min-width: 0;
}

.option-name {
  overflow: hidden;
  font-size: 0.86rem;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.option-meta {
  overflow: hidden;
  color: var(--muted);
  font-size: 0.72rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.option-tag {
  flex: 0 0 auto;
  padding: 3px 8px;
  border-radius: 999px;
  background: var(--surface-muted);
  color: var(--muted);
  font-size: 0.62rem;
  letter-spacing: 0.08em;
}

.option-row.is-selected .option-tag {
  background: rgb(255 255 255 / 68%);
  color: var(--accent);
}

.option-check {
  flex: 0 0 16px;
  width: 16px;
  color: var(--accent);
  font-weight: 700;
  text-align: center;
}

.picker-status {
  margin: 0;
  padding: 12px 14px;
  color: var(--muted);
  font-size: 0.8rem;
}

.picker-status.is-error {
  color: var(--danger);
}

.notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin: 12px 0 0;
  padding: 10px 14px;
  border-radius: var(--control-radius);
  background: var(--accent-soft);
  color: var(--ink-soft);
  font-size: 0.8rem;
  line-height: 1.5;
}

.notice.error {
  background: var(--danger-soft);
  color: var(--danger);
}

.inline-action {
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 0.8rem;
  text-decoration: underline;
  text-underline-offset: 3px;
  cursor: pointer;
}

/* 左右工作台：左侧灯箱预览，右侧档案表单。 */
.workbench {
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(0, 0.92fr);
  gap: 22px;
  align-items: start;
  margin-top: 26px;
}

.panel {
  min-width: 0;
  padding: 22px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
}

.stage {
  animation: rise 0.5s cubic-bezier(0.2, 0.7, 0.2, 1) 0.06s both;
}

.form-panel {
  animation: rise 0.5s cubic-bezier(0.2, 0.7, 0.2, 1) 0.12s both;
}

.panel-head {
  display: flex;
  align-items: baseline;
  gap: 12px;
  margin-bottom: 16px;
}

.panel-index {
  color: var(--accent);
  font-family: var(--font-display);
  font-size: 1.1rem;
  font-weight: 600;
}

.panel-title {
  margin: 0;
  font-size: 0.92rem;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.panel-state {
  margin-left: auto;
  color: var(--faint);
  font-size: 0.68rem;
  letter-spacing: 0.06em;
}

/* 图片预览区：空态使用斜纹虚线灯箱，就绪后用定位角标模拟装裱。 */
.frame {
  position: relative;
  overflow: hidden;
  border-radius: 12px;
  background: var(--surface-muted);
}

.frame.is-empty {
  display: grid;
  place-items: center;
  min-height: 280px;
  border: 1px dashed var(--line-strong);
  background: repeating-linear-gradient(135deg, #f5f7fa 0 12px, #eef1f6 12px 24px);
}

.frame-empty {
  display: grid;
  gap: 6px;
  justify-items: center;
  padding: 30px 20px;
  text-align: center;
}

.frame-glyph {
  color: var(--line-strong);
  font-family: var(--font-display);
  font-size: 2.6rem;
  line-height: 1;
}

.frame-empty p {
  margin: 0;
  color: var(--ink-soft);
  font-size: 0.86rem;
  font-weight: 600;
}

.frame-empty small {
  max-width: 270px;
  color: var(--muted);
  font-size: 0.74rem;
  line-height: 1.6;
}

.frame-state {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  min-height: 280px;
  color: var(--muted);
  font-size: 0.82rem;
}

.spinner {
  width: 18px;
  height: 18px;
  border: 2px solid var(--line-strong);
  border-top-color: var(--accent);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

.corner {
  position: absolute;
  width: 18px;
  height: 18px;
  border: 1.5px solid rgb(255 255 255 / 82%);
  filter: drop-shadow(0 0 2px rgb(17 19 24 / 45%));
  pointer-events: none;
}

.corner.tl { top: 12px; left: 12px; border-right: 0; border-bottom: 0; }
.corner.tr { top: 12px; right: 12px; border-bottom: 0; border-left: 0; }
.corner.bl { bottom: 12px; left: 12px; border-top: 0; border-right: 0; }
.corner.br { right: 12px; bottom: 12px; border-top: 0; border-left: 0; }

.stage-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-top: 16px;
}

.pick {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 10px 20px;
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.82rem;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.16s ease;
}

.pick:hover:not(.is-busy) {
  background: var(--accent);
}

.pick.is-busy {
  cursor: default;
  opacity: 0.55;
}

.pick:focus-within {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.pick input {
  position: absolute;
  width: 1px;
  height: 1px;
  opacity: 0;
  pointer-events: none;
}

.file-meta {
  display: grid;
  margin: 18px 0 0;
  border-top: 1px dashed var(--line);
}

.file-meta > div {
  display: grid;
  grid-template-columns: 64px minmax(0, 1fr);
  gap: 12px;
  padding: 9px 0;
  border-bottom: 1px dashed var(--line);
  font-size: 0.78rem;
}

.file-meta dt {
  color: var(--faint);
}

.file-meta dd {
  margin: 0;
  overflow-wrap: anywhere;
  color: var(--ink-soft);
}

.fineprint {
  margin: 14px 0 0;
  color: var(--faint);
  font-size: 0.72rem;
  line-height: 1.6;
}

fieldset {
  display: grid;
  gap: 18px;
  margin: 0;
  padding: 0;
  border: 0;
  min-width: 0;
}

.field {
  display: grid;
  gap: 8px;
  min-width: 0;
}

.field-label {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  color: var(--ink-soft);
  font-size: 0.78rem;
  font-weight: 600;
}

.field-label small {
  color: var(--faint);
  font-size: 0.68rem;
  font-weight: 400;
}

input,
textarea {
  width: 100%;
  min-height: 44px;
  padding: 10px 13px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.86rem;
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}

textarea {
  resize: vertical;
}

input::placeholder,
textarea::placeholder {
  color: var(--faint);
}

input:hover:not(:disabled),
textarea:hover:not(:disabled) {
  border-color: var(--line-strong);
}

input:focus,
textarea:focus {
  border-color: var(--accent);
  outline: none;
  box-shadow: 0 0 0 3px rgb(37 99 235 / 12%);
}

.vip-toggle {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 14px 16px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: var(--surface-muted);
  cursor: pointer;
}

.vip-toggle input {
  position: absolute;
  width: 1px;
  height: 1px;
  opacity: 0;
}

.vip-box {
  position: relative;
  flex: 0 0 18px;
  width: 18px;
  height: 18px;
  margin-top: 2px;
  border: 1px solid var(--line-strong);
  border-radius: 4px;
  background: var(--surface);
  transition: background 0.16s ease, border-color 0.16s ease;
}

.vip-box::after {
  content: '';
  position: absolute;
  top: 2px;
  left: 5px;
  width: 5px;
  height: 9px;
  border-right: 2px solid var(--on-accent);
  border-bottom: 2px solid var(--on-accent);
  opacity: 0;
  transform: rotate(42deg);
}

.vip-toggle input:checked + .vip-box {
  border-color: var(--accent);
  background: var(--accent);
}

.vip-toggle input:checked + .vip-box::after {
  opacity: 1;
}

.vip-toggle input:focus-visible + .vip-box {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.vip-copy {
  display: grid;
  gap: 2px;
}

.vip-copy strong {
  font-size: 0.82rem;
  font-weight: 600;
}

.vip-copy small {
  color: var(--muted);
  font-size: 0.72rem;
  line-height: 1.5;
}

.error {
  margin: 16px 0 0;
  padding: 10px 14px;
  border-radius: var(--control-radius);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 0.8rem;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.submit-bar {
  display: grid;
  gap: 12px;
  margin-top: 22px;
  padding-top: 18px;
  border-top: 1px solid var(--line);
}

.submit-note {
  margin: 0;
  color: var(--muted);
  font-size: 0.74rem;
  line-height: 1.6;
}

.submit-actions {
  display: flex;
  gap: 10px;
}

button {
  font: inherit;
}

.primary,
.ghost {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 44px;
  padding: 10px 20px;
  border-radius: var(--control-radius);
  font-size: 0.82rem;
  text-decoration: none;
  cursor: pointer;
  transition: background 0.16s ease, border-color 0.16s ease, opacity 0.16s ease;
}

.primary {
  border: 1px solid var(--ink);
  background: var(--ink);
  color: var(--on-accent);
  font-weight: 600;
  letter-spacing: 0.02em;
}

.primary:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--accent);
}

.ghost {
  border: 1px solid var(--line-strong);
  background: transparent;
  color: var(--ink-soft);
}

.ghost:hover:not(:disabled) {
  border-color: var(--ink);
}

.submit-actions .primary {
  flex: 1;
}

.primary:disabled,
.ghost:disabled {
  cursor: default;
  opacity: 0.55;
}

:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

/* 提交结果：以成功语义色收束流程，并保留继续上传与返回图库两个出口。 */
.result {
  max-width: 640px;
  margin: clamp(24px, 4vw, 56px) auto;
  padding: clamp(28px, 4vw, 48px);
  border: 1px solid var(--line);
  border-radius: 16px;
  background: var(--surface);
  text-align: center;
  animation: rise 0.5s cubic-bezier(0.2, 0.7, 0.2, 1) both;
}

.result-mark {
  display: grid;
  place-items: center;
  width: 64px;
  height: 64px;
  margin: 0 auto 18px;
  border-radius: 50%;
  background: var(--success-soft);
  color: var(--success);
  font-size: 1.6rem;
  font-weight: 700;
}

.result-kicker {
  margin: 0;
  color: var(--faint);
  font-size: 0.64rem;
  letter-spacing: 0.28em;
}

.result h2 {
  margin: 10px 0 8px;
  font-family: var(--font-display);
  font-size: clamp(1.4rem, 2.6vw, 1.9rem);
  font-weight: 600;
}

.result-text {
  margin: 0;
  color: var(--muted);
  font-size: 0.82rem;
  line-height: 1.7;
}

.result-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 10px;
  margin-top: 24px;
}

@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@keyframes pop-in {
  from {
    opacity: 0;
    transform: translateY(-6px) scale(0.995);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 960px) {
  .workbench {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 620px) {
  .destination-band {
    flex-basis: 58px;
  }

  .destination-band span {
    width: 34px;
    height: 34px;
    border-radius: 9px;
    font-size: 1rem;
  }

  .destination-trigger {
    padding: 16px 18px;
    gap: 3px 12px;
  }

  .dest-change {
    grid-column: 1 / -1;
    grid-row: 4;
    justify-self: start;
    margin-top: 10px;
  }

  .dest-name,
  .dest-meta {
    white-space: normal;
  }

  .panel {
    padding: 18px;
  }

  .submit-actions {
    flex-direction: column-reverse;
  }

  .submit-actions .primary {
    width: 100%;
  }
}

@media (prefers-reduced-motion: reduce) {
  .destination,
  .stage,
  .form-panel,
  .result,
  .picker-panel,
  .spinner {
    animation: none;
  }
}
</style>
