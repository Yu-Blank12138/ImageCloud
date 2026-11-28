<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, type Ref } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError } from '../api/http'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import {
  auditImage, fetchImages, imageId,
  type AdminImage, type ImageFilters, type ImagePage,
} from '../images/admin'
import { useAutoDismiss } from '../utils/autoDismiss'
import AdminImagePreview from '../components/AdminImagePreview.vue'
import PageHeader from '../components/PageHeader.vue'
import PageSizeSelect from '../components/PageSizeSelect.vue'
import UserTime from '../components/UserTime.vue'

// 审核页分「待审核」「不通过」两个视图，均复用图片条件查询接口，仅切换 auditStatus。
// shuffle 让服务端按当前管理员打散顺序，降低多位管理员同时审核时的重复。
const AUDIT_TABS = [
  { value: '0', label: '待审核' },
  { value: '2', label: '不通过' },
] as const

const router = useRouter()
const result = ref<ImagePage | null>(null)
const status = ref<'0' | '2'>('0')
// reshuffle 仅由刷新按钮临时置为 true，其余请求复用服务端暂存的种子，保证翻页顺序稳定。
const reshuffle = ref(false)
const filter = computed<ImageFilters>(() => ({
  auditStatus: status.value, shuffle: 'true',
  ...(reshuffle.value ? { reshuffle: 'true' } : {}),
}))
const page = ref(1)
const pageSize = ref(20)
const busy = ref('')
const activeId = ref<string | null>(null)
const listError = ref('')
const notice = ref('')
// 操作成功提示展示 2 秒后自动消失。
useAutoDismiss(notice)
const forbidden = ref(getActiveSession()?.user.platformRole !== 'ADMIN')
const rejectDialog = ref<HTMLDialogElement | null>(null)
const approveDialog = ref<HTMLDialogElement | null>(null)
const detailDialog = ref<HTMLDialogElement | null>(null)
const detailTarget = ref<AdminImage | null>(null)
const rejectInput = ref<HTMLTextAreaElement | null>(null)
const rejectTarget = ref<AdminImage | null>(null)
const rejectMessage = ref('')
const rejectError = ref('')
const approveTarget = ref<AdminImage | null>(null)
const approveError = ref('')
let controller: AbortController | undefined
let disposed = false

const total = computed(() => result.value?.total ?? 0)
const lastPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))

// 统一处理会话失效、管理员权限和请求生命周期，避免换号后把旧队列带回页面。
// 返回 outcome 供调用方区分审核成功与并发冲突（图片已被其他管理员处理）。
type RunOutcome = 'ok' | 'conflict' | 'failed'

async function run<T>(
  operation: string,
  error: Ref<string>,
  action: (token: string, signal: AbortSignal) => Promise<T>,
  apply: (value: T) => void,
): Promise<RunOutcome> {
  if (busy.value || disposed) return 'failed'
  const session = getActiveSession()
  if (!session) { await router.replace({ name: 'login' }); return 'failed' }
  if (forbidden.value || session.user.platformRole !== 'ADMIN') {
    forbidden.value = true
    return 'failed'
  }
  const request = new AbortController()
  controller = request
  busy.value = operation
  error.value = ''
  try {
    const value = await action(session.accessToken, request.signal)
    if (disposed || request.signal.aborted || getActiveSession()?.user.id !== session.user.id) return 'failed'
    apply(value)
    return 'ok'
  } catch (failure) {
    if (disposed || request.signal.aborted || getActiveSession()?.user.id !== session.user.id) return 'failed'
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(session.accessToken)) await router.replace({ name: 'login' })
      return 'failed'
    }
    // 并发审核冲突不是异常错误，仅提示并交由调用方刷新队列。
    if (failure instanceof ApiError && failure.code === 4090) {
      notice.value = '该图片已被其他管理员处理，已刷新列表。'
      return 'conflict'
    }
    if (failure instanceof ApiError && failure.code === 4030) {
      forbidden.value = true
      result.value = null
      rejectDialog.value?.close()
    }
    error.value = failure instanceof Error ? failure.message : '请求失败，请稍后重试。'
    return 'failed'
  } finally {
    if (controller === request) { controller = undefined; busy.value = '' }
  }
}

