<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  actionableUserId, createUser, deleteUser, fetchUser, fetchUserPage, lastUserPage, parseUserId, updateUser,
  type AdminUserDetails, type AdminUserPage, type DeletionTarget, type UserFields,
} from '../admin/users'
import { isInvalidSessionError } from '../auth/api'
import { getActiveSession, invalidateSession } from '../auth/session'
import AdminUserList from '../components/AdminUserList.vue'
import PageHeader from '../components/PageHeader.vue'
import UserTime from '../components/UserTime.vue'
import { normalizeBusinessDate } from '../utils/time'
import { useAutoDismiss } from '../utils/autoDismiss'

import ProfileFieldsForm from '../components/ProfileFieldsForm.vue'
import { profileDraft, profileChanges, validateProfile } from '../profile/fields'

const router = useRouter()
const lookupId = ref('')
const lookupError = ref('')
const accountInput = ref('')
const accountQuery = ref('')
const nicknameInput = ref('')
const nicknameQuery = ref('')
const roleInput = ref<string[]>([])
const roleQuery = ref<string[]>([])
const rangeInput = reactive({ createdAtStart: '', createdAtEnd: '' })
const rangeQuery = ref<{ createdAtStart?: string; createdAtEnd?: string }>({})
const searchError = ref('')
const saveError = ref('')
const listError = ref('')
const deleteError = ref('')
const feedback = ref('')
const listNotice = ref('')
// 操作成功提示展示 2 秒后自动消失。
useAutoDismiss(feedback)
useAutoDismiss(listNotice)
const deleteTarget = ref<DeletionTarget | null>(null)
const pageQuery = ref({ page: 1, pageSize: 20 })
const userPage = ref<AdminUserPage | null>(null)
const errors = { lookup: lookupError, save: saveError, list: listError, delete: deleteError }
const busy = ref<keyof typeof errors | null>(null)
const baseline = ref<{
  id: string | null
  fields: UserFields
  times: Pick<AdminUserDetails, 'createdAt' | 'editTime' | 'updateTime'>
  avatarUrl: string | null
} | null>(null)
// 头像加载失败时回退到账号首字母，避免侧栏出现破图。
const avatarFailed = ref(false)
const roleLabels: Record<string, string> = { USER: '普通用户', VIP: '会员', ADMIN: '管理员' }
const roleLabel = computed(() => roleLabels[draft.platformRole] ?? draft.platformRole)
const statusLabel = computed(() => (draft.status === 'ACTIVE' ? '正常' : '停用'))
const currentAccount = getActiveSession()?.user
const currentAccountId = currentAccount ? actionableUserId(currentAccount.id) : null
// 当前登录用户的完整详情，用于在列表中固定展示首行。
const selfUser = ref<AdminUserDetails | null>(null)
let selfRequest: AbortController | undefined
const detailsRestriction = computed(() => baseline.value ? writeRestriction(baseline.value.id, currentAccountId) : '')
const detailsTitle = ref<HTMLElement | null>(null)
const drawer = ref<HTMLDialogElement | null>(null)
const drawerOpen = ref(false)
const detailsNeedRefresh = ref(false)
let request: AbortController | undefined

// 原生抽屉约束键盘焦点，等待写入期间阻止关闭，避免误判提交结果。
watch(drawerOpen, (open) => {
  if (open && !drawer.value?.open) drawer.value?.showModal()
  if (!open && drawer.value?.open) drawer.value.close()
}, { flush: 'post' })

function closeDrawer() {
  if (!busy.value) drawerOpen.value = false
}

function writeRestriction(targetId: string | null, operatorId: string | null) {
  // 无法精确确认操作者 ID 时，仅允许查看已有账号，避免绕过本人保护。
  if (!operatorId) return '无法确认当前账号的准确 ID，仅可查看已有账号。'
  if (targetId === operatorId) return '当前账号，仅可查看。'
  return ''
}

function initialDraft() {
  return {
    account: '',
    displayName: '',
    platformRole: 'USER' as UserFields['platformRole'],
    status: 'ACTIVE' as UserFields['status'],
    vipExpiresAt: '',
    ...profileDraft(),
  }
}

const draft = reactive(initialDraft())

function newUser() {
  baseline.value = null
  detailsNeedRefresh.value = false
  Object.assign(draft, initialDraft())
  lookupError.value = ''
  saveError.value = ''
  feedback.value = ''
}

function focusDetails() {
  drawerOpen.value = true
  void nextTick(() => detailsTitle.value?.focus())
}

function startNewUser() {
  newUser()
  focusDetails()
}

