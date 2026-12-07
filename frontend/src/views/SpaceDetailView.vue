<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import PageHeader from '../components/PageHeader.vue'
import { getActiveSession } from '../auth/session'
import type { GalleryImage } from '../images/search'
import {
  addSpaceMember,
  deleteSpace,
  fetchPackCatalog,
  fetchPackRecords,
  fetchSpace,
  fetchSpaceImages,
  fetchSpaceMembers,
  purchasePack,
  removeSpaceMember,
  renameSpace,
  updateSpaceMemberRole,
  type CapacityPack,
  type CapacityPackRecord,
  type Space,
  type SpaceMember,
} from '../spaces/api'
import { formatBytes, isNearLimit, isUnlimited, usagePercent } from '../spaces/format'

const route = useRoute()
const router = useRouter()
const space = ref<Space | null>(null)
const members = ref<SpaceMember[]>([])
const images = ref<GalleryImage[]>([])
const packs = ref<CapacityPack[]>([])
const records = ref<CapacityPackRecord[]>([])
const loading = ref(true)
const message = ref('')
const errorText = ref('')
const submitting = ref(false)
const page = ref(1)
const total = ref(0)
const pageSize = 24
const showingRename = ref(false)
const renameValue = ref('')
const showingPack = ref(false)
const selectedPack = ref('')
const memberUserId = ref('')
const memberRole = ref<'EDITOR' | 'VIEWER'>('EDITOR')
const selectedColor = ref('')
const tolerance = ref(30)
const customColor = ref('#4f7cff')
let controller: AbortController | null = null

/** 颜色筛选的预设色板，覆盖常见主色调与黑白灰。 */
const colorSwatches = [
  { label: '红', value: '#e34234' },
  { label: '橙', value: '#e08a2e' },
  { label: '黄', value: '#e6c229' },
  { label: '绿', value: '#3f9d5a' },
  { label: '青', value: '#2c9c9c' },
  { label: '蓝', value: '#2f6fd0' },
  { label: '紫', value: '#7b5bd6' },
  { label: '黑', value: '#1c1c1e' },
  { label: '灰', value: '#8a8a8a' },
  { label: '白', value: '#f5f5f5' },
]

const spaceId = computed(() => String(route.params.id ?? ''))
const isOwner = computed(() => space.value?.myRole === 'OWNER')
const canWrite = computed(() => space.value?.myRole === 'OWNER' || space.value?.myRole === 'EDITOR')
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))

function token() {
  return getActiveSession()?.accessToken ?? ''
}

/** 加载空间、成员与扩容记录。 */
async function loadBase() {
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  errorText.value = ''
  const signal = controller.signal
  try {
    const [detail, memberList, catalog] = await Promise.all([
      fetchSpace(spaceId.value, token(), signal),
      fetchSpaceMembers(spaceId.value, token(), signal),
      fetchPackCatalog(token(), signal),
    ])
    space.value = detail
    members.value = memberList
    packs.value = catalog
    if (!selectedPack.value && catalog.length) selectedPack.value = catalog[0]?.code ?? ''
    records.value = await fetchPackRecords(spaceId.value, token(), signal)
    await loadImages()
  } catch (cause) {
    if ((cause as Error).name !== 'AbortError') errorText.value = (cause as Error).message
  } finally {
    loading.value = false
  }
}

/** 按当前页码与颜色筛选加载空间内图片。 */
async function loadImages() {
  const result = await fetchSpaceImages(spaceId.value, page.value, pageSize, token(),
    selectedColor.value ? { color: selectedColor.value, tolerance: tolerance.value } : undefined,
    controller?.signal)
  images.value = result.records
  total.value = result.total
}

/** 应用颜色筛选并回到第一页。 */
async function applyColorFilter() {
  page.value = 1
  try {
    await loadImages()
  } catch (cause) {
    errorText.value = (cause as Error).message
  }
}

/** 切换预设颜色，再次点击同一颜色取消筛选。 */
function toggleColor(value: string) {
  selectedColor.value = selectedColor.value === value ? '' : value
  applyColorFilter()
}

/** 使用自定义颜色筛选。 */
function applyCustomColor() {
  selectedColor.value = customColor.value
  applyColorFilter()
}

/** 清除颜色筛选。 */
function clearColorFilter() {
  selectedColor.value = ''
  applyColorFilter()
}

/** 翻页。 */
async function changePage(next: number) {
  if (next < 1 || next > totalPages.value) return
  page.value = next
  try {
    await loadImages()
  } catch (cause) {
    errorText.value = (cause as Error).message
  }
}

