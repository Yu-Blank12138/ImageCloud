<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import PageHeader from '../components/PageHeader.vue'
import PageSizeSelect from '../components/PageSizeSelect.vue'
import { getActiveSession } from '../auth/session'
import {
  adminFetchQuotaPolicies,
  adminFetchSpaces,
  adminGrantPack,
  adminUpdateQuotaPolicy,
  adminUpdateSpaceCapacity,
  type AdminSpace,
  type QuotaPolicy,
} from '../spaces/api'
import { formatBytes, isUnlimited, usagePercent } from '../spaces/format'

const GIGABYTE = 1024 * 1024 * 1024
const policies = ref<QuotaPolicy[]>([])
const spaces = ref<AdminSpace[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(true)
const message = ref('')
const errorText = ref('')
const ownerFilter = ref('')
const typeFilter = ref('')
const nameFilter = ref('')
const editingPolicy = ref<Record<string, { maxTeamSpaces: number; personalGb: number; teamGb: number }>>({})
const capacityDialog = ref<{ space: AdminSpace; value: string } | null>(null)
const grantDialog = ref<{ space: AdminSpace; value: string } | null>(null)
let controller: AbortController | null = null

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))

function token() {
  return getActiveSession()?.accessToken ?? ''
}

/** 把字节转换为 GB 数值，-1 保持不限语义。 */
function toGb(bytes: number) {
  return bytes < 0 ? -1 : Number((bytes / GIGABYTE).toFixed(2))
}

/** 把 GB 数值转换为字节，-1 表示不限。 */
function fromGb(gb: number) {
  return gb < 0 ? -1 : Math.round(gb * GIGABYTE)
}

/**
 * 读取角色的配额编辑草稿。
 *
 * @param role 平台角色
 * @returns 该角色的可编辑副本
 */
function draftOf(role: string) {
  return editingPolicy.value[role]!
}

/**
 * 返回角色的中文说明，用于配额卡片副标题。
 *
 * @param role 平台角色
 * @returns 角色说明
 */
function roleLabel(role: string) {
  if (role === 'VIP') return 'VIP 会员'
  if (role === 'ADMIN') return '管理员'
  return '普通用户'
}

/** 加载配额策略。 */
async function loadPolicies() {
  policies.value = await adminFetchQuotaPolicies(token())
  const draft: Record<string, { maxTeamSpaces: number; personalGb: number; teamGb: number }> = {}
  for (const policy of policies.value) {
    draft[policy.platformRole] = {
      maxTeamSpaces: policy.maxTeamSpaces,
      personalGb: toGb(policy.personalCapacityBytes),
      teamGb: toGb(policy.teamCapacityBytes),
    }
  }
  editingPolicy.value = draft
}

/** 加载空间分页。 */
async function loadSpaces() {
  const result = await adminFetchSpaces({
    page: page.value,
    pageSize: pageSize.value,
    ownerId: ownerFilter.value.trim() || undefined,
    spaceType: typeFilter.value || undefined,
    name: nameFilter.value.trim() || undefined,
  }, token(), controller?.signal)
  spaces.value = result.records
  total.value = result.total
}

/** 首次加载。 */
async function loadAll() {
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  errorText.value = ''
  try {
    await Promise.all([loadPolicies(), loadSpaces()])
  } catch (cause) {
    if ((cause as Error).name !== 'AbortError') errorText.value = (cause as Error).message
  } finally {
    loading.value = false
  }
}

/** 保存某个角色的配额策略。 */
async function savePolicy(role: QuotaPolicy['platformRole']) {
  const draft = editingPolicy.value[role]
  if (!draft) return
  try {
    await adminUpdateQuotaPolicy({
      platformRole: role,
      maxTeamSpaces: Math.trunc(draft.maxTeamSpaces),
      personalCapacityBytes: fromGb(draft.personalGb),
      teamCapacityBytes: fromGb(draft.teamGb),
    }, token())
    message.value = `${role} 配额策略已保存。`
    await loadPolicies()
  } catch (cause) {
    message.value = (cause as Error).message
  }
}

/** 应用筛选并回到第一页。 */
async function applyFilters() {
  page.value = 1
  try {
    await loadSpaces()
  } catch (cause) {
    errorText.value = (cause as Error).message
  }
}

