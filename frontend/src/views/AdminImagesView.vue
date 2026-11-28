<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError } from '../api/http'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import {
  fetchImage, fetchImages, imageId, saveImage, uploadAdminImage, deleteImage,
  type AdminImage, type ImageFilters, type ImagePage, type UploadedImage,
} from '../images/admin'
import { imageDraft, imagePayload } from '../images/form'
import { IMAGE_CATEGORIES, MAX_IMAGE_CATEGORIES } from '../images/categories'
import { useAutoDismiss } from '../utils/autoDismiss'
import AdminImagePreview from '../components/AdminImagePreview.vue'
import CategoryPicker from '../components/CategoryPicker.vue'
import TagInput from '../components/TagInput.vue'
import AdminImportDialog from '../components/AdminImportDialog.vue'
import PageHeader from '../components/PageHeader.vue'
import PageSizeSelect from '../components/PageSizeSelect.vue'
import UserTime from '../components/UserTime.vue'

const router = useRouter()
const result = ref<ImagePage | null>(null)
const page = ref(1)
const pageSize = ref(20)
const filters = reactive({ id: '', name: '', category: '', spaceId: '', uploaderId: '', vipOnly: '', createdAtStart: '', createdAtEnd: '' })
const appliedFilters = ref<ImageFilters>({})
// 高级筛选默认收起，首屏只保留最常用的四个条件。
const showAdvanced = ref(false)
const busy = ref('')
const listError = ref('')
const formError = ref('')
const uploadError = ref('')
const notice = ref('')
// 操作成功提示展示 2 秒后自动消失。
useAutoDismiss(notice)
const forbidden = ref(getActiveSession()?.user.platformRole !== 'ADMIN')
const drawer = ref<HTMLDialogElement | null>(null)
const importDialog = ref<InstanceType<typeof AdminImportDialog> | null>(null)
const deleteDialog = ref<HTMLDialogElement | null>(null)
const deleteTarget = ref<AdminImage | null>(null)
const deleteError = ref('')
const heading = ref<HTMLElement | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const mode = ref<'new' | 'edit' | 'details'>('new')
const baseline = ref<AdminImage | null>(null)
const targetId = ref<string | null>(null)
const uploaded = ref<UploadedImage | null>(null)
const draft = reactive(imageDraft())
const mustUpload = ref(false)
const saved = ref(false)
const previewGeneration = ref(0)
let controller: AbortController | undefined
let disposed = false
const lastPage = computed(() => Math.max(1, Math.ceil((result.value?.total ?? 0) / pageSize.value)))
const previewSrc = computed(() => uploaded.value ? uploaded.value.imageUrl : baseline.value?.originalUrl)
// 预览与上传区互斥：有图时只展示预览，无图时才展示拖拽上传区。
const hasPreview = computed(() => Boolean(uploaded.value || baseline.value))
const dragging = ref(false)
// 上传区与原生文件选择共用同一份禁用条件，避免只读或忙碌状态下误触发上传。
const fileSelectionDisabled = computed(() => Boolean(busy.value) || saved.value || mode.value === 'details' || forbidden.value)

// 每次响应核对会话和页面生命周期，防止换号后把旧管理员数据带回页面。
async function run<T>(operation: string, error: typeof listError, action: (token: string, signal: AbortSignal) => Promise<T>, apply: (value: T) => void) {
  if (busy.value || disposed) return false
  const session = getActiveSession()
  if (!session) { await router.replace({ name: 'login' }); return false }
  if (forbidden.value || session.user.platformRole !== 'ADMIN') {
    forbidden.value = true
    return false
  }
  const request = new AbortController()
  controller = request
  busy.value = operation
  error.value = ''
  try {
    const value = await action(session.accessToken, request.signal)
    if (disposed || request.signal.aborted || getActiveSession()?.user.id !== session.user.id) return false
    apply(value)
    return true
  } catch (failure) {
    if (disposed || request.signal.aborted || getActiveSession()?.user.id !== session.user.id) return false
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(session.accessToken)) await router.replace({ name: 'login' })
    } else {
      if (failure instanceof ApiError && failure.code === 4030) {
        forbidden.value = true
        result.value = null
        drawer.value?.close()
      }
      error.value = failure instanceof Error ? failure.message : '请求失败，请稍后重试。'
    }
    return false
  } finally {
    if (controller === request) { controller = undefined; busy.value = '' }
  }
}

async function loadPage(requestedPage = page.value) {
  await run('list', listError, async (token, signal) => {
    let value = await fetchImages(requestedPage, pageSize.value, appliedFilters.value, token, signal)
    while (value.page > Math.max(1, Math.ceil(value.total / value.pageSize))) {
      const last = Math.max(1, Math.ceil(value.total / value.pageSize))
      value = await fetchImages(last, value.pageSize, appliedFilters.value, token, signal)
    }
    return value
  }, value => { result.value = value; page.value = value.page; pageSize.value = value.pageSize })
}

async function search() {
  if (busy.value) return
  listError.value = ''
  try {
    const query: ImageFilters = {}
    for (const key of ['id', 'spaceId', 'uploaderId'] as const) {
      if (!filters[key].trim()) continue
      const id = imageId(filters[key])
      if (!id) throw new Error('图片、空间和上传用户 ID 必须是有效正整数。')
      query[key] = id
    }
    const name = filters.name.trim()
    if (name.length > 64) throw new Error('名称搜索最多 64 个字符。')
    if (name) query.name = name
    const category = filters.category.trim()
    if (category.length > 16) throw new Error('分类搜索最多 16 个字符。')
    if (category) query.category = category
    // 图片管理只展示审核通过的图片；未审核与不通过的记录只在图片审核页处理。
    query.auditStatus = '1'
    if (filters.vipOnly !== '') query.vipOnly = filters.vipOnly
    for (const key of ['createdAtStart', 'createdAtEnd'] as const) {
      if (!filters[key]) continue
      // 日期选择器只提供年月日，展开为当天起止边界，与后端秒精度时间对齐。
      if (!/^\d{4}-\d{2}-\d{2}$/.test(filters[key])) throw new Error('请输入有效的创建时间。')
      query[key] = key === 'createdAtStart' ? filters[key] + 'T00:00:00' : filters[key] + 'T23:59:59'
    }
    if (query.createdAtStart && query.createdAtEnd &&
      query.createdAtStart.slice(0, 10) > query.createdAtEnd.slice(0, 10)) {
      throw new Error('结束时间不能早于开始时间。')
    }
    appliedFilters.value = query
    result.value = null
    await loadPage(1)
  } catch (failure) { listError.value = (failure as Error).message }
}

