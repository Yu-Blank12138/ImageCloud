<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, RouterLink, useRouter } from 'vue-router'
import { ApiError } from '../api/http'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import { deleteMyImage, fetchMyImages, updateMyImage, type MyImage, type MyImagePage, type MyImageQuery } from '../images/mine'
import { saveImage, type ImageFields } from '../images/admin'
import { countHanCharacters } from '../images/form'
import { IMAGE_CATEGORIES, MAX_IMAGE_CATEGORIES } from '../images/categories'
import { useAutoDismiss } from '../utils/autoDismiss'
import AdminImagePreview from '../components/AdminImagePreview.vue'
import CategoryPicker from '../components/CategoryPicker.vue'
import TagInput from '../components/TagInput.vue'
import PageHeader from '../components/PageHeader.vue'
import PageSizeSelect from '../components/PageSizeSelect.vue'
import UserTime from '../components/UserTime.vue'

// KeepAlive 依赖组件名匹配，显式声明以免从详情返回时重新挂载并重复请求。
defineOptions({ name: 'MyImagesView' })

const STATUS_TABS = [
  { value: '', label: '全部' },
  { value: '0', label: '待审核' },
  { value: '1', label: '已通过' },
  { value: '2', label: '未通过' },
] as const
const STATUS_TEXT: Record<number, string> = { 0: '待审核', 1: '已通过', 2: '未通过' }

const router = useRouter()
const draft = reactive({ name: '', category: '' })
const status = ref('')
const applied = ref<MyImageQuery>({})
const result = ref<MyImagePage | null>(null)
const page = ref(1)
const pageSize = ref(12)
const pageSizeOptions = [12, 24, 48]
const busy = ref(false)
const error = ref('')
const notice = ref('')
// 成功提示展示 2 秒后自动消失。
useAutoDismiss(notice)
const session = computed(() => getActiveSession())
const isAdmin = computed(() => session.value?.user.platformRole === 'ADMIN')
const accessKey = computed(() => session.value?.accessToken ?? '')
const lastPage = computed(() => Math.max(1, Math.ceil((result.value?.total ?? 0) / pageSize.value)))
const hasFilters = computed(() => Boolean(applied.value.name || applied.value.category || applied.value.auditStatus !== undefined))
let request: AbortController | undefined
let generation = 0
let disposed = false

function buildQuery(): MyImageQuery {
  const query: MyImageQuery = {}
  const name = draft.name.trim()
  if (name.length > 64) throw new Error('名称最多 64 个字符。')
  if (name) query.name = name
  const category = draft.category.trim()
  if (category.length > 16) throw new Error('分类最多 16 个字符。')
  if (category) query.category = category
  if (status.value !== '') query.auditStatus = Number(status.value)
  return query
}

/**
 * 读取指定页的本人图片，切换筛选时取消上一次请求，避免旧响应覆盖新结果。
 *
 * @param target 目标页码，从 1 开始
 */
async function loadPage(target = page.value) {
  request?.abort()
  const current = ++generation
  const token = accessKey.value
  if (!token) return
  busy.value = true
  error.value = ''
  const controller = new AbortController()
  request = controller
  try {
    const data = await fetchMyImages(applied.value, Math.max(1, target), pageSize.value, token, controller.signal)
    if (disposed || current !== generation) return
    result.value = data
    page.value = data.page
  } catch (cause) {
    if (controller.signal.aborted || current !== generation) return
    if (isInvalidSessionError(cause)) {
      if (token) invalidateSession(token)
      await router.replace({ name: 'login', query: { redirect: router.currentRoute.value.fullPath, reason: 'expired' } })
      return
    }
    if (cause instanceof ApiError && cause.code === 4030) {
      error.value = '当前账号无权查看该图库。'
      return
    }
    error.value = cause instanceof Error ? cause.message : '图片加载失败，请稍后重试。'
  } finally {
    if (current === generation) busy.value = false
  }
}

function search() {
  if (busy.value) return
  notice.value = ''
  try {
    applied.value = buildQuery()
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '筛选条件无效。'
    return
  }
  void loadPage(1)
}

function reset() {
  if (busy.value) return
  draft.name = ''
  draft.category = ''
  status.value = ''
  applied.value = {}
  notice.value = ''
  void loadPage(1)
}

