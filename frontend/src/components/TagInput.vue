<script setup lang="ts">
import { computed, ref } from 'vue'

/**
 * 标签输入框：输入内容后按回车或逗号即生成一个气泡，气泡展示在输入框上方。
 * 对外沿用换行分隔的字符串，与现有草稿和提交校验保持一致。
 */
const props = withDefaults(defineProps<{
  modelValue: string
  maxLength?: number
  disabled?: boolean
  placeholder?: string
}>(), {
  maxLength: 20,
  disabled: false,
  placeholder: '输入标签后按回车添加',
})

const emit = defineEmits<{
  (event: 'update:modelValue', value: string): void
}>()

const input = ref('')
// 中文输入法组词期间的回车用于确认候选词，不能当作添加标签。
const composing = ref(false)

const tags = computed(() => props.modelValue.split(/\r?\n/).map(tag => tag.trim()).filter(Boolean))

/** 将输入内容按逗号或换行拆分为标签并追加，重复项自动忽略。 */
function commit(value: string) {
  const pieces = value.split(/[,，\n]/).map(piece => piece.trim()).filter(Boolean)
  if (!pieces.length) return
  const next = [...tags.value]
  for (const piece of pieces) {
    const tag = piece.slice(0, props.maxLength)
    if (tag && !next.includes(tag)) next.push(tag)
  }
  emit('update:modelValue', next.join('\n'))
  input.value = ''
}

/** 回车或逗号生成标签；输入法组词中的回车不处理。 */
function onKeydown(event: KeyboardEvent) {
  if (props.disabled || event.isComposing || composing.value) return
  if (event.key === 'Enter' || event.key === ',' || event.key === '，') {
    event.preventDefault()
    commit(input.value)
    return
  }
  // 输入框为空时退格删除最后一个标签。
  if (event.key === 'Backspace' && !input.value && tags.value.length) {
    event.preventDefault()
    emit('update:modelValue', tags.value.slice(0, -1).join('\n'))
  }
}

/** 失焦时把未确认的输入也写入，避免内容丢失。 */
function onBlur() {
  if (!props.disabled) commit(input.value)
}

/** 移除指定标签气泡。 */
function remove(tag: string) {
  if (props.disabled) return
  emit('update:modelValue', tags.value.filter(item => item !== tag).join('\n'))
}
</script>

<template>
  <div class="tag-input" :class="{ 'is-disabled': disabled }">
    <div v-if="tags.length" class="chips">
      <span v-for="tag in tags" :key="tag" class="chip">
        {{ tag }}
        <button v-if="!disabled" type="button" class="chip-remove" :aria-label="`移除标签 ${tag}`"
          @click="remove(tag)">×</button>
      </span>
    </div>
    <input v-model="input" type="text" :maxlength="maxLength" :disabled="disabled" :placeholder="placeholder"
      @keydown="onKeydown" @compositionstart="composing = true" @compositionend="composing = false" @blur="onBlur" />
  </div>
</template>

<style scoped>
.tag-input { display: grid; gap: 6px; }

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

input {
  width: 100%;
  min-height: 40px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: var(--surface-muted);
  color: var(--ink);
  font: inherit;
  font-size: 0.84rem;
  letter-spacing: normal;
  transition: border-color 0.16s ease;
}
input:hover:not(:disabled) { border-color: var(--ink); }
input:disabled { opacity: 0.55; cursor: default; }
</style>