/** 翻页。 */
async function changePage(next: number) {
  if (next < 1 || next > totalPages.value) return
  page.value = next
  try {
    await loadSpaces()
  } catch (cause) {
    errorText.value = (cause as Error).message
  }
}

/** 提交容量覆盖。 */
async function submitCapacity() {
  if (!capacityDialog.value) return
  const raw = capacityDialog.value.value.trim()
  const override = raw === '' ? null : fromGb(Number(raw))
  if (override !== null && (!Number.isFinite(override) || override < -1)) {
    message.value = '容量填写无效，-1 表示不限，留空表示清除覆盖。'
    return
  }
  try {
    await adminUpdateSpaceCapacity(capacityDialog.value.space.id, override, token())
    capacityDialog.value = null
    message.value = '空间容量覆盖已更新。'
    await loadSpaces()
  } catch (cause) {
    message.value = (cause as Error).message
  }
}

/** 提交管理员发放扩容。 */
async function submitGrant() {
  if (!grantDialog.value) return
  const gb = Number(grantDialog.value.value.trim())
  if (!Number.isFinite(gb) || gb <= 0) {
    message.value = '请填写大于 0 的扩容容量。'
    return
  }
  try {
    await adminGrantPack(grantDialog.value.space.id, Math.round(gb * GIGABYTE), token())
    grantDialog.value = null
    message.value = '扩容已发放。'
    await loadSpaces()
  } catch (cause) {
    message.value = (cause as Error).message
  }
}

