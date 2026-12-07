<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch, watchEffect } from 'vue'

// 上传前图片编辑器：支持左右旋转、滚轮/按钮缩放、拖动画面与自由裁剪，确认后才输出文件并触发上传。
const props = defineProps<{ file: File }>()
const emit = defineEmits<{ confirm: [file: File]; cancel: [] }>()

// 舞台最长边固定为 640 个逻辑像素，另一边按图片比例计算，避免竖图两侧出现大片空白。
const MAX_STAGE_EDGE = 640
const stageW = ref(640)
const stageH = ref(420)
const DPR = Math.min(window.devicePixelRatio || 1, 2)
const MIN_CROP = 48
// 编辑副本的长边上限，避免超大原图撑爆浏览器画布内存。
const MAX_EDGE = 8192
const MAX_UPLOAD_BYTES = 20 * 1024 * 1024
const ZOOM_MIN_RATIO = 0.2
const ZOOM_MAX_RATIO = 8

const dialog = ref<HTMLDialogElement | null>(null)
const scrollArea = ref<HTMLDivElement | null>(null)
const bodyArea = ref<HTMLDivElement | null>(null)
const stage = ref<HTMLDivElement | null>(null)
const shell = ref<HTMLDivElement | null>(null)
// 舞台在可用区域内的实际展示尺寸，由容器大小与图片比例共同决定。
const stageBox = reactive({ w: 0, h: 0 })
const canvas = ref<HTMLCanvasElement | null>(null)
const working = shallowRef<HTMLCanvasElement | null>(null)
const scale = ref(1)
const offset = reactive({ x: 0, y: 0 })
const crop = reactive({ x: 0, y: 0, w: 0, h: 0 })
const fitScale = ref(1)
const loading = ref(true)
const exporting = ref(false)
const error = ref('')
// 图片几乎全透明时提示棋盘格含义，避免被误认为黑屏。
const fullyTransparent = ref(false)
// 未做任何编辑时直接上传原文件，避免无意义的重新编码。
const dirty = ref(false)
// 色彩调整：百分数，100 表示不改动。
const brightness = ref(100)
const contrast = ref(100)
const saturation = ref(100)
// JPEG 导出质量，60–100。
const quality = ref(92)
// 文字水印配置；文字为空时不绘制。
const watermarkText = ref('')
const watermarkSize = ref(4)
const watermarkOpacity = ref(35)
const watermarkColor = ref<'light' | 'dark'>('light')
const watermarkPosition = ref<'nw' | 'n' | 'ne' | 'w' | 'c' | 'e' | 'sw' | 's' | 'se'>('se')
// 水印九宫格位置选项，顺序与界面 3×3 网格一致。
const watermarkPositions = [
  { value: 'nw', label: '左上' },
  { value: 'n', label: '上中' },
  { value: 'ne', label: '右上' },
  { value: 'w', label: '左中' },
  { value: 'c', label: '居中' },
  { value: 'e', label: '右中' },
  { value: 'sw', label: '左下' },
  { value: 's', label: '下中' },
  { value: 'se', label: '右下' },
] as const

/** 预览与导出共用的画布滤镜表达式。 */
const colorFilter = computed(() => {
  const parts: string[] = []
  if (brightness.value !== 100) parts.push(`brightness(${brightness.value / 100})`)
  if (contrast.value !== 100) parts.push(`contrast(${contrast.value / 100})`)
  if (saturation.value !== 100) parts.push(`saturate(${saturation.value / 100})`)
  return parts.length > 0 ? parts.join(' ') : 'none'
})

const imageWidth = computed(() => working.value?.width ?? 0)
const imageHeight = computed(() => working.value?.height ?? 0)
const outputWidth = computed(() => Math.max(1, Math.round(crop.w / scale.value)))
const outputHeight = computed(() => Math.max(1, Math.round(crop.h / scale.value)))
const cropStyle = computed(() => ({
  left: `${(crop.x / stageW.value) * 100}%`,
  top: `${(crop.y / stageH.value) * 100}%`,
  width: `${(crop.w / stageW.value) * 100}%`,
  height: `${(crop.h / stageH.value) * 100}%`,
}))
// 舞台展示尺寸完全贴合可用区域，避免图片周围出现大面积空白。
const stageStyle = computed(() => ({
  aspectRatio: `${stageW.value} / ${stageH.value}`,
  width: stageBox.w > 0 ? `${stageBox.w}px` : undefined,
  height: stageBox.h > 0 ? `${stageBox.h}px` : undefined,
}))

type DragMode = 'pan' | 'move' | 'nw' | 'ne' | 'sw' | 'se'
interface DragState {
  mode: DragMode
  start: { x: number; y: number }
  crop: { x: number; y: number; w: number; h: number }
  offset: { x: number; y: number }
}
let drag: DragState | null = null
// 透明区域用棋盘格呈现，避免透明图片在深色底上被误认为黑屏。
let checkerPattern: CanvasPattern | null = null

/** 将指针坐标换算到舞台逻辑坐标系。 */
function stagePoint(event: PointerEvent) {
  const rect = stage.value?.getBoundingClientRect()
  if (!rect) return { x: 0, y: 0 }
  return {
    x: (event.clientX - rect.left) * (stageW.value / rect.width),
    y: (event.clientY - rect.top) * (stageH.value / rect.height),
  }
}

