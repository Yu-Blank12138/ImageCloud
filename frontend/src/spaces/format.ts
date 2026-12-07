/** 容量展示工具，空间相关页面共用。 */

/**
 * 将字节数格式化为便于阅读的容量文本。
 *
 * @param bytes 字节数
 * @returns 形如 5.0 GB 的容量文本
 */
export function formatBytes(bytes: number | null | undefined) {
  if (bytes === null || bytes === undefined || !Number.isFinite(bytes) || bytes < 0) return '不限'
  if (bytes === 0) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let value = bytes
  let index = 0
  while (value >= 1024 && index < units.length - 1) {
    value /= 1024
    index += 1
  }
  const digits = index >= 3 ? 1 : 0
  return `${value.toFixed(digits)} ${units[index]}`
}

/**
 * 判断容量上限是否表示不限。
 *
 * @param limit 容量上限字节数
 * @returns 上限为负数时返回 true
 */
export function isUnlimited(limit: number | null | undefined) {
  return typeof limit === 'number' && limit < 0
}

/**
 * 计算容量使用百分比，不限容量返回 0。
 *
 * @param used 已用字节数
 * @param limit 容量上限字节数
 * @returns 0 到 100 之间的整数
 */
export function usagePercent(used: number, limit: number) {
  if (isUnlimited(limit) || limit <= 0) return 0
  return Math.min(100, Math.max(0, Math.round((used / limit) * 100)))
}

/**
 * 判断空间是否临近容量上限：剩余容量不足单张图片上限（20 MB）。
 *
 * @param used 已用字节数
 * @param limit 容量上限字节数
 * @returns 临近上限时返回 true
 */
export function isNearLimit(used: number, limit: number) {
  if (isUnlimited(limit)) return false
  return limit - used < 20 * 1024 * 1024
}
