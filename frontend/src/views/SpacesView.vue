<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import PageHeader from '../components/PageHeader.vue'
import { getActiveSession } from '../auth/session'
import { createSpace, fetchSpaces, type Space } from '../spaces/api'
import { formatBytes, isNearLimit, isUnlimited, usagePercent } from '../spaces/format'

const router = useRouter()
const spaces = ref<Space[]>([])
const loading = ref(true)
const error = ref('')
const notice = ref('')
const dialogOpen = ref(false)
const newName = ref('')
const submitting = ref(false)
let controller: AbortController | null = null

const personal = computed(() => spaces.value.find((space) => space.spaceType === 'PERSONAL') ?? null)
const teams = computed(() => spaces.value.filter((space) => space.spaceType === 'TEAM'))

function token() {
  return getActiveSession()?.accessToken ?? ''
}

/** 拉取当前用户可访问的空间列表。 */
async function load() {
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  try {
    spaces.value = await fetchSpaces(token(), controller.signal)
  } catch (cause) {
    if ((cause as Error).name !== 'AbortError') error.value = (cause as Error).message
  } finally {
    loading.value = false
  }
}

/** 打开创建团队空间弹窗。 */
function openCreate() {
  newName.value = ''
  dialogOpen.value = true
}

/** 提交创建团队空间请求。 */
async function submitCreate() {
  const name = newName.value.trim()
  if (!name) {
    notice.value = '请填写空间名称。'
    return
  }
  submitting.value = true
  notice.value = ''
  try {
    const created = await createSpace(name, token())
    dialogOpen.value = false
    router.push({ name: 'space-detail', params: { id: created.id } })
  } catch (cause) {
    notice.value = (cause as Error).message
  } finally {
    submitting.value = false
  }
}

/** 进入空间详情页。 */
function openSpace(space: Space) {
  router.push({ name: 'space-detail', params: { id: space.id } })
}

/** 进入上传页，并把目标空间带给上传上下文。 */
function uploadToSpace(space: Space) {
  router.push({ name: 'image-upload', query: { spaceId: space.id } })
}