/** 图片可见区域与舞台的交集，裁剪框必须落在其中。 */
function cropBounds() {
  const width = imageWidth.value * scale.value
  const height = imageHeight.value * scale.value
  return {
    left: Math.max(0, offset.x),
    top: Math.max(0, offset.y),
    right: Math.min(stageW.value, offset.x + width),
    bottom: Math.min(stageH.value, offset.y + height),
  }
}

/** 图片小于舞台时居中，大于舞台时限制在舞台内拖动。 */
function clampView() {
  const width = imageWidth.value * scale.value
  const height = imageHeight.value * scale.value
  offset.x = width <= stageW.value
    ? (stageW.value - width) / 2
    : Math.min(0, Math.max(stageW.value - width, offset.x))
  offset.y = height <= stageH.value
    ? (stageH.value - height) / 2
    : Math.min(0, Math.max(stageH.value - height, offset.y))
}

/** 裁剪框限制在图片可见区域内，并保持最小尺寸。 */
function clampCrop() {
  const bounds = cropBounds()
  const maxW = Math.max(1, bounds.right - bounds.left)
  const maxH = Math.max(1, bounds.bottom - bounds.top)
  crop.w = Math.min(Math.max(crop.w, Math.min(MIN_CROP, maxW)), maxW)
  crop.h = Math.min(Math.max(crop.h, Math.min(MIN_CROP, maxH)), maxH)
  crop.x = Math.min(Math.max(crop.x, bounds.left), bounds.right - crop.w)
  crop.y = Math.min(Math.max(crop.y, bounds.top), bounds.bottom - crop.h)
}

/** 按图片比例设置舞台逻辑尺寸，初始展示时图片刚好铺满舞台。 */
function updateStageSize(width: number, height: number) {
  if (!width || !height) return
  if (width >= height) {
    stageW.value = MAX_STAGE_EDGE
    stageH.value = Math.max(1, Math.round(MAX_STAGE_EDGE * height / width))
  } else {
    stageH.value = MAX_STAGE_EDGE
    stageW.value = Math.max(1, Math.round(MAX_STAGE_EDGE * width / height))
  }
}

/** 按图片原始比例铺满舞台并居中。 */
function resetView() {
  if (!working.value) return
  const fit = Math.min(stageW.value / imageWidth.value, stageH.value / imageHeight.value)
  fitScale.value = fit
  scale.value = fit
  offset.x = (stageW.value - imageWidth.value * fit) / 2
  offset.y = (stageH.value - imageHeight.value * fit) / 2
}

/** 裁剪框默认覆盖整张图片，用户按需收窄。 */
function resetCrop() {
  const bounds = cropBounds()
  crop.x = bounds.left
  crop.y = bounds.top
  crop.w = Math.max(1, bounds.right - bounds.left)
  crop.h = Math.max(1, bounds.bottom - bounds.top)
}

/** 读取文件并按长边上限生成编辑副本。 */
async function load() {
  const url = URL.createObjectURL(props.file)
  try {
    const image = new Image()
    image.src = url
    await image.decode()
    const longest = Math.max(image.naturalWidth, image.naturalHeight)
    const ratio = longest > MAX_EDGE ? MAX_EDGE / longest : 1
    const buffer = document.createElement('canvas')
    buffer.width = Math.max(1, Math.round(image.naturalWidth * ratio))
    buffer.height = Math.max(1, Math.round(image.naturalHeight * ratio))
    const context = buffer.getContext('2d')
    if (!context) throw new Error('canvas unavailable')
    context.drawImage(image, 0, 0, buffer.width, buffer.height)
    working.value = buffer
    detectTransparency(buffer)
    updateStageSize(buffer.width, buffer.height)
    resetView()
    resetCrop()
  } catch {
    error.value = '当前浏览器无法读取该图片，可以直接上传原图。'
  } finally {
    URL.revokeObjectURL(url)
    loading.value = false
  }
  // 等舞台渲染完成后再补一次绘制，把弹窗滚回顶部，保证图片和标题首先可见。
  await nextTick()
  fitStage()
  draw()
  scrollToTop()
}

/** 缩放采样判断图片是否几乎全透明。 */
function detectTransparency(source: HTMLCanvasElement) {
  try {
    const probe = document.createElement('canvas')
    probe.width = 64
    probe.height = 64
    const context = probe.getContext('2d')
    if (!context) return
    context.drawImage(source, 0, 0, 64, 64)
    const { data } = context.getImageData(0, 0, 64, 64)
    let visible = false
    for (let i = 3; i < data.length; i += 4) {
      const alpha = data[i]
      if (alpha !== undefined && alpha > 8) {
        visible = true
        break
      }
    }
    fullyTransparent.value = !visible
  } catch {
    fullyTransparent.value = false
  }
}

/** 将旋转后的图片固化为新的编辑副本，避免后续坐标换算叠加旋转变换。 */
function rotate(direction: -1 | 1) {
  const source = working.value
  if (!source) return
  const rotated = document.createElement('canvas')
  rotated.width = source.height
  rotated.height = source.width
  const context = rotated.getContext('2d')
  if (!context) {
    error.value = '当前浏览器不支持图片旋转。'
    return
  }
  if (direction === 1) {
    context.translate(rotated.width, 0)
    context.rotate(Math.PI / 2)
  } else {
    context.translate(0, rotated.height)
    context.rotate(-Math.PI / 2)
  }
  context.drawImage(source, 0, 0)
  working.value = rotated
  dirty.value = true
  updateStageSize(rotated.width, rotated.height)
  resetView()
  resetCrop()
}