function switchStatus(value: string) {
  if (busy.value || status.value === value) return
  status.value = value
  search()
}

function flagText(item: MyImage) {
  const text = item.auditStatus === 1 ? '公开' : STATUS_TEXT[item.auditStatus] ?? '待审核'
  return item.vipOnly === 1 ? `${text} · 仅 VIP` : text
}

function flagClass(item: MyImage) {
  return ['is-pending', 'is-approved', 'is-rejected'][item.auditStatus] ?? 'is-pending'
}

/** 把字节数格式化为便于阅读的体积文案，用于编辑弹窗的档案信息。 */
function fileSizeLabel(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

/**
 * 打开图片详情；详情页按 ID 重新加载，本人图库沿用 from 标记返回入口。
 *
 * @param item 当前页中的本人图片
 */
function openDetail(item: MyImage) {
  void router.push({ name: 'image-detail', params: { id: item.id }, query: { from: 'workspace' } })
}

/**
 * 处理编辑、删除失败：登录态失效时清理会话并跳转登录，其余返回可展示文案。
 *
 * @param cause 请求抛出的异常
 * @param fallback 非业务异常时的兜底文案
 * @returns 错误文案，跳转登录时返回空字符串
 */
async function resolveMutationError(cause: unknown, fallback: string) {
  if (isInvalidSessionError(cause)) {
    const token = accessKey.value
    if (token) invalidateSession(token)
    await router.replace({ name: 'login', query: { redirect: router.currentRoute.value.fullPath, reason: 'expired' } })
    return ''
  }
  return cause instanceof Error ? cause.message : fallback
}

/**
 * 写入成功后按最新总数回到有效页，避免停留在已经变空的末页。
 */
async function refreshList() {
  const nextLastPage = Math.max(1, Math.ceil(Math.max(0, (result.value?.total ?? 1) - 1) / pageSize.value))
  await loadPage(Math.min(page.value, nextLastPage))
}

/**
 * 解析一行一个标签的输入，去空白、去重，并校验单个标签长度。
 *
 * @param value 文本域中的原始内容
 * @returns 提交给服务端的标签数组
 */
function parseTags(value: string) {
  const tags = [...new Set(value.split('\n').map(tag => tag.trim()).filter(Boolean))]
  if (tags.some(tag => tag.length > 20)) throw new Error('单个标签最多 20 个字符。')
  return tags
}

// ===== 编辑弹窗 =====
const editDialog = ref<HTMLDialogElement | null>(null)
const editTarget = ref<MyImage | null>(null)
// 预览图加载失败时回退到占位文案，避免编辑弹窗出现破图。
const previewBroken = ref(false)
const editDraft = reactive({ name: '', categories: [] as string[], description: '', tags: '', vipOnly: false })
const editError = ref('')
const saving = ref(false)

/**
 * 打开编辑弹窗，并以当前记录初始化表单。
 *
 * @param item 要编辑的本人图片
 */
function openEdit(item: MyImage) {
  if (busy.value) return
  editTarget.value = item
  editDraft.name = item.name
  editDraft.categories = [...item.categories]
  editDraft.description = item.description ?? ''
  editDraft.tags = item.tags.join('\n')
  editDraft.vipOnly = item.vipOnly === 1
  editError.value = ''
  previewBroken.value = false
  editDialog.value?.showModal()
}

function closeEdit() {
  if (saving.value) return
  editDialog.value?.close()
  editTarget.value = null
}

/**
 * 提交局部更新；保存成功后服务端会把图片重置为待审核，需要重新拉取列表。
 */
async function submitEdit() {
  const target = editTarget.value
  if (!target || saving.value) return
  editError.value = ''
  const name = editDraft.name.trim()
  const categories = [...editDraft.categories]
  const description = editDraft.description.trim()
  let tags: string[]
  try {
    if (!name) throw new Error('请填写图片名称。')
    if (name.length > 64) throw new Error('名称最多 64 个字符。')
    if (countHanCharacters(name) > 10) throw new Error('名称中的中文最多 10 个字。')
    if (categories.length > 5) throw new Error('分类最多选择 5 个。')
    if (categories.some(item => item.length > 16)) throw new Error('分类最多 16 个字符。')
    if (description.length > 256) throw new Error('说明最多 256 个字符。')
    tags = parseTags(editDraft.tags)
  } catch (cause) {
    editError.value = cause instanceof Error ? cause.message : '请检查填写内容。'
    return
  }
  saving.value = true
  try {
    const fields: ImageFields = { name, categories, description, tags, vipOnly: editDraft.vipOnly ? 1 : 0 }
    // 管理员走管理端接口，保存后自动通过审核；普通用户走用户接口，保存后重新进入待审核。
    if (isAdmin.value) {
      await saveImage(target.id, fields, accessKey.value, new AbortController().signal)
      editDialog.value?.close()
      editTarget.value = null
      notice.value = '已保存，管理员修改已自动通过审核。'
    } else {
      await updateMyImage(target.id, fields, accessKey.value, new AbortController().signal)
      editDialog.value?.close()
      editTarget.value = null
      notice.value = '已保存，图片已重新进入待审核。'
    }
    await refreshList()
  } catch (cause) {
    const message = await resolveMutationError(cause, '保存失败，请稍后重试。')
    if (message) editError.value = message
  } finally {
    saving.value = false
  }
}

// ===== 删除确认弹窗 =====
const deleteDialog = ref<HTMLDialogElement | null>(null)
const deleteTarget = ref<MyImage | null>(null)
const deleteError = ref('')
const deleting = ref(false)

/**
 * 打开删除确认弹窗。
 *
 * @param item 要删除的本人图片
 */
function openDelete(item: MyImage) {
  if (busy.value) return
  deleteTarget.value = item
  deleteError.value = ''
  deleteDialog.value?.showModal()
}

function closeDelete() {
  if (deleting.value) return
  deleteDialog.value?.close()
  deleteTarget.value = null
}

async function confirmDelete() {
  const target = deleteTarget.value
  if (!target || deleting.value) return
  deleting.value = true
  deleteError.value = ''
  try {
    await deleteMyImage(target.id, accessKey.value, new AbortController().signal)
    deleteDialog.value?.close()
    deleteTarget.value = null
    notice.value = '图片已删除。'
    await refreshList()
  } catch (cause) {
    const message = await resolveMutationError(cause, '删除失败，请稍后重试。')
    if (message) deleteError.value = message
  } finally {
    deleting.value = false
  }
}

// 访问令牌静默刷新时保留当前结果，仅账号变化时重新查询。
watch(() => session.value?.user.id, (userId) => {
  if (!userId) { result.value = null; return }
  try {
    applied.value = buildQuery()
  } catch {
    applied.value = {}
  }
  result.value = null
  void loadPage(1)
}, { immediate: true })

// 进入详情前记录当前滚动位置，从详情返回时恢复到刚才点击的位置。
let savedScrollTop = 0

onBeforeRouteLeave((to) => {
  savedScrollTop = to.name === 'image-detail' ? window.scrollY : 0
})

onActivated(() => {
  if (!savedScrollTop) return
  const top = savedScrollTop
  savedScrollTop = 0
  void nextTick(() => window.scrollTo(0, top))
})

onBeforeUnmount(() => { disposed = true; request?.abort() })
</script>

<template>
  <main class="library">
    <PageHeader title="我的图库" kicker="MY LIBRARY" section="我的空间" watermark="图"
      description="上传、审核进度与不通过原因都在这里；审核通过后会进入公共图库。">
      <template #actions>
        <RouterLink class="upload-link" :to="{ name: 'image-upload' }">上传图片</RouterLink>
      </template>
    </PageHeader>

    <div class="toolbar">
      <div class="status-tabs" role="tablist" aria-label="审核状态">
        <button v-for="tab in STATUS_TABS" :key="tab.value" type="button" role="tab"
          :aria-selected="status === tab.value" :disabled="busy" @click="switchStatus(tab.value)">
          {{ tab.label }}
        </button>
      </div>
      <form class="filters" @submit.prevent="search">
        <label>名称<input v-model="draft.name" maxlength="64" placeholder="名称片段" /></label>
        <label>分类<input v-model="draft.category" maxlength="16" placeholder="完整分类" /></label>
        <button class="ghost-btn" type="button" :disabled="busy" @click="reset">重置</button>
        <button class="primary-btn" type="submit" :disabled="busy">搜索</button>
      </form>
    </div>

    <p v-if="error" class="notice is-error" role="alert">
      {{ error }}
      <button type="button" :disabled="busy" @click="loadPage()">重试</button>
    </p>

    <p v-if="notice" class="notice is-success" role="status">{{ notice }}</p>

    <section v-if="!result && busy" class="grid" aria-hidden="true">
      <div v-for="n in 6" :key="n" class="skeleton">
        <div class="skeleton-media"></div>
        <div class="skeleton-line"></div>
        <div class="skeleton-line is-short"></div>
      </div>
    </section>

    <section v-else-if="result && result.records.length" class="grid" aria-live="polite"
      :aria-busy="busy">
      <article v-for="(item, index) in result.records" :key="item.id" class="shot"
        :style="{ animationDelay: Math.min(index, 12) * 32 + 'ms' }">
        <div class="shot-media">
          <AdminImagePreview :src="item.thumbnailUrl || item.originalUrl" :alt="item.name" @retry="loadPage()" />
          <button type="button" class="shot-open" :aria-label="`查看 ${item.name} 详情`" @click="openDetail(item)">
            查看详情 ↗
          </button>
        </div>
        <div class="shot-info">
          <h2 :title="item.name">{{ item.name }}</h2>
          <p class="shot-meta">
            {{ item.width }} × {{ item.height }} · {{ item.format }}<template v-if="item.categories.length"> · {{ item.categories.join(' · ') }}</template>
          </p>
          <p v-if="item.auditStatus === 2 && item.auditMessage" class="shot-reason" :title="item.auditMessage">
            未通过：{{ item.auditMessage }}
          </p>
          <p v-else class="shot-meta"><UserTime :value="item.createdAt" inline /></p>
          <div class="shot-actions">
            <span class="shot-flag" :class="flagClass(item)">{{ flagText(item) }}</span>
            <div class="shot-buttons">
              <button type="button" class="link-button" :disabled="busy" :aria-label="`查看 ${item.name} 详情`"
                @click="openDetail(item)">详情</button>
              <button type="button" class="link-button" :disabled="busy" :aria-label="`编辑 ${item.name}`"
                @click="openEdit(item)">编辑</button>
              <button type="button" class="link-button is-danger" :disabled="busy" :aria-label="`删除 ${item.name}`"
                @click="openDelete(item)">删除</button>
            </div>
          </div>
        </div>
      </article>
    </section>

    <section v-else class="empty">
      <p>{{ hasFilters ? '没有符合筛选条件的图片。' : '你还没有上传图片。' }}</p>
      <RouterLink v-if="!hasFilters" class="primary-btn" :to="{ name: 'image-upload' }">上传第一张图片</RouterLink>
    </section>

    <footer v-if="result && result.total > 0" class="pager">
      <span class="pager-total">共 {{ result.total }} 张</span>
      <PageSizeSelect v-model="pageSize" :options="pageSizeOptions" :disabled="busy" @change="loadPage(1)" />
      <div class="pager-nav">
        <button class="ghost-btn" type="button" :disabled="busy || page <= 1" @click="loadPage(page - 1)">上一页</button>
        <span class="pager-page">{{ page }} / {{ lastPage }}</span>
        <button class="ghost-btn" type="button" :disabled="busy || page >= lastPage" @click="loadPage(page + 1)">下一页</button>
      </div>
    </footer>

    <dialog ref="editDialog" class="edit-dialog is-editor" aria-labelledby="edit-title" @cancel.prevent="closeEdit">
      <form class="edit-body edit-sheet" @submit.prevent="submitEdit">
        <header class="edit-head">
          <div>
            <p class="edit-eyebrow">Library · Edit</p>
            <h2 id="edit-title">编辑图片</h2>
          </div>
          <button type="button" class="edit-close" aria-label="关闭编辑" :disabled="saving" @click="closeEdit">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <path d="m4 4 8 8M12 4l-8 8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
            </svg>
          </button>
        </header>

        <div class="edit-main">
          <div v-if="editTarget" class="edit-summary">
            <div class="summary-thumb">
              <img v-if="!previewBroken && (editTarget.thumbnailUrl || editTarget.originalUrl)"
                :src="editTarget.thumbnailUrl || editTarget.originalUrl" :alt="editTarget.name"
                @error="previewBroken = true" />
              <span v-else class="summary-empty">无预览</span>
            </div>
            <div class="summary-meta">
              <p class="summary-plate">PLATE {{ editTarget.id.slice(-4).toUpperCase() }}</p>
              <p class="summary-line">
                {{ editTarget.width }} × {{ editTarget.height }} · {{ editTarget.format.toUpperCase() }} ·
                {{ fileSizeLabel(editTarget.fileSize) }}
              </p>
              <p class="summary-line">上传于 <UserTime :value="editTarget.createdAt" /></p>
              <p v-if="editTarget.auditStatus === 2 && editTarget.auditMessage" class="summary-reason">
                未通过：{{ editTarget.auditMessage }}
              </p>
            </div>
            <span class="shot-flag summary-flag" :class="flagClass(editTarget)">{{ flagText(editTarget) }}</span>
          </div>

          <div class="edit-fields">
            <section class="edit-section">
              <h3>基本资料</h3>
              <label>名称<input v-model="editDraft.name" maxlength="64" required /></label>
              <div class="edit-field">
                <span>分类</span>
                <CategoryPicker v-model="editDraft.categories" :options="IMAGE_CATEGORIES"
                  :max="MAX_IMAGE_CATEGORIES" :disabled="saving" />
                <small class="hint">可多选，最多 5 个；不选则默认归入「其它」。</small>
              </div>
            </section>

            <section class="edit-section">
              <h3>文字信息</h3>
              <label>说明<textarea v-model="editDraft.description" maxlength="256" rows="4" /></label>
              <div class="edit-field">
                <span>标签</span>
                <TagInput v-model="editDraft.tags" :disabled="saving" />
              </div>
            </section>

            <section class="edit-section">
              <h3>可见范围</h3>
              <label class="check"><input v-model="editDraft.vipOnly" type="checkbox" />仅有效 VIP 可查看</label>
            </section>
          </div>
        </div>

        <footer class="edit-foot">
          <div class="foot-copy">
            <p class="edit-hint">
              {{ isAdmin ? '管理员修改后自动通过审核，图片保持公开。' : '保存后图片会重新进入待审核，审核通过前不在公共图库展示。' }}
            </p>
            <p v-if="editError" class="edit-error" role="alert">{{ editError }}</p>
          </div>
          <div class="edit-actions">
            <button type="button" class="ghost-btn" :disabled="saving" @click="closeEdit">取消</button>
            <button type="submit" class="primary-btn" :disabled="saving">{{ saving ? '正在保存…' : '保存' }}</button>
          </div>
        </footer>
      </form>
    </dialog>

    <dialog ref="deleteDialog" class="edit-dialog" aria-labelledby="delete-title" @cancel.prevent="closeDelete">
      <div class="edit-body">
        <header class="edit-head">
          <h2 id="delete-title">删除图片</h2>
          <p v-if="deleteTarget" class="edit-id">{{ deleteTarget.name }}</p>
        </header>
        <p class="delete-text">删除后该图片将从我的图库和公共图库中移除，且无法恢复。</p>
        <p v-if="deleteError" class="edit-error" role="alert">{{ deleteError }}</p>
        <div class="edit-actions">
          <button type="button" class="ghost-btn" :disabled="deleting" @click="closeDelete">取消</button>
          <button type="button" class="danger-btn" :disabled="deleting" @click="confirmDelete">
            {{ deleting ? '正在删除…' : '确认删除' }}
          </button>
        </div>
      </div>
    </dialog>
  </main>
</template>

<style scoped>
.library { max-width: 1600px; margin: 0 auto; padding: clamp(24px, 3vw, 44px); }

.upload-link {
  display: inline-flex;
  align-items: center;
  min-height: 42px;
  padding: 0 18px;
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

.upload-link:hover { border-color: var(--accent); background: var(--accent); transform: translateY(-1px); }

.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 18px;
  margin: 26px 0 22px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--line);
}