onMounted(load)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="spaces-view">
    <PageHeader title="我的空间" kicker="SPACES" section="空间"
                description="个人空间随账号自动创建；团队空间由所有者邀请成员共同管理，容量按身份配额分配。">
      <template #actions>
        <button type="button" class="primary" @click="openCreate">创建团队空间</button>
      </template>
    </PageHeader>

    <p v-if="notice" class="notice">{{ notice }}</p>
    <p v-if="error" class="notice error">{{ error }}</p>
    <p v-if="loading" class="hint">正在加载空间…</p>

    <template v-else>
      <article v-if="personal" class="space-card personal" @click="openSpace(personal)">
        <div class="card-head">
          <div>
            <p class="kicker">PERSONAL · 个人空间</p>
            <h2>{{ personal.name }}</h2>
            <p class="meta">{{ personal.myRole === 'OWNER' ? '所有者' : personal.myRole }} ·
              {{ personal.imageCount }} 张图片</p>
          </div>
          <button type="button" class="ghost" @click.stop="uploadToSpace(personal)">上传图片</button>
        </div>
        <div class="usage">
          <div class="usage-track">
            <span class="usage-fill"
                  :class="{ warn: isNearLimit(personal.usedBytes, personal.capacityLimitBytes) }"
                  :style="{ width: `${usagePercent(personal.usedBytes, personal.capacityLimitBytes)}%` }" />
          </div>
          <p class="usage-text">
            已用 {{ formatBytes(personal.usedBytes) }} /
            {{ isUnlimited(personal.capacityLimitBytes) ? '不限' : formatBytes(personal.capacityLimitBytes) }}
            <span v-if="isNearLimit(personal.usedBytes, personal.capacityLimitBytes)" class="warn-text">剩余不足 20 MB</span>
          </p>
        </div>
      </article>

      <div class="section-head">
        <h3>团队空间</h3>
        <span>{{ teams.length }} 个</span>
      </div>

      <p v-if="!teams.length" class="empty">还没有团队空间，创建后可邀请成员共同管理图片。</p>

      <div v-else class="grid">
        <article v-for="space in teams" :key="space.id" class="space-card" @click="openSpace(space)">
          <div class="card-head">
            <div>
              <p class="kicker">TEAM · {{ space.myRole }}</p>
              <h2>{{ space.name }}</h2>
              <p class="meta">{{ space.memberCount }} 位成员 · {{ space.imageCount }} 张图片</p>
            </div>
          </div>
          <div class="usage">
            <div class="usage-track">
              <span class="usage-fill"
                    :class="{ warn: isNearLimit(space.usedBytes, space.capacityLimitBytes) }"
                    :style="{ width: `${usagePercent(space.usedBytes, space.capacityLimitBytes)}%` }" />
            </div>
            <p class="usage-text">
              已用 {{ formatBytes(space.usedBytes) }} /
              {{ isUnlimited(space.capacityLimitBytes) ? '不限' : formatBytes(space.capacityLimitBytes) }}
            </p>
          </div>
        </article>
      </div>
    </template>

    <div v-if="dialogOpen" class="overlay" @click.self="dialogOpen = false">
      <div class="dialog" role="dialog" aria-modal="true" aria-label="创建团队空间">
        <h2>创建团队空间</h2>
        <p class="dialog-hint">团队空间的数量上限由你的账号身份决定。</p>
        <label class="field">
          <span>空间名称</span>
          <input v-model="newName" maxlength="32" placeholder="例如：设计素材库" @keyup.enter="submitCreate" />
        </label>
        <div class="dialog-actions">
          <button type="button" class="ghost" :disabled="submitting" @click="dialogOpen = false">取消</button>
          <button type="button" class="primary" :disabled="submitting" @click="submitCreate">
            {{ submitting ? '创建中…' : '创建' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.spaces-view {
  max-width: 1080px;
  margin: 0 auto;
  padding: clamp(24px, 3vw, 44px);
}

.notice {
  margin: 0 0 16px;
  padding: 10px 14px;
  border-radius: var(--control-radius);
  background: var(--accent-soft);
  color: var(--ink-soft);
  font-size: 0.82rem;
}

.notice.error {
  background: var(--danger-soft);
  color: var(--danger);
}

.hint,
.empty {
  color: var(--muted);
  font-size: 0.85rem;
}

.space-card {
  padding: clamp(18px, 2vw, 26px);
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--surface);
  cursor: pointer;
  transition: border-color 0.2s ease, transform 0.2s ease;
}

.space-card:hover {
  border-color: var(--line-strong);
  transform: translateY(-2px);
}

.space-card.personal {
  margin-bottom: 32px;
  border-color: var(--ink);
  background: linear-gradient(120deg, var(--surface) 0%, var(--surface-muted) 100%);
}

.card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.kicker {
  margin: 0 0 6px;
  color: var(--faint);
  font-size: 0.64rem;
  letter-spacing: 0.2em;
}

h2 {
  margin: 0;
  font-family: var(--font-display);
  font-size: clamp(1.2rem, 2vw, 1.55rem);
  font-weight: 600;
}

.meta {
  margin: 6px 0 0;
  color: var(--muted);
  font-size: 0.78rem;
}

.usage {
  margin-top: 20px;
}

.usage-track {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}

.usage-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width 0.3s ease;
}

.usage-fill.warn {
  background: var(--warn);
}

.usage-text {
  margin: 8px 0 0;
  color: var(--muted);
  font-size: 0.75rem;
}

.warn-text {
  margin-left: 8px;
  color: var(--warn);
}

.section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 14px;
}

.section-head h3 {
  margin: 0;
  font-size: 0.95rem;
  font-weight: 600;
}

.section-head span {
  color: var(--faint);
  font-size: 0.75rem;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 320px), 1fr));
  gap: 16px;
}

button {
  font: inherit;
}

.primary {
  padding: 8px 18px;
  border: 0;
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.8rem;
  cursor: pointer;
}

.primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.ghost {
  padding: 7px 14px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: transparent;
  color: var(--ink-soft);
  font-size: 0.78rem;
  cursor: pointer;
}

.overlay {
  position: fixed;
  inset: 0;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgb(17 19 24 / 45%);
  z-index: 40;
}

.dialog {
  width: min(420px, 100%);
  padding: 24px;
  border-radius: 12px;
  background: var(--surface);
}

.dialog h2 {
  margin: 0 0 6px;
}

.dialog-hint {
  margin: 0 0 18px;
  color: var(--muted);
  font-size: 0.8rem;
}

.field {
  display: block;
  margin-bottom: 20px;
}

.field span {
  display: block;
  margin-bottom: 6px;
  color: var(--muted);
  font-size: 0.75rem;
}

.field input {
  width: 100%;
  padding: 9px 12px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  font: inherit;
  font-size: 0.85rem;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