function applyDetails(details: AdminUserDetails, requestedId?: string) {
  detailsNeedRefresh.value = false
  // 查询和编辑沿用请求中的十进制 ID，避免把 Java Long 经过 JS Number 舍入后写到别的用户。
  const id = requestedId ?? actionableUserId(details.id)
  const fields: UserFields = {
    gender: details.gender, bio: details.bio, email: details.email, phoneNumber: details.phoneNumber, birthMonth: details.birthMonth,
    account: details.account,
    displayName: details.displayName ?? null,
    platformRole: details.platformRole,
    status: details.status,
    vipExpiresAt: details.vipExpiresAt ?? null,
  }
  // 时间独立于可写字段保存，回读详情后更新展示，不加入 PATCH 载荷。
  const times = { createdAt: details.createdAt, editTime: details.editTime, updateTime: details.updateTime }
  baseline.value = { id, fields, times, avatarUrl: details.avatarUrl ?? null }
  avatarFailed.value = false
  lookupId.value = id ?? ''
  Object.assign(draft, {
    ...fields,
    ...profileDraft(fields),
    displayName: fields.displayName ?? '',
    vipExpiresAt: fields.vipExpiresAt ? normalizeBusinessDate(fields.vipExpiresAt) ?? '' : '',
  })
}

function changedFields(before: UserFields, after: UserFields) {
  const patch: Partial<UserFields> = {}
  // 登录账号不可修改，不参与编辑对比。
  if (before.displayName !== after.displayName) patch.displayName = after.displayName
  if (before.platformRole !== after.platformRole) patch.platformRole = after.platformRole
  if (before.status !== after.status) patch.status = after.status
  if (before.vipExpiresAt !== after.vipExpiresAt) {
    const date = after.vipExpiresAt && normalizeBusinessDate(after.vipExpiresAt)
    if (!date || !before.vipExpiresAt || date !== normalizeBusinessDate(before.vipExpiresAt)) {
      patch.vipExpiresAt = after.vipExpiresAt
    }
  }
  return patch
}

async function run<T>(
  operation: keyof typeof errors,
  action: (token: string, signal: AbortSignal) => Promise<T>,
  apply: (result: T) => void,
  targetId?: string,
) {
  if (busy.value) return false
  const session = getActiveSession()
  if (!session) {
    await router.replace({ name: 'login' })
    return false
  }

  if (targetId !== undefined) {
    // 提交和二次确认都用即将发出请求的会话再核验一次，不能只依赖按钮状态。
    const restriction = writeRestriction(targetId, actionableUserId(session.user.id))
    if (restriction) {
      errors[operation].value = restriction
      return false
    }
  }

  const controller = new AbortController()
  request = controller
  busy.value = operation
  errors[operation].value = ''
  try {
    const result = await action(session.accessToken, controller.signal)
    if (controller.signal.aborted) return false
    apply(result)
    return true
  } catch (failure) {
    if (controller.signal.aborted) return false
    if (isInvalidSessionError(failure)) {
      if (invalidateSession(session.accessToken)) await router.replace({ name: 'login' })
    } else {
      errors[operation].value = failure instanceof Error ? failure.message : '请求失败，请稍后重试。'
    }
    return false
  } finally {
    request = undefined
    busy.value = null
  }
}

async function loadPage(page = pageQuery.value.page, pageSize = pageQuery.value.pageSize) {
  if (busy.value || deleteTarget.value) return
  pageQuery.value = { page, pageSize }
  userPage.value = null
  await run('list', async (token, signal) => {
    const filters = {
      account: accountQuery.value,
      displayName: nicknameQuery.value,
      platformRoles: roleQuery.value,
      ...rangeQuery.value,
    }
    let result = await fetchUserPage(page, pageSize, token, signal, filters)
    // 删除或并发修改可能让当前页越界，按服务端实际总数重新请求合法页。
    while (result.page > lastUserPage(result)) {
      const last = lastUserPage(result)
      pageQuery.value = { page: last, pageSize: result.pageSize }
      result = await fetchUserPage(last, result.pageSize, token, signal, filters)
    }
    return result
  }, (result) => {
    userPage.value = result
    pageQuery.value = { page: result.page, pageSize: result.pageSize }
  })
}