// 重置仅清空表单中的筛选条件，不发起请求；列表在用户再次搜索时更新。
function resetFilters() {
  for (const key of Object.keys(filters) as (keyof typeof filters)[]) filters[key] = ''
  listError.value = ''
}

// 空结果状态下清空条件并立即搜索，帮助用户回到完整列表。
async function clearFiltersAndSearch() {
  resetFilters()
  await search()
}

function applyDetails(value: AdminImage) {
  baseline.value = value
  Object.assign(draft, imageDraft(value))
  uploaded.value = null
  mustUpload.value = false
  saved.value = false
  previewGeneration.value++
}

async function openDrawer() {
  if (!drawer.value?.open) drawer.value?.showModal()
  await nextTick()
  heading.value?.focus()
}

function closeDrawer() { if (!busy.value) drawer.value?.close() }
function newImage() {
  if (busy.value || forbidden.value) return
  mode.value = 'new'
  baseline.value = null
  targetId.value = null
  Object.assign(draft, imageDraft())
  uploaded.value = null
  mustUpload.value = false
  saved.value = false
  formError.value = ''; uploadError.value = ''; notice.value = ''
  if (fileInput.value) fileInput.value.value = ''
  void openDrawer()
}

async function openImage(value: AdminImage, edit = false) {
  const id = imageId(value.id)
  if (!id) { listError.value = '图片 ID 无法精确表示，暂无法操作该记录。'; return }
  const loaded = await run('details', listError, (token, signal) => fetchImage(id, token, signal), details => {
    targetId.value = id
    mode.value = edit ? 'edit' : 'details'
    applyDetails(details)
    formError.value = ''; uploadError.value = ''; notice.value = ''
  })
  if (loaded) await openDrawer()
}

// 删除不可撤销，统一走确认弹窗，避免在图片墙上误触。
function openDelete(item: AdminImage) {
  if (busy.value || forbidden.value) return
  deleteTarget.value = item
  deleteError.value = ''
  if (!deleteDialog.value?.open) deleteDialog.value?.showModal()
}

function closeDelete() {
  if (!busy.value) deleteDialog.value?.close()
}

async function confirmDelete() {
  const item = deleteTarget.value
  if (!item || busy.value) return
  const id = imageId(item.id)
  if (!id) { deleteError.value = '图片 ID 无法精确表示，暂无法操作该记录。'; return }
  const ok = await run('delete', deleteError, (token, signal) => deleteImage(id, token, signal), () => {
    deleteDialog.value?.close()
    notice.value = `已删除《${item.name}》`
  })
  // 删除会改变总数和末页位置，重新读取当前页；页码越界时由 loadPage 回退。
  if (ok) await loadPage()
}

async function uploadSelectedFile(file: File) {
  if (fileSelectionDisabled.value) return
  uploaded.value = null
  uploadError.value = ''
  // 选择替换图片后必须完成本次上传，避免误提交旧图。
  mustUpload.value = true
  await run('upload', uploadError, (token, signal) => uploadAdminImage(file, token, signal), value => {
    uploaded.value = value
    mustUpload.value = false
    previewGeneration.value++
  })
}

async function uploadFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  await uploadSelectedFile(file)
}

function selectFile() {
  if (fileSelectionDisabled.value) return
  fileInput.value?.click()
}

function dropFile(event: DragEvent) {
  dragging.value = false
  const file = event.dataTransfer?.files?.[0]
  if (!file) return
  void uploadSelectedFile(file)
}

// 拖拽经过内部子元素也会触发 dragleave，只有真正离开拖拽区才取消高亮。
function leaveDropzone(event: DragEvent) {
  const related = event.relatedTarget as Node | null
  if (!related || !(event.currentTarget as HTMLElement).contains(related)) dragging.value = false
}

async function refreshDetails() {
  if (!targetId.value) return
  await run('refresh', formError, (token, signal) => fetchImage(targetId.value!, token, signal), applyDetails)
}

async function retryPreview() {
  if (uploaded.value) { previewGeneration.value++; return }
  if (!targetId.value) return
  // 重新签发预览地址只更新展示地址，不覆盖正在编辑的元数据。
  await run('preview', formError, (token, signal) => fetchImage(targetId.value!, token, signal), value => {
    if (baseline.value) { baseline.value.originalUrl = value.originalUrl; baseline.value.thumbnailUrl = value.thumbnailUrl }
    previewGeneration.value++
  })
}

async function submit() {
  // 写入和回读分开，已保存后只允许 GET 重试，防止重复创建或修改。
  if (busy.value || saved.value || mode.value === 'details' || forbidden.value) return
  formError.value = ''
  let payload
  try {
    if (mustUpload.value) throw new Error('请重新上传图片后再保存。')
    payload = imagePayload(draft, baseline.value, uploaded.value)
  } catch (failure) { formError.value = (failure as Error).message; return }
  const updated = targetId.value !== null
  const ok = await run('save', formError, (token, signal) => saveImage(targetId.value, payload, token, signal), () => {
    saved.value = true
    uploaded.value = null
    notice.value = updated ? '图片修改已保存。' : '图片已创建，审核通过，请在列表中查看。'
  })
  if (!ok) {
    // 写入失败后遵循业务约定，要求重新上传，保留已填写的文字。
    uploaded.value = null
    mustUpload.value = true
    return
  }
  // 已确认写入成功，回读失败单独反馈，不能引导用户重复创建。
  if (updated) await refreshDetails()
  else closeDrawer()
  await loadPage(updated ? page.value : 1)
}