/** 以舞台中心为锚点缩放，保持当前视觉焦点不跳动。 */
function zoomBy(factor: number) {
  if (!working.value) return
  const next = Math.min(fitScale.value * ZOOM_MAX_RATIO,
    Math.max(fitScale.value * ZOOM_MIN_RATIO, scale.value * factor))
  if (Math.abs(next - scale.value) < 1e-6) return
  const ratio = next / scale.value
  const centerX = stageW.value / 2
  const centerY = stageH.value / 2
  offset.x = centerX - (centerX - offset.x) * ratio
  offset.y = centerY - (centerY - offset.y) * ratio
  scale.value = next
  clampView()
  clampCrop()
  dirty.value = true
}

/** 开始拖动画面或裁剪框。 */
function beginDrag(event: PointerEvent, mode: DragMode) {
  if (drag || loading.value || !working.value || event.button !== 0) return
  event.preventDefault()
  drag = { mode, start: stagePoint(event), crop: { ...crop }, offset: { ...offset } }
  window.addEventListener('pointermove', onPointerMove)
  window.addEventListener('pointerup', endDrag)
  window.addEventListener('pointercancel', endDrag)
}

/** 舞台空白处按下：在裁剪框内移动裁剪框，其余区域拖动整个画面。 */
function onStagePointerDown(event: PointerEvent) {
  const point = stagePoint(event)
  const inside = point.x >= crop.x && point.x <= crop.x + crop.w
    && point.y >= crop.y && point.y <= crop.y + crop.h
  beginDrag(event, inside ? 'move' : 'pan')
}

/** 拖动过程统一在窗口上处理，指针移出舞台也不会中断。 */
function onPointerMove(event: PointerEvent) {
  if (!drag) return
  const point = stagePoint(event)
  const dx = point.x - drag.start.x
  const dy = point.y - drag.start.y

  if (drag.mode === 'pan') {
    offset.x = drag.offset.x + dx
    offset.y = drag.offset.y + dy
    clampView()
    clampCrop()
    dirty.value = true
    return
  }

  if (drag.mode === 'move') {
    const bounds = cropBounds()
    crop.x = Math.min(Math.max(drag.crop.x + dx, bounds.left), bounds.right - drag.crop.w)
    crop.y = Math.min(Math.max(drag.crop.y + dy, bounds.top), bounds.bottom - drag.crop.h)
    dirty.value = true
    return
  }

  const bounds = cropBounds()
  const minW = Math.min(MIN_CROP, Math.max(1, bounds.right - bounds.left))
  const minH = Math.min(MIN_CROP, Math.max(1, bounds.bottom - bounds.top))
  let left = drag.crop.x
  let top = drag.crop.y
  let right = drag.crop.x + drag.crop.w
  let bottom = drag.crop.y + drag.crop.h

  if (drag.mode === 'nw' || drag.mode === 'sw') {
    left = Math.min(Math.max(bounds.left, drag.crop.x + dx), right - minW)
  }
  if (drag.mode === 'ne' || drag.mode === 'se') {
    right = Math.max(Math.min(bounds.right, drag.crop.x + drag.crop.w + dx), left + minW)
  }
  if (drag.mode === 'nw' || drag.mode === 'ne') {
    top = Math.min(Math.max(bounds.top, drag.crop.y + dy), bottom - minH)
  }
  if (drag.mode === 'sw' || drag.mode === 'se') {
    bottom = Math.max(Math.min(bounds.bottom, drag.crop.y + drag.crop.h + dy), top + minH)
  }

  crop.x = left
  crop.y = top
  crop.w = right - left
  crop.h = bottom - top
  dirty.value = true
}

/** 结束拖动并移除窗口级监听。 */
function endDrag() {
  drag = null
  window.removeEventListener('pointermove', onPointerMove)
  window.removeEventListener('pointerup', endDrag)
  window.removeEventListener('pointercancel', endDrag)
}

/** 还原到初始视图与整图裁剪框。 */
function resetAll() {
  if (!working.value) return
  resetView()
  resetCrop()
  dirty.value = hasAdjustments.value
}

/** 重置色彩与画质调整。 */
function resetColor() {
  brightness.value = 100
  contrast.value = 100
  saturation.value = 100
}

/** 是否存在需要重新编码的色彩或水印调整。 */
const hasAdjustments = computed(() => colorFilter.value !== 'none'
  || (watermarkText.value.trim().length > 0 && watermarkOpacity.value > 0)
  || quality.value !== 92)

