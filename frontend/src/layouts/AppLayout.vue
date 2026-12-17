<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { getActiveSession, logoutSession } from '../auth/session'
import AccountAvatar from '../components/AccountAvatar.vue'
import { searchPublicUsers, type PublicUserSummary } from '../profile/api'
import { normalizeBusinessDate } from '../utils/time'

const route = useRoute()
const router = useRouter()
const collapsed = ref(false)
const mobileOpen = ref(false)
const pending = ref(false)
const error = ref('')
const accountMenu = ref<HTMLDetailsElement | null>(null)
const profileQuery = ref('')
const galleryQuery = ref('')
const profileResults = ref<PublicUserSummary[]>([])
const profileResultsOpen = ref(false)
const profileSearching = ref(false)
const profileLoadingMore = ref(false)
const profileSearchError = ref('')
const profilePage = ref(0)
const profileTotal = ref(0)
let profileRequest: AbortController | undefined
// 搜索结果按三列卡片展示，一次加载一屏可见的数量，滚动到底再取下一页。
const PROFILE_PAGE_SIZE = 9
const profileHasMore = computed(() => profileResults.value.length < profileTotal.value)
// 个人主页相关页面在顶栏提供昵称搜索入口，与公共图库搜索同一位置。
const showProfileLookup = computed(() => ['profile', 'public-profile'].includes(String(route.name)))
// 公共图库与搜索结果页共用顶栏的关键词搜索入口，其余图库页面仍显示未上线占位。
const showGallerySearch = computed(() => ['explore', 'search'].includes(String(route.name)))
// 所有登录后页面共用布局，导航权限取自守卫已验证的会话。
const user = computed(() => getActiveSession()?.user)
const displayName = computed(() => user.value?.displayName || user.value?.account || '我的账号')
// 账号菜单中的身份展示直接取自会话：VIP 到期时间按业务日期展示，不做时区换算。
const roleLabel = computed(() => {
  const role = user.value?.platformRole
  if (role === 'ADMIN') return '管理员'
  if (role === 'VIP') return 'VIP 会员'
  return '普通用户'
})
const vipExpiryText = computed(() => {
  if (user.value?.platformRole !== 'VIP') return ''
  const expires = user.value.vipExpiresAt
  if (!expires) return '未设置有效期'
  const date = normalizeBusinessDate(expires) ?? expires.slice(0, 10)
  return user.value.vipActive ? `有效期至 ${date}` : `已于 ${date} 到期`
})
const groups = computed(() => [
  { title: '发现', links: [{ name: 'explore', label: '公共图库', icon: 'picture' }, { name: 'ai-studio', label: 'AI 改图', icon: 'spark' }] },
  { title: '我的空间', links: [{ name: 'workspace', label: '我的图库', icon: 'collection' }, { name: 'my-favorites', label: '我的收藏', icon: 'bookmark' }, { name: 'my-analytics', label: '数据看板', icon: 'insight' }, { name: 'image-upload', label: '上传图片', icon: 'picture' }] },
  { title: '空间', links: [{ name: 'spaces', label: '我的空间', icon: 'team' }] },
  ...(user.value?.platformRole === 'ADMIN'
    ? [{ title: '管理', links: [{ name: 'admin-analytics', label: '平台数据', icon: 'insight' }, { name: 'admin-users', label: '用户管理', icon: 'users' }, { name: 'admin-spaces', label: '空间管理', icon: 'team' }, { name: 'admin-coupons', label: '优惠券管理', icon: 'coupon' }, { name: 'admin-images', label: '图片管理', icon: 'picture' }, { name: 'admin-audit', label: '图片审核', icon: 'audit' }] }]
    : []),
])

watch(() => route.fullPath, () => {
  mobileOpen.value = false
  if (accountMenu.value) accountMenu.value.open = false
  closeProfileResults()
})

// 顶栏输入框与路由中的公共图库关键词保持同步，刷新或前进后退时反映当前搜索结果。
watch(() => [route.name, route.query.keyword], () => {
  galleryQuery.value = showGallerySearch.value && typeof route.query.keyword === 'string'
    ? route.query.keyword
    : ''
}, { immediate: true })

