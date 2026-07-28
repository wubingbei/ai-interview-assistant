<template>
  <div class="markdown-body" v-html="rendered" />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import MarkdownIt from 'markdown-it'
import katex from 'katex'

const md = new MarkdownIt({
  html: false,
  breaks: true,
  linkify: true,
  typographer: true
})

/**
 * 将文本中的 LaTeX 公式用 KaTeX 渲染为 HTML。
 * 使用占位符保护，避免 markdown-it 转义 KaTeX 生成的 HTML。
 */
function renderMathInText(text: string): { text: string; placeholders: string[] } {
  const placeholders: string[] = []

  // 先处理 $$...$$ 显示公式
  let processed = text.replace(/\$\$([\s\S]*?)\$\$/g, (_full: string, formula: string) => {
    try {
      const html = katex.renderToString(formula.trim(), { displayMode: true, throwOnError: false })
      placeholders.push(html)
      return `%%MATH_${placeholders.length - 1}%%`
    } catch { return _full }
  })

  // 再处理 $...$ 行内公式
  processed = processed.replace(/(?<!\$)\$(?!\$)([^$\n]+?)\$(?!\$)/g, (_full: string, formula: string) => {
    try {
      const html = katex.renderToString(formula.trim(), { displayMode: false, throwOnError: false })
      placeholders.push(html)
      return `%%MATH_${placeholders.length - 1}%%`
    } catch { return _full }
  })

  return { text: processed, placeholders }
}

const props = defineProps<{ text: string }>()
const rendered = computed(() => {
  const result = renderMathInText(props.text || '')
  let html = md.render(result.text)
  result.placeholders.forEach((ph: string, i: number) => {
    html = html.replace(`%%MATH_${i}%%`, ph)
  })
  return html
})
</script>

<style>
@import 'katex/dist/katex.min.css';
</style>

<style scoped>
.markdown-body {
  color: #303133;
  line-height: 1.8;
  word-break: break-word;
}
.markdown-body :deep(.katex) { font-size: 1.05em; }
.markdown-body :deep(.katex-display) { margin: 1em 0; overflow-x: auto; overflow-y: hidden; }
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
  border-left: 4px solid #1e80ff; padding: 4px 12px;
  margin: 8px 0; color: #606266; background: #e8f3ff;
}
.markdown-body :deep(table) { border-collapse: collapse; width: 100%; margin: 8px 0; }
.markdown-body :deep(th), .markdown-body :deep(td) {
  border: 1px solid #e4e7ed; padding: 6px 12px; text-align: left;
}
.markdown-body :deep(th) { background: #f5f7fa; font-weight: 600; }
.markdown-body :deep(a) { color: #1e80ff; }
.markdown-body :deep(hr) { border: none; border-top: 1px solid #e4e7ed; margin: 16px 0; }
</style>