// 审核后总数会减少，请求页码可能已经超出末页，退回到新的末页再取一次。
async function loadPage(requested = page.value) {
  await run('list', listError, async (token, signal) => {
    let value = await fetchImages(requested, pageSize.value, filter.value, token, signal)
    while (value.page > Math.max(1, Math.ceil(value.total / value.pageSize))) {
      const last = Math.max(1, Math.ceil(value.total / value.pageSize))
      value = await fetchImages(last, value.pageSize, filter.value, token, signal)
    }
    return value
  }, value => { result.value = value; page.value = value.page })
}

// 刷新时回到第一页，并请求服务端换一颗随机种子重新打散整批待审核图片。
async function refresh() {
  if (busy.value || forbidden.value) return
  notice.value = ''
  listError.value = ''
  reshuffle.value = true
  try {
    await loadPage(1)
  } finally {
    reshuffle.value = false
  }
}

// 只在本页移除已审核记录，避免整页重新请求导致图片闪烁。
function removeRecord(item: AdminImage) {
  if (!result.value) return
  result.value.records = result.value.records.filter(record => record.id !== item.id)
  result.value.total = Math.max(0, result.value.total - 1)
}

async function refillIfEmpty() {
  if (result.value && !result.value.records.length && result.value.total > 0) {
    await loadPage(Math.min(page.value, lastPage.value))
  }
}

// 切换审核状态视图时清空旧列表，避免把上一组图片当作当前状态展示。
function switchStatus(next: '0' | '2') {
  if (status.value === next || busy.value) return
  status.value = next
  notice.value = ''
  listError.value = ''
  result.value = null
  void loadPage(1)
}

// 通过会立即改变图片的公开状态，先弹出确认框，避免误点直接发布。
function openApprove(item: AdminImage) {
  if (busy.value || forbidden.value) return
  approveTarget.value = item
  approveError.value = ''
  if (!approveDialog.value?.open) approveDialog.value?.showModal()
}

function closeApprove() {
  if (!busy.value) approveDialog.value?.close()
}

async function submitApprove() {
  const item = approveTarget.value
  if (!item || busy.value) return
  const id = imageId(item.id)
  if (!id) { approveError.value = '图片 ID 无法精确表示，暂无法操作该记录。'; return }
  activeId.value = item.id
  try {
    const outcome = await run('audit', approveError,
      (token, signal) => auditImage(id, 1, '', item.auditStatus, token, signal), () => {
        removeRecord(item)
        notice.value = `已通过《${item.name}》`
        approveDialog.value?.close()
      })
    if (outcome === 'ok') {
      await refillIfEmpty()
    } else if (outcome === 'conflict') {
      approveDialog.value?.close()
      await loadPage(page.value)
    }
  } finally {
    activeId.value = null
  }
}

async function openReject(item: AdminImage) {
  if (busy.value || forbidden.value) return
  rejectTarget.value = item
  rejectMessage.value = ''
  rejectError.value = ''
  if (!rejectDialog.value?.open) rejectDialog.value?.showModal()
  await nextTick()
  rejectInput.value?.focus()
}

function closeReject() {
  if (!busy.value) rejectDialog.value?.close()
}

async function submitReject() {
  const item = rejectTarget.value
  if (!item || busy.value) return
  const id = imageId(item.id)
  if (!id) { rejectError.value = '图片 ID 无法精确表示，暂无法操作该记录。'; return }
  const message = rejectMessage.value.trim()
  if (!message) { rejectError.value = '请填写审核信息。'; return }
  const outcome = await run('reject', rejectError,
    (token, signal) => auditImage(id, 2, message, item.auditStatus, token, signal), () => {
      removeRecord(item)
      notice.value = `已驳回《${item.name}》`
      rejectDialog.value?.close()
    })
  if (outcome === 'ok') {
    await refillIfEmpty()
  } else if (outcome === 'conflict') {
    rejectDialog.value?.close()
    await loadPage(page.value)
  }
}