/** 在矩形区域内绘制文字水印，预览与导出共用同一套定位规则。 */
function paintWatermark(
  context: CanvasRenderingContext2D,
  rect: { x: number; y: number; w: number; h: number },
  fontSize: number,
) {
  const text = watermarkText.value.trim()
  if (!text || watermarkOpacity.value <= 0 || fontSize <= 0) return
  const pad = Math.max(4, Math.min(rect.w, rect.h) * 0.04)
  const horizontal: CanvasTextAlign = watermarkPosition.value.endsWith('w') ? 'left'
    : watermarkPosition.value.endsWith('e') ? 'right' : 'center'
  const vertical: CanvasTextBaseline = watermarkPosition.value.startsWith('n') ? 'top'
    : watermarkPosition.value.startsWith('s') ? 'bottom' : 'middle'
  const x = horizontal === 'left' ? rect.x + pad
    : horizontal === 'right' ? rect.x + rect.w - pad : rect.x + rect.w / 2
  const y = vertical === 'top' ? rect.y + pad
    : vertical === 'bottom' ? rect.y + rect.h - pad : rect.y + rect.h / 2
  const light = watermarkColor.value === 'light'
  context.save()
  context.globalAlpha = watermarkOpacity.value / 100
  context.font = `600 ${fontSize}px "PingFang SC", "Microsoft YaHei", sans-serif`
  context.textAlign = horizontal
  context.textBaseline = vertical
  context.fillStyle = light ? '#ffffff' : '#111318'
  context.shadowColor = light ? 'rgba(17, 19, 24, 0.55)' : 'rgba(255, 255, 255, 0.6)'
  context.shadowBlur = Math.max(2, fontSize * 0.18)
  context.fillText(text, x, y, Math.max(1, rect.w - pad * 2))
  context.restore()
}

/** 按裁剪框映射回原图像素并导出；未编辑时直接使用原文件。 */
function confirm() {
  const source = working.value
  if (!source || exporting.value) return
  if (!dirty.value && !hasAdjustments.value) {
    emit('confirm', props.file)
    return
  }
  const sx = Math.min(Math.max((crop.x - offset.x) / scale.value, 0), Math.max(0, source.width - 1))
  const sy = Math.min(Math.max((crop.y - offset.y) / scale.value, 0), Math.max(0, source.height - 1))
  const sw = Math.max(1, Math.min(crop.w / scale.value, source.width - sx))
  const sh = Math.max(1, Math.min(crop.h / scale.value, source.height - sy))
  const out = document.createElement('canvas')
  out.width = Math.max(1, Math.round(sw))
  out.height = Math.max(1, Math.round(sh))
  const context = out.getContext('2d')
  if (!context) {
    error.value = '当前浏览器不支持图片导出。'
    return
  }
  context.imageSmoothingEnabled = true
  context.imageSmoothingQuality = 'high'
  if (colorFilter.value !== 'none') context.filter = colorFilter.value
  context.drawImage(source, sx, sy, sw, sh, 0, 0, out.width, out.height)
  context.filter = 'none'
  paintWatermark(context, { x: 0, y: 0, w: out.width, h: out.height },
    Math.max(8, Math.min(out.width, out.height) * watermarkSize.value / 100))

  const jpeg = /\.(jpe?g)$/i.test(props.file.name)
  const type = jpeg ? 'image/jpeg' : 'image/png'
  const extension = jpeg ? 'jpg' : 'png'
  exporting.value = true
  out.toBlob((blob) => {
    exporting.value = false
    if (!blob) {
      error.value = '图片导出失败，请重试。'
      return
    }
    if (blob.size > MAX_UPLOAD_BYTES) {
      error.value = '编辑后的图片超过 20MB，请缩小裁剪范围后重试。'
      return
    }
    const base = props.file.name.replace(/\.[^.]+$/, '') || 'image'
    emit('confirm', new File([blob], `${base}-edited.${extension}`, { type }))
  }, type, jpeg ? quality.value / 100 : undefined)
}

/** 取消编辑，不触发任何上传。 */
function cancel() {
  emit('cancel')
}

/** 原图无法解码或用户不需要编辑时，保持原有直传行为。 */
function uploadOriginal() {
  emit('confirm', props.file)
}

/** 把内容滚动区固定在顶部，避免焦点或内容插入把视图带到下方。 */
function scrollToTop() {
  const reset = (element: HTMLElement | null) => {
    if (!element) return
    element.scrollTop = 0
    // 等一帧再校正一次，覆盖浏览器对新增内容做的滚动锚定。
    requestAnimationFrame(() => { element.scrollTop = 0 })
  }
  reset(scrollArea.value)
  reset(bodyArea.value)
}

let shellObserver: ResizeObserver | null = null

/** 按可用区域计算舞台的最大展示尺寸，保持图片比例并尽量铺满。 */
function fitStage() {
  const element = shell.value
  if (!element || !working.value) return
  const availableWidth = element.clientWidth
  const availableHeight = element.clientHeight
  if (availableWidth <= 0 || availableHeight <= 0) return
  const ratio = stageW.value / stageH.value
  let width = availableWidth
  let height = width / ratio
  if (height > availableHeight) {
    height = availableHeight
    width = height * ratio
  }
  const nextWidth = Math.max(1, Math.floor(width))
  const nextHeight = Math.max(1, Math.floor(height))
  if (nextWidth !== stageBox.w || nextHeight !== stageBox.h) {
    stageBox.w = nextWidth
    stageBox.h = nextHeight
  }
}

/** 监听舞台容器尺寸变化，窗口缩放或布局变化时重新适配图片。 */
function observeShell() {
  shellObserver?.disconnect()
  shellObserver = null
  const element = shell.value
  if (!element) return
  shellObserver = new ResizeObserver(() => fitStage())
  shellObserver.observe(element)
  fitStage()
}

// 图片就绪后开始监听可用区域；切换图片或旋转时重新计算展示尺寸。
watch(working, async (value) => {
  if (!value) {
    shellObserver?.disconnect()
    shellObserver = null
    stageBox.w = 0
    stageBox.h = 0
    return
  }
  await nextTick()
  observeShell()
})
watch([stageW, stageH], () => { void nextTick(fitStage) })

