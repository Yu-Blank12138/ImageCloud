<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { getActiveSession } from '../auth/session'
import { validateImageFile } from '../images/imageUpload'
import PageHeader from '../components/PageHeader.vue'
import AiMaskEditor from '../components/AiMaskEditor.vue'
import {
  cancelAiTask,
  fetchAiQuota,
  fetchAiTask,
  prepareAiImage,
  submitAiEdit,
  type AiEditFeature,
  type AiEditQuota,
  type AiEditTask,
} from '../ai/api'

const FEATURES: Array<{ id: AiEditFeature; label: string; motto: string; desc: string }> = [
  { id: 'EXPAND', label: 'AI 扩图', motto: 'EXPAND', desc: '扩展画布，智能补齐画面' },
  { id: 'MATTING', label: '智能抠图', motto: 'MATTING', desc: '主体分离，透明底输出' },
  { id: 'INPAINT', label: '局部消除', motto: 'ERASE', desc: '涂抹去除水印与杂物' },
]

const session = getActiveSession()
const quota = ref<AiEditQuota | null>(null)
const quotaError = ref('')
const feature = ref<AiEditFeature>('EXPAND')
const source = ref<{ file: File; url: string; width: number; height: number } | null>(null)
const preparing = ref(false)
const submitting = ref(false)
const canceling = ref(false)
const error = ref('')
const prompt = ref('')
const expandDirection = ref<'ALL' | 'HORIZONTAL' | 'VERTICAL'>('ALL')
const expandScale = ref(1.25)
const brush = ref(1)
const task = ref<AiEditTask | null>(null)
const view = ref<'source' | 'result'>('source')
const maskEditor = ref<InstanceType<typeof AiMaskEditor> | null>(null)
let pollTimer: number | undefined
// 每次停止轮询自增，用于丢弃已经发出的请求返回结果，避免离开页面后继续写状态。
let pollGeneration = 0
let objectUrl: string | undefined

const available = computed(() => quota.value?.available === true)
const processing = computed(() => task.value?.status === 'PENDING' || task.value?.status === 'RUNNING')
const succeeded = computed(() => task.value?.status === 'SUCCEEDED' && !!task.value.resultUrl)
const featureCost = computed(() => quota.value?.features.find(item => item.feature === feature.value))
const currentFeature = computed(() => FEATURES.find(item => item.id === feature.value) ?? FEATURES[0]!)

/** 统一提取错误提示。 */
function messageOf(failure: unknown) {
  return failure instanceof Error ? failure.message : '操作失败，请重试。'
}

/** 拉取当月额度，失败只影响额度条展示。 */
async function loadQuota() {
  if (!session) return
  try {
    quota.value = await fetchAiQuota(session.accessToken)
    quotaError.value = ''
  } catch (failure) {
    quotaError.value = messageOf(failure)
  }
}

void loadQuota()

/** 选择本地图片并压缩到模型可接受的分辨率，全程不上传。 */
async function selectFile(event: Event) {
  if (processing.value || submitting.value) return
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  try {
    validateImageFile(file)
  } catch (failure) {
    error.value = messageOf(failure)
    return
  }
  preparing.value = true
  error.value = ''
  try {
    const prepared = await prepareAiImage(file)
    releaseSource()
    source.value = prepared
    objectUrl = prepared.url
    task.value = null
    view.value = 'source'
  } catch (failure) {
    error.value = messageOf(failure)
  } finally {
    preparing.value = false
  }
}

/** 释放本地预览地址。 */
function releaseSource() {
  if (objectUrl) {
    URL.revokeObjectURL(objectUrl)
    objectUrl = undefined
  }
  source.value = null
}

/** 切换功能，清空上一次结果与涂抹。 */
function chooseFeature(next: AiEditFeature) {
  if (processing.value || submitting.value) return
  feature.value = next
  task.value = null
  view.value = 'source'
  error.value = ''
  if (next !== 'INPAINT') maskEditor.value?.clear()
}

