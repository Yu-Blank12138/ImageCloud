import type { GalleryImage } from './search'

// 详情页直接复用图库列表已加载的数据，避免为只读展示新增接口；刷新后需从图库重新进入。
const cache = new Map<string, GalleryImage>()

/**
 * 缓存已加载的公开图片，供详情页按 ID 读取。
 *
 * @param records 本次加载的图片列表
 */
export function rememberGalleryImages(records: GalleryImage[]) {
  for (const image of records) cache.set(image.id, image)
}

/**
 * 按 ID 读取已缓存的公开图片。
 *
 * @param id 图片 ID
 * @returns 缓存中存在时返回图片信息，否则返回 null
 */
export function findGalleryImage(id: string) {
  return cache.get(id) ?? null
}