// 打开批量导入弹窗；导入完成事件到达后刷新第一页并展示提示。
function openImport() {
  importDialog.value?.open()
}

async function handleImported() {
  notice.value = '批量导入完成，列表已刷新。'
  await loadPage(1)
}

// 初始加载与搜索共用同一套条件构建，确保首次请求就带上审核通过筛选。
onMounted(() => { if (!forbidden.value) void search() })
onBeforeUnmount(() => { disposed = true; controller?.abort(); drawer.value?.close() })
</script>

<template>
  <main class="admin-images">
    <PageHeader title="图片管理" kicker="IMAGE CATALOG" section="管理" watermark="图">
      <template #description>
        <p class="page-meta">
          共 <strong>{{ result?.total ?? '—' }}</strong> 张已通过图片<template v-if="result"> · 本页 {{ result.records.length }} 张</template>
        </p>
      </template>
      <template #actions>
        <button class="ghost" :disabled="Boolean(busy) || forbidden" @click="openImport">批量导入</button>
        <button class="primary" :disabled="Boolean(busy) || forbidden" @click="newImage"><span aria-hidden="true">＋</span>新增图片</button>
      </template>
    </PageHeader>

    <p v-if="forbidden" class="alert is-error page-alert" role="alert">当前账号没有图片管理权限，请使用管理员账号访问。</p>

    <template v-else>
      <form class="controls" role="search" aria-label="筛选图片" @submit.prevent="search()">
        <fieldset :disabled="Boolean(busy)">
          <div class="control-row">
            <label class="field grow"><span>名称</span><input v-model="filters.name" maxlength="64" placeholder="名称片段" /></label>
            <label class="field"><span>分类</span><input v-model="filters.category" maxlength="16" placeholder="完整分类" /></label>
            <label class="field"><span>查看限制</span><select v-model="filters.vipOnly"><option value="">全部</option><option value="0">无限制</option><option value="1">仅 VIP</option></select></label>
            <div class="control-actions">
              <button type="submit" class="primary compact" :disabled="Boolean(busy)">搜索</button>
              <button type="button" class="ghost" :disabled="Boolean(busy)" @click="resetFilters">重置</button>
              <button
                type="button" class="ghost" :aria-expanded="showAdvanced" aria-controls="advanced-filters"
                @click="showAdvanced = !showAdvanced"
              >
                更多筛选<span class="caret" :class="{ open: showAdvanced }" aria-hidden="true">⌄</span>
              </button>
            </div>
          </div>
          <div v-if="showAdvanced" id="advanced-filters" class="advanced">
            <label class="field"><span>图片 ID</span><input v-model="filters.id" inputmode="numeric" /></label>
            <label class="field"><span>空间 ID</span><input v-model="filters.spaceId" inputmode="numeric" /></label>
            <label class="field"><span>上传用户 ID</span><input v-model="filters.uploaderId" inputmode="numeric" /></label>
            <label class="field"><span>创建时间起</span><input v-model="filters.createdAtStart" type="date" /></label>
            <label class="field"><span>创建时间止</span><input v-model="filters.createdAtEnd" type="date" /></label>
          </div>
        </fieldset>
      </form>

      <p v-if="notice" class="alert is-success page-alert" role="status">{{ notice }}</p>
      <p v-if="listError" class="alert is-error page-alert" role="alert">{{ listError }} <button type="button" class="link-button" :disabled="Boolean(busy)" @click="loadPage()">重新加载列表</button></p>
      <p v-if="busy === 'list'" class="sr-only" role="status">正在加载图片…</p>

      <section v-if="busy === 'list' && !result" class="gallery" aria-hidden="true">
        <div v-for="n in 8" :key="n" class="shot skeleton">
          <div class="skeleton-media"></div>
          <div class="skeleton-line"></div>
          <div class="skeleton-line short"></div>
        </div>
      </section>
      <div v-else-if="result && !result.records.length" class="empty">
        <p class="empty-title">没有符合条件的图片</p>
        <p class="empty-hint">换个筛选条件，或直接上传一张新图片。</p>
        <div class="empty-actions">
          <button type="button" class="ghost" @click="clearFiltersAndSearch">清除筛选</button>
          <button type="button" class="primary compact" @click="newImage">新增图片</button>
        </div>
      </div>
      <section v-else-if="result?.records.length" class="gallery" aria-label="图片列表" :aria-busy="busy === 'list'">
        <article
          v-for="(item, index) in result.records" :key="String(item.id)" class="shot"
          :style="{ animationDelay: Math.min(index, 12) * 32 + 'ms' }"
        >
          <div class="shot-media">
            <AdminImagePreview :src="item.thumbnailUrl" :alt="item.name" @retry="loadPage()" />
            <button type="button" class="shot-open" :aria-label="`查看 ${item.name} 详情`" @click="openImage(item)">查看详情 ↗</button>
          </div>
          <div class="shot-info">
            <div class="shot-head">
              <h2 :title="item.name">{{ item.name }}</h2>
            </div>
            <p class="shot-meta">{{ item.width }} × {{ item.height }} · {{ item.format }}<template v-if="item.categories.length"> · {{ item.categories.join(' · ') }}</template></p>
            <div class="shot-actions">
              <span class="shot-flag">{{ item.vipOnly ? '仅 VIP' : '公开' }}</span>
              <div class="shot-buttons">
                <button type="button" class="link-button" :disabled="Boolean(busy)" :aria-label="`查看 ${item.name} 详情`" @click="openImage(item)">详情</button>
                <button type="button" class="link-button" :disabled="Boolean(busy)" :aria-label="`编辑 ${item.name}`" @click="openImage(item, true)">编辑</button>
                <button type="button" class="link-button is-danger" :disabled="Boolean(busy)" :aria-label="`删除 ${item.name}`" @click="openDelete(item)">删除</button>
              </div>
            </div>
          </div>
        </article>
      </section>

      <footer v-if="result" class="pager">
        <p class="pager-count">共 {{ result.total }} 张 · 第 {{ page }} / {{ lastPage }} 页</p>
        <div class="pager-controls">
          <PageSizeSelect v-model="pageSize" :disabled="Boolean(busy)" @change="loadPage(1)" />
          <button type="button" class="ghost" :disabled="Boolean(busy) || page <= 1" @click="loadPage(page - 1)">上一页</button>
          <button type="button" class="ghost" :disabled="Boolean(busy) || page >= lastPage" @click="loadPage(page + 1)">下一页</button>
        </div>
      </footer>
    </template>

    <dialog ref="drawer" class="image-dialog" aria-labelledby="image-title" @cancel.prevent="closeDrawer">
      <section class="dialog-body">
        <header class="dialog-head">
          <div class="head-copy">
            <p class="dialog-eyebrow">
              Admin · Image {{ mode === 'new' ? 'New' : mode === 'edit' ? 'Edit' : 'Detail' }}
            </p>
            <h2 id="image-title" ref="heading" tabindex="-1">{{ mode === 'new' ? '新增图片' : mode === 'edit' ? '编辑图片' : '图片详情' }}</h2>
            <p v-if="targetId" class="idline">ID {{ targetId }}</p>
          </div>
          <div class="head-tools">
            <a v-if="baseline" class="icon-action" :href="baseline.originalUrl" target="_blank" rel="noreferrer"
              aria-label="下载原图" title="下载原图">
              <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"
                stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M12 3v10" />
                <path d="m7.5 8.5 4.5 4.5 4.5-4.5" />
                <path d="M4 15v4a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-4" />
              </svg>
            </a>
            <button type="button" class="icon-action is-close" aria-label="关闭" :disabled="Boolean(busy)"
              @click="closeDrawer">
              <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
                <path d="m4 4 8 8M12 4l-8 8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
              </svg>
            </button>
          </div>
        </header>

        <div class="dialog-scroll">
          <div v-if="hasPreview" class="preview-frame">
            <AdminImagePreview :key="previewGeneration" :src="previewSrc" :alt="draft.name || '上传预览'" @retry="retryPreview" />
            <div v-if="baseline && !uploaded && mode === 'edit' && !saved" class="preview-tools">
              <button type="button" :disabled="Boolean(busy)" @click="selectFile">更换图片</button>
            </div>
          </div>

          <form id="image-form" class="edit-form" @submit.prevent="submit">
            <input
              ref="fileInput" class="file-input" type="file"
              accept=".jpg,.jpeg,.png,.webp,.gif,.bmp,.tif,.tiff"
              :disabled="fileSelectionDisabled" @change="uploadFile"
            />
            <fieldset :disabled="Boolean(busy) || mode === 'details' || saved">
              <div
                v-if="!hasPreview"
                class="dropzone"
                :class="{ 'is-dragging': dragging, 'is-disabled': fileSelectionDisabled }"
                @dragenter.prevent="dragging = true"
                @dragover.prevent="dragging = true"
                @dragleave.prevent="leaveDropzone"
                @drop.prevent="dropFile"
              >
                <span class="dropzone-mark" aria-hidden="true">
                  <svg width="64" height="52" viewBox="0 0 64 52" fill="none" stroke="currentColor" stroke-width="2"
                    stroke-linecap="round" stroke-linejoin="round">
                    <rect x="2" y="2" width="60" height="48" rx="6" />
                    <circle cx="20" cy="17" r="5" />
                    <path d="m5 43 17-16 11 10 8-7 18 15" />
                  </svg>
                  <span class="dropzone-plus">
                    <svg width="12" height="12" viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="2"
                      stroke-linecap="round" aria-hidden="true">
                      <path d="M6 1v10M1 6h10" />
                    </svg>
                  </span>
                </span>
                <p class="dropzone-title">
                  {{ baseline ? '替换图片' : '上传图片' }}
                  <span class="format-chip">JPG</span> 或 <span class="format-chip">PNG / WebP / GIF</span>
                </p>
                <p class="dropzone-sub">
                  拖拽图片到此处，或
                  <button type="button" class="browse" :disabled="fileSelectionDisabled" @click="selectFile">浏览文件</button>
                </p>
                <p class="dropzone-limit">单张最大 20 MB</p>
                <ul class="dropzone-tips">
                  <li>建议使用清晰的高质量图片</li>
                  <li>仅上传拥有版权的图片</li>
                  <li>请遵守平台内容规范</li>
                </ul>
              </div>
              <p v-if="!hasPreview" class="hint">先上传图片，再填写下方信息并保存。</p>
              <p v-if="busy === 'upload'" class="hint" role="status">正在上传图片…</p>
              <p v-if="uploadError" class="alert is-error" role="alert">{{ uploadError }}</p>
              <p v-if="mustUpload" class="hint is-warn">请重新选择图片上传后再保存，已填写的信息会保留。</p>

              <section class="form-section">
                <h3>展示信息</h3>
                <div class="field-grid">
                  <label class="field"><span>名称</span><input v-model="draft.name" maxlength="64" required /></label>
                  <div class="field"><span>分类</span><CategoryPicker v-model="draft.categories" :options="IMAGE_CATEGORIES"
                      :max="MAX_IMAGE_CATEGORIES" :disabled="Boolean(busy)" /></div>
                  <label class="field span-2"><span>说明</span><textarea v-model="draft.description" maxlength="256" rows="3" /></label>
                  <div class="field span-2"><span>标签</span><TagInput v-model="draft.tags" :disabled="Boolean(busy)" /></div>
                </div>
              </section>

              <section class="form-section">
                <h3>归档与访问</h3>
                <div class="field-grid">
                  <label class="field"><span>空间 ID</span><input v-model="draft.spaceId" inputmode="numeric" /></label>
                  <div class="check-field">
                    <span>访问限制</span>
                    <label class="check"><input v-model="draft.vipOnly" type="checkbox" />仅有效 VIP 可查看</label>
                  </div>
                </div>
                <p class="hint">{{ baseline?.spaceId != null ? '已有空间归属可保留或修改为其他空间 ID。' : '留空表示不属于任何空间。' }}</p>
              </section>
            </fieldset>

            <p v-if="formError" class="alert is-error" role="alert">{{ formError }}</p>
            <p v-if="saved" class="alert is-success" role="status">图片已保存。详情尚未回读成功，请重新加载后继续编辑。</p>
          </form>

          <section v-if="baseline" class="form-section metadata-section">
            <h3>记录信息</h3>
            <dl class="metadata">
              <div><dt>原文件名</dt><dd>{{ baseline.originalFilename }}</dd></div>
              <div><dt>图片属性</dt><dd>{{ baseline.width }} × {{ baseline.height }} · {{ baseline.format }} · {{ baseline.fileSize }} 字节</dd></div>
              <div><dt>上传用户</dt><dd>{{ baseline.uploaderId }}</dd></div>
              <div><dt>审核状态</dt><dd>{{ ['未审核', '通过', '不通过'][baseline.auditStatus] ?? '未知状态' }}</dd></div>
              <div class="span-2"><dt>审核信息</dt><dd>{{ baseline.auditMessage || '—' }}</dd></div>
              <div><dt>审核人</dt><dd>{{ baseline.auditorId ?? '—' }}</dd></div>
              <div><dt>浏览量</dt><dd>{{ baseline.viewCount }}</dd></div>
              <div><dt>审核时间</dt><dd><UserTime :value="baseline.auditTime" /></dd></div>
              <div><dt>创建时间</dt><dd><UserTime :value="baseline.createdAt" /></dd></div>
              <div><dt>编辑时间</dt><dd><UserTime :value="baseline.editTime" /></dd></div>
              <div><dt>更新时间</dt><dd><UserTime :value="baseline.updateTime" /></dd></div>
            </dl>
          </section>
        </div>

        <footer class="dialog-foot">
          <div class="dialog-actions">
            <button type="button" class="ghost" :disabled="Boolean(busy)" @click="closeDrawer">关闭</button>
            <button v-if="saved && targetId" type="button" class="ghost" :disabled="Boolean(busy)" @click="refreshDetails">重新加载详情</button>
            <button v-else-if="mode !== 'details'" type="submit" form="image-form" class="primary compact"
              :disabled="Boolean(busy) || mustUpload || (!baseline && !uploaded)">{{ busy === 'save' ? '正在保存…' : '保存图片' }}</button>
            <button v-else type="button" class="primary compact" @click="mode = 'edit'">编辑信息</button>
          </div>
        </footer>
      </section>
    </dialog>

    <dialog ref="deleteDialog" class="confirm-dialog" aria-labelledby="delete-title" @cancel.prevent="closeDelete" @close="deleteTarget = null">
      <div v-if="deleteTarget" class="confirm-body">
        <h2 id="delete-title">删除《{{ deleteTarget.name }}》？</h2>
        <p class="confirm-note">删除后图片会从图库、审核队列和公开页面中移除，且无法恢复。</p>
        <p v-if="deleteError" class="alert is-error" role="alert">{{ deleteError }}</p>
        <div class="dialog-actions">
          <button type="button" class="ghost" autofocus :disabled="Boolean(busy)" @click="closeDelete">取消</button>
          <button type="button" class="danger" :disabled="Boolean(busy)" @click="confirmDelete">{{ busy === 'delete' ? '删除中…' : '删除图片' }}</button>
        </div>
      </div>
    </dialog>

    <AdminImportDialog ref="importDialog" @imported="handleImported" />
  </main>