.status-tabs {
  display: inline-flex;
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-muted);
}

.status-tabs button {
  min-height: 32px;
  padding: 0 14px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 0.82rem;
  cursor: pointer;
  transition: background 0.16s ease, color 0.16s ease;
}

.status-tabs button[aria-selected='true'] {
  background: var(--surface);
  color: var(--ink);
  font-weight: 600;
  box-shadow: 0 1px 3px rgb(17 19 24 / 10%);
}

.status-tabs button:disabled { cursor: wait; opacity: 0.6; }

.filters { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 12px; }
.filters label { display: grid; gap: 6px; color: var(--muted); font-size: 0.72rem; font-weight: 600; letter-spacing: 0.06em; }

.filters input {
  width: 148px;
  min-height: 40px;
  padding: 8px 12px;
  border: 1px solid transparent;
  border-radius: 10px;
  background: var(--surface-muted);
  color: var(--ink);
  font: inherit;
  font-size: 0.85rem;
  letter-spacing: normal;
}

.filters input:focus { border-color: var(--line-strong); background: var(--surface); outline: none; box-shadow: 0 0 0 3px rgb(37 99 235 / 10%); }

.primary-btn,
.ghost-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 40px;
  padding: 0 16px;
  border-radius: var(--control-radius);
  font: inherit;
  font-size: 0.84rem;
  font-weight: 600;
  text-decoration: none;
  cursor: pointer;
  transition: background 0.16s ease, border-color 0.16s ease, color 0.16s ease;
}

