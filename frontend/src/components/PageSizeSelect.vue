<script setup lang="ts">
// 分页每页条数下拉框：统一各管理页的尺寸、配色与箭头样式，后续分页控件直接复用。
const model = defineModel<number>({ required: true })
withDefaults(defineProps<{ disabled?: boolean; options?: readonly number[] }>(), {
  disabled: false,
  options: () => [10, 20, 30],
})
const emit = defineEmits<{ change: [size: number] }>()

/**
 * 同步选择结果并通知父组件切换分页。
 * @param event 原生 change 事件
 */
function select(event: Event) {
  const size = Number((event.target as HTMLSelectElement).value)
  model.value = size
  emit('change', size)
}
</script>

<template>
  <label class="page-size">
    <span>每页</span>
    <select :value="model" :disabled="disabled" @change="select">
      <option v-for="size in options" :key="size" :value="size">{{ size }}</option>
    </select>
  </label>
</template>

<style scoped>
.page-size {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.page-size select {
  width: 78px;
  min-height: 38px;
  padding: 6px 34px 6px 13px;
  border: 1px solid transparent;
  border-radius: 10px;
  background-color: var(--surface-muted);
  color: var(--ink);
  font: inherit;
  font-size: .85rem;
  cursor: pointer;
  appearance: none;
  /* 与图片管理一致：内收的自定义箭头，避免贴边原生箭头。 */
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='8' viewBox='0 0 12 8'%3E%3Cpath d='M1 1.5l5 5 5-5' fill='none' stroke='%236f7a74' stroke-width='1.6' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 12px center;
  transition: border-color .16s ease, background-color .16s ease, box-shadow .16s ease;
}

.page-size select:focus-visible {
  outline: none;
  border-color: var(--line-strong);
  background-color: var(--surface);
  box-shadow: 0 0 0 3px #2563eb1a;
}

.page-size select:disabled {
  cursor: wait;
  opacity: .55;
}
</style>