async function searchUsers() {
  if (busy.value || deleteTarget.value) return
  const account = accountInput.value.trim()
  const nickname = nicknameInput.value.trim()
  searchError.value = ''
  if (account.length > 32) {
    searchError.value = '账号搜索内容不能超过 32 个字符。'
    return
  }
  if (account && !/^[A-Za-z0-9_]+$/.test(account)) {
    searchError.value = '账号搜索仅支持英文字母、数字或下划线。'
    return
  }
  if (nickname.length > 12) {
    searchError.value = '昵称搜索内容不能超过 12 个字符。'
    return
  }
  // 日期选择器只提供年月日，提交时展开为当日起止边界，避免手动输入时间。
  const range: typeof rangeQuery.value = {}
  for (const key of ['createdAtStart', 'createdAtEnd'] as const) {
    if (!rangeInput[key]) continue
    range[key] = rangeInput[key] + (key === 'createdAtStart' ? 'T00:00:00' : 'T23:59:59')
  }
  if (range.createdAtStart && range.createdAtEnd && rangeInput.createdAtStart > rangeInput.createdAtEnd) {
    searchError.value = '创建时间结束日期不能早于开始日期。'; return
  }
  rangeQuery.value = range
  // 使用已提交的条件刷新列表，输入框后续改动不会影响翻页及操作回读。
  listNotice.value = ''
  accountQuery.value = account
  nicknameQuery.value = nickname
  // 角色多选复制一份，后续勾选变化不影响已提交的筛选条件。
  roleQuery.value = [...roleInput.value]
  await loadPage(1)
}

async function resetSearch() {
  if (busy.value || deleteTarget.value) return
  accountInput.value = ''
  nicknameInput.value = ''
  roleInput.value = []
  Object.assign(rangeInput, { createdAtStart: '', createdAtEnd: '' })
  await searchUsers()
}

function selectDelete(target: DeletionTarget) {
  if (busy.value || deleteTarget.value) return
  const id = parseUserId(target.id)
  if (!id || writeRestriction(id, currentAccountId)) return
  deleteError.value = ''
  listNotice.value = ''
  deleteTarget.value = { ...target, id }
}

function cancelDelete() {
  if (!busy.value) deleteTarget.value = null
}

async function confirmDelete() {
  const target = deleteTarget.value
  if (!target) return
  const id = parseUserId(target.id)
  if (!id) return
  const deleted = await run('delete', (token, signal) => deleteUser(id, token, signal), () => {
    deleteTarget.value = null
    if (baseline.value?.id === id) newUser()
    if (lookupId.value === id) lookupId.value = ''
    listNotice.value = '已删除账号 ' + target.account + '。'
  }, id)
  // 删除成功后关闭确认框。后续失败只能重试列表查询，不能重发删除。
  if (deleted) await loadPage()
}

async function loadUser(rowId?: string) {
  lookupError.value = ''
  const id = parseUserId(rowId ?? lookupId.value)
  if (!id) {
    lookupError.value = '请输入有效的正整数用户 ID。'
    return
  }
  await run('lookup', (token, signal) => fetchUser(id, token, signal), (details) => {
    applyDetails(details, id)
    saveError.value = ''
    feedback.value = ''
    focusDetails()
  })
}

async function refreshSavedDetails() {
  const id = baseline.value?.id
  if (!id) return
  // 写入已成功时，回读失败只重试 GET，避免再次发送 PATCH。
  await run('save', (token, signal) => fetchUser(id, token, signal), (details) => applyDetails(details, id))
}

// 选择到期日期时自动把身份切换为 VIP，避免出现普通用户却带到期日期的请求。
function applyVipRoleWhenExpiryPicked() {
  if (draft.vipExpiresAt && draft.platformRole !== 'VIP') {
    draft.platformRole = 'VIP'
  }
}

function restoreUnchangedExpiry() {
  // 后端不接受用 null 清除到期时间，空输入恢复已保存值。
  if (!draft.vipExpiresAt.trim() && baseline.value) {
    const saved = baseline.value.fields.vipExpiresAt
    draft.vipExpiresAt = saved ? normalizeBusinessDate(saved) ?? '' : ''
  }
}