onMounted(loadAll)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="admin-spaces">
    <PageHeader title="空间管理" kicker="ADMIN" section="管理"
                description="调整各身份的空间配额策略，查看全部空间并覆盖容量上限或发放扩容。">
      <template #actions>
        <button type="button" class="ghost" @click="loadAll">刷新</button>
      </template>
    </PageHeader>

    <p v-if="message" class="notice">{{ message }}</p>
    <p v-if="errorText" class="notice error">{{ errorText }}</p>
    <p v-if="loading" class="hint">正在加载…</p>

    <template v-else>
      <div class="panel">
        <div class="panel-head">
          <div>
            <h3>身份配额策略</h3>
            <p class="panel-sub">容量按 GB 填写，-1 表示不限；修改后仅影响新建空间与读取空间时的模板容量。</p>
          </div>
        </div>
        <div class="policy-grid">
          <article v-for="policy in policies" :key="policy.platformRole" class="policy-card">
            <header class="policy-head">
              <span class="role-dot" :class="policy.platformRole.toLowerCase()" aria-hidden="true"></span>
              <span class="role">{{ policy.platformRole }}</span>
              <span class="role-desc">{{ roleLabel(policy.platformRole) }}</span>
            </header>
            <label class="policy-field">
              <span>团队空间数</span>
              <span class="input-wrap">
                <input v-model.number="draftOf(policy.platformRole).maxTeamSpaces" type="number" min="-1" />
                <em>个</em>
              </span>
            </label>
            <label class="policy-field">
              <span>个人空间容量</span>
              <span class="input-wrap">
                <input v-model.number="draftOf(policy.platformRole).personalGb" type="number" min="-1" step="1" />
                <em>GB</em>
              </span>
            </label>
            <label class="policy-field">
              <span>团队空间容量</span>
              <span class="input-wrap">
                <input v-model.number="draftOf(policy.platformRole).teamGb" type="number" min="-1" step="1" />
                <em>GB</em>
              </span>
            </label>
            <button type="button" class="primary policy-save" @click="savePolicy(policy.platformRole)">保存</button>
          </article>
        </div>
      </div>

      <div class="panel">
        <div class="panel-head">
          <div>
            <h3>全部空间</h3>
            <p class="panel-sub">按所有者、类型或名称筛选，容量列展示已用与生效上限。</p>
          </div>
          <PageSizeSelect v-model="pageSize" @change="applyFilters" />
        </div>
        <div class="filters">
          <input v-model="ownerFilter" placeholder="所有者用户 ID" @keyup.enter="applyFilters" />
          <select v-model="typeFilter">
            <option value="">全部类型</option>
            <option value="PERSONAL">个人空间</option>
            <option value="TEAM">团队空间</option>
          </select>
          <input v-model="nameFilter" placeholder="空间名称" maxlength="32" @keyup.enter="applyFilters" />
          <button type="button" class="primary" @click="applyFilters">查询</button>
        </div>

        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>空间</th>
                <th>所有者</th>
                <th>容量使用</th>
                <th class="numeric">图片 / 成员</th>
                <th class="numeric">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="space in spaces" :key="space.id">
                <td>
                  <p class="cell-title">{{ space.name }}</p>
                  <p class="cell-sub">
                    <span class="tag">{{ space.spaceType === 'PERSONAL' ? '个人' : '团队' }}</span>
                    <span v-if="space.capacityOverrideBytes !== null" class="tag override">已覆盖</span>
                  </p>
                </td>
                <td>
                  <p class="cell-title">{{ space.ownerName || '已注销' }}</p>
                  <p class="cell-sub">{{ space.ownerAccount || space.ownerId }}</p>
                </td>
                <td class="capacity-cell">
                  <p class="capacity-line">
                    <span>{{ formatBytes(space.usedBytes) }}</span>
                    <span class="capacity-limit">
                      / {{ isUnlimited(space.capacityLimitBytes) ? '不限' : formatBytes(space.capacityLimitBytes) }}
                    </span>
                  </p>
                  <div v-if="!isUnlimited(space.capacityLimitBytes)" class="usage-track">
                    <span :style="{ width: `${usagePercent(space.usedBytes, space.capacityLimitBytes)}%` }" />
                  </div>
                  <p class="cell-sub">
                    模板 {{ formatBytes(space.baseCapacityBytes) }} · 扩容 {{ formatBytes(space.extraCapacityBytes) }}
                  </p>
                </td>
                <td class="numeric">
                  <p class="cell-title">{{ space.imageCount }} <span class="unit">张</span></p>
                  <p class="cell-sub">{{ space.memberCount }} 位成员</p>
                </td>
                <td class="numeric actions">
                  <button type="button" class="link" @click="capacityDialog = { space, value: '' }">覆盖上限</button>
                  <button type="button" class="link" @click="grantDialog = { space, value: '' }">发放扩容</button>
                </td>
              </tr>
              <tr v-if="!spaces.length">
                <td colspan="5" class="empty">
                  <p class="empty-title">没有符合条件的空间</p>
                  <p class="empty-hint">调整筛选条件后重试，或等待用户首次进入空间页自动创建个人空间。</p>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="pager">
          <button type="button" class="ghost" :disabled="page <= 1" @click="changePage(page - 1)">上一页</button>
          <span>{{ page }} / {{ totalPages }} · 共 {{ total }} 个</span>
          <button type="button" class="ghost" :disabled="page >= totalPages" @click="changePage(page + 1)">下一页</button>
        </div>
      </div>
    </template>

    <div v-if="capacityDialog" class="overlay" @click.self="capacityDialog = null">
      <div class="dialog" role="dialog" aria-modal="true" aria-label="覆盖空间容量">
        <h2>覆盖容量上限</h2>
        <p class="dialog-hint">{{ capacityDialog.space.name }}：填写 GB，-1 表示不限，留空表示清除覆盖。</p>
        <input v-model="capacityDialog.value" class="dialog-input" placeholder="例如 20，或 -1" />
        <div class="dialog-actions">
          <button type="button" class="ghost" @click="capacityDialog = null">取消</button>
          <button type="button" class="primary" @click="submitCapacity">保存</button>
        </div>
      </div>
    </div>

    <div v-if="grantDialog" class="overlay" @click.self="grantDialog = null">
      <div class="dialog" role="dialog" aria-modal="true" aria-label="发放扩容">
        <h2>发放扩容</h2>
        <p class="dialog-hint">{{ grantDialog.space.name }}：填写本次发放的 GB 数。</p>
        <input v-model="grantDialog.value" class="dialog-input" placeholder="例如 10" />
        <div class="dialog-actions">
          <button type="button" class="ghost" @click="grantDialog = null">取消</button>
          <button type="button" class="primary" @click="submitGrant">发放</button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.admin-spaces {
  max-width: 1160px;
  margin: 0 auto;
  padding: clamp(24px, 3vw, 44px);
}

.notice {
  margin: 0 0 20px;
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
  padding: 24px;
  margin-bottom: 24px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;
}

.panel-head h3 {
  margin: 0;
  font-size: 0.95rem;
  font-weight: 600;
}

.panel-sub {
  margin: 6px 0 0;
  color: var(--muted);
  font-size: 0.76rem;
  line-height: 1.6;
}

/* 配额策略：三种身份各成一张档案卡，字段纵向排列，避免横向拉满的表格感。 */
.policy-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: 16px;
}

