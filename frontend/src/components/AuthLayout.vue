<script setup lang="ts">
// 登录与注册共用品牌布局和表单样式，各自处理校验和提交。
defineProps<{ title: string; description: string }>()
</script>

<template>
  <main class="auth-page">
    <header class="auth-top">
      <div class="brand">
        <img class="brand-mark" src="/icon.png" alt="" aria-hidden="true" />
        <span>ImageCloud</span>
      </div>
      <p class="auth-note">个人与团队的私有云图库</p>
    </header>

    <section class="auth-panel" aria-labelledby="auth-title">
      <h1 id="auth-title">{{ title }}</h1>
      <p class="intro">{{ description }}</p>

      <slot />

      <p v-if="$slots.footer" class="auth-footer"><slot name="footer" /></p>
    </section>
  </main>
</template>

<style scoped>
/* 单列排版：品牌固定左上，表单垂直居中，用留白和字号建立层级，不再使用半屏封面图。 */
.auth-page {
  display: grid;
  grid-template-rows: auto 1fr;
  min-height: 100vh;
  min-height: 100svh;
  padding: clamp(20px, 3vw, 36px) clamp(22px, 5vw, 72px);
  color: var(--ink);
}

.auth-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  font-size: 1.02rem;
  font-weight: 700;
  letter-spacing: -0.04em;
}

.brand-mark {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  object-fit: cover;
}

.auth-note {
  margin: 0;
  color: var(--faint);
  font-size: 0.75rem;
  letter-spacing: 0.02em;
}

.auth-panel {
  align-self: center;
  justify-self: center;
  width: min(100%, 380px);
  padding-block: clamp(40px, 9vh, 120px);
  animation: auth-in 0.5s cubic-bezier(0.22, 0.7, 0.3, 1) both;
}

h1 {
  margin: 0;
  font-family: var(--font-display);
  font-size: clamp(2.2rem, 4.6vw, 2.9rem);
  font-weight: 600;
  line-height: 1.08;
  letter-spacing: 0.045em;
}

/* 标题上方用一小段强调色线段呼应内页标题的编辑式编排。 */
h1::before {
  content: '';
  display: block;
  width: 26px;
  height: 1px;
  margin-bottom: 20px;
  background: var(--accent);
}

.intro {
  margin: 14px 0 34px;
  color: var(--muted);
  font-size: 0.95rem;
  line-height: 1.65;
}

:deep(.auth-form),
:deep(.field) {
  display: grid;
}

:deep(.auth-form) {
  gap: 18px;
}

:deep(.field) {
  gap: 7px;
}

:deep(label) {
  color: var(--muted);
  font-size: 0.78rem;
  font-weight: 600;
}

:deep(input),
:deep(button) {
  min-width: 0;
  min-height: 48px;
  border-radius: 10px;
  font: inherit;
}

:deep(input) {
  width: 100%;
  padding: 10px 14px;
  border: 1px solid var(--line-strong);
  background: var(--surface);
  color: var(--ink);
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}

:deep(input::placeholder) {
  color: var(--faint);
}

:deep(input:focus) {
  border-color: var(--accent);
  outline: none;
  box-shadow: 0 0 0 3px #2563eb1f;
}

:deep(button) {
  margin-top: 6px;
  border: 1px solid var(--ink);
  border-radius: var(--control-radius);
  background: var(--ink);
  color: #ffffff;
  font-weight: 600;
  letter-spacing: 0.02em;
  transition: background 0.18s ease, border-color 0.18s ease, transform 0.18s ease, box-shadow 0.18s ease;
}

:deep(button:hover:not(:disabled)) {
  background: var(--accent);
  border-color: var(--accent);
  transform: translateY(-1px);
  box-shadow: 0 8px 20px #2563eb26;
}

:deep(button:disabled) {
  cursor: wait;
  opacity: 0.7;
}

:deep(.field-hint) {
  margin: 0;
  color: var(--muted);
  font-size: 0.78rem;
  line-height: 1.5;
}

:deep(.form-error),
:deep(.form-status) {
  margin: 0;
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 0.82rem;
  line-height: 1.5;
}

:deep(.form-error) {
  color: var(--danger);
  background: var(--danger-soft);
}

:deep(.form-status) {
  margin-bottom: 16px;
  color: var(--accent);
  background: var(--accent-soft);
}

.auth-footer {
  margin: 28px 0 0;
  padding-top: 20px;
  border-top: 1px solid var(--line);
  color: var(--muted);
  font-size: 0.875rem;
}

.auth-footer :deep(a) {
  color: var(--accent);
  font-weight: 600;
  text-underline-offset: 3px;
}

@keyframes auth-in {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@media (max-width: 720px) {
  .auth-page {
    padding: 20px 22px 28px;
  }

  .auth-note {
    display: none;
  }

  .auth-panel {
    width: 100%;
    padding-block: 32px 48px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .auth-panel {
    animation: none;
  }
}
</style>