.primary-btn { border: 1px solid var(--ink); background: var(--ink); color: var(--on-accent); }
.primary-btn:hover:not(:disabled) { border-color: var(--accent); background: var(--accent); }
.ghost-btn { border: 1px solid var(--line-strong); background: transparent; color: var(--ink); }
.ghost-btn:hover:not(:disabled) { border-color: var(--ink); }
.primary-btn:disabled,
.ghost-btn:disabled { cursor: wait; opacity: 0.55; }

.notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin: 0 0 18px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-muted);
  color: var(--muted);
  font-size: 0.82rem;
}

.notice.is-error { border-color: #f4c7c3; background: var(--danger-soft); color: var(--danger); }
.notice.is-success { border-color: #c7e3cf; background: var(--success-soft); color: var(--success); }
.notice button { padding: 4px 10px; border: 1px solid currentcolor; border-radius: 6px; background: transparent; color: inherit; font: inherit; font-size: 0.78rem; cursor: pointer; }

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(230px, 1fr));
  gap: clamp(20px, 2.2vw, 32px) clamp(16px, 1.8vw, 26px);
  animation: rise 0.32s ease both;
}

.grid[aria-busy='true'] { opacity: 0.55; transition: opacity 0.2s ease; }

/* 卡片沿用图片管理页的版式：整图可点开详情，信息与操作按钮依次排列。 */
.shot { display: grid; grid-template-columns: minmax(0, 1fr); gap: 11px; min-width: 0; animation: rise 0.55s cubic-bezier(0.22, 0.7, 0.3, 1) both; }