/** 提交任务并开始轮询。 */
async function generate() {
  if (!session || !source.value || !available.value || processing.value || submitting.value) return
  error.value = ''
  submitting.value = true
  try {
    const mask = feature.value === 'INPAINT' ? await maskEditor.value?.exportMask() ?? null : null
    if (feature.value === 'INPAINT' && !mask) {
      error.value = '请先在图片上涂抹需要消除的区域。'
      return
    }
    const created = await submitAiEdit({
      token: session.accessToken,
      feature: feature.value,
      file: source.value.file,
      mask,
      prompt: prompt.value.trim() || undefined,
      expandDirection: feature.value === 'EXPAND' ? expandDirection.value : undefined,
      expandScale: feature.value === 'EXPAND' ? expandScale.value : undefined,
    })
    task.value = created
    view.value = 'source'
    subscribe(created.id)
    void loadQuota()
  } catch (failure) {
    error.value = messageOf(failure)
  } finally {
    submitting.value = false
  }
}

/** 轮询任务状态，进入终态后停止；单次失败只提示，不影响下一轮。 */
function subscribe(id: string) {
  if (!session) return
  stopPolling()
  const token = session.accessToken
  const generation = pollGeneration
  const tick = async () => {
    pollTimer = undefined
    if (generation !== pollGeneration) return
    try {
      const next = await fetchAiTask(token, id)
      if (generation !== pollGeneration) return
      task.value = next
      if (next.status === 'SUCCEEDED') {
        view.value = 'result'
        void loadQuota()
        return
      }
      if (next.status === 'FAILED' || next.status === 'CANCELED') {
        void loadQuota()
        return
      }
    } catch (failure) {
      if (generation !== pollGeneration) return
      error.value = messageOf(failure)
    }
    if (generation !== pollGeneration) return
    pollTimer = window.setTimeout(tick, 1500)
  }
  void tick()
}

/** 停止轮询并让已发出的请求结果失效。 */
function stopPolling() {
  pollGeneration += 1
  if (pollTimer !== undefined) {
    window.clearTimeout(pollTimer)
    pollTimer = undefined
  }
}

/** 取消进行中的任务。 */
async function cancel() {
  if (!session || !task.value || canceling.value) return
  canceling.value = true
  try {
    await cancelAiTask(session.accessToken, task.value.id)
    stopPolling()
    task.value = { ...task.value, status: 'CANCELED' }
    void loadQuota()
  } catch (failure) {
    error.value = messageOf(failure)
  } finally {
    canceling.value = false
  }
}

/** 重新开始，保留当前图片但清空任务与涂抹。 */
function restart() {
  if (processing.value) return
  task.value = null
  view.value = 'source'
  error.value = ''
  maskEditor.value?.clear()
}

/** 更换图片，释放全部本地对象。 */
function reset() {
  if (processing.value || submitting.value) return
  stopPolling()
  task.value = null
  error.value = ''
  prompt.value = ''
  view.value = 'source'
  releaseSource()
}

onBeforeUnmount(() => {
  stopPolling()
  releaseSource()
})
</script>

