<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { message } from 'ant-design-vue'
import AppIcon from '@/components/AppIcon.vue'
import { highlightCode } from '@/utils/highlightCode'

const props = defineProps<{ code: string; language: string; streaming?: boolean }>()
const highlighted = shallowRef(highlightCode(props.code, props.language))
const copied = ref(false)
let highlightTimer: ReturnType<typeof setTimeout> | undefined
let copyTimer: ReturnType<typeof setTimeout> | undefined

watch(
  () => [props.code, props.language, props.streaming],
  () => {
    if (!props.streaming) {
      clearTimeout(highlightTimer)
      highlightTimer = undefined
      highlighted.value = highlightCode(props.code, props.language)
      return
    }
    // 流式分片合并高亮，避免每个字符都对整段代码重复解析。
    if (highlightTimer) return
    highlightTimer = setTimeout(() => {
      highlightTimer = undefined
      highlighted.value = highlightCode(props.code, props.language)
    }, 80)
  },
)
async function copyCode() {
  try {
    await navigator.clipboard.writeText(props.code)
    copied.value = true
    clearTimeout(copyTimer)
    copyTimer = setTimeout(() => {
      copied.value = false
    }, 2000)
  } catch {
    message.warning('复制失败，请手动选择代码复制')
  }
}
onBeforeUnmount(() => {
  clearTimeout(highlightTimer)
  clearTimeout(copyTimer)
})
</script>

<template>
  <section class="code-block" :aria-label="`${highlighted.label} 代码块`">
    <header class="code-header">
      <span class="code-language"
        ><AppIcon name="code" :size="14" />{{ highlighted.label
        }}<span v-if="streaming" class="streaming-label">生成中</span></span
      ><button
        type="button"
        class="copy-code"
        :aria-label="`${copied ? '已复制' : '复制'} ${highlighted.label} 代码`"
        @click="copyCode"
      >
        <AppIcon :name="copied ? 'check' : 'copy'" :size="13" />{{ copied ? '已复制' : '复制代码' }}
      </button>
    </header>
    <pre
      tabindex="0"
      :aria-label="`${highlighted.label} 源码`"
    ><code class="hljs" v-html="highlighted.html"></code></pre>
  </section>
</template>

<style scoped>
.code-block {
  position: relative;
  min-width: 0;
  max-width: 100%;
  margin: 12px 0;
  overflow: hidden;
  border: 1px solid #cbdaf3;
  border-radius: 11px;
  background:
    radial-gradient(ellipse at 100% 0, #e4d8ff66, transparent 60%),
    linear-gradient(135deg, #eef7ff 0%, #f1f5ff 60%, #f5efff 100%);
  box-shadow:
    0 5px 18px #92a9db14,
    inset 0 1px 0 #ffffffb3;
  white-space: normal;
}
.code-block::before {
  position: absolute;
  top: 0;
  right: 0;
  left: 0;
  height: 2px;
  background: linear-gradient(90deg, #8ccfff, #b6a6f4 60%, #efb6e3);
  content: '';
  pointer-events: none;
}
.code-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 13px;
  background: linear-gradient(110deg, #e0eeff, #eee5ff);
  border-bottom: 1px solid #d1ddf4;
  color: #4d6290;
  font-size: 11px;
  line-height: 1.5;
}
.code-language,
.copy-code {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.code-language {
  min-width: 0;
  overflow-wrap: anywhere;
}
.code-language::after {
  margin-left: 2px;
  color: #a476cd;
  font-size: 10px;
  text-shadow: 0 0 8px #d9b8ff66;
  content: '✦';
}
.streaming-label {
  font-size: 10px;
  color: #65759c;
  margin-left: 3px;
}
.copy-code {
  flex-shrink: 0;
  padding: 3px 6px;
  border: none;
  border-radius: 5px;
  background: transparent;
  color: #536da0;
  font: inherit;
  cursor: pointer;
  transition:
    background 0.15s,
    color 0.15s;
}
.copy-code:hover {
  color: #7454a9;
  background: #dddfff;
}
.copy-code:focus-visible {
  outline: 2px solid #89a6e5;
  outline-offset: 2px;
}
pre {
  margin: 0;
  padding: 14px 15px;
  overflow-x: auto;
  white-space: pre;
  overflow-wrap: normal;
  word-break: normal;
  scrollbar-width: thin;
  scrollbar-color: #b5c6e9 transparent;
  tab-size: 2;
}
pre:focus-visible {
  outline: 2px solid #89a6e5;
  outline-offset: -2px;
}
pre code.hljs {
  display: block;
  padding: 0;
  background: transparent;
  color: #3c507b;
  font-family: 'Cascadia Code', 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
  line-height: 1.8;
  white-space: pre;
  overflow: visible;
}
:deep(.hljs-comment),
:deep(.hljs-quote) {
  color: #687c9c;
  font-style: italic;
}
:deep(.hljs-doctag),
:deep(.hljs-keyword),
:deep(.hljs-selector-tag),
:deep(.hljs-template-tag) {
  color: #b04386;
}
:deep(.hljs-name),
:deep(.hljs-title),
:deep(.hljs-section) {
  color: #2468aa;
}
:deep(.hljs-attr),
:deep(.hljs-attribute),
:deep(.hljs-selector-class),
:deep(.hljs-selector-id),
:deep(.hljs-meta),
:deep(.hljs-variable),
:deep(.hljs-template-variable) {
  color: #8051b3;
}
:deep(.hljs-string),
:deep(.hljs-regexp),
:deep(.hljs-addition) {
  color: #227e69;
}
:deep(.hljs-number),
:deep(.hljs-literal),
:deep(.hljs-type),
:deep(.hljs-built_in),
:deep(.hljs-symbol) {
  color: #9a641e;
}
:deep(.hljs-tag),
:deep(.hljs-punctuation),
:deep(.hljs-operator),
:deep(.hljs-subst) {
  color: #5a6c95;
}
:deep(.hljs-deletion) {
  color: #bb527b;
}
:deep(.hljs-emphasis) {
  font-style: italic;
}
:deep(.hljs-strong) {
  font-weight: 600;
}
@media (max-width: 576px) {
  .code-header {
    padding: 8px 10px;
    gap: 8px;
  }
  pre {
    padding: 12px;
  }
  pre code.hljs {
    font-size: 11px;
  }
}
</style>