</template>

<style scoped>
/* 管理台配色：只用一种墨绿作为强调色，其余依靠层级与留白，避免卡片堆叠。 */
.admin-images {
  --ink: #111318;
  --muted: #5f6773;
  --faint: #858d9a;
  --line: #e3e6ec;
  --field: #f1f3f7;
  --surface: #ffffff;
  --accent: #2563eb;
  --accent-deep: #1d4ed8;
  --alert: #b42318;
  --alert-bg: #fef3f2;
  --ok: #067647;
  max-width: 1600px;
  margin: 0 auto;
  padding: clamp(24px, 4vw, 56px) clamp(20px, 3vw, 48px) clamp(48px, 7vw, 88px);
  color: var(--ink);
}

.admin-images h2 {
  margin: 0;
}

.page-meta {
  margin: 0;
  font-size: .84rem;
  color: var(--muted);
}

.page-meta strong {
  color: var(--ink);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

button {
  font: inherit;
  cursor: pointer;
}

button:disabled {
  cursor: default;
  opacity: .5;
}

:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.primary {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 42px;
  padding: 0 20px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: #ffffff;
  font-size: .82rem;
  font-weight: 600;
  letter-spacing: .02em;
  white-space: nowrap;
  transition: background .18s ease, border-color .18s ease, transform .18s ease, box-shadow .18s ease;
}

.primary:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--accent);
  transform: translateY(-1px);
  box-shadow: 0 8px 20px rgb(37 99 235 / 18%);
}