/** 提交改名。 */
async function submitRename() {
  const name = renameValue.value.trim()
  if (!name) {
    message.value = '请填写空间名称。'
    return
  }
  submitting.value = true
  message.value = ''
  try {
    await renameSpace(spaceId.value, name, token())
    showingRename.value = false
    await loadBase()
  } catch (cause) {
    message.value = (cause as Error).message
  } finally {
    submitting.value = false
  }
}

/** 删除团队空间，第一次点击进入确认态。 */
const confirmingDelete = ref(false)
async function submitDelete() {
  if (!confirmingDelete.value) {
    confirmingDelete.value = true
    return
  }
  submitting.value = true
  try {
    await deleteSpace(spaceId.value, token())
    router.push({ name: 'spaces' })
  } catch (cause) {
    message.value = (cause as Error).message
    confirmingDelete.value = false
  } finally {
    submitting.value = false
  }
}

/** 添加成员。 */
async function submitAddMember() {
  const userId = memberUserId.value.trim()
  if (!userId) {
    message.value = '请填写成员用户 ID。'
    return
  }
  submitting.value = true
  message.value = ''
  try {
    await addSpaceMember(spaceId.value, userId, memberRole.value, token())
    memberUserId.value = ''
    members.value = await fetchSpaceMembers(spaceId.value, token())
    message.value = '成员已添加。'
  } catch (cause) {
    message.value = (cause as Error).message
  } finally {
    submitting.value = false
  }
}

/** 修改成员角色。 */
async function changeRole(member: SpaceMember, role: string) {
  try {
    await updateSpaceMemberRole(spaceId.value, member.userId, role, token())
    members.value = await fetchSpaceMembers(spaceId.value, token())
  } catch (cause) {
    message.value = (cause as Error).message
  }
}

/** 移除成员。 */
async function removeMember(member: SpaceMember) {
  try {
    await removeSpaceMember(spaceId.value, member.userId, token())
    members.value = await fetchSpaceMembers(spaceId.value, token())
    message.value = '成员已移除。'
  } catch (cause) {
    message.value = (cause as Error).message
  }
}

/** 购买扩容套餐。 */
async function submitPurchase() {
  if (!selectedPack.value) return
  submitting.value = true
  message.value = ''
  try {
    await purchasePack(spaceId.value, selectedPack.value, token())
    showingPack.value = false
    await loadBase()
    message.value = '扩容已到账。'
  } catch (cause) {
    message.value = (cause as Error).message
  } finally {
    submitting.value = false
  }
}

/** 进入图片详情，携带空间来源以便详情页切换为空间展示。 */
function openImage(image: GalleryImage) {
  router.push({
    name: 'image-detail',
    params: { id: image.id },
    query: { from: 'space', spaceId: spaceId.value, spaceName: space.value?.name ?? '' },
  })
}

/** 跳转上传页并携带目标空间。 */
function uploadToSpace() {
  router.push({ name: 'image-upload', query: { spaceId: spaceId.value } })
}

watch(() => route.params.id, () => {
  page.value = 1
  loadBase()
})

