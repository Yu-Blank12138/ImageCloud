<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps<{ src: string; brush: number }>()

interface Stroke {
  width: number
  points: Array<[number, number]>
}

const canvas = ref<HTMLCanvasElement | null>(null)
const painted = ref(false)
let strokes: Stroke[] = []
let drawing = false
let current: Stroke | null = null
let imageElement: HTMLImageElement | null = null

/** 图片加载完成后把画布调整为原始像素尺寸，保证导出的涂抹图与输入图分辨率一致。 */
function setup() {
  const node = canvas.value
  if (!node) return
  const image = new Image()
  imageElement = image
  image.onload = () => {
    node.width = image.naturalWidth
    node.height = image.naturalHeight
    render()
  }
  image.src = props.src
}

// 首次渲染时 canvas 尚未挂载，必须在 mounted 后再初始化画布尺寸。
onMounted(setup)
watch(() => props.src, setup)

onBeforeUnmount(() => {
  imageElement = null
})

/** 清空后重绘全部笔画，用于初始化与窗口变化。 */
function render() {
  const node = canvas.value
  const context = node?.getContext('2d')
  if (!node || !context) return
  context.clearRect(0, 0, node.width, node.height)
  context.lineCap = 'round'
  context.lineJoin = 'round'
  context.strokeStyle = 'rgba(37, 99, 235, 0.5)'
  for (const stroke of strokes) {
    context.lineWidth = stroke.width
    context.beginPath()
    stroke.points.forEach(([x, y], index) => index === 0 ? context.moveTo(x, y) : context.lineTo(x, y))
    context.stroke()
  }
}

/** 把指针位置换算为画布原始坐标。 */
function pointOf(event: PointerEvent): [number, number] | null {
  const node = canvas.value
  if (!node) return null
  const rect = node.getBoundingClientRect()
  if (rect.width <= 0 || rect.height <= 0) return null
  return [
    (event.clientX - rect.left) / rect.width * node.width,
    (event.clientY - rect.top) / rect.height * node.height,
  ]
}

/** 笔刷宽度按画布宽度比例换算，缩放显示时手感保持一致。 */
function brushWidth() {
  const base = canvas.value?.width ?? 1024
  return Math.max(4, Math.round(base * 0.02 * props.brush))
}

function start(event: PointerEvent) {
  const point = pointOf(event)
  if (!point) return
  event.preventDefault()
  ;(event.target as HTMLCanvasElement).setPointerCapture(event.pointerId)
  drawing = true
  painted.value = true
  current = { width: brushWidth(), points: [point, point] }
  strokes.push(current)
  render()
}

function move(event: PointerEvent) {
  if (!drawing || !current) return
  const point = pointOf(event)
  if (!point) return
  const node = canvas.value
  const context = node?.getContext('2d')
  const previous = current.points[current.points.length - 1] ?? point
  current.points.push(point)
  if (!node || !context) return
  context.lineCap = 'round'
  context.lineJoin = 'round'
  context.strokeStyle = 'rgba(37, 99, 235, 0.5)'
  context.lineWidth = current.width
  context.beginPath()
  context.moveTo(previous[0], previous[1])
  context.lineTo(point[0], point[1])
  context.stroke()
}

function stop() {
  drawing = false
  current = null
}

/** 清空涂抹区域。 */
function clear() {
  strokes = []
  current = null
  painted.value = false
  render()
}

/** 导出黑底白涂抹的 PNG，白色区域为模型需要编辑的范围。 */
async function exportMask(): Promise<File | null> {
  const node = canvas.value
  if (!node || !painted.value || strokes.length === 0) return null
  const output = document.createElement('canvas')
  output.width = node.width
  output.height = node.height
  const context = output.getContext('2d')
  if (!context) return null
  context.fillStyle = '#000000'
  context.fillRect(0, 0, output.width, output.height)
  context.lineCap = 'round'
  context.lineJoin = 'round'
  context.strokeStyle = '#ffffff'
  for (const stroke of strokes) {
    context.lineWidth = stroke.width
    context.beginPath()
    stroke.points.forEach(([x, y], index) => index === 0 ? context.moveTo(x, y) : context.lineTo(x, y))
    context.stroke()
  }
  const blob = await new Promise<Blob | null>(resolve => output.toBlob(resolve, 'image/png'))
  return blob ? new File([blob], 'mask.png', { type: 'image/png' }) : null
}

/** 是否已经涂抹过区域。 */
function hasMask() {
  return painted.value
}

defineExpose({ clear, exportMask, hasMask })
</script>

<template>
  <div class="mask-stage">
    <div class="mask-frame">
      <img :src="src" alt="涂抹底图" draggable="false">
      <canvas
        ref="canvas" class="mask-canvas" aria-label="涂抹需要消除的区域"
        @pointerdown="start" @pointermove="move" @pointerup="stop" @pointercancel="stop" @pointerleave="stop"
      ></canvas>
    </div>
  </div>
</template>

<style scoped>
.mask-stage {
  display: flex;
  justify-content: center;
  width: 100%;
  line-height: 0;
}

.mask-frame {
  position: relative;
  max-width: 100%;
  overflow: hidden;
  border-radius: 12px;
  background: #0b0d12;
  line-height: 0;
}

.mask-stage img {
  display: block;
  width: auto;
  height: auto;
  max-width: 100%;
  max-height: 62vh;
  user-select: none;
}

.mask-canvas {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  cursor: crosshair;
  touch-action: none;
}
</style>
