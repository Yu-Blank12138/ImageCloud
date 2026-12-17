import { createRouter, createWebHistory } from 'vue-router'
import { ensureSession, getActiveSession } from '../auth/session'
import LoginView from '../views/LoginView.vue'
import RegisterView from '../views/RegisterView.vue'
import SessionRetryView from '../views/SessionRetryView.vue'
import AppLayout from '../layouts/AppLayout.vue'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/', redirect: { name: 'workspace' } },
    { path: '/login', name: 'login', component: LoginView, meta: { title: '登录' } },
    { path: '/register', name: 'register', component: RegisterView, meta: { title: '注册' } },
    {
      path: '/session-retry',
      name: 'session-retry',
      component: SessionRetryView,
      meta: { title: '验证登录' },
    },
    {
      path: '/',
      component: AppLayout,
      meta: { requiresAuth: true },
      children: [
        { path: 'images/upload', name: 'image-upload', component: () => import('../views/UserImageUploadView.vue'), meta: { title: '上传图片', section: '我的空间' } },
        { path: 'profile/:id', name: 'public-profile', component: () => import('../views/ProfileView.vue'), meta: { title: '用户主页', section: '发现' } },
        { path: 'profile', name: 'profile', component: () => import('../views/ProfileView.vue'), meta: { title: '个人主页', section: '我的账号' } },
        { path: 'settings/account', name: 'account-settings', component: () => import('../views/AccountSettingsView.vue'), meta: { title: '账户设置', section: '我的账号' } },
        { path: 'coupons', name: 'coupons', component: () => import('../views/CouponsView.vue'), meta: { title: '优惠券', section: '我的账号' } },
        { path: 'workspace', name: 'workspace', component: () => import('../views/MyImagesView.vue'), meta: { title: '我的图库', section: '我的空间' } },
        { path: 'analytics', name: 'my-analytics', component: () => import('../views/AnalyticsView.vue'), meta: { title: '数据看板', section: '我的空间' } },
        { path: 'favorites', name: 'my-favorites', component: () => import('../views/MyFavoritesView.vue'), meta: { title: '我的收藏', section: '我的空间' } },
        { path: 'explore', name: 'explore', component: () => import('../views/GalleryView.vue'), meta: { title: '公共图库', section: '发现' } },
        { path: 'ai', name: 'ai-studio', component: () => import('../views/AiStudioView.vue'), meta: { title: 'AI 改图', section: '发现' } },
        { path: 'search', name: 'search', component: () => import('../views/GalleryView.vue'), meta: { title: '图片搜索', section: '发现' } },
        { path: 'image/:id', name: 'image-detail', component: () => import('../views/ImageDetailView.vue'), meta: { title: '图片详情', section: '发现' } },
        { path: 'spaces', name: 'spaces', component: () => import('../views/SpacesView.vue'), meta: { title: '我的空间', section: '空间' } },
        { path: 'spaces/:id', name: 'space-detail', component: () => import('../views/SpaceDetailView.vue'), meta: { title: '空间详情', section: '空间' } },
        { path: 'teams', name: 'teams', redirect: { name: 'spaces' } },
        { path: 'admin/images', name: 'admin-images', component: () => import('../views/AdminImagesView.vue'), meta: { title: '图片管理', section: '管理' } },
        { path: 'admin/audit', name: 'admin-audit', component: () => import('../views/AdminAuditView.vue'), meta: { title: '图片审核', section: '管理' } },
        {
          path: 'admin/users',
          name: 'admin-users',
          component: () => import('../views/AdminUsersView.vue'),
          meta: { title: '用户管理', section: '管理' },
        },
        {
          path: 'admin/spaces',
          name: 'admin-spaces',
          component: () => import('../views/AdminSpacesView.vue'),
          meta: { title: '空间管理', section: '管理' },
        },
        {
          path: 'admin/coupons',
          name: 'admin-coupons',
          component: () => import('../views/AdminCouponsView.vue'),
          meta: { title: '优惠券管理', section: '管理' },
        },
        {
          path: 'admin/analytics',
          name: 'admin-analytics',
          component: () => import('../views/AdminAnalyticsView.vue'),
          meta: { title: '平台数据', section: '管理' },
        },
      ],
    },
  ],
})

// 受保护页面先确认会话，管理接口仍会独立检查最新角色。
router.beforeEach(async (to, from) => {
  const adminPage = ['admin-users', 'admin-images', 'admin-audit', 'admin-spaces', 'admin-coupons', 'admin-analytics'].includes(String(to.name))
  if (!to.meta.requiresAuth) return
  const status = await ensureSession()
  if (status === 'anonymous') return { name: 'login', query: { redirect: to.fullPath }, replace: true }
  if (status === 'unavailable') {
    const state = {
      resumeRoute: String(to.name ?? 'workspace'),
      resumeId: to.params.id,
      // 只为上传保留空间上下文；显式记录缺省，防止 history 合并后残留旧空间。
      ...(to.name === 'image-upload' ? {
        resumeUploadHasSpaceId: Object.prototype.hasOwnProperty.call(to.query, 'spaceId'),
        resumeUploadSpaceId: to.query.spaceId ?? null,
      } : {}),
    }
    // 已在重试页时，同路径重定向可能被去重；仍需覆盖最新恢复目标及其限定参数。
    if (from.name === 'session-retry') {
      router.options.history.replace(from.fullPath, state)
    }
    return { name: 'session-retry', state, replace: true }
  }
  if (adminPage && getActiveSession()?.user.platformRole !== 'ADMIN') {
    return { name: 'workspace', query: { notice: 'admin-only' }, replace: true }
  }
})

router.afterEach((to, _from, failure) => {
  if (!failure) document.title = to.meta.title ? `${to.meta.title} · ImageCloud` : 'ImageCloud'
})

export default router