// 审核前先看大图与完整信息，避免把原图下载到本地再确认。
function openDetail(item: AdminImage) {
  detailTarget.value = item
  if (!detailDialog.value?.open) detailDialog.value?.showModal()
}

function closeDetail() {
  detailDialog.value?.close()
}

// 文件大小按常用单位展示，保留一位小数即可。
function fileSize(bytes: number) {
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  if (bytes >= 1024) return `${Math.round(bytes / 1024)} KB`
  return `${bytes} B`
}

onMounted(() => { if (!forbidden.value) void loadPage(1) })
onBeforeUnmount(() => {
  disposed = true
  controller?.abort()
  rejectDialog.value?.close()
  approveDialog.value?.close()
  detailDialog.value?.close()
})
</script>

<template>
  <main class="admin-audit">
    <PageHeader title="图片审核" kicker="REVIEW QUEUE" section="管理" watermark="审">
      <template #description>
        <p class="page-meta">
          <template v-if="result">{{ status === '0' ? '待审核' : '不通过' }} <strong>{{ total }}</strong> 张</template>
          <template v-else>{{ status === '0' ? '随机打散读取待审核图片' : '读取审核不通过、仍可重新通过的图片' }}</template>
        </p>
      </template>
      <template #actions>
        <button class="ghost" type="button" :disabled="Boolean(busy) || forbidden" @click="refresh">刷新</button>
      </template>
    </PageHeader>

    <p v-if="forbidden" class="alert is-error" role="alert">当前账号没有图片审核权限，请使用管理员账号访问。</p>

    <template v-else>
      <div class="audit-tabs" role="tablist" aria-label="审核状态">
        <button
          v-for="tab in AUDIT_TABS" :key="tab.value" type="button" role="tab"
          :class="{ active: status === tab.value }" :aria-selected="status === tab.value"
          :disabled="Boolean(busy) && status !== tab.value"
          @click="switchStatus(tab.value)"
        >
          {{ tab.label }}
        </button>
      </div>

      <p v-if="listError" class="alert is-error" role="alert">
        {{ listError }}
        <button class="alert-action" type="button" :disabled="Boolean(busy)" @click="loadPage()">重试</button>
      </p>
      <p v-if="notice" class="alert is-success" role="status">{{ notice }}</p>

      <div v-if="!result && busy" class="audit-grid" aria-hidden="true">
        <div v-for="slot in 6" :key="slot" class="audit-card is-skeleton">
          <div class="skeleton-shot"></div>
          <div class="skeleton-line"></div>
          <div class="skeleton-line short"></div>
        </div>
      </div>

      <div v-else-if="result && !result.records.length" class="empty">
        <span class="empty-mark" aria-hidden="true">{{ status === '0' ? '✓' : '✕' }}</span>
        <h2>{{ status === '0' ? '没有待审核的图片' : '没有不通过的图片' }}</h2>
        <p>{{ status === '0' ? '新的上传会出现在这里。' : '被驳回的图片会保留在这里，可重新通过。' }}</p>
      </div>

      <ul v-else-if="result" class="audit-grid" :aria-busy="Boolean(busy)">
        <li v-for="item in result.records" :key="item.id" class="audit-card">
          <div class="shot">
            <AdminImagePreview :src="item.thumbnailUrl || item.originalUrl" :alt="item.name" @retry="loadPage()" />
            <span class="stamp" :data-state="status">{{ status === '0' ? '待审核' : '不通过' }}</span>
          </div>

          <div class="card-body">
            <h2 class="card-title">{{ item.name }}</h2>
            <p class="card-meta">{{ item.width }} × {{ item.height }} · {{ item.format.toUpperCase() }} · {{ fileSize(item.fileSize) }}</p>
            <p class="card-meta">上传者 <span class="mono">{{ item.uploaderId }}</span> · <UserTime inline :value="item.createdAt" /></p>
            <p v-if="status === '2' && item.auditMessage" class="card-desc is-reason">不通过原因：{{ item.auditMessage }}</p>
            <p v-else-if="item.description" class="card-desc">{{ item.description }}</p>
          </div>

          <div class="card-actions">
            <button class="source-link" type="button" @click="openDetail(item)">查看详情</button>
            <button v-if="status === '0'" class="reject" type="button" :disabled="Boolean(busy)" @click="openReject(item)">不通过</button>
            <button class="approve" type="button" :disabled="Boolean(busy)" @click="openApprove(item)">
              {{ activeId === item.id && busy === 'audit' ? '审核中…' : '通过' }}
            </button>
          </div>
        </li>
      </ul>

      <footer v-if="result" class="pager">
        <p class="pager-count">共 {{ total }} 张</p>
        <div class="pager-controls">
          <PageSizeSelect v-model="pageSize" :disabled="Boolean(busy)" @change="loadPage(1)" />
        </div>
      </footer>
    </template>

    <dialog ref="approveDialog" class="audit-dialog" aria-labelledby="approve-title" @cancel.prevent="closeApprove" @close="approveTarget = null">
      <form v-if="approveTarget" class="audit-form" @submit.prevent="submitApprove">
        <h2 id="approve-title">通过《{{ approveTarget.name }}》？</h2>
        <p class="dialog-meta">通过后图片会立即进入公开图库；审核人记为当前管理员，并清空历史不通过原因。</p>
        <p v-if="approveError" class="form-error" role="alert">{{ approveError }}</p>
        <div class="dialog-actions">
          <button class="ghost" type="button" :disabled="Boolean(busy)" @click="closeApprove">取消</button>
          <button class="confirm" type="submit" :disabled="Boolean(busy)">
            {{ busy === 'audit' ? '提交中…' : '确认通过' }}
          </button>
        </div>
      </form>
    </dialog>

    <dialog ref="rejectDialog" class="audit-dialog" aria-labelledby="reject-title" @cancel.prevent="closeReject" @close="rejectTarget = null">
      <form v-if="rejectTarget" class="audit-form" @submit.prevent="submitReject">
        <h2 id="reject-title">不通过《{{ rejectTarget.name }}》</h2>
        <p class="dialog-meta">审核信息会展示给上传者，请说明不通过的原因。</p>
        <label class="dialog-field">
          <span>审核信息</span>
          <textarea
            ref="rejectInput" v-model="rejectMessage" rows="4" maxlength="1024" required
            placeholder="例如：图片内容不清晰，请重新上传。"
          ></textarea>
        </label>
        <p class="counter">{{ rejectMessage.length }} / 1024</p>
        <p v-if="rejectError" class="form-error" role="alert">{{ rejectError }}</p>
        <div class="dialog-actions">
          <button class="ghost" type="button" :disabled="Boolean(busy)" @click="closeReject">取消</button>
          <button class="danger" type="submit" :disabled="Boolean(busy) || !rejectMessage.trim()">
            {{ busy === 'reject' ? '提交中…' : '确认不通过' }}
          </button>
        </div>
      </form>
    </dialog>

    <dialog ref="detailDialog" class="detail-dialog" aria-labelledby="detail-title" @cancel.prevent="closeDetail" @close="detailTarget = null">
      <div v-if="detailTarget" class="detail-body">
        <header class="detail-head">
          <div>
            <h2 id="detail-title">{{ detailTarget.name }}</h2>
            <p class="detail-meta">{{ detailTarget.width }} × {{ detailTarget.height }} · {{ detailTarget.format.toUpperCase() }} · {{ fileSize(detailTarget.fileSize) }}</p>
          </div>
          <button class="ghost" type="button" @click="closeDetail">关闭</button>
        </header>

        <figure class="detail-shot">
          <img :src="detailTarget.originalUrl ?? detailTarget.thumbnailUrl ?? undefined" :alt="detailTarget.name" />
        </figure>

        <dl class="detail-list">
          <div><dt>原文件名</dt><dd>{{ detailTarget.originalFilename || '—' }}</dd></div>
          <div><dt>图片属性</dt><dd>{{ detailTarget.width }} × {{ detailTarget.height }} · {{ detailTarget.format }} · {{ detailTarget.fileSize }} 字节</dd></div>
          <div><dt>上传用户</dt><dd class="mono">{{ detailTarget.uploaderId }}</dd></div>
          <div><dt>所属空间</dt><dd class="mono">{{ detailTarget.spaceId ?? '不属于任何空间' }}</dd></div>
          <div><dt>审核状态</dt><dd>{{ ['未审核', '通过', '不通过'][detailTarget.auditStatus] ?? '未知状态' }}</dd></div>
          <div><dt>浏览量</dt><dd>{{ detailTarget.viewCount }}</dd></div>
          <div><dt>创建时间</dt><dd><UserTime :value="detailTarget.createdAt" /></dd></div>
          <div><dt>编辑时间</dt><dd><UserTime :value="detailTarget.editTime" /></dd></div>
          <div><dt>更新时间</dt><dd><UserTime :value="detailTarget.updateTime" /></dd></div>
          <div><dt>分类</dt><dd>{{ detailTarget.categories.join(' · ') || '—' }}</dd></div>
          <div><dt>查看限制</dt><dd>{{ detailTarget.vipOnly ? '仅有效 VIP' : '无限制' }}</dd></div>
          <div class="span-2"><dt>说明</dt><dd>{{ detailTarget.description || '—' }}</dd></div>
          <div class="span-2"><dt>标签</dt><dd>{{ detailTarget.tags?.length ? detailTarget.tags.join('、') : '—' }}</dd></div>
        </dl>
      </div>
    </dialog>
  </main>