.primary:active:not(:disabled) {
  transform: none;
  box-shadow: none;
}

.primary.compact {
  min-height: 38px;
  padding: 0 16px;
}

.ghost {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 40px;
  padding: 0 15px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: transparent;
  color: var(--muted);
  font-size: .8rem;
  font-weight: 500;
  white-space: nowrap;
  transition: color .16s ease, border-color .16s ease, background .16s ease;
}

.ghost:hover:not(:disabled) {
  color: var(--ink);
  border-color: var(--ink);
  background: #fff;
}

.controls {
  padding-top: 24px;
}

.controls fieldset {
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}

.control-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 12px;
}

.field {
  display: grid;
  gap: 7px;
  min-width: 0;
  font-size: .72rem;
  color: var(--muted);
}

.field.grow {
  flex: 1 1 220px;
}

.field:not(.grow) {
  flex: 0 1 150px;
}

.control-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}

.caret {
  display: inline-block;
  font-size: .9rem;
  transition: transform .2s ease;
}

.caret.open {
  transform: rotate(180deg);
}

.admin-images input:not([type='checkbox']),
.admin-images select,
.admin-images textarea {
  width: 100%;
  min-width: 0;
  min-height: 42px;
  padding: 10px 13px;
  border: 1px solid transparent;
  border-radius: 10px;
  background: var(--field);
  color: var(--ink);
  font: inherit;
  font-size: .85rem;
  transition: border-color .16s ease, background .16s ease, box-shadow .16s ease;
}

