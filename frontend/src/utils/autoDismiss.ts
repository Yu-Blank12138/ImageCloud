import { onBeforeUnmount, watch, type Ref } from 'vue'

/** 提示文案默认展示时长，单位毫秒。 */
const DEFAULT_DELAY = 2000

/**
 * 让提示文案在展示一段时间后自动清空，避免提示框长期停留且没有关闭入口。
 *
 * @param message 由页面维护的提示文案
 * @param delay 展示时长，默认 2000 毫秒
 */
export function useAutoDismiss(message: Ref<string>, delay = DEFAULT_DELAY) {
  let timer: ReturnType<typeof setTimeout> | undefined

  // 新提示出现时重新计时，避免上一条提示的定时器提前清空下一条。
  watch(message, (value) => {
    if (timer) {
      clearTimeout(timer)
      timer = undefined
    }
    if (!value) return
    timer = setTimeout(() => {
      message.value = ''
      timer = undefined
    }, delay)
  })

  onBeforeUnmount(() => {
    if (timer) clearTimeout(timer)
  })
}