.shot-media { position: relative; aspect-ratio: 4 / 3; overflow: hidden; border-radius: 12px; background: var(--surface-muted); }

.shot-media :deep(.image-preview) {
  position: relative;
  width: 100%;
  height: 100%;
  border-radius: 12px;
  background: var(--surface-muted);
  transition: transform 0.6s cubic-bezier(0.22, 0.7, 0.3, 1);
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

.shot:hover .shot-media :deep(.image-preview) { transform: scale(1.025); }
.shot-media :deep(.image-preview button) { position: relative; z-index: 2; }

.shot-open {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: flex-end;
  padding: 14px;
  border: 0;
  background: linear-gradient(to top, rgb(17 19 24 / 52%), transparent 52%);
  color: #fff;
  font-size: 0.74rem;
  letter-spacing: 0.03em;
  text-align: left;
  cursor: pointer;
  opacity: 0;
  transition: opacity 0.24s ease;
}

.shot:hover .shot-open,
.shot:focus-within .shot-open { opacity: 1; }

.shot-info { display: grid; grid-template-columns: minmax(0, 1fr); gap: 5px; min-width: 0; }

.shot-info h2 {
  overflow: hidden;
  margin: 0;
  font-size: 0.95rem;
  font-weight: 600;
  letter-spacing: -0.01em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.shot-meta { margin: 0; color: var(--muted); font-size: 0.76rem; }

.shot-reason {
  display: -webkit-box;
  overflow: hidden;
  margin: 0;
  color: var(--danger);
  font-size: 0.76rem;
  line-height: 1.5;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
}

.shot-actions { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-top: 2px; }

.shot-flag { color: var(--muted); font-size: 0.74rem; }
.shot-flag.is-approved { color: var(--success); }
.shot-flag.is-pending { color: var(--warn); }
.shot-flag.is-rejected { color: var(--danger); }

.shot-buttons { display: flex; gap: 12px; }

.link-button {
  padding: 0;
  border: 0;
  background: none;
  color: var(--accent);
  font: inherit;
  font-size: 0.78rem;
  font-weight: 600;
  cursor: pointer;
}

.link-button:hover:not(:disabled) { text-decoration: underline; }
.link-button.is-danger { color: var(--danger); }
.link-button:disabled { cursor: wait; opacity: 0.5; }

/* 编辑与删除共用同一套弹窗容器，编辑使用更宽的档案卡版式。 */
.edit-dialog {
  width: min(560px, calc(100vw - 32px));
  max-height: min(88svh, 860px);
  padding: 0;
  overflow: auto;
  border: 1px solid var(--line);
  border-radius: 3px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 40px 90px rgb(17 19 24 / 25%);
}

.edit-dialog::backdrop { background: rgb(17 19 24 / 45%); }
.edit-body { display: grid; gap: 16px; padding: clamp(20px, 3vw, 28px); }
.edit-head h2 { margin: 0; font-family: var(--font-display); font-size: 1.3rem; font-weight: 600; }
.edit-id { margin: 4px 0 0; color: var(--faint); font-size: 0.75rem; }

/* 编辑弹窗：左侧装裱预览，右侧分组字段，底部固定操作区。 */
.edit-dialog.is-editor {
  width: min(720px, calc(100vw - 32px));
  height: min(760px, 88svh);
  max-height: 88svh;
  overflow: hidden;
  border-color: var(--line-strong);
  box-shadow: 0 70px 130px -50px rgb(17 19 24 / 55%);
}
/* 仅在对话框打开时启用 flex，避免覆盖原生 dialog 关闭时的 display: none。 */
.edit-dialog.is-editor[open] { display: flex; }
.edit-dialog.is-editor::backdrop { background: rgb(17 19 24 / 46%); backdrop-filter: blur(3px); }

.edit-sheet { display: flex; flex: 1; flex-direction: column; gap: 0; min-height: 0; padding: 0; }
.edit-sheet .edit-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: clamp(18px, 2.6vw, 28px) clamp(20px, 3vw, 32px) 16px;
  border-bottom: 1px solid var(--line);
}
.edit-sheet .edit-head h2 { font-size: clamp(1.4rem, 2.4vw, 1.8rem); letter-spacing: 0.01em; }
.edit-eyebrow { margin: 0 0 6px; color: var(--faint); font-size: 0.64rem; letter-spacing: 0.22em; text-transform: uppercase; }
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

.edit-main {
  display: grid;
  align-content: start;
  gap: 18px;
  flex: 1;
  min-height: 0;
  padding: clamp(18px, 2.6vw, 26px);
  overflow: auto;
}

/* 顶部档案条：缩略图 + 关键信息，避免占用表单宽度。 */
.edit-summary {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 10px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: var(--surface-muted);
}
.summary-thumb {
  display: grid;
  flex: 0 0 96px;
  place-items: center;
  height: 72px;
  overflow: hidden;
  border: 1px solid var(--line);
  background: var(--surface);
}
.summary-thumb img { width: 100%; height: 100%; object-fit: cover; }
.summary-empty { color: var(--faint); font-size: 0.7rem; letter-spacing: 0.1em; }
.summary-meta { display: grid; flex: 1; gap: 4px; min-width: 0; }
.summary-plate { margin: 0; color: var(--faint); font-size: 0.62rem; letter-spacing: 0.2em; }
.summary-line {
  margin: 0;
  overflow: hidden;
  color: var(--muted);
  font-size: 0.74rem;
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.summary-reason { margin: 2px 0 0; color: #b42318; font-size: 0.72rem; line-height: 1.5; }
.summary-flag { flex: none; align-self: flex-start; }

.edit-fields { display: grid; gap: 20px; width: 100%; min-width: 0; }
.edit-section { display: grid; gap: 14px; min-width: 0; }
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

.edit-fields label {
  display: grid;
  gap: 6px;
  width: 100%;
  color: var(--muted);
  font-size: 0.72rem;
  font-weight: 600;
  letter-spacing: 0.06em;
}
/* 分类与标签使用自定义控件，容器样式与普通字段保持一致。 */
.edit-fields .edit-field {
  display: grid;
  gap: 6px;
  color: var(--muted);
  font-size: 0.72rem;
  font-weight: 600;
  letter-spacing: 0.06em;
}

.edit-fields .hint { color: var(--muted); font-size: 0.75rem; font-weight: 400; letter-spacing: normal; line-height: 1.5; }

.edit-fields input:not([type='checkbox']),
.edit-fields select,
.edit-fields textarea {
  width: 100%;
  min-height: 42px;
  padding: 9px 12px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.85rem;
  letter-spacing: normal;
  resize: vertical;
}

.edit-fields input:focus,
.edit-fields select:focus,
.edit-fields textarea:focus {
  border-color: var(--accent);
  outline: none;
  box-shadow: 0 0 0 3px var(--accent-soft);
}

.edit-fields .check { display: flex; align-items: center; gap: 8px; letter-spacing: normal; }
.edit-fields .check input { width: 18px; height: 18px; }

.edit-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 20px;
  padding: 16px clamp(20px, 3vw, 32px);
  border-top: 1px solid var(--line);
  background: var(--surface);
}
.foot-copy { display: grid; gap: 6px; min-width: 0; }
.edit-foot .edit-actions { margin-left: auto; }
.edit-hint { margin: 0; color: var(--faint); font-size: 0.76rem; line-height: 1.5; }
.edit-error { margin: 0; color: var(--danger); font-size: 0.8rem; }
.delete-text { margin: 0; color: var(--muted); font-size: 0.85rem; line-height: 1.6; }
.edit-actions { display: flex; justify-content: flex-end; gap: 10px; }

.danger-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 40px;
  padding: 0 16px;
  border: 1px solid var(--danger);
  border-radius: var(--control-radius);
  background: var(--danger);
  color: #fff;
  font: inherit;
  font-size: 0.84rem;
  font-weight: 600;
  cursor: pointer;
}

.danger-btn:disabled { cursor: wait; opacity: 0.55; }

.empty { display: grid; justify-items: center; gap: 14px; padding: clamp(44px, 8vw, 88px) 20px; border: 1px dashed var(--line-strong); border-radius: 14px; color: var(--muted); text-align: center; }
.empty p { margin: 0; font-size: 0.9rem; }

.pager { display: flex; flex-wrap: wrap; align-items: center; gap: 16px; margin-top: 26px; padding-top: 18px; border-top: 1px solid var(--line); color: var(--muted); font-size: 0.8rem; }
.pager-total { margin-right: auto; }
.pager-nav { display: flex; align-items: center; gap: 10px; }
.pager-page { font-variant-numeric: tabular-nums; }

.skeleton { display: grid; gap: 10px; padding: 10px; border: 1px solid var(--line); border-radius: 14px; }
.skeleton-media { aspect-ratio: 4 / 3; border-radius: 10px; background: linear-gradient(100deg, var(--surface-muted) 20%, #f5f7fa 40%, var(--surface-muted) 60%); background-size: 200% 100%; animation: shimmer 1.2s linear infinite; }
.skeleton-line { height: 12px; border-radius: 6px; background: var(--surface-muted); }
.skeleton-line.is-short { width: 55%; }

@keyframes rise { from { opacity: 0; transform: translateY(8px); } }
@keyframes shimmer { to { background-position: -200% 0; } }

@media (max-width: 760px) {
  .edit-dialog.is-editor { width: calc(100vw - 24px); }
  .summary-thumb { flex-basis: 72px; height: 56px; }
  .edit-foot { align-items: flex-start; }
}

@media (max-width: 720px) {
  .toolbar { align-items: stretch; }
  .status-tabs { overflow-x: auto; }
  .filters { width: 100%; }
  .filters label { flex: 1 1 140px; }
  .filters input { width: 100%; }
  .pager { justify-content: space-between; }
  .pager-total { margin-right: 0; }
}

@media (prefers-reduced-motion: reduce) {
  .grid, .skeleton-media { animation: none; }
  .shot, .upload-link { transition: none; }
}
</style>
