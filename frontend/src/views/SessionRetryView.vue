<script setup lang="ts">
import { ref } from 'vue'
import { useRouter, type LocationQueryRaw, type LocationQueryValue } from 'vue-router'
import { parseUserId } from '../admin/users'
import AuthLayout from '../components/AuthLayout.vue'

const router = useRouter()
const pending = ref(false)
function restoredUploadQuery(destination: string, state: Record<string, unknown>): LocationQueryRaw {
  if (destination !== 'image-upload' || state.resumeUploadHasSpaceId !== true) return {}
  const value: unknown = state.resumeUploadSpaceId
  const values: unknown[] = Array.isArray(value) ? value : [value]
  // 不解析 Long，也不合并重复值；无效空间交给上传页面阻止，不能降级为无空间。
  if (values.length > 0 && values.every((item) => item === null || typeof item === 'string')) {
    return { spaceId: value as LocationQueryValue | LocationQueryValue[] }
  }
  // 被篡改的恢复状态保留一个无效值，避免静默删除空间归属。
  return { spaceId: '' }
}

async function retry() {
  if (pending.value) return
  pending.value = true
  try {
    // 同一个重试组件可承接新的导航，每次点击读取同一份最新状态，避免沿用旧目标。
    const state: Record<string, unknown> = window.history.state ?? {}
    const requestedRoute = state.resumeRoute
    const requestedId = state.resumeId
    const resumeId = typeof requestedId === 'string' ? parseUserId(requestedId) : null
    const destination = typeof requestedRoute === 'string' && ['workspace', 'image-upload', 'explore', 'teams', 'admin-users', 'admin-images', 'profile', 'account-settings', 'public-profile'].includes(requestedRoute)
      ? requestedRoute : 'workspace'
    // 通过同一个路由守卫重试，服务仍不可用时继续留在此页。
    const name = destination === 'public-profile' && !resumeId ? 'workspace' : destination
    await router.replace({ name, params: name === 'public-profile' ? { id: resumeId! } : {}, query: restoredUploadQuery(name, state) })
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <AuthLayout title="暂时无法验证登录" description="请重试验证以继续访问。">
    <form class="auth-form" :aria-busy="pending" @submit.prevent="retry">
      <button type="submit" :disabled="pending">{{ pending ? '正在验证…' : '重试验证' }}</button>
    </form>
  </AuthLayout>
</template>
