import hljs from 'highlight.js/lib/core'
import xml from 'highlight.js/lib/languages/xml'
import css from 'highlight.js/lib/languages/css'
import javascript from 'highlight.js/lib/languages/javascript'
import typescript from 'highlight.js/lib/languages/typescript'
import json from 'highlight.js/lib/languages/json'
import bash from 'highlight.js/lib/languages/bash'

// 只加载生成网站常用语言，避免引入全部语言定义。
hljs.registerLanguage('xml', xml)
hljs.registerLanguage('css', css)
hljs.registerLanguage('javascript', javascript)
hljs.registerLanguage('typescript', typescript)
hljs.registerLanguage('json', json)
hljs.registerLanguage('bash', bash)

const aliases: Record<string, string> = {
  html: 'xml',
  svg: 'xml',
  vue: 'xml',
  js: 'javascript',
  jsx: 'javascript',
  mjs: 'javascript',
  ts: 'typescript',
  tsx: 'typescript',
  sh: 'bash',
  shell: 'bash',
}
const labels: Record<string, string> = {
  xml: 'HTML',
  css: 'CSS',
  javascript: 'JavaScript',
  typescript: 'TypeScript',
  json: 'JSON',
  bash: 'Bash',
}
const autoLanguages = ['xml', 'css', 'javascript', 'typescript', 'json', 'bash']

function escapeHtml(code: string) {
  return code
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

export function highlightCode(code: string, language: string) {
  const requested = language.toLowerCase().replace(/^language-/, '')
  const resolved = aliases[requested] || requested
  let html = escapeHtml(code)
  let detected = resolved
  try {
    if (resolved && hljs.getLanguage(resolved)) {
      html = hljs.highlight(code, { language: resolved, ignoreIllegals: true }).value
    } else if (!resolved && code.trim()) {
      const result = hljs.highlightAuto(code, autoLanguages)
      html = result.value
      detected = result.language || ''
    }
  } catch {
    // 未知语言或未完成的语法仍显示经过转义的完整源码。
  }
  // v-html 只接收高亮器转义后的输出，不插入模型生成的原始 HTML。
  return { html, label: labels[detected] || language || '代码' }
}