.admin-images textarea {
  resize: vertical;
  line-height: 1.55;
}

.admin-images input:not([type='checkbox']):focus,
.admin-images select:focus,
.admin-images textarea:focus {
  outline: none;
  border-color: #c9ced8;
  background: #fff;
  box-shadow: 0 0 0 3px #2563eb1a;
}

/* 去掉原生贴边箭头，改用自定义 SVG 箭头，与边框保持内收间距。 */
.admin-images select {
  appearance: none;
  padding-right: 34px;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='8' viewBox='0 0 12 8'%3E%3Cpath d='M1 1.5l5 5 5-5' fill='none' stroke='%236f7a74' stroke-width='1.6' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 12px center;
}

.advanced {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  margin-top: 14px;
  padding-top: 16px;
  border-top: 1px dashed #e3e6ec;
  animation: reveal .26s ease both;
}

.page-alert {
  margin-top: 18px;
}

.alert {
  margin: 0;
  padding: 11px 14px;
  border-radius: 10px;
  font-size: .82rem;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.alert.is-error {
  background: var(--alert-bg);
  color: var(--alert);
}

.alert.is-success {
  background: #ecfdf3;
  color: var(--ok);
}

.alert .link-button {
  margin-left: 6px;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
  border: 0;
}

.gallery {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(230px, 1fr));
  gap: clamp(20px, 2.2vw, 32px) clamp(16px, 1.8vw, 26px);
  padding-top: 28px;
}

.gallery[aria-busy='true'] {
  opacity: .55;
  transition: opacity .2s ease;
}

.shot {
  display: grid;
  /* 固定为单列最小宽度 0，防止超长标题把内部轨道撑开导致卡片溢出到相邻列。 */
  grid-template-columns: minmax(0, 1fr);
  gap: 11px;
  min-width: 0;
  animation: rise .55s cubic-bezier(.22, .7, .3, 1) both;
}

.shot-media {
  position: relative;
  aspect-ratio: 4 / 3;
  overflow: hidden;
  border-radius: 12px;
  background: #e8ebf0;
}

.shot-media :deep(.image-preview) {
  position: relative;
  width: 100%;
  height: 100%;
  border-radius: 12px;
  background: #e8ebf0;
  transition: transform .6s cubic-bezier(.22, .7, .3, 1);
}