<template>
  <main class="ai-page">
    <PageHeader
      title="AI 改图" kicker="AI STUDIO" section="发现" watermark="改"
      description="上传一张图片，选择功能生成新版本。结果仅临时保留，确认满意后自行下载。"
    />

    <section class="quota-strip" :class="{ 'is-locked': !available }" aria-live="polite">
      <template v-if="quota">
        <span class="quota-mark" aria-hidden="true">{{ available ? 'AI' : '锁' }}</span>
        <div class="quota-body">
          <strong v-if="available">
            本月剩余 {{ quota.remainingPoints }} 点
            <template v-if="quota.remainingPoints >= 0"> · 已用 {{ quota.usedPoints }} / {{ quota.monthlyPoints }} 点</template>
            <template v-else> · 管理员不限次数</template>
          </strong>
          <strong v-else>AI 改图仅对 VIP 会员与管理员开放</strong>
          <span v-if="featureCost">
            {{ currentFeature.label }}单次消耗 {{ featureCost.points }} 点
            <template v-if="featureCost.remainingTimes >= 0">，还可生成 {{ featureCost.remainingTimes }} 次</template>
          </span>
        </div>
      </template>
      <span v-else-if="quotaError" class="quota-loading">{{ quotaError }}</span>
      <span v-else class="quota-loading">正在读取额度…</span>
    </section>

    <div class="studio">
      <section class="panel stage">
        <div class="panel-head">
          <span class="panel-index">01</span>
          <h2 class="panel-title">{{ view === 'result' && succeeded ? '生成结果' : '源图片' }}</h2>
          <span class="panel-state">
            {{ processing ? '生成中' : succeeded ? '已完成' : source ? '已就绪' : '待选择' }}
          </span>
        </div>

        <div class="frame" :class="{ 'is-empty': !source }">
          <template v-if="source">
            <template v-if="view === 'result' && succeeded">
              <img class="result-image" :src="task!.resultUrl" alt="AI 生成结果">
            </template>
            <template v-else>
              <AiMaskEditor
                v-if="feature === 'INPAINT' && !processing && !succeeded"
                ref="maskEditor" :src="source.url" :brush="brush"
              />
              <img v-else class="source-image" :src="source.url" alt="待处理图片">
            </template>
          </template>
          <div v-else-if="preparing" class="frame-state">
            <span class="spinner" aria-hidden="true"></span>
            <span>正在处理图片…</span>
          </div>
          <div v-else class="frame-empty">
            <span class="frame-glyph" aria-hidden="true">＋</span>
            <p>还没有选择图片</p>
            <small>支持 JPG、PNG、WebP、BMP、TIFF，尺寸或体积超出模型限制时自动优化</small>
          </div>
        </div>

        <div class="stage-actions">
          <label class="pick" :class="{ 'is-busy': !!processing || preparing }">
            {{ source ? '更换图片' : '选择图片' }}
            <input
              type="file" accept=".jpg,.jpeg,.png,.webp,.bmp"
              :disabled="!!processing || preparing || submitting" @change="selectFile"
            >
          </label>
          <button
            v-if="succeeded" type="button" class="ghost"
            @click="view = view === 'result' ? 'source' : 'result'"
          >
            {{ view === 'result' ? '查看原图' : '查看结果' }}
          </button>
          <button v-if="source" type="button" class="ghost" :disabled="!!processing" @click="reset">清空</button>
        </div>

        <p v-if="feature === 'INPAINT' && source && !succeeded" class="fineprint">
          在图片上拖动鼠标涂抹需要消除的区域，白色区域会交给模型重绘。
        </p>
        <p v-else class="fineprint">图片仅在临时目录保留 24 小时，不会进入图库，也不占用空间容量。</p>
      </section>

      <aside class="panel controls">
        <div class="panel-head">
          <span class="panel-index">02</span>
          <h2 class="panel-title">功能与参数</h2>
          <span class="panel-state">{{ currentFeature.motto }}</span>
        </div>

        <div class="feature-grid" role="radiogroup" aria-label="选择 AI 功能">
          <button
            v-for="item in FEATURES" :key="item.id" type="button" class="feature-card"
            :class="{ 'is-active': feature === item.id }" role="radio"
            :aria-checked="feature === item.id" :disabled="!!processing" @click="chooseFeature(item.id)"
          >
            <span class="feature-motto">{{ item.motto }}</span>
            <strong>{{ item.label }}</strong>
            <small>{{ item.desc }}</small>
          </button>
        </div>

        <div v-if="feature === 'EXPAND'" class="field-group">
          <p class="field-label">扩展方向</p>
          <div class="segmented">
            <button
              type="button" :class="{ 'is-active': expandDirection === 'ALL' }"
              :disabled="!!processing" @click="expandDirection = 'ALL'"
            >四周</button>
            <button
              type="button" :class="{ 'is-active': expandDirection === 'HORIZONTAL' }"
              :disabled="!!processing" @click="expandDirection = 'HORIZONTAL'"
            >左右</button>
            <button
              type="button" :class="{ 'is-active': expandDirection === 'VERTICAL' }"
              :disabled="!!processing" @click="expandDirection = 'VERTICAL'"
            >上下</button>
          </div>
          <label class="range-row">
            <span>扩展比例</span>
            <input v-model.number="expandScale" type="range" min="1.05" max="2" step="0.05" :disabled="!!processing">
            <em>{{ expandScale.toFixed(2) }}×</em>
          </label>
        </div>

        <div v-if="feature === 'INPAINT'" class="field-group">
          <label class="range-row">
            <span>笔刷大小</span>
            <input v-model.number="brush" type="range" min="0.5" max="3" step="0.1" :disabled="!!processing">
            <em>{{ brush.toFixed(1) }}×</em>
          </label>
          <div class="inline-actions">
            <button type="button" class="ghost" :disabled="!!processing" @click="maskEditor?.clear()">清空涂抹</button>
          </div>
        </div>

        <label v-if="feature !== 'MATTING'" class="prompt-field">
          <span class="field-label">{{ feature === 'INPAINT' ? '消除说明（可选）' : '补全描述（可选）' }}</span>
          <textarea
            v-model="prompt" rows="3" maxlength="800" :disabled="!!processing"
            :placeholder="feature === 'INPAINT' ? '例如：移除水印，用周围背景自然填补' : '例如：延续原图的雪山与暮色'"
          ></textarea>
        </label>

        <p v-if="!available" class="notice" role="status">
          AI 改图仅对有效 VIP 会员与管理员开放，升级后即可使用。
        </p>
        <p v-if="error" class="notice error" role="alert">{{ error }}</p>
        <p v-else-if="processing" class="notice" role="status">
          {{ task?.status === 'PENDING' ? '任务排队中，请稍候…' : '正在生成，通常需要 5 到 20 秒…' }}
        </p>
        <p v-else-if="task?.status === 'FAILED'" class="notice error" role="alert">
          {{ task.errorMessage || '生成失败，请重试。' }}
        </p>
        <p v-else-if="task?.status === 'CANCELED'" class="notice" role="status">任务已取消，本次不消耗点数。</p>

        <div class="control-actions">
          <button
            v-if="!processing" type="button" class="primary"
            :disabled="!source || !available || submitting || preparing" @click="generate"
          >
            {{ submitting ? '提交中…' : succeeded ? '再生成一张' : '开始生成' }}
          </button>
          <button v-else type="button" class="ghost" :disabled="canceling" @click="cancel">
            {{ canceling ? '取消中…' : '取消任务' }}
          </button>
          <a v-if="succeeded" class="primary" :href="task!.resultUrl" target="_blank" rel="noopener" download>
            下载结果图
          </a>
          <button v-if="succeeded" type="button" class="ghost" @click="restart">调整参数</button>
        </div>
      </aside>
    </div>
  </main>