async function saveUser() {
  if (busy.value || detailsRestriction.value || detailsNeedRefresh.value) return
  saveError.value = ''
  feedback.value = ''
  restoreUnchangedExpiry()
  const original = baseline.value
  const before = original?.fields
  const expiryInput = draft.vipExpiresAt.trim()
  const savedExpiry = before?.vipExpiresAt ?? null
  // 未改动时沿用接口原文，VIP 到期日期按本地日期提交，不做时区转换。
  const expiry = savedExpiry && expiryInput === normalizeBusinessDate(savedExpiry)
    ? savedExpiry : expiryInput ? normalizeBusinessDate(expiryInput) : null
  if (expiryInput && !expiry) {
    saveError.value = '请选择有效的 VIP 到期日期。'
    return
  }
  const fields: UserFields = {
    // 账号仅用于创建，编辑时不可修改、不进入 PATCH 载荷。
    account: draft.account.trim(),
    // 昵称使用空字符串清除，null 和省略字段均沿用服务端原值。
    displayName: before && draft.displayName === (before.displayName ?? '')
      ? before.displayName : before ? draft.displayName.trim() : draft.displayName.trim() || null,
    platformRole: draft.platformRole,
    status: draft.status,
    vipExpiresAt: expiry,
  }
  const changes = before ? { ...changedFields(before, fields), ...profileChanges(before, draft) } : fields
  const invalid = validateProfile(changes)
  if (invalid) { saveError.value = invalid; return }

  // 仅创建用户时需要校验账号格式，编辑中账号不可修改。
  if (!before && !/^[A-Za-z0-9_]{3,16}$/.test(fields.account)) {
    saveError.value = '账号须为 3–16 个英文字母、数字或下划线。'
    return
  }
  if (changes.displayName && changes.displayName.length > 12) {
    saveError.value = '昵称不能超过 12 个字符。'
    return
  }
  if (fields.platformRole === 'VIP' && !fields.vipExpiresAt) {
    saveError.value = 'VIP 用户必须设置到期日期。'
    return
  }
  // 后端在切换为 VIP 时要求同时提交到期日期。
  if (changes.platformRole === 'VIP') changes.vipExpiresAt = fields.vipExpiresAt
  if (changes.vipExpiresAt && !normalizeBusinessDate(changes.vipExpiresAt)) {
    saveError.value = '请输入有效的 VIP 到期日期。'
    return
  }

  if (original) {
    const id = original.id
    if (!id) {
      saveError.value = '请使用准确的用户 ID 重新加载后再编辑。'
      return
    }
    if (Object.keys(changes).length === 0) {
      feedback.value = '没有可保存的改动。'
      return
    }
    const saved = await run('save', (token, signal) => updateUser(id, changes, token, signal), () => {
      detailsNeedRefresh.value = true
      feedback.value = '用户资料已保存。'
    }, id)
    if (saved) {
      await refreshSavedDetails()
      await loadPage()
    }
    return
  }

  // 初始密码由服务端统一设置，默认角色和状态也由后端补齐。
  const body = {
    account: fields.account,
    displayName: fields.displayName ?? undefined,
    platformRole: fields.platformRole === 'USER' ? undefined : fields.platformRole,
    status: fields.status === 'ACTIVE' ? undefined : fields.status,
    vipExpiresAt: fields.vipExpiresAt ?? undefined,
  }
  const saved = await run('save', (token, signal) => createUser(body, token, signal), () => {
    newUser()
    feedback.value = '用户已创建。'
  })
  if (saved) await loadPage(1)
}

// 按会话中的当前用户 ID 单独查询详情，使首行展示不受筛选与分页结果影响。
async function loadSelf() {
  const session = getActiveSession()
  if (!session || !currentAccountId) return
  const controller = new AbortController()
  selfRequest = controller
  try {
    selfUser.value = await fetchUser(currentAccountId, session.accessToken, controller.signal)
  } catch {
    // 会话失效由列表请求统一处理，此处仅保留当前页兜底排序。
  } finally {
    if (selfRequest === controller) selfRequest = undefined
  }
}

onMounted(() => {
  void loadSelf()
  void loadPage()
})
onBeforeUnmount(() => {
  request?.abort()
  selfRequest?.abort()
})
</script>

