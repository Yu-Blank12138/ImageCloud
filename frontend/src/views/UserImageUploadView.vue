<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { getActiveSession, invalidateSession } from '../auth/session'
import { isInvalidSessionError } from '../auth/api'
import { imageDraft } from '../images/form'
import { IMAGE_CATEGORIES, MAX_IMAGE_CATEGORIES } from '../images/categories'
import { submitUserImage, uploadUserImage, uploadSpaceContext, userImagePayload, type SignedImageUpload } from '../images/upload'
import AdminImagePreview from '../components/AdminImagePreview.vue'
import CategoryPicker from '../components/CategoryPicker.vue'
import TagInput from '../components/TagInput.vue'
import PageHeader from '../components/PageHeader.vue'

const router = useRouter()
const route = useRoute()
const spaceContext = computed(() => uploadSpaceContext(route.query.spaceId))
const draft = reactive(imageDraft())
const uploaded = shallowRef<SignedImageUpload | null>(null)
const busy = ref('')
const error = ref('')
const saved = ref(false)
const previewVersion = ref(0)
const showOriginal = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)
const previewSrc = computed(() => showOriginal.value ? uploaded.value?.imageUrl : uploaded.value?.thumbnailUrl)
let request: AbortController | undefined
let generation = 0
let disposed = false

function discard() {
  generation++
  request?.abort()
  request = undefined
  uploaded.value = null
  Object.assign(draft, imageDraft(), { spaceId: spaceContext.value.spaceId })
  busy.value = ''; error.value = ''; saved.value = false; showOriginal.value = false
  if (fileInput.value) fileInput.value.value = ''
}

// 同一路由切换空间时同步销毁上传结果，取消和继续上传保留当前空间。
watch(() => route.query.spaceId, discard, { immediate: true, flush: 'sync', deep: true })

// 切换账号或退出登录时销毁草稿，令牌静默刷新不影响正在填写的内容。
watch(() => getActiveSession()?.user.id, discard, { flush: 'sync' })
onBeforeRouteLeave(() => { discard() })
onBeforeUnmount(() => { disposed = true; discard() })