</template>

<style scoped>
.ai-page {
  position: relative;
  max-width: 1280px;
  margin: 0 auto;
  padding: clamp(20px, 3vw, 44px);
}

.ai-page::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 340px;
  background: radial-gradient(64% 100% at 18% 0%, rgb(37 99 235 / 7%), transparent 72%);
  pointer-events: none;
}

.ai-page > * {
  position: relative;
}

.quota-strip {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 16px;
  padding: 14px 18px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: linear-gradient(118deg, #ffffff 0%, #f6f8fc 100%);
  box-shadow: 0 12px 30px rgb(17 19 24 / 5%);
}

.quota-strip.is-locked {
  border-style: dashed;
  background: var(--surface-muted);
}

.quota-mark {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  flex: 0 0 38px;
  border-radius: 10px;
  background: var(--accent);
  color: var(--on-accent);
  font-family: var(--font-display);
  font-size: 1rem;
}

.quota-strip.is-locked .quota-mark {
  background: var(--surface-sunken);
  color: var(--muted);
}

.quota-body {
  display: grid;
  gap: 2px;
}

.quota-body strong {
  font-size: 0.95rem;
}

.quota-body span,
.quota-loading {
  color: var(--muted);
  font-size: 0.82rem;
}

.studio {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(300px, 0.65fr);
  gap: 16px;
  align-items: start;
}

.panel {
  border: 1px solid var(--line);
  border-radius: 16px;
  background: var(--surface);
  box-shadow: 0 16px 38px rgb(17 19 24 / 6%);
  padding: 18px;
}

.panel-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 14px;
}

.panel-index {
  color: var(--accent);
  font-family: var(--font-display);
  font-size: 0.8rem;
  letter-spacing: 0.08em;
}

.panel-title {
  margin: 0;
  font-family: var(--font-display);
  font-size: 1.15rem;
  font-weight: 600;
}

.panel-state {
  margin-left: auto;
  color: var(--faint);
  font-size: 0.76rem;
  letter-spacing: 0.04em;
}

.frame {
  display: grid;
  place-items: center;
  min-height: 320px;
  border-radius: 12px;
  background: var(--surface-sunken);
  overflow: hidden;
}

.frame.is-empty {
  border: 1px dashed var(--line-strong);
  background: var(--surface-muted);
}