</template>

<style scoped>
.admin-audit {
  max-width: 1600px;
  margin: 0 auto;
  padding: clamp(24px, 4vw, 56px) clamp(20px, 3vw, 48px) clamp(48px, 7vw, 88px);
  color: var(--ink);
}

.page-meta {
  margin: 0;
  color: var(--muted);
  font-size: 0.86rem;
}

.page-meta strong {
  color: var(--ink);
  font-weight: 650;
}

.ghost {
  min-height: 40px;
  padding: 0 16px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.84rem;
  cursor: pointer;
  transition: border-color 0.16s ease, background 0.16s ease;
}

.ghost:hover:not(:disabled) {
  border-color: var(--ink);
  background: var(--surface);
}

.ghost:disabled,
.card-actions button:disabled,
.danger:disabled {
  cursor: wait;
  opacity: 0.55;
}

.audit-tabs {
  display: inline-flex;
  gap: 4px;
  margin-bottom: 18px;
  padding: 4px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: var(--surface);
}

.audit-tabs button {
  padding: 7px 18px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 0.82rem;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.16s ease, color 0.16s ease;
}

.audit-tabs button:hover:not(:disabled):not(.active) {
  color: var(--ink);
}

.audit-tabs button.active {
  background: var(--ink);
  color: #fff;
}