// 初始化头像查询可能在布局挂载前已确认失效，首次挂载也要处理空会话。
watch(() => user.value, (value) => {
  if (!value && route.meta.requiresAuth) void router.replace({ name: 'login' })
}, { immediate: true })

async function logout() {
  if (pending.value) return
  pending.value = true
  error.value = ''
  try {
    if (await logoutSession()) await router.replace({ name: 'login' })
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '退出失败，请重试。'
  } finally {
    pending.value = false
  }
}

/**
 * 提交公共图库关键词搜索，跳转到独立的搜索结果页并从页面顶部开始展示；空关键词回到分类浏览。
 */
function submitGallerySearch() {
  const keyword = galleryQuery.value.trim().slice(0, 64)
  galleryQuery.value = keyword
  // 新搜索结果总是从顶部开始，避免停留在上一轮浏览的滚动位置。
  const scrollToTop = () => window.scrollTo({ top: 0, behavior: 'auto' })
  if (!keyword) {
    if (route.name === 'search') {
      void router.replace({ name: 'explore' }).then(scrollToTop)
    } else {
      scrollToTop()
    }
    return
  }
  const current = route.name === 'search' && typeof route.query.keyword === 'string' ? route.query.keyword : ''
  if (keyword === current) {
    scrollToTop()
    return
  }
  void router.push({ name: 'search', query: { keyword } }).then(scrollToTop)
}

// 关闭昵称搜索结果面板，并中止尚未返回的搜索请求。
function closeProfileResults() {
  profileRequest?.abort()
  profileRequest = undefined
  profileSearching.value = false
  profileLoadingMore.value = false
  profileResultsOpen.value = false
}

// 加载指定页的昵称搜索结果；追加模式用于滚动到底后翻页。
async function loadProfilePage(page: number, append: boolean) {
  const keyword = profileQuery.value.trim()
  const session = getActiveSession()
  if (!keyword || !session) return
  profileRequest?.abort()
  const controller = new AbortController()
  profileRequest = controller
  profileSearchError.value = ''
  if (append) {
    profileLoadingMore.value = true
  } else {
    profileResultsOpen.value = true
    profileSearching.value = true
  }
  try {
    const data = await searchPublicUsers(
      { displayName: keyword, page, pageSize: PROFILE_PAGE_SIZE },
      session.accessToken,
      controller.signal,
    )
    if (controller.signal.aborted) return
    profilePage.value = data.page
    profileTotal.value = data.total
    profileResults.value = append
      ? [...profileResults.value, ...data.records.filter((item) => !profileResults.value.some((loaded) => loaded.id === item.id))]
      : data.records
    // 只有唯一匹配时直接进入该用户主页，避免多余的一次点击。
    const onlyResult = data.records[0]
    if (!append && data.total === 1 && data.records.length === 1 && onlyResult) {
      closeProfileResults()
      await router.push({ name: 'public-profile', params: { id: onlyResult.id } })
    }
  } catch (failure) {
    if (controller.signal.aborted) return
    profileSearchError.value = failure instanceof Error ? failure.message : '搜索失败，请重试。'
  } finally {
    if (profileRequest === controller) {
      profileRequest = undefined
      profileSearching.value = false
      profileLoadingMore.value = false
    }
  }
}

// 提交新关键词时从第一页重新搜索。
function searchProfiles() {
  profileResults.value = []
  profileTotal.value = 0
  profilePage.value = 0
  void loadProfilePage(1, false)
}

// 面板滚动接近底部时加载下一页，正在加载或已加载完时跳过。
function onProfileResultsScroll(event: Event) {
  const element = event.target as HTMLElement
  if (element.scrollTop + element.clientHeight < element.scrollHeight - 48) return
  if (profileSearching.value || profileLoadingMore.value || !profileHasMore.value) return
  void loadProfilePage(profilePage.value + 1, true)
}
</script>

