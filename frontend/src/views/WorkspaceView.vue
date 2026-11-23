<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import PageHeader from '../components/PageHeader.vue'

const route = useRoute()
// 三个图库占位页共用同一组件，标题文案与水印随路由切换。
const headerMeta = computed(() => ({
  workspace: { kicker: 'MY LIBRARY', watermark: '图', description: '整理并浏览你的私有图片收藏。' },
  explore: { kicker: 'PUBLIC GALLERY', watermark: '览', description: '浏览社区审核通过的公开图片。' },
  teams: { kicker: 'TEAM SPACES', watermark: '队', description: '查看团队共享的图片与素材。' },
}[String(route.name)] ?? { kicker: '', watermark: '', description: '' }))
</script>

<template>
  <!-- 图库与团队功能尚未接入，共用正式导航中的占位内容。 -->
  <section class="placeholder-page" :aria-label="String(route.meta.title)">
    <PageHeader
      :title="String(route.meta.title)"
      :kicker="headerMeta.kicker"
      :section="String(route.meta.section ?? '')"
      :watermark="headerMeta.watermark"
      :description="headerMeta.description"
    >
      <!-- 上传入口对所有已登录角色开放，图库浏览继续使用占位内容。 -->
      <template #actions>
        <RouterLink v-if="route.name === 'workspace'" class="upload-link" :to="{ name: 'image-upload' }">上传图片</RouterLink>
      </template>
    </PageHeader>
    <p v-if="route.query.notice === 'admin-only'" class="permission-notice" role="alert">
      当前账号没有用户管理权限。
    </p>
    <div class="placeholder-content">
      <span class="placeholder-picture" aria-hidden="true">▧</span>
      <h2>{{ route.meta.title }}即将上线</h2>
      <p>页面建设中</p>
    </div>
  </section>
</template>

<style scoped>
.placeholder-page {
  padding: clamp(24px, 3vw, 44px);
}

.upload-link {
  padding: 11px 18px;
  border-radius: var(--control-radius);
  background: var(--ink);
  color: white;
  text-decoration: none;
  font-size: 0.875rem;
  font-weight: 600;
  letter-spacing: 0.02em;
  transition: background 0.18s ease, transform 0.18s ease, box-shadow 0.18s ease;
}

.upload-link:hover {
  background: var(--accent);
  transform: translateY(-1px);
  box-shadow: 0 8px 20px rgb(37 99 235 / 18%);
}

.upload-link:focus-visible {
  outline: 3px solid #2563eb;
  outline-offset: 3px;
}

.placeholder-content {
  display: grid;
  justify-items: center;
  align-content: center;
  min-height: 60vh;
}

.placeholder-picture {
  font-size: 42px;
  color: #5f6773;
}

h2 {
  margin: 18px 0 8px;
  font-size: 1.125rem;
  font-weight: 500;
}

p {
  color: #5f6773;
  font-size: 0.875rem;
}

.permission-notice {
  padding: 12px;
  color: #b42318;
  background: #fef3f2;
  border-radius: 8px;
}
</style>