onMounted(loadBase)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="space-detail">
    <PageHeader :title="space?.name ?? '空间'" kicker="SPACE" section="空间"
                :description="space ? `${space.memberCount} 位成员 · ${space.imageCount} 张图片` : '正在加载空间…'">
      <template #actions>
        <button v-if="canWrite" type="button" class="primary" @click="uploadToSpace">上传图片</button>
        <button v-if="isOwner" type="button" class="ghost" @click="renameValue = space?.name ?? ''; showingRename = true">
          改名
        </button>
        <button v-if="isOwner && space?.spaceType === 'TEAM'" type="button" class="ghost danger" :disabled="submitting"
                @click="submitDelete">
          {{ confirmingDelete ? '确认删除' : '删除空间' }}
        </button>
      </template>
    </PageHeader>

    <p v-if="message" class="notice">{{ message }}</p>
    <p v-if="errorText" class="notice error">{{ errorText }}</p>
    <p v-if="loading" class="hint">正在加载…</p>

    <template v-if="space">
      <div class="panel quota">
        <div class="quota-head">
          <div>
            <p class="label">容量使用</p>
            <p class="quota-value">
              {{ formatBytes(space.usedBytes) }} /
              {{ isUnlimited(space.capacityLimitBytes) ? '不限' : formatBytes(space.capacityLimitBytes) }}
            </p>
          </div>
          <button v-if="isOwner && !isUnlimited(space.capacityLimitBytes)" type="button" class="primary"
                  @click="showingPack = true">
            购买扩容
          </button>
        </div>
        <div class="usage-track">
          <span class="usage-fill"
                :class="{ warn: isNearLimit(space.usedBytes, space.capacityLimitBytes) }"
                :style="{ width: `${usagePercent(space.usedBytes, space.capacityLimitBytes)}%` }" />
        </div>
        <p v-if="isNearLimit(space.usedBytes, space.capacityLimitBytes)" class="warn-text">
          剩余容量不足 20 MB，仍可完成最后一次上传，之后需要清理图片或扩容。
        </p>
      </div>

      <div class="columns">
        <div class="panel gallery-panel">
          <div class="panel-head">
            <h3>空间图片</h3>
            <span>{{ total }} 张</span>
          </div>
          <div class="color-filter">
            <span class="color-filter-label">主色调</span>
            <button v-for="swatch in colorSwatches" :key="swatch.value" type="button" class="swatch"
                    :class="{ active: selectedColor === swatch.value }" :style="{ background: swatch.value }"
                    :title="swatch.label" :aria-label="`筛选${swatch.label}色`"
                    @click="toggleColor(swatch.value)" />
            <label class="swatch-custom" :class="{ active: selectedColor === customColor }" title="自定义颜色">
              <input v-model="customColor" type="color" @change="applyCustomColor" />
              <span>自定义</span>
            </label>
            <select v-if="selectedColor" v-model.number="tolerance" aria-label="颜色相似度" @change="applyColorFilter">
              <option :value="10">严格</option>
              <option :value="30">适中</option>
              <option :value="60">宽松</option>
            </select>
            <button v-if="selectedColor" type="button" class="link" @click="clearColorFilter">清除筛选</button>
          </div>
          <p v-if="!images.length" class="hint">
            {{ selectedColor ? '该主色调下暂无图片，可放宽相似度或清除筛选。' : '空间内还没有图片。' }}
          </p>
          <div v-else class="grid">
            <button v-for="image in images" :key="image.id" type="button" class="tile" @click="openImage(image)">
              <span class="thumb">
                <img v-if="image.thumbnailUrl" :src="image.thumbnailUrl" :alt="image.name" loading="lazy" />
              </span>
              <span class="tile-name">{{ image.name }}</span>
            </button>
          </div>
          <div v-if="totalPages > 1" class="pager">
            <button type="button" class="ghost" :disabled="page <= 1" @click="changePage(page - 1)">上一页</button>
            <span>{{ page }} / {{ totalPages }}</span>
            <button type="button" class="ghost" :disabled="page >= totalPages" @click="changePage(page + 1)">下一页</button>
          </div>
        </div>

        <aside class="side">
          <div class="panel">
            <div class="panel-head">
              <h3>成员</h3>
              <span>{{ members.length }} 位</span>
            </div>
            <ul class="member-list">
              <li v-for="member in members" :key="member.userId">
                <div class="member-main">
                  <span class="member-name">{{ member.displayName || '已注销账号' }}</span>
                  <span class="member-role" v-if="member.role === 'OWNER'">所有者</span>
                  <select v-else-if="isOwner" :value="member.role"
                          @change="changeRole(member, ($event.target as HTMLSelectElement).value)">
                    <option value="EDITOR">可编辑</option>
                    <option value="VIEWER">只读</option>
                  </select>
                  <span v-else class="member-role">{{ member.role === 'EDITOR' ? '可编辑' : '只读' }}</span>
                </div>
                <button v-if="isOwner && member.role !== 'OWNER'" type="button" class="link danger"
                        @click="removeMember(member)">
                  移除
                </button>
              </li>
            </ul>
            <div v-if="isOwner && space.spaceType === 'TEAM'" class="add-member">
              <input v-model="memberUserId" placeholder="成员用户 ID" />
              <select v-model="memberRole">
                <option value="EDITOR">可编辑</option>
                <option value="VIEWER">只读</option>
              </select>
              <button type="button" class="primary" :disabled="submitting" @click="submitAddMember">添加</button>
            </div>
          </div>

          <div class="panel">
            <div class="panel-head">
              <h3>扩容记录</h3>
            </div>
            <p v-if="!records.length" class="hint">暂无扩容记录。</p>
            <ul v-else class="record-list">
              <li v-for="record in records" :key="record.id">
                <span>{{ record.packCode === 'ADMIN_GRANT' ? '管理员发放' : record.packCode }}</span>
                <span>+{{ formatBytes(record.capacityBytesDelta) }}</span>
              </li>
            </ul>
          </div>
        </aside>
      </div>
    </template>

    <div v-if="showingRename" class="overlay" @click.self="showingRename = false">
      <div class="dialog" role="dialog" aria-modal="true" aria-label="修改空间名称">
        <h2>修改空间名称</h2>
        <input v-model="renameValue" maxlength="32" class="dialog-input" @keyup.enter="submitRename" />
        <div class="dialog-actions">
          <button type="button" class="ghost" :disabled="submitting" @click="showingRename = false">取消</button>
          <button type="button" class="primary" :disabled="submitting" @click="submitRename">保存</button>
        </div>
      </div>
    </div>

    <div v-if="showingPack" class="overlay" @click.self="showingPack = false">
      <div class="dialog" role="dialog" aria-modal="true" aria-label="购买容量扩展包">
        <h2>购买容量扩展包</h2>
        <p class="dialog-hint">模拟支付，确认后容量立即到账并永久叠加。</p>
        <label v-for="pack in packs" :key="pack.code" class="pack-option">
          <input v-model="selectedPack" type="radio" :value="pack.code" />
          <span>{{ pack.displayName }}</span>
          <span class="pack-price">¥{{ (pack.priceCents / 100).toFixed(2) }}</span>
        </label>
        <div class="dialog-actions">
          <button type="button" class="ghost" :disabled="submitting" @click="showingPack = false">取消</button>
          <button type="button" class="primary" :disabled="submitting" @click="submitPurchase">
            {{ submitting ? '支付中…' : '确认支付' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.space-detail {
  max-width: 1160px;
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

.hint {
  color: var(--muted);
  font-size: 0.82rem;
}

.panel {
  padding: 18px 20px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--surface);
}

.panel + .panel {
  margin-top: 16px;
}

.panel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 14px;
}

.panel-head h3 {
  margin: 0;
  font-size: 0.92rem;
  font-weight: 600;
}

.panel-head span {
  color: var(--faint);
  font-size: 0.72rem;
}

.color-filter {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}

.color-filter-label {
  color: var(--faint);
  font-size: 0.72rem;
  letter-spacing: 0.08em;
}

.swatch {
  width: 18px;
  height: 18px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 50%;
  cursor: pointer;
}

.swatch.active {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.swatch-custom {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--muted);
  font-size: 0.72rem;
  cursor: pointer;
}

.swatch-custom input {
  width: 18px;
  height: 18px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 50%;
  background: none;
  cursor: pointer;
}

.swatch-custom.active {
  color: var(--accent);
}

.color-filter select {
  height: 26px;
  padding: 0 6px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: var(--surface);
  color: var(--ink-soft);
  font-size: 0.72rem;
}

.quota-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 12px;
}