<template>
  <div class="app-layout" :class="{ collapsed, 'mobile-open': mobileOpen }" @keydown.esc="mobileOpen = false">
    <a class="skip-link" href="#workspace-content">跳到页面内容</a>
    <header class="topbar">
      <div class="brand-area">
        <button class="mobile-toggle icon-button" type="button" :aria-expanded="mobileOpen" aria-controls="app-sidebar" aria-label="切换导航" @click="mobileOpen = !mobileOpen">☰</button>
        <RouterLink class="brand" :to="{ name: 'workspace' }" aria-label="ImageCloud 我的图库">
          <img class="brand-mark" src="/icon.png" alt="" aria-hidden="true"><span>ImageCloud</span>
        </RouterLink>
      </div>
      <div class="topbar-context">
        <span class="breadcrumb">{{ route.meta.section }} <span aria-hidden="true">/</span> <strong>{{ route.meta.title }}</strong></span>
        <form v-if="showGallerySearch" class="search-placeholder" @submit.prevent="submitGallerySearch">
          <span aria-hidden="true">⌕</span>
          <input
            v-model="galleryQuery" placeholder="搜索公共图库"
            aria-label="搜索公共图库" autocomplete="off" maxlength="64"
          />
        </form>
        <div v-else-if="['workspace', 'teams'].includes(String(route.name))" class="search-placeholder">
          <span aria-hidden="true">⌕</span>
          <input :placeholder="'搜索' + String(route.meta.title) + '（即将上线）'" aria-label="图库搜索即将上线" disabled />
        </div>
        <div v-else-if="showProfileLookup" class="profile-search" @keydown.esc="closeProfileResults">
          <form class="search-placeholder" @submit.prevent="searchProfiles">
            <span aria-hidden="true">⌕</span>
            <input
              v-model="profileQuery" placeholder="按昵称搜索用户" aria-label="按昵称搜索用户"
              autocomplete="off" maxlength="12" @input="closeProfileResults"
            />
          </form>
          <div v-if="profileResultsOpen" class="profile-results" aria-label="用户搜索结果" @scroll="onProfileResultsScroll">
            <p v-if="profileSearching" class="results-status" role="status">正在搜索用户…</p>
            <p v-else-if="profileSearchError && !profileResults.length" class="results-status is-error" role="alert">{{ profileSearchError }}</p>
            <p v-else-if="!profileResults.length" class="results-status">没有找到昵称匹配的用户</p>
            <ul v-else>
              <li v-for="item in profileResults" :key="item.id">
                <div class="result-head">
                  <span class="result-avatar" aria-hidden="true">
                    {{ (item.displayName || item.account).slice(0, 1).toUpperCase() }}
                    <img v-if="item.avatarUrl" :src="item.avatarUrl" alt="" @error="($event.target as HTMLImageElement).hidden = true" />
                  </span>
                  <div class="result-identity">
                    <p class="result-name">{{ item.displayName || item.account }}</p>
                    <p class="result-account">@{{ item.account }}</p>
                  </div>
                </div>
                <div v-if="item.previewImageUrls.length" class="result-gallery">
                  <img v-for="url in item.previewImageUrls" :key="url" :src="url" alt="" loading="lazy" />
                  <span v-for="slot in 3 - item.previewImageUrls.length" :key="'empty-' + slot" class="result-gallery-empty" aria-hidden="true"></span>
                </div>
                <RouterLink class="result-link" :to="{ name: 'public-profile', params: { id: item.id } }">查看个人资料</RouterLink>
              </li>
            </ul>
            <p v-if="profileLoadingMore" class="results-status" role="status">正在加载更多用户…</p>
          </div>
        </div>
      </div>
      <div class="account-controls">
        <AccountAvatar :name="displayName" />
        <details ref="accountMenu" class="account-menu">
          <summary aria-label="账号菜单">
            <span class="account-name">{{ displayName }}</span><span class="chevron" aria-hidden="true">⌄</span>
          </summary>
          <div class="account-popover">
            <div class="popover-head">
              <AccountAvatar :name="displayName" size="medium" />
              <p class="popover-name">{{ displayName }}</p>
              <RouterLink class="popover-profile" :to="{ name: 'profile' }">查看个人资料</RouterLink>
            </div>
            <RouterLink class="account-link" :to="{ name: 'account-settings' }">账户设置</RouterLink>
            <RouterLink class="account-link" :to="{ name: 'coupons' }">优惠券</RouterLink>
            <div class="account-identity">
              <p class="identity-label">身份</p>
              <div class="identity-body">
                <p class="identity-role"
                  :class="{ 'is-vip': user?.platformRole === 'VIP', 'is-admin': user?.platformRole === 'ADMIN' }">
                  <span class="role-dot" aria-hidden="true"></span>{{ roleLabel }}
                </p>
                <p v-if="vipExpiryText" class="identity-expiry">{{ vipExpiryText }}</p>
              </div>
            </div>
            <button type="button" :disabled="pending" @click="logout">{{ pending ? '正在退出…' : `退出登录 @${user?.account ?? ''}` }}</button>
            <p v-if="error" class="logout-error" role="alert">{{ error }}</p>
          </div>
        </details>
      </div>
    </header>

    <button v-if="mobileOpen" class="sidebar-backdrop" type="button" aria-label="关闭导航" @click="mobileOpen = false"></button>
    <aside id="app-sidebar" class="sidebar">
      <nav aria-label="主导航">
        <div v-for="group in groups" :key="group.title" class="nav-group">
          <p class="nav-heading">{{ group.title }}</p>
          <RouterLink
            v-for="link in group.links" :key="link.name"
            :to="{ name: link.name }" class="nav-link" :title="link.label" :aria-label="link.label"
          >
            <span class="nav-icon" :class="link.icon" aria-hidden="true"></span>
            <span class="nav-label">{{ link.label }}</span>
          </RouterLink>
        </div>
      </nav>
      <button
        class="collapse-button" type="button" :aria-expanded="!collapsed" aria-controls="app-sidebar"
        :aria-label="collapsed ? '展开导航' : '收起导航'" :title="collapsed ? '展开导航' : '收起导航'"
        @click="collapsed = !collapsed"
      >
        <span aria-hidden="true">{{ collapsed ? '»' : '«' }}</span>
      </button>
    </aside>
    <main id="workspace-content" class="workspace-content" tabindex="-1" :inert="mobileOpen">
      <!-- 图库保留组件实例，从详情返回时无需重新挂载和重复请求。 -->
      <RouterView v-slot="{ Component }">
        <KeepAlive :include="['GalleryView', 'MyImagesView']">
          <component :is="Component" />
        </KeepAlive>
      </RouterView>
    </main>
  </div>