.audit-tabs button:disabled {
  cursor: wait;
  opacity: 0.55;
}

.alert {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 0 18px;
  padding: 11px 14px;
  border-radius: 10px;
  font-size: 0.85rem;
  line-height: 1.5;
}

.alert.is-error {
  color: var(--danger);
  background: var(--danger-soft);
}

.alert.is-success {
  color: var(--success);
  background: var(--success-soft);
}

.alert-action {
  margin-left: auto;
  padding: 4px 10px;
  border: 1px solid currentColor;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 0.78rem;
  cursor: pointer;
}

/* 每张图片都是独立的审核对象，这里保留卡片边界作为交互单元。 */
.audit-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(272px, 1fr));
  gap: 20px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.audit-card {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
  transition: border-color 0.18s ease, transform 0.18s ease, box-shadow 0.18s ease;
}

.audit-card:hover {
  border-color: var(--line-strong);
  transform: translateY(-2px);
  box-shadow: 0 12px 28px rgb(17 19 24 / 6%);
}

.shot {
  position: relative;
  padding: 10px;
  background: var(--surface-muted);
}

.shot :deep(.image-preview) {
  position: relative;
  border-radius: 10px;
  background: var(--surface-sunken);
}

/* 缩略图固定在组件自带的 4:3 容器内裁切，避免按原始比例撑破卡片。 */
.shot :deep(.image-preview) img {
  position: absolute;
  inset: 0;
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.stamp {
  position: absolute;
  top: 16px;
  left: 16px;
  padding: 4px 9px;
  border-radius: 999px;
  background: var(--warn-soft);
  color: var(--warn);
  font-size: 0.7rem;
  font-weight: 600;
  letter-spacing: 0.02em;
  box-shadow: 0 2px 8px rgb(17 19 24 / 8%);
}

.stamp[data-state='2'] {
  background: var(--danger-soft);
  color: var(--danger);
}

.card-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px 16px 4px;
}