onMounted(() => {
  const element = dialog.value
  element?.showModal()
  // 阻止浏览器把焦点交给下方第一个按钮导致弹窗自动滚到中部。
  element?.focus({ preventScroll: true })
  scrollToTop()
  void load()
})

onBeforeUnmount(() => {
  endDrag()
  shellObserver?.disconnect()
  shellObserver = null
})

/** 在舞台画布上绘制棋盘格底图与当前变换后的图片。 */
function draw() {
  const element = canvas.value
  if (!element) return
  const context = element.getContext('2d')
  if (!context) return
  const ratio = element.width / stageW.value
  context.setTransform(1, 0, 0, 1, 0, 0)
  context.clearRect(0, 0, element.width, element.height)
  context.setTransform(ratio, 0, 0, ratio, 0, 0)
  if (!checkerPattern) {
    const tile = document.createElement('canvas')
    tile.width = 24
    tile.height = 24
    const tileContext = tile.getContext('2d')
    if (tileContext) {
      tileContext.fillStyle = '#f4f6f9'
      tileContext.fillRect(0, 0, 24, 24)
      tileContext.fillStyle = '#dfe4ea'
      tileContext.fillRect(0, 0, 12, 12)
      tileContext.fillRect(12, 12, 12, 12)
    }
    checkerPattern = context.createPattern(tile, 'repeat')
  }
  context.fillStyle = checkerPattern ?? '#f4f6f9'
  context.fillRect(0, 0, stageW.value, stageH.value)
  const source = working.value
  if (!source) return
  context.imageSmoothingEnabled = true
  context.imageSmoothingQuality = 'high'
  if (colorFilter.value !== 'none') context.filter = colorFilter.value
  context.drawImage(source, offset.x, offset.y, source.width * scale.value, source.height * scale.value)
  context.filter = 'none'
  if (crop.w > 0 && crop.h > 0) {
    paintWatermark(context, { x: crop.x, y: crop.y, w: crop.w, h: crop.h },
      Math.max(8, Math.min(crop.w, crop.h) * watermarkSize.value / 100))
  }
}

// post 刷新保证 canvas 已挂载后再绘制，避免弹窗首次打开时出现空白舞台。
watchEffect(() => {
  // 显式读取依赖，任一视图状态变化都会触发重绘。
  void canvas.value
  void working.value
  void stageW.value
  void stageH.value
  void scale.value
  void offset.x
  void offset.y
  void crop.x
  void crop.y
  void crop.w
  void crop.h
  void colorFilter.value
  void watermarkText.value
  void watermarkSize.value
  void watermarkOpacity.value
  void watermarkPosition.value
  void watermarkColor.value
  draw()
}, { flush: 'post' })

// 任何色彩、水印或质量调整都需要重新编码，避免确认时误传原文件。
watch([
  brightness, contrast, saturation, quality,
  watermarkText, watermarkSize, watermarkOpacity, watermarkColor, watermarkPosition,
], () => {
  dirty.value = true
})
</script>

