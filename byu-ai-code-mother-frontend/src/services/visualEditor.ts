import { onBeforeUnmount, ref } from 'vue'

type PreviewElement = {
  tag: string
  selector: string
  text: string
}

const editTargetHeading = '【可视化编辑目标】'

export function visualEditMessageText(message: string) {
  const start = message.lastIndexOf(`\n\n${editTargetHeading}\nHTML 标签：`)
  return start >= 0 && message.slice(start).includes('\nCSS 选择器：')
    ? message.slice(0, start)
    : message
}

function readElement(value: unknown): PreviewElement | undefined {
  if (!value || typeof value !== 'object') return
  const { tag, selector, text } = value as Partial<PreviewElement>
  if (
    typeof tag === 'string' &&
    tag.length > 0 &&
    tag.length <= 64 &&
    typeof selector === 'string' &&
    selector.length > 0 &&
    selector.length <= 400 &&
    typeof text === 'string' &&
    text.length <= 160
  )
    return { tag, selector, text }
}

export function useVisualEditor() {
  const editorReady = ref(false)
  const editing = ref(false)
  const selectedElement = ref<PreviewElement>()
  let port: MessagePort | undefined
  let revision = 0

  function updateEditor(type: 'enable' | 'disable' | 'clear') {
    selectedElement.value = undefined
    port?.postMessage({ type, revision: ++revision })
  }

  function toggleEditing() {
    if (!editorReady.value) return
    editing.value = !editing.value
    updateEditor(editing.value ? 'enable' : 'disable')
  }

  function removeSelection() {
    updateEditor('clear')
  }

  function disconnectEditor() {
    if (editing.value) updateEditor('disable')
    editing.value = false
    editorReady.value = false
    port?.close()
    port = undefined
  }

  function connectEditor(frame: HTMLIFrameElement) {
    disconnectEditor()
    const target = frame.contentWindow
    if (!target) return

    const channel = new MessageChannel()
    port = channel.port1
    port.onmessage = ({ data }) => {
      if (port !== channel.port1) return
      if (data?.type === 'ready') editorReady.value = true
      if (editing.value && data?.type === 'selection' && data.revision === revision) {
        const element = readElement(data.element)
        if (element) selectedElement.value = element
      }
    }
    // 沙箱文档的来源不透明，只向当前 iframe 传递专用端口。
    target.postMessage({ type: 'byu:preview-editor:connect' }, '*', [channel.port2])
  }

  function withSelectedElement(prompt: string) {
    const element = selectedElement.value
    if (!element) return prompt
    return [
      prompt,
      '',
      editTargetHeading,
      `HTML 标签：${element.tag}`,
      `CSS 选择器：${element.selector}`,
      element.text ? `元素文本：${element.text}` : '',
    ]
      .join('\n')
      .trimEnd()
  }

  onBeforeUnmount(disconnectEditor)

  return {
    editorReady,
    editing,
    selectedElement,
    connectEditor,
    disconnectEditor,
    toggleEditing,
    removeSelection,
    withSelectedElement,
  }
}