async function run<T>(kind: string, action: (token: string, signal: AbortSignal) => Promise<T>, apply: (value: T) => void) {
  if (busy.value || saved.value || disposed || spaceContext.value.error) return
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

async function selectFile(event: Event) {
  if (busy.value || saved.value || spaceContext.value.error) return
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  uploaded.value = null
  await run('upload', (token, signal) => uploadUserImage(file, token, signal), value => {
    uploaded.value = value
    previewVersion.value++
  })
}

async function submit() {
  if (busy.value || saved.value || !uploaded.value || spaceContext.value.error) return
  let payload
  try { payload = userImagePayload({ ...draft, spaceId: spaceContext.value.spaceId }, uploaded.value) }
  catch (failure) { error.value = (failure as Error).message; return }
  await run('save', (token, signal) => submitUserImage(payload, token, signal), () => {
    uploaded.value = null
    saved.value = true
    Object.assign(draft, imageDraft(), { spaceId: spaceContext.value.spaceId })
  })
}
</script>

<template>
  <main class="user-upload">
    <PageHeader
      title="上传图片" kicker="NEW IMAGE" section="我的空间" watermark="影"
      description="上传图片并填写信息，提交后等待审核。"
    />
    <p v-if="spaceContext.error" class="error" role="alert">{{ spaceContext.error }}</p>
    <p v-else class="hint">所属空间 {{ spaceContext.spaceId || '未指定' }}</p>
    <section v-if="saved" class="success" role="status">
      <h2>提交成功，待审核</h2><p>审核通过后将在图库中展示。</p>
      <div class="actions"><button class="primary" @click="discard">继续上传</button><RouterLink :to="{ name: 'workspace' }">返回我的图库</RouterLink></div>
    </section>
    <form v-else @submit.prevent="submit">
      <div class="upload-panel">
        <AdminImagePreview :key="previewVersion" :src="previewSrc" :alt="draft.name || '图片预览'" @retry="previewVersion++" />
        <label class="file-label">选择图片<input ref="fileInput" type="file" accept=".jpg,.jpeg,.png,.webp,.gif,.bmp,.tif,.tiff" :disabled="Boolean(busy) || Boolean(spaceContext.error)" @change="selectFile" /></label>
        <p class="hint">单张最多 20MB，支持 JPG、PNG、WebP、GIF、BMP、TIFF。</p>
        <p v-if="busy === 'upload'" role="status">正在上传…</p>
        <template v-if="uploaded">
          <p class="hint">{{ uploaded.originalFilename }} · {{ uploaded.width }} × {{ uploaded.height }} · {{ uploaded.format }}</p>
          <p class="hint">图片已上传，请填写信息后提交审核。</p>
          <button type="button" :disabled="Boolean(busy)" @click="showOriginal = !showOriginal">{{ showOriginal ? '查看压缩图' : '查看原图' }}</button>
        </template>
      </div>
      <div class="fields-panel">
        <fieldset :disabled="Boolean(busy)">
          <label>名称<input v-model="draft.name" maxlength="64" required /></label>
          <label>说明<textarea v-model="draft.description" maxlength="256" rows="3" /></label>
          <div class="field-block">
            <span>分类</span>
            <CategoryPicker v-model="draft.categories" :options="IMAGE_CATEGORIES"
              :max="MAX_IMAGE_CATEGORIES" :disabled="Boolean(busy)" />
            <small class="hint">可多选，最多 5 个；不选则默认归入「其它」。</small>
          </div>
          <div class="field-block">
            <span>标签</span>
            <TagInput v-model="draft.tags" :disabled="Boolean(busy)" />
          </div>
          <label class="checkbox"><input v-model="draft.vipOnly" type="checkbox" />仅有效 VIP 可查看</label>
        </fieldset>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <div class="actions"><button type="button" @click="discard">取消并清空</button><button class="primary" type="submit" :disabled="Boolean(busy) || !uploaded || Boolean(spaceContext.error)">{{ busy === 'save' ? '正在提交…' : '提交审核' }}</button></div>
      </div>
    </form>
  </main>
</template>

<style scoped>
.user-upload { max-width: 1100px; margin: 0 auto; padding: clamp(20px, 3vw, 44px); }
h2 { margin: 0; font-size: 1.2rem; }
.hint { color: #64748b; line-height: 1.6; font-size: .85rem; }
form { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 26px; }
.upload-panel, .fields-panel, .success { min-width: 0; padding: 24px; border: 1px solid #e2e8f0; border-radius: 12px; background: white; }
.success { margin-top: 28px; } .upload-panel { align-self: start; }
fieldset { display: grid; gap: 18px; border: 0; padding: 0; margin: 0; min-width: 0; }
label { display: grid; gap: 8px; font-size: .85rem; font-weight: 600; } .file-label { margin-top: 20px; }
/* 分类与标签使用自定义控件，容器样式与普通字段保持一致。 */
.field-block { display: grid; gap: 8px; font-size: .85rem; font-weight: 600; }
input, select, textarea, button { min-width: 0; max-width: 100%; min-height: 44px; padding: 10px 12px; font: inherit; color: inherit; border: 1px solid #cbd5e1; border-radius: var(--control-radius); background: #ffffff; transition: border-color .16s ease, background .16s ease; }
input, select, textarea { width: 100%; } textarea { resize: vertical; } button { cursor: pointer; font-size: .85rem; }
button:disabled { cursor: default; opacity: .55; } .primary { color: #ffffff; background: var(--ink); border-color: var(--ink); font-weight: 600; }
.primary:hover:not(:disabled) { background: var(--accent); border-color: var(--accent); }
.checkbox { display: flex; align-items: center; } .checkbox input { width: 18px; min-height: 18px; }
.actions { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; margin-top: 24px; } a { color: #2563eb; }
.error { color: #a0372e; line-height: 1.6; font-size: .85rem; } p { overflow-wrap: anywhere; }
:focus-visible { outline: 2px solid #2563eb; outline-offset: 2px; }
@media (max-width: 700px) { form { grid-template-columns: minmax(0, 1fr); } .upload-panel, .fields-panel { padding: 18px; } }
</style>
