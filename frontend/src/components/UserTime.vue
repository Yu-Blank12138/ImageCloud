<script setup lang="ts">
import { computed } from 'vue'
import { normalizeBusinessDateTime } from '../utils/time'

const props = defineProps<{ value: string | null | undefined; emptyText?: string; inline?: boolean }>()
// 业务时间按接口日历值及秒小数展示，原值同时保留在属性中，不附加时区。
const local = computed(() => props.value ? normalizeBusinessDateTime(props.value) : null)
</script>

<template>
  <time v-if="local && value" class="user-time" :class="{ inline }" :datetime="value" :title="value.replace('T', ' ')">
    <span>{{ local.slice(0, 10) }}</span>
    <span class="clock-time">{{ local.slice(11) }}</span>
  </time>
  <span v-else class="empty-time">{{ value === null ? emptyText || '—' : '—' }}</span>
</template>

<style scoped>
.user-time {
  display: grid;
  gap: 4px;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
  font-size: 0.8rem;
  line-height: 1.4;
}

.clock-time,
.empty-time {
  color: #5f6773;
  font-size: 0.75rem;
}

/* inline 模式用于正文中：日期与时间同行展示，与周围文字基线对齐。 */
.user-time.inline {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
}
</style>
