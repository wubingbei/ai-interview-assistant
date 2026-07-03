<template>
  <div class="markdown-body" v-html="rendered" />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import MarkdownIt from 'markdown-it'
import mk from 'markdown-it-katex'

const md = new MarkdownIt({
  html: false,        // 禁用原始 HTML 防 XSS
  breaks: true,       // 换行转 <br>
  linkify: true,      // 自动链接
  typographer: true   // 智能引号
})

md.use(mk, {
  throwOnError: false,   // 公式错误不抛异常，显示原文
  errorColor: '#cc0000', // 错误高亮色
  strict: false,         // 非严格模式
  output: 'html'         // HTML 输出
})

const props = defineProps<{ text: string }>()
const rendered = computed(() => md.render(props.text || ''))
</script>

<style>
/* KaTeX 样式 */
@import 'katex/dist/katex.min.css';
</style>

<style scoped>
.markdown-body {
  color: #303133;
  line-height: 1.8;
  word-break: break-word;
}
/* 调整 KaTeX 公式在正文中的对齐 */
.markdown-body :deep(.katex) { font-size: 1.05em; }
.markdown-body :deep(.katex-display) { margin: 1em 0; overflow-x: auto; overflow-y: hidden; }
/* markdown 基础样式 */
.markdown-body :deep(h1), .markdown-body :deep(h2), .markdown-body :deep(h3),
.markdown-body :deep(h4), .markdown-body :deep(h5), .markdown-body :deep(h6) {
  margin-top: 16px; margin-bottom: 8px; font-weight: 600;
}
.markdown-body :deep(h3) { font-size: 16px; }
.markdown-body :deep(h4) { font-size: 14px; }
.markdown-body :deep(p) { margin: 4px 0; }
.markdown-body :deep(ul), .markdown-body :deep(ol) { padding-left: 1.5em; margin: 4px 0; }
.markdown-body :deep(li) { margin: 2px 0; }
.markdown-body :deep(code) {
  background: #f0f2f5; padding: 2px 6px; border-radius: 4px;
  font-size: 0.9em; font-family: 'Consolas', 'Courier New', monospace;
}
.markdown-body :deep(pre) {
  background: #f6f8fa; padding: 12px 16px; border-radius: 8px;
  overflow-x: auto; margin: 8px 0;
}
.markdown-body :deep(pre code) { background: none; padding: 0; }
.markdown-body :deep(blockquote) {
  border-left: 4px solid #409eff; padding: 4px 12px;
  margin: 8px 0; color: #606266; background: #f0f7ff;
}
.markdown-body :deep(table) { border-collapse: collapse; width: 100%; margin: 8px 0; }
.markdown-body :deep(th), .markdown-body :deep(td) {
  border: 1px solid #e4e7ed; padding: 6px 12px; text-align: left;
}
.markdown-body :deep(th) { background: #f5f7fa; font-weight: 600; }
.markdown-body :deep(a) { color: #409eff; }
.markdown-body :deep(hr) { border: none; border-top: 1px solid #e4e7ed; margin: 16px 0; }
</style>