.label {
  margin: 0 0 4px;
  color: var(--faint);
  font-size: 0.66rem;
  letter-spacing: 0.16em;
}

.quota-value {
  margin: 0;
  font-family: var(--font-display);
  font-size: 1.3rem;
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
  background: var(--accent);
  transition: width 0.3s ease;
}

.usage-fill.warn {
  background: var(--warn);
}

.warn-text {
  margin: 10px 0 0;
  color: var(--warn);
  font-size: 0.75rem;
}

.columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: 16px;
  margin-top: 16px;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 180px), 1fr));
  gap: 12px;
}

.tile {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  padding: 0;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.thumb {
  display: block;
  overflow: hidden;
  border-radius: 8px;
  background: var(--surface-muted);
  aspect-ratio: 4 / 3;
}

.thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.tile-name {
  margin-top: 6px;
  overflow: hidden;
  color: var(--ink-soft);
  font-size: 0.75rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14px;
  margin-top: 18px;
  color: var(--muted);
  font-size: 0.75rem;
}

.member-list,
.record-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.member-list li,
.record-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 0;
  border-bottom: 1px solid var(--line-soft);
  font-size: 0.8rem;
}

.member-list li:last-child,
.record-list li:last-child {
  border-bottom: 0;
}

.member-main {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.member-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.member-role {
  color: var(--faint);
  font-size: 0.7rem;
}

.add-member {
  display: flex;
  gap: 6px;
  margin-top: 12px;
}

.add-member input {
  flex: 1;
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  font: inherit;
  font-size: 0.75rem;
}

select {
  padding: 4px 6px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  font: inherit;
  font-size: 0.72rem;
}

button {
  font: inherit;
}

.primary {
  padding: 7px 16px;
  border: 0;
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.78rem;
  cursor: pointer;
}

.primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.ghost {
  padding: 6px 13px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: transparent;
  color: var(--ink-soft);
  font-size: 0.76rem;
  cursor: pointer;
}

.ghost.danger,
.link.danger {
  color: var(--danger);
  border-color: var(--danger-soft);
}

.link {
  padding: 0;
  border: 0;
  background: transparent;
  font-size: 0.72rem;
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
  margin: 0 0 8px;
  font-family: var(--font-display);
  font-size: 1.2rem;
}

.dialog-hint {
  margin: 0 0 16px;
  color: var(--muted);
  font-size: 0.78rem;
}

.dialog-input {
  width: 100%;
  padding: 9px 12px;
  margin-bottom: 18px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  font: inherit;
  font-size: 0.85rem;
}

.pack-option {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px solid var(--line-soft);
  font-size: 0.82rem;
}

.pack-price {
  margin-left: auto;
  color: var(--muted);
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
}

@media (max-width: 900px) {
  .columns {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
