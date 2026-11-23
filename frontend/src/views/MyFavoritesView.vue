<script setup lang="ts">
import { RouterLink } from 'vue-router'
import PageHeader from '../components/PageHeader.vue'
</script>

<template>
  <main class="favorites-page">
    <PageHeader title="我的收藏" kicker="MY FAVORITES" section="我的空间" watermark="藏"
      description="把喜欢的作品收进这里，随时回看；收藏能力正在开发中。">
      <template #actions>
        <span class="status-chip">开发中</span>
      </template>
    </PageHeader>

    <section class="placeholder" role="status">
      <span class="placeholder-mark" aria-hidden="true">
        <svg width="34" height="34" viewBox="0 0 24 24" fill="none">
          <path d="M6 3.8h12v16.4L12 15.6l-6 4.6z" stroke="currentColor" stroke-width="1.4"
            stroke-linejoin="round" />
        </svg>
      </span>
      <h2>收藏功能开发中</h2>
      <p>上线后，你在图片详情与公共图库中收藏的作品都会出现在这里。</p>
      <RouterLink class="primary-btn" :to="{ name: 'explore' }">先去公共图库看看</RouterLink>
    </section>
  </main>
</template>

<style scoped>
.favorites-page { max-width: 1600px; margin: 0 auto; padding: clamp(24px, 3vw, 44px); }

.status-chip {
  display: inline-flex;
  align-items: center;
  min-height: 30px;
  padding: 0 12px;
  border: 1px solid var(--line-strong);
  border-radius: 999px;
  background: var(--surface-muted);
  color: var(--muted);
  font-size: 0.72rem;
  font-weight: 600;
  letter-spacing: 0.16em;
}

.placeholder {
  display: grid;
  justify-items: center;
  gap: 14px;
  margin-top: 10px;
  padding: clamp(48px, 9vw, 96px) clamp(20px, 5vw, 56px);
  border: 1px dashed var(--line-strong);
  border-radius: 16px;
  background:
    repeating-linear-gradient(135deg, rgb(17 19 24 / 2%) 0 1px, transparent 1px 10px);
  text-align: center;
}

.placeholder-mark {
  display: grid;
  place-items: center;
  width: 68px;
  height: 68px;
  margin-bottom: 4px;
  border: 1px solid var(--line);
  border-radius: 50%;
  background: var(--surface);
  color: var(--accent);
}

.placeholder h2 {
  margin: 0;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: clamp(1.15rem, 1.8vw, 1.4rem);
  font-weight: 600;
  letter-spacing: 0.04em;
}

.placeholder p {
  max-width: 34em;
  margin: 0;
  color: var(--muted);
  font-size: 0.88rem;
  line-height: 1.7;
}

.placeholder .primary-btn {
  display: inline-flex;
  align-items: center;
  min-height: 42px;
  margin-top: 6px;
  padding: 0 20px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: var(--on-accent);
  font-size: 0.84rem;
  font-weight: 600;
  letter-spacing: 0.02em;
  text-decoration: none;
  transition: background 0.16s ease, border-color 0.16s ease, transform 0.16s ease;
}

.placeholder .primary-btn:hover {
  border-color: var(--accent);
  background: var(--accent);
  transform: translateY(-1px);
}
</style>
