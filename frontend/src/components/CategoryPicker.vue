<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * 分类选择器：已选项以气泡展示在控件上方，点击控件展开固定分类下拉，再次点击取消选择。
 * 选项数量上限由调用方按项目约束传入，达到上限后未选项不可再选。
 */
const props = withDefaults(defineProps<{
  modelValue: string[]
  options: readonly string[]
  max?: number
  disabled?: boolean
  placeholder?: string
}>(), {
  max: 5,
  disabled: false,
  placeholder: '选择分类',
})

const emit = defineEmits<{
  (event: 'update:modelValue', value: string[]): void
}>()

const root = ref<HTMLElement | null>(null)
const open = ref(false)

const selected = computed(() => props.modelValue ?? [])
const full = computed(() => selected.value.length >= props.max)

/** 展开或收起下拉；禁用时不响应。 */
function toggleOpen() {
  if (!props.disabled) open.value = !open.value
}

/** 点击选项：已选则移除，未选且未达上限则追加。 */
function choose(option: string) {
  if (props.disabled) return
  if (selected.value.includes(option)) {
    emit('update:modelValue', selected.value.filter(item => item !== option))
    return
  }
  if (full.value) return
  emit('update:modelValue', [...selected.value, option])
}

/** 移除已选分类气泡。 */
function remove(option: string) {
  if (props.disabled) return
  emit('update:modelValue', selected.value.filter(item => item !== option))
}

/** 点击组件外部时收起下拉，避免浮层遮住其他字段。 */
function onDocumentPointer(event: PointerEvent) {
  if (open.value && root.value && !root.value.contains(event.target as Node)) open.value = false
}

/** Esc 优先收起下拉，不影响外层弹窗。 */
function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && open.value) {
    open.value = false
    event.stopPropagation()
  }
}

onMounted(() => {
  document.addEventListener('pointerdown', onDocumentPointer)
  document.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointer)
  document.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <div ref="root" class="picker" :class="{ 'is-disabled': disabled }">
    <div v-if="selected.length" class="chips">
      <span v-for="item in selected" :key="item" class="chip">
        {{ item }}
        <button v-if="!disabled" type="button" class="chip-remove" :aria-label="`移除分类 ${item}`"
          @click="remove(item)">×</button>
      </span>
    </div>
    <button type="button" class="trigger" :disabled="disabled" :aria-expanded="open" aria-haspopup="listbox"
      @click="toggleOpen">
      <span>{{ selected.length ? `已选 ${selected.length}/${max}` : placeholder }}</span>
      <svg width="12" height="12" viewBox="0 0 16 16" fill="none" aria-hidden="true" :class="{ 'is-open': open }">
        <path d="m4 6 4 4 4-4" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"
          stroke-linejoin="round" />
      </svg>
    </button>
    <ul v-if="open" class="menu" role="listbox" aria-multiselectable="true">
      <li v-for="option in options" :key="option">
        <button type="button" class="option" :class="{ 'is-selected': selected.includes(option) }"
          :disabled="!selected.includes(option) && full" role="option" :aria-selected="selected.includes(option)"
          @click="choose(option)">
          <span>{{ option }}</span>
          <span class="mark" aria-hidden="true">{{ selected.includes(option) ? '✓' : '' }}</span>
        </button>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.picker { position: relative; display: grid; gap: 6px; }

.chips { display: flex; flex-wrap: wrap; gap: 6px; }

.chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-muted);
  color: var(--ink);
  font-size: 0.74rem;
  font-weight: 500;
  letter-spacing: normal;
}

.chip-remove {
  padding: 0 1px;
  border: 0;
  background: transparent;
  color: var(--muted);
  font: inherit;
  font-size: 0.9rem;
  line-height: 1;
  cursor: pointer;
}
.chip-remove:hover { color: #b42318; }

.trigger {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  min-height: 40px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: var(--surface-muted);
  color: var(--muted);
  font: inherit;
  font-size: 0.84rem;
  letter-spacing: normal;
  cursor: pointer;
  transition: border-color 0.16s ease;
}
.trigger:hover:not(:disabled) { border-color: var(--ink); }
.trigger:disabled { opacity: 0.55; cursor: default; }
.trigger svg { transition: transform 0.16s ease; }
.trigger svg.is-open { transform: rotate(180deg); }

.menu {
  position: absolute;
  z-index: 40;
  top: calc(100% + 4px);
  left: 0;
  right: 0;
  max-height: 220px;
  margin: 0;
  padding: 6px;
  overflow: auto;
  list-style: none;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface);
  box-shadow: 0 18px 40px rgb(17 19 24 / 14%);
}

.option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding: 8px 10px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--ink);
  font: inherit;
  font-size: 0.82rem;
  font-weight: 400;
  letter-spacing: normal;
  text-align: left;
  cursor: pointer;
}
.option:hover:not(:disabled) { background: var(--surface-muted); }
.option.is-selected { color: var(--accent); font-weight: 600; }
.option:disabled { opacity: 0.4; cursor: not-allowed; }

.mark { font-size: 0.78rem; }
</style>