<template>
  <dialog ref="dialog" class="editor-dialog" tabindex="-1" aria-labelledby="image-editor-title" @cancel.prevent="cancel">
    <div class="editor-head">
      <div class="head-title">
        <p class="editor-kicker">EDIT BEFORE UPLOAD</p>
        <h2 id="image-editor-title" tabindex="-1" autofocus>编辑图片</h2>
      </div>
      <div class="head-meta">
        <span v-if="working" class="editor-size">输出 {{ outputWidth }} × {{ outputHeight }}</span>
        <button type="button" class="editor-close" aria-label="关闭编辑" @click="cancel">×</button>
      </div>
    </div>

    <div ref="bodyArea" class="editor-body">
      <div class="stage-column">
        <div v-if="loading" class="editor-state">
          <span class="editor-spinner" aria-hidden="true"></span>
          <p>正在读取图片…</p>
        </div>

        <template v-else-if="working">
          <div ref="shell" class="stage-shell">
            <div
              ref="stage" class="editor-stage" :style="stageStyle" role="group" aria-label="图片编辑区域"
              @pointerdown="onStagePointerDown"
            >
              <canvas ref="canvas" :width="stageW * DPR" :height="stageH * DPR" />
              <div class="crop-box" :style="cropStyle" @pointerdown.stop="beginDrag($event, 'move')">
                <span class="crop-handle nw" @pointerdown.stop="beginDrag($event, 'nw')" />
                <span class="crop-handle ne" @pointerdown.stop="beginDrag($event, 'ne')" />
                <span class="crop-handle sw" @pointerdown.stop="beginDrag($event, 'sw')" />
                <span class="crop-handle se" @pointerdown.stop="beginDrag($event, 'se')" />
              </div>
            </div>
          </div>

          <div class="stage-foot">
            <div class="editor-tools">
              <button type="button" class="tool" @click="rotate(-1)">左转</button>
              <button type="button" class="tool" @click="rotate(1)">右转</button>
              <button type="button" class="tool" @click="zoomBy(1.2)">放大</button>
              <button type="button" class="tool" @click="zoomBy(1 / 1.2)">缩小</button>
              <button type="button" class="tool" @click="resetAll">还原</button>
            </div>
            <p class="editor-hint">拖动裁剪框选择保留范围，拖动框外区域移动画面。</p>
          </div>

          <p v-if="fullyTransparent" class="editor-warn">该图片内容几乎全透明，棋盘格代表透明区域，确认后将按透明图片上传。</p>
        </template>

        <div v-else class="editor-state">
          <p>{{ error || '图片读取失败，可以直接上传原图。' }}</p>
        </div>

        <p v-if="error && working" class="editor-error" role="alert">{{ error }}</p>
      </div>

      <aside class="control-column">
        <div ref="scrollArea" class="control-scroll">
          <section class="rail-block">
            <header class="rail-head">
              <span class="rail-index">01</span>
              <h3>色彩与画质</h3>
              <button type="button" class="rail-reset" @click="resetColor">重置</button>
            </header>
            <label class="rail-field">
              <span>亮度</span>
              <input v-model.number="brightness" type="range" min="40" max="160" step="1">
              <b>{{ brightness }}%</b>
            </label>
            <label class="rail-field">
              <span>对比度</span>
              <input v-model.number="contrast" type="range" min="40" max="160" step="1">
              <b>{{ contrast }}%</b>
            </label>
            <label class="rail-field">
              <span>饱和度</span>
              <input v-model.number="saturation" type="range" min="0" max="200" step="1">
              <b>{{ saturation }}%</b>
            </label>
            <label class="rail-field">
              <span>导出质量</span>
              <input v-model.number="quality" type="range" min="60" max="100" step="1">
              <b>{{ quality }}%</b>
            </label>
          </section>

          <section class="rail-block">
            <header class="rail-head">
              <span class="rail-index">02</span>
              <h3>文字水印</h3>
            </header>
            <label class="rail-field rail-input">
              <span>文字</span>
              <input v-model="watermarkText" type="text" maxlength="40" placeholder="留空则不添加水印">
            </label>
            <label class="rail-field">
              <span>字号</span>
              <input v-model.number="watermarkSize" type="range" min="2" max="12" step="0.5">
              <b>{{ watermarkSize }}%</b>
            </label>
            <label class="rail-field">
              <span>透明度</span>
              <input v-model.number="watermarkOpacity" type="range" min="5" max="100" step="1">
              <b>{{ watermarkOpacity }}%</b>
            </label>
            <div class="rail-field rail-stack">
              <span>位置</span>
              <div class="position-grid" role="group" aria-label="水印位置">
                <button
                  v-for="item in watermarkPositions"
                  :key="item.value"
                  type="button"
                  class="position-cell"
                  :class="{ active: watermarkPosition === item.value }"
                  :title="item.label"
                  :aria-label="item.label"
                  @click="watermarkPosition = item.value"
                />
              </div>
            </div>
            <div class="rail-field rail-stack">
              <span>颜色</span>
              <div class="swatch-row">
                <button
                  type="button" class="swatch" :class="{ active: watermarkColor === 'light' }"
                  @click="watermarkColor = 'light'"
                >
                  <i class="swatch-light" />白色
                </button>
                <button
                  type="button" class="swatch" :class="{ active: watermarkColor === 'dark' }"
                  @click="watermarkColor = 'dark'"
                >
                  <i class="swatch-dark" />深色
                </button>
              </div>
            </div>
          </section>

          <p class="rail-note">水印会直接烧录到导出的图片中，确认后无法单独关闭。</p>
        </div>
      </aside>
    </div>

    <div class="editor-actions">
      <p class="actions-note">确认后将按当前裁剪与调整为原图重新编码</p>
      <button type="button" class="ghost" :disabled="exporting" @click="uploadOriginal">直接上传原图</button>
      <button type="button" class="ghost" :disabled="exporting" @click="cancel">取消</button>
      <button
        type="button" class="primary" :disabled="exporting || loading || !working" @click="confirm"
      >
        {{ exporting ? '正在处理…' : '确认并上传' }}
      </button>
    </div>
  </dialog>
</template>

