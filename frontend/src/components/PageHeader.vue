<script setup lang="ts">
import { computed } from 'vue'

// 页面标题：统一各页的编辑式标题编排，由章节标签、衬线大标题、描述、操作区与裁切水印组成。
// 标题逐字入场，装饰字只做极低对比度的排版背景，避免与操作按钮争夺注意力。
const props = withDefaults(defineProps<{
  /** 页面标题，逐字拆分后渲染，同时作为无障碍名称 */
  title: string
  /** 标题上方的拉丁小标，如 LIBRARY / ADMIN */
  kicker?: string
  /** 标题上方的中文分区，如 我的空间 / 管理 */
  section?: string
  /** 简短的页面说明，也可通过 description 插槽传入动态内容 */
  description?: string
  /** 右侧的装饰汉字，默认取标题首字 */
  watermark?: string
}>(), {
  kicker: '',
  section: '',
  description: '',
  watermark: '',
})

const characters = computed(() => Array.from(props.title))
const mark = computed(() => props.watermark || characters.value[0] || '')
</script>

<template>
  <header class="page-header">
    <div class="heading">
      <span class="watermark" aria-hidden="true">{{ mark }}</span>
      <p v-if="kicker || section" class="eyebrow">
        <span class="eyebrow-rule" aria-hidden="true"></span>
        <span v-if="kicker" class="kicker">{{ kicker }}</span>
        <span v-if="kicker && section" class="separator" aria-hidden="true">·</span>
        <span v-if="section" class="section">{{ section }}</span>
      </p>
      <h1 class="title" :aria-label="title">
        <span class="title-chars" aria-hidden="true">
          <span
            v-for="(char, index) in characters" :key="index" class="char"
            :style="{ '--i': index }"
          >{{ char === ' ' ? '\u00A0' : char }}</span>
        </span>
      </h1>
      <div v-if="description || $slots.description" class="description">
        <slot name="description"><p>{{ description }}</p></slot>
      </div>
    </div>
    <div v-if="$slots.actions" class="actions">
      <slot name="actions" />
    </div>
    <span class="baseline" aria-hidden="true"></span>
  </header>
</template>

<style scoped>
.page-header {
  position: relative;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: clamp(16px, 2.4vw, 32px);
  flex-wrap: wrap;
  padding-bottom: clamp(16px, 1.8vw, 22px);
  margin-bottom: clamp(24px, 2.8vw, 36px);
}

/* 标题区承载右侧装饰字，仅用于排版点缀，不参与文字流。 */
.heading {
  position: relative;
  flex: 1 1 min(100%, 460px);
  min-width: 0;
}

.watermark {
  position: absolute;
  top: 0;
  right: 0;
  font-family: var(--font-display);
  font-size: clamp(72px, 7vw, 104px);
  font-weight: 700;
  line-height: 1;
  color: rgb(17 19 24 / 4%);
  -webkit-text-stroke: 1px rgb(17 19 24 / 9%);
  pointer-events: none;
  user-select: none;
  transform-origin: top right;
  animation: mark-in 1.3s cubic-bezier(0.2, 0.7, 0.2, 1) 0.12s both;
}

.eyebrow {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0 0 clamp(10px, 1.2vw, 14px);
  color: var(--faint);
  font-size: 0.66rem;
  letter-spacing: 0.22em;
  text-transform: uppercase;
}

.eyebrow-rule {
  width: 26px;
  height: 1px;
  background: var(--accent);
  opacity: 0.9;
}

.separator {
  color: var(--line-strong);
  letter-spacing: 0;
}

.section {
  letter-spacing: 0.24em;
}

.title {
  position: relative;
  margin: 0;
  color: var(--ink);
  font-family: var(--font-display);
  font-size: clamp(2.05rem, 4.2vw, 3.2rem);
  font-weight: 600;
  line-height: 1.05;
  letter-spacing: 0.045em;
}

.title-chars {
  display: inline-flex;
}

.char {
  display: inline-block;
  animation: char-rise 0.72s cubic-bezier(0.16, 0.84, 0.28, 1) both;
  animation-delay: calc(var(--i) * 55ms + 60ms);
}

.description {
  position: relative;
  margin-top: clamp(10px, 1.2vw, 14px);
  color: var(--muted);
  font-size: 0.85rem;
  line-height: 1.6;
}

:slotted(p) {
  margin: 0;
}

.actions {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 10px;
  padding-bottom: 2px;
}

/* 底线：左侧短促的强调色线段收束标题，右侧延续为细发丝线。 */
.baseline {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  height: 1px;
  background: linear-gradient(90deg, var(--accent) 0 56px, #d8dde5 56px 100%);
  transform-origin: left;
  animation: rule-grow 0.9s cubic-bezier(0.2, 0.7, 0.2, 1) 0.05s both;
}

@keyframes char-rise {
  from {
    opacity: 0;
    transform: translateY(0.34em);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@keyframes mark-in {
  from {
    opacity: 0;
    transform: scale(0.94);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@keyframes rule-grow {
  from {
    transform: scaleX(0);
  }
  to {
    transform: scaleX(1);
  }
}

@media (max-width: 680px) {
  .watermark {
    font-size: 64px;
  }

  .title {
    font-size: 1.85rem;
  }
}

@media (prefers-reduced-motion: reduce) {
  .watermark,
  .char,
  .baseline {
    animation: none;
  }
}
</style>