/* 缩略图固定在 4:3 容器内裁切，避免按原始比例撑破卡片。 */
.shot-media :deep(.image-preview) img {
  position: absolute;
  inset: 0;
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.shot:hover .shot-media :deep(.image-preview) {
  transform: scale(1.025);
}

.shot-media :deep(.image-preview button) {
  position: relative;
  z-index: 2;
}

/* 整张缩略图都是打开详情的点击区域，悬停或聚焦时浮出提示。 */
.shot-open {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: flex-end;
  padding: 14px;
  border: 0;
  background: linear-gradient(to top, #11131886, transparent 52%);
  color: #fff;
  font-size: .74rem;
  letter-spacing: .03em;
  text-align: left;
  opacity: 0;
  transition: opacity .24s ease;
}

.shot:hover .shot-open,
.shot:focus-within .shot-open {
  opacity: 1;
}

.shot-info {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 5px;
  min-width: 0;
}

.shot-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
}

.shot-head h2 {
  min-width: 0;
  overflow: hidden;
  font-size: .93rem;
  font-weight: 600;
  letter-spacing: -.01em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.shot-meta {
  margin: 0;
  overflow: hidden;
  color: var(--faint);
  font-size: .74rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.shot-actions {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 3px;
}

.shot-flag {
  color: var(--faint);
  font-size: .68rem;
  letter-spacing: .04em;
}

.shot-buttons {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-left: auto;
}

.link-button {
  padding: 0;
  border: 0;
  background: none;
  color: var(--muted);
  font-size: .76rem;
  font-weight: 500;
  text-decoration: underline;
  text-decoration-color: #c9ced8;
  text-underline-offset: 3px;
  transition: color .15s ease, text-decoration-color .15s ease;
}

.link-button:hover:not(:disabled) {
  color: var(--accent);
  text-decoration-color: currentColor;
}

.link-button.is-danger {
  color: var(--alert);
}

.link-button.is-danger:hover:not(:disabled) {
  color: #912018;
}

.skeleton {
  pointer-events: none;
}

.skeleton-media {
  aspect-ratio: 4 / 3;
  border-radius: 12px;
  background: linear-gradient(100deg, #e8ebf0 30%, #f1f3f7 50%, #e8ebf0 70%);
  background-size: 220% 100%;
  animation: shimmer 1.4s ease infinite;
}

.skeleton-line {
  height: 10px;
  border-radius: 5px;
  background: #e8ebf0;
}

.skeleton-line.short {
  width: 45%;
}

.empty {
  display: grid;
  justify-items: center;
  gap: 10px;
  padding: clamp(60px, 12vw, 120px) 20px;
  text-align: center;
}

.empty-title {
  margin: 0;
  font-size: 1.05rem;
  font-weight: 600;
}

.empty-hint {
  margin: 0;
  color: var(--muted);
  font-size: .84rem;
}

.empty-actions {
  display: flex;
  gap: 10px;
  margin-top: 8px;
}

.pager {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  margin-top: 36px;
  padding-top: 20px;
  border-top: 1px solid var(--line);
  color: var(--muted);
  font-size: .8rem;
}

.pager-count {
  margin: 0;
  font-variant-numeric: tabular-nums;
}

.pager-controls {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* 详情与编辑使用屏幕居中的独立面板，弹入动效只做一次，避免打扰。 */
.image-dialog {
  position: fixed;
  inset: 0;
  margin: auto;
  width: min(calc(100% - 32px), 780px);
  max-width: 100%;
  height: min(900px, 90svh);
  max-height: 90svh;
  overflow: hidden;
  overscroll-behavior: contain;
  padding: 0;
  border: 1px solid var(--line-strong);
  border-radius: 3px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 70px 130px -50px #1113188c;
}

.image-dialog[open] {
  display: flex;
  animation: dialog-in .3s cubic-bezier(.22, .7, .3, 1) both;
}

.image-dialog::backdrop {
  background: #11131866;
  backdrop-filter: blur(4px);
}

/* 删除确认框保持窄幅，默认焦点停在取消按钮上，避免误确认。 */
.confirm-dialog {
  position: fixed;
  inset: 0;
  margin: auto;
  width: min(calc(100% - 32px), 420px);
  max-width: 100%;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 18px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 32px 80px #11131835;
}

.confirm-dialog[open] {
  animation: dialog-in .24s cubic-bezier(.22, .7, .3, 1) both;
}

.confirm-dialog::backdrop {
  background: #11131866;
  backdrop-filter: blur(4px);
}

.confirm-body {
  display: grid;
  gap: 12px;
  padding: 24px;
}

.confirm-body h2 {
  margin: 0;
  font-size: 1.08rem;
  letter-spacing: -.02em;
}

.confirm-note {
  margin: 0;
  color: var(--muted);
  font-size: .84rem;
  line-height: 1.6;
}

.confirm-body .dialog-actions {
  margin-top: 6px;
}

.danger {
  padding: 10px 18px;
  border: 1px solid var(--alert);
  border-radius: var(--control-radius);
  background: var(--alert);
  color: #fff;
  font: inherit;
  font-size: .82rem;
  font-weight: 600;
  cursor: pointer;
  transition: background .16s ease, border-color .16s ease;
}

.danger:hover:not(:disabled) {
  border-color: #912018;
  background: #912018;
}

.danger:disabled {
  cursor: wait;
  opacity: .55;
}

/* 弹窗采用固定头尾 + 独立滚动的档案卡结构。 */
.dialog-body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0;
  min-height: 0;
  max-height: inherit;
  padding: 0;
}

.dialog-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: clamp(18px, 2.6vw, 26px) clamp(22px, 3.4vw, 32px) 14px;
  border-bottom: 1px solid var(--line);
}

.head-copy { min-width: 0; }

.dialog-eyebrow {
  margin: 0 0 6px;
  color: var(--faint);
  font-size: .64rem;
  letter-spacing: .22em;
  text-transform: uppercase;
}

.dialog-head h2 {
  margin: 0;
  font-family: var(--font-display);
  font-size: clamp(1.4rem, 2.4vw, 1.8rem);
  font-weight: 600;
  letter-spacing: .01em;
}

.idline {
  margin: 6px 0 0;
  color: var(--faint);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: .7rem;
  font-variant-numeric: tabular-nums;
  letter-spacing: .04em;
}

.head-tools {
  display: flex;
  align-items: center;
  flex: 0 0 auto;
  gap: 8px;
}

.icon-action {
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
  text-decoration: none;
  transition: background .16s ease, color .16s ease, border-color .16s ease;
}

.icon-action:hover:not(:disabled) {
  border-color: var(--ink);
  color: var(--ink);
}

.icon-action:disabled { opacity: .5; cursor: default; }

.dialog-scroll {
  display: grid;
  flex: 1;
  gap: 22px;
  min-height: 0;
  padding: clamp(18px, 2.6vw, 26px) clamp(22px, 3.4vw, 32px);
  overflow: auto;
}

.dialog-foot {
  padding: 14px clamp(22px, 3.4vw, 32px);
  border-top: 1px solid var(--line);
  background: var(--surface);
}

/* 预览直接以图片本身为框：去掉组件内 4:3 的占位盒，避免图片四周出现留白。 */
.preview-frame {
  position: relative;
  width: fit-content;
  max-width: 100%;
  margin: 0 auto;
  padding: clamp(8px, 1.4vw, 14px);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}

.preview-frame :deep(.image-preview) {
  display: contents;
}

.preview-frame :deep(img) {
  display: block;
  width: auto;
  height: auto;
  max-width: 100%;
  max-height: 46vh;
  border-radius: 2px;
  background: #ffffff;
}

/* 加载失败时用虚线占位替换图片本体。 */
.preview-frame :deep(.placeholder) {
  padding: 44px 32px;
  border: 1px dashed var(--line-strong);
  border-radius: 2px;
  background: var(--surface-sunken);
}

/* 分组标题：小号字距 + 右侧延伸细线。 */
.form-section {
  display: grid;
  gap: 14px;
  min-width: 0;
}

.form-section h3 {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0;
  color: var(--faint);
  font-size: .66rem;
  font-weight: 600;
  letter-spacing: .2em;
}

.form-section h3::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--line);
}

/* 编辑已有图片时，在图片右下角提供更换入口。 */
.preview-tools {
  position: absolute;
  right: 10px;
  bottom: 10px;
  display: flex;
  gap: 6px;
}

.preview-tools button {
  padding: 7px 12px;
  border: 0;
  border-radius: 6px;
  background: #111318bf;
  color: #ffffff;
  font-size: .72rem;
  backdrop-filter: blur(6px);
}

.edit-form {
  display: grid;
  gap: 16px;
}

.edit-form fieldset {
  display: grid;
  gap: 16px;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}

.field-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px 16px;
}

