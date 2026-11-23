<script setup lang="ts">
import { RouterView } from 'vue-router'
</script>

<template>
  <RouterView />
</template>

<style>
:root {
  /* 主题令牌：冷瓷白底 + 石墨墨色 + 单一钴蓝强调色，业务组件统一引用这些变量。 */
  --bg: #f7f8fa;
  --surface: #ffffff;
  --surface-muted: #f1f3f7;
  --surface-sunken: #e8ebf0;
  --ink: #111318;
  --ink-soft: #3a404b;
  --muted: #5f6773;
  --faint: #858d9a;
  --line: #e3e6ec;
  --line-soft: #eef0f4;
  --line-strong: #c9ced8;
  --accent: #2563eb;
  --accent-hover: #1d4ed8;
  --accent-soft: #e8f0ff;
  --on-accent: #ffffff;
  --danger: #b42318;
  --danger-soft: #fef3f2;
  --warn: #b54708;
  --warn-soft: #fff7e6;
  --success: #067647;
  --success-soft: #ecfdf3;
  /* 展示字体：页面大标题使用中文衬线，与界面的无衬线正文形成编辑式的体裁对比。 */
  --font-display: 'Songti SC', 'STSong', 'Source Han Serif SC', 'Noto Serif SC', 'SimSun', serif;
  /* 控件统一采用小圆角与墨色实底，呼应标题的印刷式编排，不再使用通用胶囊按钮。 */
  --control-radius: 7px;

  color: var(--ink);
  background: var(--bg);
  font-family: Inter, system-ui, 'PingFang SC', 'Microsoft YaHei', sans-serif;
  font-synthesis: none;
}

*,
*::before,
*::after {
  box-sizing: border-box;
}

body {
  margin: 0;
}
</style>