<style scoped>
.editor-dialog {
  /* 固定高度 + 自动外边距，保证弹窗始终位于用户视口正中间。 */
  position: fixed;
  inset: 0;
  margin: auto;
  display: flex;
  flex-direction: column;
  width: min(calc(100% - 40px), 1120px);
  height: min(92svh, 840px);
  padding: 0;
  border: 1px solid var(--line-strong);
  border-radius: 16px;
  background: var(--surface);
  color: var(--ink);
  overflow: hidden;
  box-shadow: 0 70px 130px -50px rgb(17 19 24 / 60%);
}
.editor-dialog::backdrop {
  background: rgb(17 19 24 / 58%);
  backdrop-filter: blur(4px);
}
.editor-dialog:focus {
  outline: none;
}
.editor-head {
  flex: none;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 24px 10px;
  border-bottom: 1px solid var(--line);
  background: var(--surface);
}
.editor-kicker {
  margin: 0 0 5px;
  color: var(--faint);
  font-size: 0.64rem;
  letter-spacing: 0.2em;
}
.editor-head h2 {
  margin: 0;
  font-family: var(--font-display);
  font-size: clamp(1.25rem, 2vw, 1.5rem);
  font-weight: 600;
  letter-spacing: 0.01em;
}
.head-meta {
  display: flex;
  align-items: center;
  gap: 12px;
}
.editor-size {
  padding: 5px 10px;
  border: 1px solid var(--line);
  border-radius: 999px;
  color: var(--muted);
  font-size: 0.7rem;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.02em;
  white-space: nowrap;
}
.editor-close {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  padding: 0 0 2px;
  border: 1px solid var(--line);
  border-radius: 50%;
  background: transparent;
  color: var(--muted);
  font-size: 1.05rem;
  line-height: 1;
  cursor: pointer;
  transition: color 0.16s ease, border-color 0.16s ease;
}
.editor-close:hover {
  color: var(--ink);
  border-color: var(--ink);
}
.editor-body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 336px;
}
.stage-column {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-height: 0;
  padding: 12px 18px 10px;
  background:
    radial-gradient(circle at 50% 0%, rgb(255 255 255 / 8%), transparent 58%),
    linear-gradient(135deg, rgb(255 255 255 / 3%), transparent 42%),
    #15171b;
  color: #d8dbe1;
  overflow: hidden;
}
.stage-shell {
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}
.stage-foot {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.control-column {
  position: relative;
  min-height: 0;
  display: flex;
  border-left: 1px solid var(--line);
  background: var(--surface);
}
.control-column::after {
  content: '';
  position: absolute;
  inset: auto 0 0;
  height: 22px;
  background: linear-gradient(to top, var(--surface), rgb(255 255 255 / 0%));
  pointer-events: none;
}
.control-scroll {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 20px;
  padding: 22px 24px 26px;
  overflow-y: auto;
  /* 禁用滚动锚定，避免图片加载后浏览器自动调整滚动位置。 */
  overflow-anchor: none;
}
.editor-stage {
  position: relative;
  margin: 0 auto;
  overflow: hidden;
  border-radius: 4px;
  background: #f2f4f7;
  box-shadow:
    0 0 0 1px rgb(255 255 255 / 10%),
    0 26px 60px -28px #000;
  cursor: grab;
  touch-action: none;
  user-select: none;
}
.editor-stage:active { cursor: grabbing; }
.editor-stage canvas {
  display: block;
  width: 100%;
  height: 100%;
}
.crop-box {
  position: absolute;
  /* 边框画在裁剪框内部，整图裁剪时贴住舞台边缘也不会被裁掉。 */
  box-shadow:
    inset 0 0 0 2px rgb(255 255 255 / 95%),
    inset 0 0 0 4px rgb(17 19 24 / 40%),
    0 0 0 9999px rgb(9 11 16 / 55%);
  cursor: move;
}
.crop-handle {
  position: absolute;
  width: 12px;
  height: 12px;
  border: 2px solid #fff;
  border-radius: 50%;
  background: var(--accent);
  box-shadow: 0 1px 3px rgb(0 0 0 / 35%);
}
/* 控制点收在裁剪框内侧，避免初始整图裁剪时被舞台边缘裁掉一半。 */
.crop-handle.nw { left: 2px; top: 2px; cursor: nwse-resize; }
.crop-handle.ne { right: 2px; top: 2px; cursor: nesw-resize; }
.crop-handle.sw { left: 2px; bottom: 2px; cursor: nesw-resize; }
.crop-handle.se { right: 2px; bottom: 2px; cursor: nwse-resize; }
.editor-hint {
  margin: 0;
  color: #8d939d;
  font-size: 0.7rem;
  line-height: 1.55;
  text-align: center;
}
.editor-tools {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 6px;
}
.tool {
  min-height: 30px;
  padding: 0 14px;
  border: 1px solid rgb(255 255 255 / 14%);
  border-radius: 999px;
  background: rgb(255 255 255 / 4%);
  color: #d8dbe1;
  font-size: 0.74rem;
  font-weight: 600;
  cursor: pointer;
  transition: color 0.16s ease, border-color 0.16s ease, background 0.16s ease;
}
.tool:hover {
  color: #fff;
  border-color: rgb(255 255 255 / 38%);
  background: rgb(255 255 255 / 9%);
}
.rail-block {
  display: flex;
  flex-direction: column;
  gap: 11px;
  padding-bottom: 20px;
  border-bottom: 1px solid var(--line);
}
.rail-block:last-of-type {
  border-bottom: 0;
  padding-bottom: 0;
}
.rail-head {
  display: flex;
  align-items: baseline;
  gap: 9px;
  margin-bottom: 2px;
}
.rail-index {
  color: var(--accent);
  font-family: var(--font-display);
  font-size: 0.78rem;
  font-style: italic;
  font-variant-numeric: tabular-nums;
}
.rail-head h3 {
  margin: 0;
  font-family: var(--font-display);
  font-size: 1rem;
  font-weight: 600;
  letter-spacing: 0.01em;
}
.rail-reset {
  margin-left: auto;
  padding: 0;
  border: 0;
  background: none;
  color: var(--accent);
  font-size: 0.7rem;
  cursor: pointer;
}
.rail-field {
  display: grid;
  grid-template-columns: 56px minmax(0, 1fr) 42px;
  align-items: center;
  gap: 10px;
  color: var(--muted);
  font-size: 0.73rem;
}
.rail-field > span {
  letter-spacing: 0.02em;
}
.rail-field b {
  color: var(--ink);
  font-size: 0.72rem;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  text-align: right;
}
.rail-field input[type='range'] {
  width: 100%;
  height: 20px;
  margin: 0;
  background: transparent;
  -webkit-appearance: none;
  appearance: none;
  cursor: pointer;
}
.rail-field input[type='range']::-webkit-slider-runnable-track {
  height: 3px;
  border-radius: 2px;
  background: var(--line-strong);
}
.rail-field input[type='range']::-webkit-slider-thumb {
  width: 13px;
  height: 13px;
  margin-top: -5px;
  border: 2px solid var(--surface);
  border-radius: 50%;
  background: var(--accent);
  box-shadow: 0 1px 4px rgb(17 19 24 / 25%);
  -webkit-appearance: none;
  appearance: none;
}
.rail-field input[type='range']::-moz-range-track {
  height: 3px;
  border-radius: 2px;
  background: var(--line-strong);
}
.rail-field input[type='range']::-moz-range-thumb {
  width: 11px;
  height: 11px;
  border: 2px solid var(--surface);
  border-radius: 50%;
  background: var(--accent);
}
.rail-input,
.rail-stack {
  grid-template-columns: 56px minmax(0, 1fr);
}
.rail-stack {
  align-items: start;
}
.rail-stack > span {
  padding-top: 5px;
}
.rail-input input[type='text'] {
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: #fff;
  color: var(--ink);
  font-size: 0.76rem;
  transition: border-color 0.16s ease;
}
.rail-input input[type='text']:focus {
  border-color: var(--accent);
  outline: none;
}
.position-grid {
  display: grid;
  grid-template-columns: repeat(3, 28px);
  gap: 5px;
}
.position-cell {
  position: relative;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 5px;
  background: #fff;
  cursor: pointer;
  transition: border-color 0.16s ease, background 0.16s ease;
}
.position-cell::after {
  content: '';
  position: absolute;
  inset: 0;
  margin: auto;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--line-strong);
  transition: background 0.16s ease;
}
.position-cell:hover {
  border-color: var(--accent);
}
.position-cell.active {
  border-color: var(--accent);
  background: rgb(37 99 235 / 8%);
}
.position-cell.active::after {
  background: var(--accent);
}
.swatch-row {
  display: flex;
  gap: 8px;
}
.swatch {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 11px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: #fff;
  color: var(--ink-soft);
  font-size: 0.72rem;
  cursor: pointer;
  transition: border-color 0.16s ease, color 0.16s ease, box-shadow 0.16s ease;
}
.swatch i {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  border: 1px solid rgb(17 19 24 / 18%);
}
.swatch-light {
  background: #fff;
}
.swatch-dark {
  background: #111318;
}
.swatch.active {
  border-color: var(--accent);
  color: var(--accent);
  box-shadow: 0 0 0 1px var(--accent);
}
.rail-note {
  margin: 0;
  color: var(--faint);
  font-size: 0.68rem;
  line-height: 1.65;
}
.editor-state {
  flex: 1;
  display: grid;
  place-content: center;
  justify-items: center;
  gap: 10px;
  color: #9aa0aa;
  font-size: 0.8rem;
  text-align: center;
}
.editor-spinner {
  width: 22px;
  height: 22px;
  border: 2px solid rgb(255 255 255 / 14%);
  border-top-color: var(--accent);
  border-radius: 50%;
  animation: editor-spin 0.8s linear infinite;
}
.editor-error {
  margin: 0;
  padding: 9px 12px;
  border: 1px solid rgb(248 113 113 / 28%);
  border-radius: 6px;
  background: rgb(248 113 113 / 12%);
  color: #fca5a5;
  font-size: 0.76rem;
}
.editor-warn {
  margin: 0;
  padding: 9px 12px;
  border: 1px solid rgb(251 191 36 / 26%);
  border-radius: 6px;
  background: rgb(251 191 36 / 12%);
  color: #fcd34d;
  font-size: 0.74rem;
  line-height: 1.55;
}
.editor-actions {
  flex: none;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 10px;
  padding: 12px 24px 14px;
  border-top: 1px solid var(--line);
  background: var(--surface);
}
.actions-note {
  flex: 1 1 200px;
  margin: 0;
  color: var(--faint);
  font-size: 0.68rem;
  line-height: 1.5;
}
.editor-actions button {
  min-height: 38px;
  padding: 0 16px;
  border-radius: var(--control-radius);
  font-size: 0.82rem;
  font-weight: 600;
  cursor: pointer;
}
.editor-actions button:disabled { opacity: 0.55; cursor: default; }
.ghost {
  border: 1px solid var(--line);
  background: transparent;
  color: var(--muted);
}
.ghost:hover:not(:disabled) { color: var(--ink); border-color: var(--ink); }
.primary {
  border: 1px solid var(--ink);
  background: var(--ink);
  color: var(--on-accent);
}
.primary:hover:not(:disabled) { background: var(--accent); border-color: var(--accent); }

@media (max-width: 880px) {
  .editor-body {
    display: block;
    overflow-y: auto;
  }
  .stage-column {
    min-height: 48svh;
    padding: 16px 18px 12px;
  }
  .stage-shell {
    min-height: 34svh;
  }
  .control-column {
    display: block;
    border-left: 0;
    border-top: 1px solid var(--line);
  }
  .control-column::after {
    display: none;
  }
  .control-scroll {
    overflow: visible;
    padding: 20px 20px 24px;
  }
}
@media (max-width: 620px) {
  .editor-dialog {
    width: calc(100% - 20px);
    height: min(92svh, 900px);
  }
  .editor-head {
    padding: 16px 18px 12px;
  }
  .editor-size {
    display: none;
  }
  .editor-actions {
    padding: 12px 18px 16px;
  }
  .actions-note {
    flex-basis: 100%;
  }
}

@keyframes editor-spin {
  to { transform: rotate(360deg); }
}

@media (prefers-reduced-motion: reduce) {
  .editor-spinner { animation: none; }
}
</style>
