<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import CodeBlock from '@/components/CodeBlock.vue'
import { summarizeMessageContent, type ReplyFile } from '@/utils/messageContent'

const props = defineProps<{ content: string; codeGenType?: string; streaming?: boolean }>()
const reply = computed(() =>
  summarizeMessageContent(props.content, props.codeGenType, props.streaming),
)
const selectedId = ref<string>()
const viewerOpen = ref(false)
const selectedFile = computed(() => reply.value.files.find((file) => file.id === selectedId.value))
const viewerHeading = computed(() => {
  const file = selectedFile.value
  return file && !file.id.startsWith('snippet:') ? `代码 · ${file.name}` : '代码片段'
})
const viewerTitle = ref<HTMLElement>()
let viewerTrigger: HTMLElement | undefined

watch(viewerTitle, (title) => title?.focus({ preventScroll: true }), { flush: 'post' })

function viewCode(file: ReplyFile, event: MouseEvent) {
  viewerTrigger = event.currentTarget as HTMLElement
  selectedId.value = file.id
  viewerOpen.value = true
}

function closeViewer() {
  selectedId.value = undefined
  viewerTrigger?.focus({ preventScroll: true })
  viewerTrigger = undefined
}

function viewLabel(file: ReplyFile) {
  return file.id.startsWith('snippet:') ? '查看代码片段' : `查看 ${file.name} 代码`
}

function fileStatus(file: ReplyFile) {
  if (file.sections.some(({ code }) => !code.closed)) return props.streaming ? '生成中' : '未完成'
  if (file.action === 'write') return '已写入'
  if (file.action === 'modify') return '已修改'
  if (file.action === 'delete') return '已删除'
  if (file.id.startsWith('file:')) return '已生成'
}
</script>

<template>
  <div class="message-parts">
    <div v-if="reply.text" class="message-text">{{ reply.text }}</div>
    <div v-if="reply.tools.length" class="tool-summary">
      <AppIcon name="tool" :size="16" />
      <span>使用工具</span>
      <ul role="list" aria-label="使用工具">
        <li v-for="tool in reply.tools" :key="tool" :class="{ active: tool === reply.pendingTool }">
          {{ tool }}<span v-if="tool === reply.pendingTool" class="sr-only">，执行中</span>
        </li>
      </ul>
    </div>
    <ul v-if="reply.failures.length" class="tool-errors" role="list" aria-label="工具执行结果">
      <li v-for="(failure, index) in reply.failures" :key="index">{{ failure }}</li>
    </ul>
    <ul v-if="reply.files.length" class="reply-files" role="list" aria-label="文件列表">
      <li v-for="file in reply.files" :key="file.id" class="reply-file">
        <AppIcon name="file" :size="16" class="file-icon" />
        <span class="file-name">{{ file.name }}</span>
        <span v-if="fileStatus(file)" class="file-status">{{ fileStatus(file) }}</span>
        <button
          v-if="file.sections.length"
          type="button"
          class="view-code"
          :aria-label="viewLabel(file)"
          :title="viewLabel(file)"
          aria-haspopup="dialog"
          @click="viewCode(file, $event)"
        >
          <AppIcon name="eye" :size="17" />
        </button>
      </li>
    </ul>
    <a-modal
      v-if="selectedId"
      v-model:open="viewerOpen"
      :footer="null"
      :focus-trigger-after-close="false"
      width="min(760px, calc(100vw - 24px))"
      :body-style="{ maxHeight: '68dvh', overflowY: 'auto' }"
      :after-close="closeViewer"
    >
      <template #title>
        <span ref="viewerTitle" class="source-title" tabindex="-1">{{ viewerHeading }}</span>
      </template>
      <div v-for="(section, index) in selectedFile?.sections" :key="index" class="source-section">
        <div v-if="section.label" class="source-label">{{ section.label }}</div>
        <CodeBlock
          :code="section.code.content"
          :language="section.code.language"
          :streaming="streaming && !section.code.closed"
        />
      </div>
    </a-modal>
  </div>
</template>

<style scoped>
.message-parts {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 9px;
  min-width: 0;
  max-width: 100%;
  white-space: normal;
}
.message-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.tool-summary,
.tool-summary ul {
  display: flex;
}
.tool-summary {
  align-items: flex-start;
  gap: 6px;
  color: #536b5b;
  font-size: 12px;
}
.tool-summary > .app-icon {
  margin-top: 3px;
}
.tool-summary > span {
  flex-shrink: 0;
}
.tool-summary ul,
.tool-errors,
.reply-files {
  margin: 0;
  padding: 0;
  list-style: none;
}
.tool-summary ul {
  flex-wrap: wrap;
  gap: 4px;
}
.tool-summary li {
  padding: 1px 7px;
  border-radius: 4px;
  background: #edf3ee;
}
.tool-summary li.active {
  background: #dbece0;
  color: #31523e;
}
.tool-errors {
  color: #93573d;
  font-size: 12px;
  overflow-wrap: anywhere;
}
.reply-files {
  overflow: hidden;
  border: 1px solid #dfe9e1;
  border-radius: 8px;
  background: #f9fbf9;
}
.reply-file {
  display: grid;
  grid-template-columns: 16px minmax(0, 1fr) auto 36px;
  align-items: center;
  min-height: 38px;
  gap: 8px;
  padding: 2px 5px 2px 9px;
}
.reply-file + .reply-file {
  border-top: 1px solid #e7ede8;
}
.file-icon {
  color: #658271;
}
.file-name {
  grid-column: 2;
  min-width: 0;
  color: #334c3e;
  font-family: 'Cascadia Code', Consolas, monospace;
  font-size: 12px;
  overflow-wrap: anywhere;
}
.file-status {
  grid-column: 3;
  color: #617467;
  font-size: 11px;
}
.view-code {
  display: grid;
  grid-column: 4;
  min-height: 36px;
  place-items: center;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: #436a52;
  cursor: pointer;
}
.view-code:hover {
  background: #e6f0e9;
}
.view-code:focus-visible {
  outline: 2px solid #537b60;
  outline-offset: -2px;
}
.source-label {
  margin: 12px 0 -6px;
  color: #536b5b;
  font-weight: 600;
}
.source-title {
  display: block;
  padding-inline-end: 25px;
  overflow-wrap: anywhere;
}
.source-section :deep(pre) {
  max-height: 46dvh;
  overflow-y: auto;
}
.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}
</style>