<template>
  <main class="admin-users">
    <PageHeader
      title="用户管理" kicker="USER DIRECTORY" section="管理" watermark="录"
      description="管理平台账号与访问权限"
    >
      <template #actions>
        <button class="primary create-user" type="button" :disabled="busy !== null" @click="startNewUser">
          <span aria-hidden="true">＋</span> 新增用户
        </button>
      </template>
    </PageHeader>

    <div class="lookup-toolbar">
      <div class="lookup-row">
        <form class="lookup" novalidate @submit.prevent="loadUser()">
          <label for="user-id">用户 ID</label>
          <input id="user-id" v-model="lookupId" placeholder="输入用户 ID" inputmode="numeric" :readonly="busy !== null" required />
          <button class="secondary" type="submit" :disabled="busy !== null">
            {{ busy === 'lookup' ? '正在查询…' : '查询' }}
          </button>
        </form>
        <div class="role-filter" role="group" aria-label="平台角色筛选">
          <span class="role-label">平台角色</span>
          <label><input v-model="roleInput" type="checkbox" value="USER" :disabled="busy !== null" />普通用户</label>
          <label><input v-model="roleInput" type="checkbox" value="VIP" :disabled="busy !== null" />会员</label>
          <label><input v-model="roleInput" type="checkbox" value="ADMIN" :disabled="busy !== null" />管理员</label>
        </div>
      </div>
      <form class="account-search" role="search" aria-label="按账号或昵称搜索用户" novalidate @submit.prevent="searchUsers">
        <div class="field">
          <label for="account-search">账号</label>
          <input
            id="account-search" v-model="accountInput" placeholder="输入账号或账号片段"
            autocomplete="off" autocapitalize="none" spellcheck="false"
            :readonly="busy !== null" :aria-invalid="Boolean(searchError) || undefined"
            :aria-describedby="searchError ? 'account-search-error' : undefined"
          />
        </div>
        <div class="field">
          <label for="nickname-search">昵称</label>
          <input
            id="nickname-search" v-model="nicknameInput" placeholder="输入昵称或昵称片段"
            autocomplete="off" spellcheck="false" maxlength="12"
            :readonly="busy !== null" :aria-invalid="Boolean(searchError) || undefined"
            :aria-describedby="searchError ? 'account-search-error' : undefined"
          />
        </div>
        <div class="field">
          <label for="created-start">创建时间起</label>
          <input id="created-start" v-model="rangeInput.createdAtStart" type="date" :readonly="busy !== null" />
        </div>
        <div class="field">
          <label for="created-end">创建时间止</label>
          <input id="created-end" v-model="rangeInput.createdAtEnd" type="date" :readonly="busy !== null" />
        </div>
        <div class="actions">
          <button class="secondary" type="submit" :disabled="busy !== null">搜索</button>
          <button v-if="accountQuery || accountInput || nicknameQuery || nicknameInput || roleInput.length || roleQuery.length || rangeInput.createdAtStart || rangeInput.createdAtEnd || rangeQuery.createdAtStart || rangeQuery.createdAtEnd" class="secondary" type="button" :disabled="busy !== null" @click="resetSearch">重置</button>
        </div>
      </form>
      <p v-if="searchError" id="account-search-error" class="error" role="alert">{{ searchError }}</p>
      <p v-if="lookupError" class="error" role="alert">{{ lookupError }}</p>
    </div>
    <p v-if="accountQuery || nicknameQuery" class="search-summary">
      <template v-if="accountQuery && nicknameQuery">账号包含“{{ accountQuery }}”且昵称包含“{{ nicknameQuery }}”的搜索结果</template>
      <template v-else-if="accountQuery">账号包含“{{ accountQuery }}”的搜索结果</template>
      <template v-else>昵称包含“{{ nicknameQuery }}”的搜索结果</template>
    </p>

    <AdminUserList
      :result="userPage"
      :current-account-id="currentAccountId"
      :self-user="selfUser"
      :page-size="pageQuery.pageSize"
      :loading="busy === 'list'"
      :busy="busy !== null"
      :error="listError"
      :notice="listNotice"
      :delete-target="deleteTarget"
      :deleting="busy === 'delete'"
      :delete-error="deleteError"
      @paginate="loadPage"
      @retry="loadPage()"
      @edit="loadUser"
      @select-delete="selectDelete"
      @cancel-delete="cancelDelete"
      @confirm-delete="confirmDelete"
    />

    <dialog ref="drawer" class="user-drawer" aria-labelledby="details-title" @cancel.prevent="closeDrawer">
      <section class="details" aria-labelledby="details-title">
        <header class="details-header">
          <div>
            <p class="eyebrow">User archive · {{ baseline ? 'Edit' : 'New' }}</p>
            <h2 id="details-title" ref="detailsTitle" tabindex="-1">
              {{ detailsRestriction ? '查看用户' : baseline ? '编辑用户' : '新增用户' }}
            </h2>
            <p v-if="baseline?.id" class="hint mono">ID {{ baseline.id }}</p>
            <p v-if="detailsRestriction" class="hint">{{ detailsRestriction }}</p>
          </div>
          <button class="close-drawer" type="button" aria-label="关闭用户详情" :disabled="busy !== null"
            @click="closeDrawer">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
              <path d="m4 4 8 8M12 4l-8 8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
            </svg>
          </button>
        </header>

        <div class="details-body" :class="{ 'is-solo': !baseline }">
          <aside v-if="baseline" class="identity">
            <div class="avatar">
              <img v-if="baseline.avatarUrl && !avatarFailed" :src="baseline.avatarUrl" alt=""
                @error="avatarFailed = true" />
              <span v-else>{{ baseline.fields.account.slice(0, 1).toUpperCase() }}</span>
            </div>
            <p class="identity-name">{{ draft.displayName || baseline.fields.account }}</p>
            <p class="identity-account">@{{ baseline.fields.account }}</p>
            <div class="badges">
              <span class="badge">{{ roleLabel }}</span>
              <span class="badge" :class="draft.status === 'ACTIVE' ? 'is-active' : 'is-disabled'">{{ statusLabel }}</span>
            </div>
            <dl class="identity-times">
              <div>
                <dt>创建</dt>
                <dd><UserTime :value="baseline.times.createdAt" /></dd>
              </div>
              <div>
                <dt>自行修改</dt>
                <dd><UserTime :value="baseline.times.editTime" empty-text="尚未自行修改" /></dd>
              </div>
              <div>
                <dt>更新</dt>
                <dd><UserTime :value="baseline.times.updateTime" /></dd>
              </div>
            </dl>
          </aside>

          <form class="details-form" novalidate @submit.prevent="saveUser">
            <fieldset :disabled="busy !== null || Boolean(detailsRestriction) || detailsNeedRefresh">
              <section class="form-section">
                <h3>账号信息</h3>
                <div class="field">
                  <label for="managed-account">登录账号</label>
                  <input id="managed-account" v-model="draft.account" autocomplete="off" autocapitalize="none"
                    spellcheck="false" required :disabled="Boolean(baseline)" />
                  <p v-if="!baseline" class="hint">3–16 位英文字母、数字或下划线，区分大小写。</p>
                  <p v-else class="hint">登录账号创建后不可修改。</p>
                </div>
                <p v-if="!baseline" class="hint">新账号的初始密码为 12345678。</p>
                <div class="field">
                  <label for="managed-nickname">昵称</label>
                  <input id="managed-nickname" v-model="draft.displayName" autocomplete="off" maxlength="12" />
                  <p class="hint">{{ baseline ? '最多 12 个字符，留空可清除昵称。' : '选填，最多 12 个字符。' }}</p>
                </div>
              </section>

              <section class="form-section">
                <h3>权限与状态</h3>
                <div class="select-row">
                  <div class="field">
                    <label for="managed-role">平台角色</label>
                    <select id="managed-role" v-model="draft.platformRole">
                      <option value="USER">普通用户</option>
                      <option value="VIP">VIP</option>
                      <option value="ADMIN">管理员</option>
                    </select>
                  </div>
                  <div class="field">
                    <label for="managed-status">账号状态</label>
                    <select id="managed-status" v-model="draft.status">
                      <option value="ACTIVE">正常</option>
                      <option value="DISABLED">停用</option>
                    </select>
                  </div>
                </div>
                <div class="field">
                  <label for="managed-expiry">VIP 到期日期</label>
                  <input id="managed-expiry" v-model="draft.vipExpiresAt" type="date" aria-describedby="expiry-hint"
                    autocomplete="off" :required="draft.platformRole === 'VIP'" @change="applyVipRoleWhenExpiryPicked"
                    @blur="restoreUnchangedExpiry" />
                  <p id="expiry-hint" class="hint">选择到期日期后身份自动改为 VIP；到期当天仍然有效，次日起视为到期。{{ baseline ? '留空保留原到期日期。' : 'VIP 必填，其他角色可留空。' }}</p>
                </div>
              </section>

              <section v-if="baseline" class="form-section">
                <h3>个人资料</h3>
                <ProfileFieldsForm :draft="draft" prefix="managed" />
              </section>
            </fieldset>

            <p v-if="saveError" class="error" role="alert">{{ saveError }}</p>
            <p v-if="feedback" class="feedback" role="status">{{ feedback }}</p>
            <p v-if="detailsNeedRefresh && !busy" class="hint">修改已保存，请重新加载详情后继续编辑。</p>
            <div class="form-actions">
              <button class="secondary" type="button" :disabled="busy !== null" @click="closeDrawer">{{ detailsRestriction ? '关闭' : '取消' }}</button>
              <button v-if="detailsNeedRefresh" class="primary" type="button" :disabled="busy !== null" @click="refreshSavedDetails">重新加载详情</button>
              <button v-else-if="!detailsRestriction" class="primary" type="submit" :disabled="busy !== null">
                {{ busy === 'save' ? '正在保存…' : baseline ? '保存修改' : '创建用户' }}
              </button>
            </div>
          </form>
        </div>
      </section>
    </dialog>
  </main>