.policy-card {
  display: flex;
  flex-direction: column;
  padding: 18px;
  border: 1px solid var(--line-soft);
  border-radius: 12px;
  background: var(--surface-muted);
}

.policy-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 16px;
}

.role-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--faint);
}

.role-dot.vip {
  background: var(--accent);
}

.role-dot.admin {
  background: var(--ink);
}

.role {
  font-size: 0.88rem;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.role-desc {
  margin-left: auto;
  color: var(--faint);
  font-size: 0.7rem;
}

.policy-field {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 7px 0;
  border-bottom: 1px dashed var(--line);
  color: var(--muted);
  font-size: 0.76rem;
}

.policy-field:last-of-type {
  border-bottom: 0;
  margin-bottom: 14px;
}

.input-wrap {
  position: relative;
  display: inline-flex;
  width: 118px;
}

.input-wrap input {
  width: 100%;
  padding: 7px 34px 7px 10px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  font: inherit;
  font-size: 0.78rem;
  font-variant-numeric: tabular-nums;
  text-align: right;
}

.input-wrap em {
  position: absolute;
  top: 50%;
  right: 10px;
  transform: translateY(-50%);
  color: var(--faint);
  font-style: normal;
  font-size: 0.68rem;
  pointer-events: none;
}

.policy-save {
  margin-top: auto;
  width: 100%;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 18px;
}

.filters input,
.filters select {
  padding: 8px 11px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  background: var(--surface);
  font: inherit;
  font-size: 0.78rem;
}

.filters input {
  width: 168px;
}

.table-wrap {
  overflow-x: auto;
}

table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.78rem;
}

th {
  padding: 0 14px 10px;
  color: var(--faint);
  font-weight: 500;
  font-size: 0.68rem;
  letter-spacing: 0.08em;
  text-align: left;
  white-space: nowrap;
}

td {
  padding: 14px;
  border-top: 1px solid var(--line-soft);
  vertical-align: middle;
}

tbody tr:hover {
  background: var(--surface-muted);
}

.numeric {
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.cell-title {
  margin: 0;
  color: var(--ink);
  line-height: 1.35;
}

.cell-sub {
  margin: 4px 0 0;
  color: var(--faint);
  font-size: 0.7rem;
  line-height: 1.45;
}

.tag {
  display: inline-block;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--surface-sunken);
  color: var(--muted);
  font-size: 0.66rem;
  letter-spacing: 0.04em;
}

.tag.override {
  margin-left: 5px;
  background: var(--warn-soft);
  color: var(--warn);
}

.capacity-cell {
  min-width: 190px;
}

.capacity-line {
  display: flex;
  align-items: baseline;
  gap: 6px;
  margin: 0;
  color: var(--ink);
  font-variant-numeric: tabular-nums;
}

.capacity-limit {
  color: var(--faint);
  font-size: 0.72rem;
}

.usage-track {
  height: 4px;
  margin: 7px 0 0;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}

.usage-track span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
}

.unit {
  color: var(--faint);
  font-size: 0.7rem;
}

.actions {
  white-space: nowrap;
}

.link {
  padding: 0;
  margin-left: 12px;
  border: 0;
  background: transparent;
  color: var(--accent);
  font-size: 0.74rem;
  cursor: pointer;
}

.link:first-child {
  margin-left: 0;
}

.empty {
  padding: 40px 0;
  text-align: center;
}

.empty-title {
  margin: 0;
  color: var(--ink-soft);
  font-size: 0.85rem;
}

.empty-hint {
  margin: 6px 0 0;
  color: var(--faint);
  font-size: 0.74rem;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 16px;
  margin-top: 20px;
  color: var(--muted);
  font-size: 0.75rem;
}

button {
  font: inherit;
}

.primary {
  padding: 8px 16px;
  border: 0;
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.78rem;
  cursor: pointer;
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

.ghost:disabled {
  opacity: 0.5;
  cursor: not-allowed;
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
  font-size: 1.15rem;
}

.dialog-hint {
  margin: 0 0 16px;
  color: var(--muted);
  font-size: 0.78rem;
}

.dialog-input {
  width: 100%;
  margin-bottom: 18px;
  padding: 8px 11px;
  border: 1px solid var(--line-strong);
  border-radius: var(--control-radius);
  font: inherit;
  font-size: 0.8rem;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