.field-grid .span-2 {
  grid-column: 1 / -1;
}

.check-field {
  display: grid;
  gap: 7px;
  color: var(--muted);
  font-size: .72rem;
}

.check {
  display: inline-flex;
  align-items: center;
  gap: 9px;
  min-height: 42px;
  color: var(--ink);
  font-size: .84rem;
}

.check input {
  width: 17px;
  height: 17px;
  accent-color: var(--accent);
}

/* 新增图片的插入区：虚线拖拽框，支持拖入上传或点击浏览文件。 */
.dropzone {
  display: grid;
  justify-items: center;
  gap: 9px;
  padding: clamp(24px, 4vw, 34px) 20px 26px;
  border: 1.5px dashed var(--line-strong);
  border-radius: 14px;
  background: #fbfcfe;
  text-align: center;
  transition: border-color .16s ease, background .16s ease;
}

.dropzone.is-dragging {
  border-color: var(--accent);
  background: #f2f7ff;
}

.dropzone.is-disabled {
  opacity: .6;
}

/* 视觉上隐藏原生文件输入，交互统一走虚线框内的浏览按钮。 */
.file-input {
  position: absolute;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  overflow: hidden;
  border: 0;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}

.dropzone-mark {
  position: relative;
  display: grid;
  place-items: center;
  margin-bottom: 6px;
  color: #b9c1cf;
}

.dropzone-plus {
  position: absolute;
  top: -8px;
  right: -12px;
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--accent);
  color: #ffffff;
}

.dropzone-title {
  margin: 0;
  font-size: 1.02rem;
  font-weight: 650;
  letter-spacing: -.01em;
}

.format-chip {
  display: inline-block;
  margin: 0 2px;
  padding: 1px 7px;
  border: 1px solid var(--line-strong);
  border-radius: 6px;
  background: #ffffff;
  color: var(--muted);
  font-size: .68rem;
  font-weight: 600;
  letter-spacing: .06em;
  vertical-align: 2px;
}

.dropzone-sub {
  margin: 0;
  color: var(--muted);
  font-size: .84rem;
}

.browse {
  padding: 0;
  border: 0;
  background: none;
  color: var(--accent);
  font: inherit;
  font-weight: 600;
  text-decoration: underline;
  text-underline-offset: 3px;
  cursor: pointer;
}

.browse:hover:not(:disabled) {
  color: var(--accent-hover);
}

.dropzone-limit {
  margin: 0;
  color: var(--faint);
  font-size: .76rem;
}

.dropzone-tips {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 4px 22px;
  margin: 4px 0 0;
  padding: 0;
  list-style: none;
  color: var(--faint);
  font-size: .72rem;
}

.dropzone-tips li {
  position: relative;
  padding-left: 10px;
}

.dropzone-tips li::before {
  content: '';
  position: absolute;
  top: .55em;
  left: 0;
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: currentColor;
}

.hint {
  margin: 0;
  color: var(--faint);
  font-size: .76rem;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.hint.is-warn {
  color: #b54708;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.metadata {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 28px;
  margin: 0;
}

.metadata > div {
  min-width: 0;
  padding: 10px 0;
  border-bottom: 1px dashed var(--line);
}

/* 审核信息可能较长，单独占满一行便于阅读。 */
.metadata > div.span-2 {
  grid-column: 1 / -1;
}

.metadata dt {
  color: var(--faint);
  font-size: .68rem;
  letter-spacing: .05em;
}

.metadata dd {
  margin: 4px 0 0;
  font-size: .82rem;
  overflow-wrap: anywhere;
}

@keyframes rise {
  from { opacity: 0; transform: translateY(14px); }
  to { opacity: 1; transform: none; }
}

@keyframes reveal {
  from { opacity: 0; transform: translateY(-6px); }
  to { opacity: 1; transform: none; }
}

@keyframes dialog-in {
  from { opacity: 0; transform: translateY(16px) scale(.985); }
  to { opacity: 1; transform: none; }
}

@keyframes shimmer {
  from { background-position: 120% 0; }
  to { background-position: -120% 0; }
}

@media (max-width: 1080px) {
  .advanced {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .image-dialog {
    width: calc(100vw - 24px);
    height: 92svh;
    max-height: 92svh;
  }

  .dialog-head { padding: 16px 18px 12px; }
  .dialog-scroll { gap: 18px; padding: 16px 18px; }
  .dialog-foot { padding: 12px 18px; }
  .preview-frame :deep(img) { max-height: 34vh; }

  .field:not(.grow) {
    flex: 1 1 calc(50% - 5px);
  }

  .control-actions {
    width: 100%;
    margin-left: 0;
  }

  .advanced {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .gallery {
    grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
    gap: 16px 14px;
  }

  .pager {
    justify-content: flex-start;
  }
}

@media (max-width: 540px) {
  .field-grid,
  .metadata {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (prefers-reduced-motion: reduce) {
  .shot,
  .advanced,
  .image-dialog[open],
  .skeleton-media {
    animation: none;
  }

  .shot-media :deep(.image-preview) {
    transition: none;
  }
}
</style>