</template>

<style scoped>
.app-layout {
  --sidebar-width: 220px;
  --topbar-height: 76px;
  min-height: 100svh;
  background: #f7f8fa;
}

.app-layout.collapsed {
  --sidebar-width: 80px;
}

.skip-link {
  position: fixed;
  z-index: 50;
  top: -60px;
  left: 16px;
  padding: 12px;
  background: white;
  color: #2563eb;
}

.skip-link:focus {
  top: 12px;
}

.topbar {
  position: fixed;
  inset: 0 0 auto;
  z-index: 20;
  display: flex;
  align-items: center;
  height: var(--topbar-height);
  border-bottom: 1px solid #e3e6ec;
  background: #fff;
}

.brand-area {
  flex: 0 0 220px;
  display: flex;
  align-items: center;
  padding-left: 25px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  text-decoration: none;
  color: #111318;
  font-size: 1.14rem;
  font-weight: 750;
  letter-spacing: -0.05em;
}

.brand-mark {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  object-fit: cover;
}

.topbar-context {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 28px;
  flex: 1;
  min-width: 0;
  padding: 0 32px;
}

.breadcrumb {
  display: flex;
  align-items: center;
  gap: 14px;
  white-space: nowrap;
  font-size: 0.8rem;
  color: #5f6773;
}

.breadcrumb strong {
  color: #3a404b;
  font-weight: 500;
}

.breadcrumb > span {
  color: #c9ced8;
}

.search-placeholder {
  display: flex;
  align-items: center;
  gap: 10px;
  width: min(45vw, 440px);
  padding: 9px 16px;
  border-radius: 9px;
  background: #f1f3f7;
  color: #5f6773;
}

.search-placeholder > span {
  font-size: 24px;
  line-height: 1;
}

.search-placeholder input {
  width: 100%;
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
  font: inherit;
  font-size: 0.8rem;
}

.search-placeholder input::placeholder {
  color: #858d9a;
  opacity: 1;
}

.profile-search {
  position: relative;
}

