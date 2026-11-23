<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { useRouter } from 'vue-router'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import { importUnsplashImages, type ImportProgress } from '../admin/import'

const emit = defineEmits<{ imported: [] }>()
const router = useRouter()
const dialog = ref<HTMLDialogElement | null>(null)
const query = ref('')
const count = ref(30)
const running = ref(false)
const progress = ref<ImportProgress | null>(null)
const result = ref<ImportProgress | null>(null)
const error = ref('')
let controller: AbortController | undefined

/** 打开弹窗并重置上一次的进度与结果。 */
function open() {
  query.value = ''
  count.value = 30
  running.value = false
  progress.value = null
  result.value = null
  error.value = ''
  if (!dialog.value?.open) dialog.value?.showModal()
}

/** 提交导入任务并读取流式进度，连接关闭时中断任务。 */
async function start() {
  if (running.value) return
  error.value = ''
  result.value = null
  const keyword = query.value.trim()
  if (!keyword) {
    error.value = '请输入查询关键词。'
    return
  }
  const session = getActiveSession()
  if (!session) {
    await router.replace({ name: 'login' })
    return
  }
  if (session.user.platformRole !== 'ADMIN') {
    error.value = '当前账号没有图片管理权限。'
    return
  }
  const request = new AbortController()
  controller = request
  running.value = true
  progress.value = {
    phase: 'SEARCH', percent: 0, processed: 0, total: 0, succeeded: 0, failed: 0,
    message: '正在启动导入任务…', failures: null,
  }
  try {
    await importUnsplashImages(keyword, count.value, session.accessToken, {
      onProgress: value => { progress.value = value },
      onDone: value => {
        result.value = value
        progress.value = value
        // 完成事件到达后立即通知列表刷新，用户保留结果面板查看失败明细。
        emit('imported')
      },
    }, request.signal)
  } catch (failure) {
    if (request.signal.aborted) return
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(session.accessToken)) await router.replace({ name: 'login' })
      return
    }
    error.value = failure instanceof Error ? failure.message : '导入失败，请稍后重试。'
  } finally {
    if (controller === request) controller = undefined
    running.value = false
  }
}

/** 关闭弹窗；任务仍在执行时先取消连接，避免后台继续抓取。 */
function close() {
  if (running.value) {
    controller?.abort()
    running.value = false
  }
  dialog.value?.close()
}

onBeforeUnmount(() => {
  controller?.abort()
  dialog.value?.close()
})

defineExpose({ open })
</script>

<template>
  <dialog ref="dialog" class="import-dialog" aria-labelledby="import-title" @cancel.prevent="close">
    <section class="import-body">
      <header class="import-head">
        <div>
          <h2 id="import-title">批量导入 Unsplash 图片</h2>
          <p class="import-hint">按关键词抓取免费图片，导入后自动通过审核并刷新列表。</p>
        </div>
        <button type="button" class="link-button" :disabled="running" @click="close">关闭</button>
      </header>

      <form class="import-form" @submit.prevent="start">
        <label class="field">
          <span>查询关键词</span>
          <input v-model="query" maxlength="64" placeholder="例如 nature、architecture" :disabled="running" />
        </label>
        <label class="field narrow">
          <span>导入数量</span>
          <select v-model.number="count" :disabled="running">
            <option :value="20">20 张</option>
            <option :value="40">40 张</option>
            <option :value="60">60 张</option>
          </select>
        </label>
        <button type="submit" class="primary compact" :disabled="running">
          {{ running ? '导入中…' : '开始导入' }}
        </button>
      </form>

      <p v-if="error" class="alert is-error" role="alert">{{ error }}</p>

      <section v-if="progress" class="progress-panel" aria-live="polite">
        <div class="progress-meta">
          <span>{{ progress.message || '正在处理…' }}</span>
          <strong>{{ progress.percent }}%</strong>
        </div>
        <div class="progress-track" role="progressbar" :aria-valuenow="progress.percent"
          aria-valuemin="0" aria-valuemax="100">
          <div class="progress-fill" :class="{ done: result }" :style="{ width: progress.percent + '%' }"></div>
        </div>
        <p class="progress-count">
          成功 {{ progress.succeeded }} 张 · 失败 {{ progress.failed }} 张
          <template v-if="progress.total"> · 共 {{ progress.total }} 张</template>
        </p>
      </section>

      <details v-if="result?.failures?.length" class="failure-list">
        <summary>查看失败明细（{{ result.failures.length }}）</summary>
        <ul>
          <li v-for="failure in result.failures" :key="failure.index">
            <span>#{{ failure.index }} {{ failure.name || '未命名图片' }}</span>
            <span class="failure-reason">{{ failure.reason }}</span>
          </li>
        </ul>
      </details>

      <footer class="import-actions">
        <button v-if="result" type="button" class="primary compact" @click="close">完成</button>
        <button v-else type="button" class="ghost" :disabled="running" @click="close">取消</button>
      </footer>
    </section>
  </dialog>