.card-title {
  margin: 0;
  font-size: 0.95rem;
  font-weight: 650;
  letter-spacing: -0.01em;
}

.card-meta {
  margin: 0;
  color: var(--muted);
  font-size: 0.76rem;
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 0.72rem;
}

.card-desc {
  display: -webkit-box;
  overflow: hidden;
  margin: 2px 0 0;
  color: var(--muted);
  font-size: 0.78rem;
  line-height: 1.55;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.card-desc.is-reason {
  color: var(--danger);
}

.card-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  padding: 12px 16px 14px;
}

.source-link {
  margin-right: auto;
  padding: 0 0 1px;
  border: 0;
  border-bottom: 1px solid transparent;
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 0.78rem;
  text-decoration: none;
  cursor: pointer;
  transition: color 0.16s ease, border-color 0.16s ease;
}

.source-link:hover {
  border-bottom-color: var(--line-strong);
  color: var(--ink);
}

.card-actions button {
  min-height: 34px;
  padding: 0 13px;
  border-radius: 6px;
  font: inherit;
  font-size: 0.78rem;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.16s ease, border-color 0.16s ease, color 0.16s ease;
}

.reject {
  border: 1px solid var(--line-strong);
  background: var(--surface);
  color: var(--danger);
}

.reject:hover:not(:disabled) {
  border-color: #e6b3ad;
  background: var(--danger-soft);
}

.approve {
  border: 1px solid var(--ink);
  background: var(--ink);
  color: var(--on-accent);
}

.approve:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--accent);
}

.is-skeleton:hover {
  border-color: var(--line);
  transform: none;
  box-shadow: none;
}

.skeleton-shot {
  aspect-ratio: 4 / 3;
  margin: 10px;
  border-radius: 10px;
  background: var(--surface-sunken);
  animation: pulse 1.4s ease-in-out infinite;
}

.skeleton-line {
  height: 10px;
  margin: 0 16px 10px;
  border-radius: 999px;
  background: var(--surface-muted);
  animation: pulse 1.4s ease-in-out infinite;
}

.skeleton-line.short {
  width: 45%;
  margin-bottom: 16px;
}

.empty {
  display: grid;
  place-items: center;
  gap: 6px;
  padding: clamp(48px, 10vh, 96px) 20px;
  border: 1px dashed var(--line-strong);
  border-radius: 16px;
  color: var(--muted);
  text-align: center;
}

.empty-mark {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 50%;
  background: var(--success-soft);
  color: var(--success);
  font-size: 1.1rem;
}

.empty h2 {
  margin: 8px 0 0;
  color: var(--ink);
  font-size: 1.05rem;
}

.empty p {
  margin: 0;
  font-size: 0.85rem;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-top: 28px;
  color: var(--muted);
  font-size: 0.82rem;
}