/* 昵称搜索结果：展开为顶栏下方、导航右侧的整块内容区，滚动到底加载下一页。 */
.profile-results {
  position: fixed;
  z-index: 15;
  top: var(--topbar-height);
  right: 0;
  bottom: 0;
  left: var(--sidebar-width);
  overflow: auto;
  padding: 28px 32px 40px;
  border-top: 1px solid #e3e6ec;
  background: #f7f8fa;
  overscroll-behavior: contain;
}

.profile-results ul {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 320px), 1fr));
  gap: 16px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.profile-results li {
  display: grid;
  gap: 12px;
  align-content: start;
  padding: 16px;
  border: 1px solid #e3e6ec;
  border-radius: 12px;
  background: #fff;
}

.result-head {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.result-avatar {
  position: relative;
  display: grid;
  place-items: center;
  flex: 0 0 44px;
  width: 44px;
  height: 44px;
  overflow: hidden;
  border: 1px solid #c9ced8;
  border-radius: 50%;
  background: #e8f0ff;
  color: #2563eb;
  font-size: 1rem;
  font-weight: 600;
}

.result-avatar img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.result-identity {
  min-width: 0;
}

.result-name,
.result-account {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.result-name {
  margin: 0;
  font-size: 0.9rem;
  font-weight: 600;
}

.result-account {
  margin: 2px 0 0;
  color: #5f6773;
  font-size: 0.78rem;
}

/* 有审核通过图片时展示三格预览，不足三张用浅色占位补齐。 */
.result-gallery {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}

.result-gallery img,
.result-gallery-empty {
  width: 100%;
  aspect-ratio: 4 / 3;
  border-radius: 6px;
  background: #f1f3f7;
}

.result-gallery img {
  object-fit: cover;
}

.result-link {
  display: block;
  padding: 9px 10px;
  border: 1px solid #c9ced8;
  border-radius: 9px;
  color: #2563eb;
  font-size: 0.82rem;
  text-align: center;
  text-decoration: none;
}

.result-link:hover {
  background: #f1f3f7;
}

.results-status {
  margin: 0;
  padding: 12px 6px;
  color: #5f6773;
  font-size: 0.85rem;
  text-align: center;
}

.results-status.is-error {
  color: #b42318;
}

.account-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
  margin-inline: 12px 28px;
}

.account-menu {
  position: relative;
}

.account-menu summary {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 44px;
  cursor: pointer;
  list-style: none;
}

.account-menu summary::-webkit-details-marker {
  display: none;
}



.account-name {
  max-width: 130px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 0.8rem;
  font-weight: 600;
}

.chevron {
  color: #858d9a;
}

.account-popover {
  position: absolute;
  right: 0;
  top: 54px;
  width: 268px;
  overflow: hidden;
  border: 1px solid #e3e6ec;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 18px 48px rgb(24 61 49 / 12%), 0 2px 8px rgb(24 61 49 / 6%);
}

.account-popover p {
  margin: 0;
  overflow-wrap: anywhere;
}

.popover-head {
  display: grid;
  justify-items: center;
  padding: 22px 20px 18px;
  text-align: center;
}

.popover-head .avatar-control {
  margin-bottom: 10px;
}

.popover-name {
  font-size: 1.05rem;
  font-weight: 700;
  line-height: 1.4;
}

.popover-profile {
  margin-top: 4px;
  color: #5f6773;
  font-size: 0.9rem;
  text-decoration: none;
}

.popover-profile:hover {
  color: #2563eb;
  text-decoration: underline;
  text-underline-offset: 3px;
}

.account-link,
.account-popover button {
  display: flex;
  align-items: center;
  width: 100%;
  padding: 16px 22px;
  border: 0;
  border-top: 1px solid #eef0f4;
  background: transparent;
  color: #111318;
  font: inherit;
  font-size: 0.95rem;
  text-align: left;
  text-decoration: none;
  cursor: pointer;
}

.account-link:hover,
.account-popover button:hover:not(:disabled) {
  background: #f1f3f7;
}

/* 账号菜单中的身份行：与上下菜单项同高，右对齐呈现身份与有效期。 */
.account-identity {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
  padding: 14px 22px;
  border-top: 1px solid #eef0f4;
}

.identity-label {
  color: #858d9a;
  font-size: 0.78rem;
  line-height: 1.5;
}

.identity-body {
  display: grid;
  gap: 3px;
  justify-items: end;
  text-align: right;
}

.identity-role {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #111318;
  font-size: 0.82rem;
  font-weight: 600;
  line-height: 1.5;
}

.role-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: #b6bcc6;
}