</template>

<style scoped>
.import-dialog {
  width: min(560px, calc(100vw - 32px));
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 24px 60px rgba(17, 19, 24, .18);
}

.import-dialog::backdrop {
  background: rgba(17, 19, 24, .42);
  backdrop-filter: blur(2px);
}

.import-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 24px;
}

.import-head {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  align-items: flex-start;
}

.import-head h2 {
  margin: 0 0 6px;
  font-family: var(--font-display);
  font-size: 22px;
  font-weight: 600;
}

.import-hint {
  margin: 0;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.6;
}

.import-form {
  display: flex;
  gap: 12px;
  align-items: flex-end;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  flex: 1;
  font-size: 13px;
  color: var(--ink-soft);
}

.field.narrow {
  flex: 0 0 108px;
}

.field input,
.field select {
  height: 36px;
  padding: 0 10px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink);
  font: inherit;
}

.field input:focus,
.field select:focus {
  outline: 2px solid var(--accent-soft);
  border-color: var(--accent);
}

.progress-panel {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-muted);
}

.progress-meta {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  font-size: 13px;
  color: var(--ink-soft);
}

.progress-meta strong {
  font-variant-numeric: tabular-nums;
}

.progress-track {
  height: 8px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}

.progress-fill {
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width .25s ease;
}

.progress-fill.done {
  background: var(--success);
}

.progress-count {
  margin: 0;
  color: var(--muted);
  font-size: 12px;
}

.failure-list {
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 10px 14px;
  font-size: 13px;
}

.failure-list summary {
  cursor: pointer;
  color: var(--ink-soft);
}

.failure-list ul {
  margin: 10px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 180px;
  overflow: auto;
}

.failure-list li {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  color: var(--muted);
}

.failure-reason {
  color: var(--danger);
  text-align: right;
}

.import-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.primary,
.ghost {
  height: 36px;
  padding: 0 14px;
  border-radius: var(--control-radius);
  font: inherit;
  cursor: pointer;
}

.primary {
  border: 1px solid var(--ink);
  background: var(--ink);
  color: var(--on-accent);
}

.primary:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--accent);
}

.ghost {
  border: 1px solid var(--line-strong);
  background: transparent;
  color: var(--ink);
}

.ghost:hover:not(:disabled) {
  border-color: var(--ink);
}

.primary:disabled,
.ghost:disabled {
  opacity: .55;
  cursor: not-allowed;
}

.alert.is-error {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--danger);
  border-radius: 8px;
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 13px;
}

.link-button {
  border: none;
  background: none;
  padding: 0;
  color: var(--muted);
  font: inherit;
  cursor: pointer;
}

.link-button:hover:not(:disabled) {
  color: var(--ink);
}

@media (max-width: 560px) {
  .import-form {
    flex-wrap: wrap;
  }

  .field.narrow {
    flex: 1;
  }
}
</style>