.pager-count {
  margin: 0;
}

.pager-controls {
  display: flex;
  align-items: center;
  gap: 10px;
}

.detail-dialog {
  position: fixed;
  inset: 0;
  margin: auto;
  width: min(calc(100% - 32px), 760px);
  max-width: 100%;
  max-height: calc(100% - 48px);
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 20px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 24px 64px rgb(17 19 24 / 22%);
}

.detail-dialog::backdrop {
  background: rgb(17 19 24 / 45%);
  backdrop-filter: blur(2px);
}

.detail-body {
  display: grid;
  gap: 16px;
  max-height: calc(100vh - 48px);
  padding: 20px;
  overflow: auto;
}

.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.detail-head h2 {
  margin: 0;
  font-size: 1.12rem;
  letter-spacing: -0.02em;
}

.detail-meta {
  margin: 6px 0 0;
  color: var(--muted);
  font-size: 0.8rem;
}

.detail-shot {
  display: grid;
  place-items: center;
  margin: 0;
  padding: 12px;
  border-radius: 14px;
  background: var(--surface-sunken);
}

.detail-shot img {
  display: block;
  max-width: 100%;
  max-height: 58vh;
  border-radius: 6px;
  object-fit: contain;
}

.detail-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 20px;
  margin: 0;
}

.detail-list div {
  min-width: 0;
}

.detail-list dt {
  color: var(--muted);
  font-size: 0.72rem;
  letter-spacing: 0.04em;
}

.detail-list dd {
  margin: 4px 0 0;
  font-size: 0.85rem;
  line-height: 1.6;
  word-break: break-word;
}

.detail-list .span-2 {
  grid-column: span 2;
}

.audit-dialog {
  width: min(92vw, 440px);
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 16px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 24px 64px rgb(17 19 24 / 22%);
}

.audit-dialog::backdrop {
  background: rgb(17 19 24 / 45%);
  backdrop-filter: blur(2px);
}

.audit-form {
  display: grid;
  gap: 12px;
  padding: 24px;
}

.audit-form h2 {
  margin: 0;
  font-size: 1.1rem;
  letter-spacing: -0.02em;
}

.dialog-meta {
  margin: 0;
  color: var(--muted);
  font-size: 0.82rem;
  line-height: 1.55;
}

.dialog-field {
  display: grid;
  gap: 7px;
  color: var(--muted);
  font-size: 0.78rem;
  font-weight: 600;
}

.dialog-field textarea {
  width: 100%;
  padding: 11px 13px;
  border: 1px solid var(--line-strong);
  border-radius: 10px;
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.86rem;
  line-height: 1.55;
  resize: vertical;
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}

.dialog-field textarea:focus {
  border-color: var(--accent);
  outline: none;
  box-shadow: 0 0 0 3px #2563eb1f;
}

.counter {
  margin: -6px 0 0;
  color: var(--faint);
  font-size: 0.72rem;
  text-align: right;
}

.form-error {
  margin: 0;
  padding: 9px 12px;
  border-radius: 8px;
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 0.8rem;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 4px;
}

.danger {
  min-height: 40px;
  padding: 0 16px;
  border: 1px solid var(--danger);
  border-radius: var(--control-radius);
  background: var(--danger);
  color: #ffffff;
  font: inherit;
  font-size: 0.84rem;
  font-weight: 600;
  cursor: pointer;
}

.confirm {
  min-height: 40px;
  padding: 0 16px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font: inherit;
  font-size: 0.84rem;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.16s ease, border-color 0.16s ease;
}

.confirm:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--accent);
}

.confirm:disabled {
  cursor: wait;
  opacity: 0.55;
}

@keyframes pulse {
  50% {
    opacity: 0.55;
  }
}

@media (prefers-reduced-motion: reduce) {
  .audit-card,
  .skeleton-shot,
  .skeleton-line {
    transition: none;
    animation: none;
  }
}
</style>
