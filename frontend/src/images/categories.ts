/**
 * 首页图库分类页签，与后端 `ImageConstant.GALLERY_CATEGORIES` 保持一致的闭集，
 * 顺序即页签展示顺序。图片分类只能取这里的值，两处常量需同步维护。
 */
/** 单张图片允许选择的分类数量上限，与后端 `ImageConstant.CATEGORY_MAX_COUNT` 保持一致。 */
export const MAX_IMAGE_CATEGORIES = 5

export const IMAGE_CATEGORIES = [
  '壁纸',
  '自然',
  '人物',
  '动物',
  '建筑与室内',
  '旅行',
  '美食饮品',
  '科技',
  '纹理',
  '商业与办公',
  '健康与养生',
  '胶片',
  '实验',
  '时事',
  '心灵',
  '其它',
] as const