.identity-role.is-vip .role-dot { background: #b98a2e; }
.identity-role.is-admin .role-dot { background: #2f5bea; }

.identity-expiry {
  color: #858d9a;
  font-size: 0.72rem;
  line-height: 1.4;
  font-variant-numeric: tabular-nums;
}

.account-popover button:disabled {
  cursor: wait;
  opacity: 0.6;
}

.account-popover .logout-error {
  padding: 12px 22px;
  border-top: 1px solid #eef0f4;
  color: #b42318;
  font-size: 0.8rem;
}

.sidebar {
  position: fixed;
  z-index: 10;
  top: var(--topbar-height);
  bottom: 0;
  left: 0;
  display: flex;
  flex-direction: column;
  width: var(--sidebar-width);
  padding: 32px 16px 20px;
  border-right: 1px solid #e3e6ec;
  background: #f1f3f7;
}

.sidebar nav {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
}

.nav-group + .nav-group {
  margin-top: 30px;
}

.nav-heading {
  margin: 0 14px 12px;
  font-size: 0.7rem;
  color: #858d9a;
}

.nav-link {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 44px;
  padding: 11px 14px;
  border-radius: 8px;
  text-decoration: none;
  color: #5f6773;
  font-size: 0.85rem;
}

.nav-link:hover {
  background: #e8f0ff;
  color: #2563eb;
}

.nav-link.router-link-exact-active {
  color: #2563eb;
  background: #e8f0ff;
  font-weight: 600;
}

.nav-icon {
  position: relative;
  flex: 0 0 18px;
  width: 18px;
  height: 18px;
}

/* AI 改图图标：四角星形，与图片类图标区分，呼应生成式操作。 */
.spark::before {
  content: '';
  position: absolute;
  inset: 1px;
  background: currentColor;
  clip-path: polygon(50% 0, 61% 39%, 100% 50%, 61% 61%, 50% 100%, 39% 61%, 0 50%, 39% 39%);
}

.picture {
  border: 1.5px solid currentColor;
  border-radius: 3px;
}

.picture::before {
  content: '';
  position: absolute;
  inset: 6px 2px 2px;
  background: currentColor;
  clip-path: polygon(0 100%, 38% 15%, 62% 65%, 80% 45%, 100% 100%);
}

.picture::after {
  content: '';
  position: absolute;
  top: 3px;
  right: 3px;
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: currentColor;
}

.collection {
  border: 1.5px solid currentColor;
  border-radius: 3px;
  height: 14px;
  margin-top: 3px;
}

.collection::before {
  content: '';
  position: absolute;
  left: 2px;
  right: 2px;
  top: -5px;
  border-top: 1.5px solid currentColor;
}

/* 收藏图标：书签外框加底部斜切凹口，与收藏动作对应。 */
.bookmark::before {
  content: '';
  position: absolute;
  inset: 1px 2px 3px;
  border: 1.5px solid currentColor;
  border-bottom: 0;
  border-radius: 2px 2px 0 0;
}

.bookmark::after {
  content: '';
  position: absolute;
  left: 50%;
  top: 52%;
  width: 8px;
  height: 8px;
  border-top: 1.5px solid currentColor;
  border-left: 1.5px solid currentColor;
  transform: translateX(-50%) rotate(45deg);
}

/* 优惠券图标：票券外框加竖向撕裂线，与图片、空间类图标区分。 */
.coupon {
  border: 1.5px solid currentColor;
  border-radius: 4px;
  height: 13px;
  margin-top: 2px;
}

.coupon::before {
  content: '';
  position: absolute;
  top: 2px;
  bottom: 2px;
  left: 6px;
  border-left: 1.5px dashed currentColor;
}

/* 数据看板图标：三根递增柱形，与图库、收藏等图片类图标区分。 */
.insight {
  background:
    linear-gradient(currentColor, currentColor) 0 100% / 3px 6px no-repeat,
    linear-gradient(currentColor, currentColor) 7px 100% / 3px 11px no-repeat,
    linear-gradient(currentColor, currentColor) 14px 100% / 3px 16px no-repeat;
}

.team {
  border: 1.5px solid currentColor;
  border-radius: 3px;
  height: 14px;
  margin-top: 3px;
}

.team::before {
  content: '';
  position: absolute;
  width: 8px;
  height: 4px;
  left: -1.5px;
  top: -5px;
  border: 1.5px solid currentColor;
  border-bottom: 0;
  border-radius: 3px 3px 0 0;
}

.users::before {
  content: '';
  position: absolute;
  width: 7px;
  height: 7px;
  top: 0;
  left: 3px;
  border: 1.5px solid currentColor;
  border-radius: 50%;
  box-shadow: 5px 1px 0 -1px #f1f3f7, 6px 1px 0 0 currentColor;
}

.users::after {
  content: '';
  position: absolute;
  bottom: 0;
  left: 0;
  width: 18px;
  height: 8px;
  border: 1.5px solid currentColor;
  border-radius: 8px 8px 3px 3px;
}

/* 审核图标：圆圈内一个对勾，与管理区的审核动作对应。 */
.audit {
  border: 1.5px solid currentColor;
  border-radius: 50%;
}

.audit::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 6px;
  width: 7px;
  height: 4px;
  border-left: 1.5px solid currentColor;
  border-bottom: 1.5px solid currentColor;
  transform: rotate(-45deg);
}

/* 收起按钮悬浮在侧边栏右侧边线中点，配色沿用侧栏底色，避免形成突兀的白色圆点。 */
.collapse-button {
  position: absolute;
  top: 50%;
  right: 0;
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: 1px solid #e3e6ec;
  border-radius: 50%;
  background: #eef1f6;
  color: #8a929e;
  font: inherit;
  font-size: 14px;
  line-height: 1;
  cursor: pointer;
  opacity: 0.75;
  transform: translate(50%, -50%);
  transition: opacity 0.18s ease, background 0.18s ease, color 0.18s ease, border-color 0.18s ease;
}

.collapse-button:hover,
.collapse-button:focus-visible {
  opacity: 1;
  background: #e8f0ff;
  border-color: #c7d7f7;
  color: #2563eb;
}

.collapsed .sidebar .nav-heading {
  font-size: 0;
  height: 0;
  margin: 0 0 12px;
}

.collapsed .sidebar .nav-label {
  display: none;
}

.collapsed .sidebar .nav-link {
  padding-inline: 15px;
}

.workspace-content {
  min-height: 100svh;
  padding-top: var(--topbar-height);
  margin-left: var(--sidebar-width);
  outline: none;
}

:is(button, a, summary):focus-visible {
  outline: 2px solid #2563eb;
  outline-offset: 3px;
}

.mobile-toggle, .sidebar-backdrop {
  display: none;
}

@media (max-width: 1000px) {

  .breadcrumb {
    display: none;
  }

  .topbar-context {
    padding-inline: 20px;
  }
}

@media (max-width: 680px) {

  .app-layout {
    --topbar-height: 64px;
  }

  .brand-area {
    flex: 1;
    gap: 14px;
    padding-left: 16px;
  }

  .brand {
    font-size: 1.05rem;
  }

  .brand-mark {
    width: 28px;
    height: 28px;
  }

  .mobile-toggle {
    display: block;
    padding: 6px;
    border: 0;
    background: none;
    color: #2563eb;
    font-size: 20px;
    cursor: pointer;
  }

  .topbar-context, .account-name {
    display: none;
  }

  .account-controls {
    margin-inline: 10px 20px;
  }

  .sidebar {
    display: none;
    width: 220px;
    z-index: 30;
    box-shadow: 15px 0 40px #11131814;
  }

  .mobile-open .sidebar {
    display: flex;
  }

  .app-layout .sidebar .nav-heading {
    font-size: 0.7rem;
    height: auto;
    margin: 0 14px 12px;
  }

  .app-layout .sidebar .nav-label {
    display: inline;
  }

  .collapse-button {
    display: none;
  }

  .sidebar-backdrop {
    display: block;
    position: fixed;
    inset: var(--topbar-height) 0 0;
    z-index: 25;
    border: 0;
    background: #11131844;
  }

  .workspace-content {
    margin-left: 0;
  }

  .profile-results {
    left: 0;
    padding: 16px 16px 28px;
  }
}
</style>