</template>

<style scoped>
.admin-users {
  max-width: 1560px;
  margin: 0 auto;
  padding: clamp(24px, 3.3vw, 48px);
}

.details-header { display: flex; align-items: center; gap: 16px; }
.create-user { display: flex; align-items: center; gap: 6px; white-space: nowrap; font-size: 0.85rem; }
.create-user span { font-size: 21px; font-weight: 400; }
.lookup-toolbar { display: grid; gap: 18px; margin-bottom: 20px; }
.lookup-toolbar form { display: flex; align-items: center; gap: 12px; margin: 0; flex-wrap: wrap; }
.lookup-toolbar input { width: 220px; max-width: 100%; background: #fff; font-size: 0.85rem; }
/* 用户 ID 查询与平台角色筛选同排，窄屏时自动折行。 */
.lookup-row { display: flex; align-items: center; gap: 12px 32px; flex-wrap: wrap; }
/* 平台角色筛选与用户 ID 查询并排展示。 */
.role-filter { display: flex; align-items: center; gap: 16px; flex-wrap: wrap; }
.role-filter .role-label { color: #5f6773; font-weight: 500; font-size: 0.8rem; }
.lookup-toolbar .role-filter label { display: inline-flex; align-items: center; gap: 6px; color: #3a404b; font-size: 0.85rem; font-weight: 400; }
.lookup-toolbar .role-filter input { width: auto; margin: 0; accent-color: #111318; }
.lookup-toolbar .account-search {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) 150px 150px auto;
  align-items: end;
  gap: 12px;
  width: 100%;
}
.account-search .field { display: grid; gap: 6px; min-width: 0; }
.account-search .field label { color: #5f6773; font-weight: 500; font-size: 0.8rem; }
.account-search .field input { width: 100%; }
.account-search .actions { display: flex; gap: 10px; }
/* 窄屏下条件两列一组成行，按钮换到下一行仍保持整齐。 */
@media (max-width: 900px) {
  .lookup-toolbar .account-search { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
  .account-search .actions { grid-column: 1 / -1; }
}
.lookup-toolbar .lookup input { width: 150px; }
.lookup-toolbar label { color: #5f6773; font-weight: 500; }
.lookup-toolbar button { min-width: 76px; background: white; font-size: 0.85rem; }
.lookup-toolbar .error { margin-top: 10px; }
.search-summary { margin-bottom: 14px; color: #5f6773; font-size: 0.8rem; overflow-wrap: anywhere; }
/* 用户详情与编辑使用居中的档案卡：左侧身份栏，右侧分组表单。 */
.user-drawer {
  position: fixed;
  inset: 0;
  margin: auto;
  width: min(calc(100% - 32px), 880px);
  height: auto;
  max-height: min(90svh, 900px);
  max-width: 100%;
  overflow: hidden;
  overscroll-behavior: contain;
  padding: 0;
  border: 1px solid var(--line-strong);
  border-radius: 3px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 70px 130px -50px rgb(17 19 24 / 55%);
}
.user-drawer::backdrop { background: rgb(17 19 24 / 46%); backdrop-filter: blur(3px); }

.details { display: flex; flex-direction: column; max-height: inherit; }
.details-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: clamp(18px, 2.6vw, 28px) clamp(20px, 3vw, 32px) 16px;
  border-bottom: 1px solid var(--line);
}
.eyebrow { margin: 0 0 6px; color: var(--faint); font-size: 0.64rem; letter-spacing: 0.22em; text-transform: uppercase; }
.details-header h2 {
  margin: 0;
  font-family: var(--font-display);
  font-size: clamp(1.4rem, 2.4vw, 1.8rem);
  font-weight: 600;
  letter-spacing: 0.01em;
}
.details-header .hint { margin-top: 6px; letter-spacing: 0.06em; }
.mono { font-variant-numeric: tabular-nums; }
.close-drawer {
  display: grid;
  place-items: center;
  width: 34px;
  min-height: 34px;
  height: 34px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  transition: color 0.16s ease, border-color 0.16s ease;
}
.close-drawer:hover:not(:disabled) { color: var(--ink); border-color: var(--ink); }
.form-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 6px; padding-top: 18px; border-top: 1px solid var(--line); }

h1,
h2,
p {
  margin: 0;
}

h2 {
  font-size: 1.25rem;
}

#details-title:focus { outline: none; }

form,
fieldset,
.field {
  display: grid;
}

form {
  gap: 14px;
  margin-top: 20px;
}

fieldset {
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
  gap: 18px;
}

.field {
  gap: 7px;
}

.select-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

label {
  font-size: 0.78rem;
  font-weight: 600;
  color: var(--ink-soft);
}

input,
select,
button {
  min-width: 0;
  min-height: 42px;
  padding: 8px 12px;
  border: 1px solid var(--line);
  border-radius: var(--control-radius);
  color: inherit;
  background: var(--surface);
  font: inherit;
}

/* 去掉原生贴边箭头，改用自定义 SVG 箭头，定位在离右边框 14px 处。 */
select {
  appearance: none;
  padding-right: 34px;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='8' viewBox='0 0 12 8'%3E%3Cpath d='M1 1.5l5 5 5-5' fill='none' stroke='%23626f5e' stroke-width='1.6' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 14px center;
}

:is(input, select, button, a):focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

button {
  font-weight: 600;
  cursor: pointer;
  transition: color .16s ease, border-color .16s ease, background .16s ease, box-shadow .16s ease;
}

button:disabled {
  opacity: 0.7;
  cursor: wait;
}

.primary {
  justify-self: start;
  color: #ffffff;
  border-color: var(--ink);
  background: var(--ink);
}

.primary:hover:not(:disabled) {
  border-color: var(--accent);
  background: var(--accent);
}

.secondary {
  color: var(--ink-soft);
}

.secondary:hover:not(:disabled) {
  border-color: var(--ink);
  color: var(--ink);
}

.avatar {
  display: grid;
  place-items: center;
  width: 84px;
  height: 84px;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 50%;
  background: var(--surface-muted);
  color: var(--accent);
  font-family: var(--font-display);
  font-size: 2rem;
  font-weight: 600;
}
.avatar img { width: 100%; height: 100%; object-fit: cover; }

.hint,
.error,
.feedback {
  font-size: 0.74rem;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.hint {
  color: var(--muted);
}

.error,
.feedback {
  padding: 9px 12px;
  border-radius: var(--control-radius);
}

.error {
  color: #b42318;
  background: #fef3f2;
}

.feedback {
  color: #067647;
  background: #ecfdf3;
}

/* 详情卡正文：身份栏 + 分组表单，正文独立滚动，头尾固定。 */
.details-body {
  display: grid;
  grid-template-columns: minmax(0, 220px) minmax(0, 1fr);
  gap: clamp(20px, 3vw, 36px);
  flex: 1;
  min-height: 0;
  padding: clamp(20px, 3vw, 32px);
  overflow: auto;
}
.details-body.is-solo { grid-template-columns: minmax(0, 1fr); }

.identity {
  display: grid;
  align-content: start;
  gap: 10px;
  padding-right: clamp(16px, 2.4vw, 26px);
  border-right: 1px solid var(--line);
}
.identity-name {
  margin: 4px 0 0;
  font-family: var(--font-display);
  font-size: 1.15rem;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.identity-account { margin: 0; color: var(--faint); font-size: 0.74rem; letter-spacing: 0.06em; overflow-wrap: anywhere; }

.badges { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 4px; }
.badge {
  padding: 3px 9px;
  border: 1px solid var(--line);
  border-radius: 999px;
  color: var(--muted);
  font-size: 0.68rem;
  letter-spacing: 0.06em;
}
.badge.is-active { color: #067647; border-color: #abefc6; background: #ecfdf3; }
.badge.is-disabled { color: #b42318; border-color: #fecdca; background: #fef3f2; }

.identity-times { display: grid; margin: 8px 0 0; }
.identity-times > div { display: grid; gap: 2px; padding: 8px 0; border-bottom: 1px dashed var(--line); }
.identity-times dt { color: var(--faint); font-size: 0.64rem; letter-spacing: 0.14em; }
.identity-times dd { margin: 0; color: var(--ink-soft); font-size: 0.74rem; }

.details-form { display: flex; flex-direction: column; gap: 16px; min-width: 0; margin: 0; }
.details-form fieldset { display: grid; gap: clamp(18px, 2.4vw, 24px); }
.form-section { display: grid; gap: 14px; }
.form-section h3 {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0;
  color: var(--faint);
  font-size: 0.66rem;
  font-weight: 600;
  letter-spacing: 0.2em;
}
.form-section h3::after { content: ''; flex: 1; height: 1px; background: var(--line); }

.primary,
.secondary { padding: 0 18px; }

@media (max-width: 760px) {
  .user-drawer { width: calc(100% - 24px); }
  .details-body { grid-template-columns: minmax(0, 1fr); }
  .identity {
    grid-template-columns: 56px minmax(0, 1fr);
    align-items: center;
    padding: 0 0 16px;
    border-right: 0;
    border-bottom: 1px solid var(--line);
  }
  .identity .avatar { width: 56px; height: 56px; font-size: 1.4rem; }
  .identity-name { margin: 0; }
  .identity-times { grid-column: 1 / -1; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; }
  .identity-times > div { padding: 0; border-bottom: 0; }
}

@media (max-width: 680px) {
  .admin-users { padding: 24px 18px; }
  .lookup-toolbar form { width: 100%; }
  .lookup-toolbar input, .lookup-toolbar .lookup input { flex: 1; width: 140px; }
  .lookup-toolbar form { gap: 8px; }
}
</style>