.frame-empty {
  display: grid;
  place-items: center;
  gap: 6px;
  padding: 48px 24px;
  text-align: center;
  color: var(--muted);
}

.frame-glyph {
  display: grid;
  place-items: center;
  width: 46px;
  height: 46px;
  border-radius: 50%;
  border: 1px solid var(--line-strong);
  font-size: 1.3rem;
}

.frame-empty p {
  margin: 0;
  color: var(--ink-soft);
  font-weight: 600;
}

.frame-empty small {
  color: var(--faint);
}

.frame-state {
  display: grid;
  place-items: center;
  gap: 10px;
  padding: 60px 24px;
  color: var(--muted);
}

.spinner {
  width: 26px;
  height: 26px;
  border: 2px solid var(--line-strong);
  border-top-color: var(--accent);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.source-image,
.result-image {
  display: block;
  max-width: 100%;
  max-height: 62vh;
  object-fit: contain;
}

.stage-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 14px;
}

.pick,
.primary,
.ghost {
  display: inline-grid;
  place-items: center;
  padding: 9px 16px;
  border-radius: var(--control-radius);
  font-size: 0.86rem;
  font-weight: 600;
  text-decoration: none;
  cursor: pointer;
  transition: background 0.16s ease, border-color 0.16s ease, color 0.16s ease;
}

.pick,
.primary {
  border: 1px solid var(--ink);
  background: var(--ink);
  color: var(--on-accent);
}

.pick:hover,
.primary:hover {
  background: #000;
}

.primary:disabled,
.pick.is-busy {
  opacity: 0.45;
  cursor: not-allowed;
}

.ghost {
  border: 1px solid var(--line-strong);
  background: var(--surface);
  color: var(--ink-soft);
}

.ghost:hover {
  border-color: var(--ink-soft);
}

.ghost:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.pick input {
  display: none;
}

.fineprint {
  margin: 10px 0 0;
  color: var(--faint);
  font-size: 0.76rem;
}

.feature-grid {
  display: grid;
  gap: 8px;
  margin-bottom: 16px;
}

.feature-card {
  display: grid;
  gap: 2px;
  padding: 11px 13px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface);
  text-align: left;
  cursor: pointer;
  transition: border-color 0.16s ease, background 0.16s ease;
}

.feature-card:hover {
  border-color: var(--line-strong);
}

.feature-card.is-active {
  border-color: var(--accent);
  background: var(--accent-soft);
}

.feature-card:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.feature-motto {
  color: var(--faint);
  font-size: 0.66rem;
  letter-spacing: 0.12em;
}

.feature-card strong {
  font-size: 0.92rem;
}

.feature-card small {
  color: var(--muted);
  font-size: 0.76rem;
}

.field-group {
  display: grid;
  gap: 10px;
  margin-bottom: 14px;
}

.field-label {
  color: var(--ink-soft);
  font-size: 0.8rem;
  font-weight: 600;
}

.segmented {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
}

.segmented button {
  padding: 7px 0;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--surface);
  color: var(--ink-soft);
  font-size: 0.82rem;
  cursor: pointer;
}

.segmented button.is-active {
  border-color: var(--accent);
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}

.range-row {
  display: grid;
  grid-template-columns: auto 1fr auto;
  align-items: center;
  gap: 10px;
  color: var(--ink-soft);
  font-size: 0.8rem;
}

.range-row input {
  width: 100%;
  accent-color: var(--accent);
}

.range-row em {
  color: var(--accent);
  font-style: normal;
  font-weight: 600;
}

.inline-actions {
  display: flex;
  gap: 8px;
}

.prompt-field {
  display: grid;
  gap: 6px;
  margin-bottom: 14px;
}

.prompt-field textarea {
  width: 100%;
  padding: 9px 11px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 0.84rem;
  resize: vertical;
}

.prompt-field textarea:focus {
  outline: none;
  border-color: var(--accent);
}

.notice {
  margin: 0 0 12px;
  padding: 9px 12px;
  border-radius: 9px;
  background: var(--surface-muted);
  color: var(--muted);
  font-size: 0.8rem;
}

.notice.error {
  background: var(--danger-soft);
  color: var(--danger);
}

.control-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

@media (max-width: 960px) {
  .studio {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
