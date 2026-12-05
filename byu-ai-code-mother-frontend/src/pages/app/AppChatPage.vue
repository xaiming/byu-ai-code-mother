<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  appControllerDeployApp,
  appControllerGetAppVoById,
  appControllerRebuildApp,
} from '@/api/appController'
import { chatHistoryControllerListAppHistory } from '@/api/chatHistoryController'
import {
  generateApp,
  GenerationStoppedError,
  stopAppGeneration,
  watchAppGeneration,
} from '@/services/appChat'
import { downloadAppCode } from '@/services/appDownload'
import { useVisualEditor, visualEditMessageText } from '@/services/visualEditor'
import { useLoginUserStore } from '@/stores/loginUser'
import { getCodeGenTypeLabel, getPreviewUrl, httpUrl } from '@/config/app'
import { errorMessage, showError, unwrap } from '@/utils/error'
import AppIcon from '@/components/AppIcon.vue'
import AppDetails from '@/components/AppDetails.vue'
import ChatMessageContent from '@/components/ChatMessageContent.vue'
import UserAvatar from '@/components/UserAvatar.vue'
import logo from '@/assets/logo.png'

type ChatMessage = {
  id: string
  role: 'user' | 'assistant'
  content: string
  status: 'complete' | 'streaming' | 'error' | 'stopped'
}
const route = useRoute()
const store = useLoginUserStore()
const app = ref<API.AppVO>()
const loading = ref(false)
const loadError = ref('')
const messages = ref<ChatMessage[]>([])
const historyCursor = ref<string>()
const loadingHistory = ref(false)
const input = ref('')
const generating = ref(false)
const activeGeneration = ref<string>()
const stopping = ref(false)
const generationError = ref('')
const rebuilding = ref(false)
const deploying = ref(false)
const downloading = ref(false)
const deployOpen = ref(false)
const detailOpen = ref(false)
const previewReady = ref(false)
const hasGeneratedCode = ref(false)
const hasVueSource = ref(false)
const checkingPreview = ref(false)
const previewError = ref('')
const previewLoading = ref(false)
const previewVersion = ref(0)
const mobilePreview = ref(false)
const activeTab = ref('chat')
const messageList = ref<HTMLElement>()
const nearBottom = ref(true)
const codeGenTypeLabel = computed(() => getCodeGenTypeLabel(app.value?.codeGenType))
const isOwner = computed(() => !!app.value?.userId && app.value.userId === store.user?.id)
const isBusy = computed(
  () => generating.value || rebuilding.value || deploying.value || downloading.value,
)
const canDownload = computed(() => isOwner.value && hasGeneratedCode.value && !isBusy.value)
const canRebuild = computed(() => isOwner.value && hasVueSource.value)
const retryBuild = computed(() => canRebuild.value && isVueBuildFailure(generationError.value))
const canEdit = computed(() => isOwner.value || store.isAdmin)
const author = computed(() => (isOwner.value ? store.user : app.value?.user))
const previewUrl = computed(() => (app.value ? getPreviewUrl(app.value) : ''))
const iframeUrl = computed(() =>
  previewReady.value && previewUrl.value ? `${previewUrl.value}?v=${previewVersion.value}` : '',
)
const deployUrl = computed(() => httpUrl(app.value?.deployUrl))
const {
  editorReady,
  editing,
  selectedElement,
  connectEditor,
  disconnectEditor,
  toggleEditing,
  removeSelection,
  withSelectedElement,
} = useVisualEditor()
let requestId = 0
let generationId = 0
let generationController: AbortController | undefined
let downloadController: AbortController | undefined
let previewController: AbortController | undefined
let previewTimer: ReturnType<typeof setTimeout> | undefined
let scrollFrame = 0

function isVueBuildFailure(text: string) {
  return text.replace(/^AI 回复失败：/, '').startsWith('Vue 项目构建失败')
}

async function fetchHistory(appId: string, lastId?: string) {
  const { data } = await chatHistoryControllerListAppHistory({ appId, lastId })
  const page = unwrap(data)
  // 后端按时间和 ID 倒序返回，反转后保留同一时间内的写入顺序。
  const records = [...(page.records || [])].reverse()
  records.sort((a, b) => (a.createTime || '').localeCompare(b.createTime || ''))
  const history = records.flatMap<ChatMessage>((record) =>
    record.id
      ? [
          {
            id: record.id,
            role: record.messageType === 'user' ? 'user' : 'assistant',
            content:
              record.messageType === 'user'
                ? visualEditMessageText(record.message || '')
                : record.message || '',
            status: record.messageType === 'error' ? 'error' : 'complete',
          },
        ]
      : [],
  )
  return {
    history,
    nextCursor: page.hasMore ? page.nextCursor : undefined,
    filesReady: !!page.hasGeneratedCode,
    vueSourceReady: !!page.hasVueSource,
  }
}
async function loadMoreHistory() {
  const id = app.value?.id
  const lastId = historyCursor.value
  if (!id || !lastId || loadingHistory.value) return
  const current = requestId
  loadingHistory.value = true
  try {
    const { history, nextCursor } = await fetchHistory(id, lastId)
    if (current !== requestId) return
    const element = messageList.value
    const height = element?.scrollHeight ?? 0
    const top = element?.scrollTop ?? 0
    const existingIds = new Set(messages.value.map((item) => item.id))
    messages.value = [...history.filter((item) => !existingIds.has(item.id)), ...messages.value]
    historyCursor.value = nextCursor === lastId ? undefined : nextCursor
    await nextTick()
    if (current === requestId && element) {
      element.scrollTop = top + element.scrollHeight - height
      onScroll()
    }
  } catch (error) {
    if (current === requestId) showError(error)
  } finally {
    if (current === requestId) loadingHistory.value = false
  }
}
function onScroll() {
  const element = messageList.value
  if (element)
    nearBottom.value = element.scrollHeight - element.scrollTop - element.clientHeight < 100
}
function scrollToBottom(force = false) {
  if (!force && !nearBottom.value) return
  if (scrollFrame) return
  scrollFrame = requestAnimationFrame(() => {
    scrollFrame = 0
    if (messageList.value) messageList.value.scrollTop = messageList.value.scrollHeight
  })
}
async function checkPreview() {
  previewController?.abort()
  if (!previewUrl.value || generating.value) return
  const controller = new AbortController()
  previewController = controller
  const id = app.value?.id
  checkingPreview.value = true
  previewError.value = ''
  const timeout = setTimeout(() => controller.abort(), 10000)
  try {
    // 后端没有生成状态字段，重新进入页面时确认静态文件已存在。
    const response = await fetch(previewUrl.value, {
      // 静态资源公开访问，不向生成站点传递平台登录 Cookie。
      credentials: 'omit',
      signal: controller.signal,
      cache: 'no-store',
    })
    await response.body?.cancel()
    if (id !== app.value?.id || controller !== previewController) return
    previewReady.value =
      response.ok && !response.headers.get('content-type')?.includes('application/json')
    if (previewReady.value) {
      hasGeneratedCode.value = true
      refreshPreview()
    } else if (hasGeneratedCode.value) {
      previewError.value = '网站代码已生成，预览暂不可用，可以重试或部署后访问'
    } else if (response.status !== 404) previewError.value = '暂时无法读取预览，请稍后重试'
  } catch {
    if (id === app.value?.id && controller === previewController)
      previewError.value = '暂时无法连接预览服务，请稍后重试'
  } finally {
    clearTimeout(timeout)
    if (controller === previewController) checkingPreview.value = false
  }
}
function refreshPreview() {
  if (!previewReady.value) return
  disconnectEditor()
  previewError.value = ''
  previewVersion.value = Date.now()
  previewLoading.value = true
  clearTimeout(previewTimer)
  previewTimer = setTimeout(() => {
    previewLoading.value = false
    previewError.value = '预览加载较慢，可以刷新或在新窗口打开'
  }, 20000)
}
function onPreviewLoad(event?: Event) {
  previewLoading.value = false
  clearTimeout(previewTimer)
  if (isOwner.value && event?.currentTarget instanceof HTMLIFrameElement) {
    connectEditor(event.currentTarget)
  }
}
function onPreviewError() {
  disconnectEditor()
  onPreviewLoad()
  previewError.value = '预览加载失败，请刷新后重试'
}
function toggleVisualEditing() {
  toggleEditing()
  if (editing.value) activeTab.value = 'preview'
}
async function loadApp() {
  const current = ++requestId
  disconnectGeneration()
  disconnectEditor()
  downloadController?.abort()
  downloadController = undefined
  downloading.value = false
  rebuilding.value = false
  previewController?.abort()
  previewController = undefined
  clearTimeout(previewTimer)
  app.value = undefined
  messages.value = []
  historyCursor.value = undefined
  loadingHistory.value = false
  input.value = ''
  loadError.value = ''
  generationError.value = ''
  previewError.value = ''
  previewReady.value = false
  hasGeneratedCode.value = false
  hasVueSource.value = false
  previewLoading.value = false
  checkingPreview.value = false
  activeTab.value = 'chat'
  nearBottom.value = true
  cancelAnimationFrame(scrollFrame)
  scrollFrame = 0
  const id = String(route.params.id || '')
  if (!/^[1-9]\d*$/.test(id)) {
    loading.value = false
    loadError.value = '无效的应用 ID'
    return
  }
  loading.value = true
  try {
    const { data } = await appControllerGetAppVoById({ id })
    const result = unwrap(data)
    if (current !== requestId) return
    app.value = result
    hasGeneratedCode.value = !!result.deployKey
    if (canEdit.value) {
      const { history, nextCursor, filesReady, vueSourceReady } = await fetchHistory(id)
      if (current !== requestId) return
      messages.value = history
      historyCursor.value = nextCursor
      hasGeneratedCode.value ||= filesReady
      hasVueSource.value = vueSourceReady
    }
    loading.value = false
    await nextTick()
    if (current !== requestId) return
    scrollToBottom(true)
    const last = messages.value[messages.value.length - 1]
    if (
      isOwner.value &&
      result.initPrompt?.trim() &&
      !messages.value.length &&
      !hasGeneratedCode.value &&
      !hasVueSource.value
    ) {
      void sendMessage(result.initPrompt, true)
    } else if (isOwner.value && last?.role === 'user') {
      void streamGeneration(id, undefined, true)
    } else if (
      messages.value.length >= 2 ||
      hasGeneratedCode.value ||
      hasVueSource.value ||
      !canEdit.value
    ) {
      if (
        isOwner.value &&
        last &&
        (last.status === 'error' ||
          (!hasGeneratedCode.value && isVueBuildFailure(last.content)))
      ) {
        generationError.value = last.content
      }
      void checkPreview()
    }
  } catch (error) {
    if (current === requestId) loadError.value = errorMessage(error)
  } finally {
    if (current === requestId) loading.value = false
  }
}
function disconnectGeneration() {
  generationId++
  generationController?.abort()
  generationController = undefined
  activeGeneration.value = undefined
  stopping.value = false
  generating.value = false
}
async function sendMessage(content?: string, initial = false) {
  const text = (content ?? input.value).trim()
  if (!text || !app.value?.id || !isOwner.value || isBusy.value) return
  const id = app.value.id
  const prompt = content === undefined ? withSelectedElement(text) : text
  input.value = ''
  activeTab.value = 'chat'
  messages.value.push({
    id: `${Date.now()}-${generationId + 1}-user`,
    role: 'user',
    content: text,
    status: 'complete',
  })
  await streamGeneration(id, initial ? undefined : prompt)
}

async function streamGeneration(id: string, text?: string, reconnect = false) {
  const current = ++generationId
  generationController = new AbortController()
  const signal = generationController.signal
  const hadGeneratedCode = hasGeneratedCode.value
  disconnectEditor()
  // 生成过程中静态文件可能尚未写完，收到 done 后才重新挂载预览。
  previewController?.abort()
  previewController = undefined
  previewReady.value = false
  hasGeneratedCode.value = false
  checkingPreview.value = false
  previewLoading.value = false
  previewError.value = ''
  clearTimeout(previewTimer)
  generating.value = true
  generationError.value = ''
  messages.value.push({
    id: `${Date.now()}-${current}-assistant`,
    role: 'assistant',
    content: '',
    status: 'streaming',
  })
  // 使用响应式对象，保证每个 SSE 分片都立即显示。
  const reply = messages.value[messages.value.length - 1]!
  await nextTick()
  if (current !== generationId) return
  scrollToBottom(true)
  try {
    const onChunk = (chunk: string) => {
      if (current !== generationId) return
      reply.content += chunk
      scrollToBottom()
    }
    const onStarted = (turnId: string) => {
      if (current === generationId) activeGeneration.value = turnId
    }
    const outcome = reconnect
      ? await watchAppGeneration(id, signal, onChunk, onStarted)
      : await generateApp(id, text, signal, onChunk, onStarted)
    if (current !== generationId) return
    if (outcome === 'idle') {
      // 任务可能在首次查询历史和重新连接之间结束。
      messages.value = messages.value.filter((item) => item.id !== reply.id)
      const { history, filesReady, vueSourceReady } = await fetchHistory(id)
      if (current !== generationId) return
      const existingIds = new Set(messages.value.map((item) => item.id))
      messages.value.push(...history.filter((item) => !existingIds.has(item.id)))
      hasGeneratedCode.value = filesReady || !!app.value?.deployKey
      hasVueSource.value = vueSourceReady
      const last = history[history.length - 1]
      if (last && (last.status === 'error' || (!filesReady && isVueBuildFailure(last.content)))) {
        generationError.value = last.content
      }
      generating.value = false
      if (messages.value.length >= 2 || hasGeneratedCode.value) void checkPreview()
      return
    }
    const saved = await fetchHistory(id).catch(() => undefined)
    if (current !== generationId) return
    reply.status = 'complete'
    hasGeneratedCode.value = (saved?.filesReady ?? hadGeneratedCode) || !!app.value?.deployKey
    if (saved) hasVueSource.value = saved.vueSourceReady
    generating.value = false
    void checkPreview()
    if (hasGeneratedCode.value && !hadGeneratedCode) {
      activeTab.value = 'preview'
      message.success('网站代码已生成，可以部署了')
    }
  } catch (error) {
    if (current !== generationId) return
    if (error instanceof GenerationStoppedError) {
      reply.status = 'stopped'
      generationError.value = '已停止生成，可以重新发送继续创作。'
    } else {
      reply.status = 'error'
      generationError.value = errorMessage(error)
      showError(error)
    }
    if (app.value?.codeGenType === 'vue_project') {
      const saved = await fetchHistory(id).catch(() => undefined)
      if (current !== generationId) return
      if (saved) hasVueSource.value = saved.vueSourceReady
      hasGeneratedCode.value = (saved?.filesReady ?? hadGeneratedCode) || !!app.value?.deployKey
      generating.value = false
      if (hasGeneratedCode.value) void checkPreview()
    } else if (hadGeneratedCode || app.value?.deployKey) {
      hasGeneratedCode.value = true
      generating.value = false
      void checkPreview()
    }
  } finally {
    if (current === generationId) {
      generating.value = false
      generationController = undefined
      activeGeneration.value = undefined
      scrollToBottom()
    }
  }
}
async function stopGeneration() {
  const id = app.value?.id
  const turnId = activeGeneration.value
  if (!id || !turnId || stopping.value) return
  const current = generationId
  stopping.value = true
  try {
    await stopAppGeneration(id, turnId)
  } catch (error) {
    if (current === generationId) showError(error)
  } finally {
    if (current === generationId) stopping.value = false
  }
}
function retryGeneration() {
  const last = [...messages.value].reverse().find((item) => item.role === 'user')
  if (last) void sendMessage(last.content)
}
async function rebuildPreview() {
  const id = app.value?.id
  if (!id || !canRebuild.value || isBusy.value) return
  const current = requestId
  rebuilding.value = true
  try {
    const { data } = await appControllerRebuildApp({ appId: id }, { timeout: 300000 })
    unwrap(data)
    if (current !== requestId) return
    hasGeneratedCode.value = true
    if (isVueBuildFailure(generationError.value)) generationError.value = ''
    activeTab.value = 'preview'
    message.success('Vue 预览构建成功')
    void checkPreview()
  } catch (error) {
    if (current === requestId) showError(error)
  } finally {
    if (current === requestId) rebuilding.value = false
  }
}
function onInputKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void sendMessage()
  }
}
async function deploy() {
  if (
    isBusy.value ||
    !isOwner.value ||
    !hasGeneratedCode.value ||
    !app.value?.id
  )
    return
  deploying.value = true
  const id = app.value.id
  try {
    // Vue 发布前会重新安装依赖并构建，等待服务端返回发布地址。
    const options = app.value.codeGenType === 'vue_project' ? { timeout: 300000 } : undefined
    const { data } = await appControllerDeployApp({ appId: id }, options)
    const url = unwrap(data)
    if (!httpUrl(url)) throw new Error('部署接口未返回有效的访问地址，请重试')
    if (app.value?.id !== id) return
    app.value = { ...app.value, deployUrl: url }
    deployOpen.value = true
    message.success('应用部署成功')
    const details = await appControllerGetAppVoById({ id })
      .then(({ data }) => unwrap(data))
      .catch(() => null)
    if (details && app.value?.id === id) {
      app.value = { ...app.value, deployKey: details.deployKey, deployedTime: details.deployedTime }
    }
  } catch (error) {
    showError(error)
  } finally {
    deploying.value = false
  }
}
async function downloadCode() {
  const id = app.value?.id
  if (!id || !canDownload.value) return

  const controller = new AbortController()
  downloadController = controller
  downloading.value = true
  try {
    await downloadAppCode(id, controller.signal)
  } catch (error) {
    if (!controller.signal.aborted) showError(error)
  } finally {
    if (downloadController === controller) {
      downloadController = undefined
      downloading.value = false
    }
  }
}
async function copyText(value: string) {
  try {
    await navigator.clipboard.writeText(value)
    message.success('已复制')
  } catch {
    message.warning('复制失败，请手动选择文本复制')
  }
}
watch(selectedElement, (element) => {
  if (element) activeTab.value = 'chat'
})
watch(() => route.params.id, loadApp, { immediate: true })
onBeforeUnmount(() => {
  requestId++
  disconnectGeneration()
  downloadController?.abort()
  previewController?.abort()
  clearTimeout(previewTimer)
  cancelAnimationFrame(scrollFrame)
})
</script>

<template>
  <section class="chat-page" aria-label="应用生成工作台">
    <div v-if="loadError" class="page-error">
      <a-result status="warning" title="无法加载应用" :sub-title="loadError"
        ><template #extra
          ><a-space
            ><a-button type="primary" @click="loadApp">重试</a-button
            ><RouterLink to="/"><a-button>返回首页</a-button></RouterLink></a-space
          ></template
        ></a-result
      >
    </div>
    <div v-else-if="loading" class="page-loading"><a-spin size="large" tip="正在加载应用…" /></div>
    <template v-else-if="app">
      <header class="workspace-header">
        <div class="app-heading">
          <RouterLink to="/" class="back-button" aria-label="返回首页"
            ><AppIcon name="back" :size="19" /></RouterLink
          ><img :src="logo" alt="" width="34" height="34" />
          <div>
            <div class="app-title-row">
              <h1>{{ app.appName || '未命名应用' }}</h1>
              <a-tag v-if="codeGenTypeLabel" class="app-type-tag" :title="codeGenTypeLabel">
                {{ codeGenTypeLabel }}
              </a-tag>
            </div>
            <span>{{
              generating ? 'AI 正在将想法变成现实' : isOwner ? '你的专属创作空间' : '应用预览'
            }}</span>
          </div>
        </div>
        <div class="workspace-actions">
          <a-button class="details-button" aria-label="详情" @click="detailOpen = true"
            ><AppIcon name="info" :size="16" /><span>详情</span></a-button
          ><RouterLink v-if="canEdit" :to="`/app/edit/${app.id}`"
            ><a-button :disabled="generating || rebuilding || deploying">编辑信息</a-button></RouterLink
          ><a
            v-if="deployUrl"
            :href="deployUrl"
            target="_blank"
            rel="noopener noreferrer"
            class="deployed-link"
            >访问网站 <AppIcon name="external" :size="14" /></a
          ><a-button
            v-if="isOwner"
            :loading="downloading"
            :disabled="!canDownload"
            @click="downloadCode"
          >
            <AppIcon v-if="!downloading" name="download" :size="16" />下载代码
          </a-button
          ><a-button
            v-if="canRebuild"
            :loading="rebuilding"
            :disabled="isBusy"
            @click="rebuildPreview"
          >
            重新构建
          </a-button
          ><a-button
            v-if="isOwner"
            type="primary"
            class="deploy-button"
            :loading="deploying"
            :disabled="isBusy || !hasGeneratedCode"
            @click="deploy"
            ><AppIcon v-if="!deploying" name="rocket" :size="17" />{{
              app.deployKey ? '重新部署' : '部署应用'
            }}</a-button
          >
        </div>
      </header>
      <div class="mobile-tabs">
        <button :class="{ active: activeTab === 'chat' }" @click="activeTab = 'chat'">对话</button
        ><button :class="{ active: activeTab === 'preview' }" @click="activeTab = 'preview'">
          网页预览<span v-if="previewReady" class="ready-dot"></span>
        </button>
      </div>
      <div class="workspace-body">
        <section
          class="conversation"
          :class="{ 'mobile-hidden': activeTab !== 'chat' }"
          aria-label="AI 对话"
        >
          <div class="conversation-heading">
            <span><AppIcon name="sparkle" :size="16" /> 和 AI 一起创作</span
            ><span class="live-label"><i></i>{{ generating ? '生成中' : '准备就绪' }}</span>
          </div>
          <div ref="messageList" class="message-list" @scroll="onScroll">
            <div v-if="historyCursor" class="history-pagination">
              <a-button type="link" :loading="loadingHistory" @click="loadMoreHistory">
                加载更多
              </a-button>
            </div>
            <div v-if="!messages.length" class="conversation-welcome">
              <div class="welcome-symbol"><AppIcon name="sparkle" :size="26" /></div>
              <h2>{{ isOwner ? '从你的想法开始' : '探索这个创意' }}</h2>
              <p>
                {{
                  isOwner
                    ? '告诉 AI 你想要什么，或者继续完善这个应用。'
                    : '你可以查看应用详情和生成的网站效果。'
                }}
              </p>
              <blockquote v-if="app.initPrompt">{{ app.initPrompt }}</blockquote>
              <a-button
                v-if="isOwner && app.initPrompt && !hasVueSource && !previewReady && !checkingPreview"
                @click="sendMessage(app.initPrompt, true)"
                >使用初始想法生成</a-button
              >
            </div>
            <article
              v-for="item in messages"
              :key="item.id"
              class="chat-message"
              :class="item.role"
            >
              <div v-if="item.role === 'assistant'" class="assistant-avatar">
                <AppIcon name="sparkle" :size="16" />
              </div>
              <UserAvatar
                v-else
                :src="author?.userAvatar"
                :name="author?.userName || '用户'"
                :size="28"
              />
              <div class="message-body">
                <div class="message-author">
                  {{
                    item.role === 'user' ? (isOwner ? '你' : author?.userName || '用户') : '冰欲 AI'
                  }}
                </div>
                <div class="message-content">
                  <ChatMessageContent
                    v-if="item.role === 'assistant' && item.content"
                    :content="item.content"
                    :code-gen-type="app.codeGenType"
                    :streaming="item.status === 'streaming'"
                  />
                  <template v-else>{{
                    item.content ||
                    (item.status === 'streaming'
                      ? '正在思考你的想法…'
                      : item.status === 'stopped'
                        ? '已停止生成'
                        : '未收到生成内容')
                  }}</template
                  ><span v-if="item.status === 'streaming'" class="typing-cursor"></span>
                </div>
                <div v-if="item.role === 'assistant'" class="message-meta">
                  <span :class="{ 'error-text': item.status === 'error' }">{{
                    item.status === 'streaming'
                      ? '正在生成网站…'
                      : item.status === 'complete'
                        ? '回复完成'
                        : item.status === 'stopped'
                          ? '已停止'
                          : '生成失败'
                  }}</span
                  ><button
                    v-if="item.content && item.status !== 'streaming'"
                    type="button"
                    aria-label="复制 AI 回复"
                    @click="copyText(item.content)"
                  >
                    <AppIcon name="copy" :size="13" />
                  </button>
                </div>
              </div>
            </article>
          </div>
          <div class="conversation-bottom">
            <a-alert
              v-if="generationError"
              class="generation-error"
              :type="generationError.startsWith('已停止') ? 'warning' : 'error'"
              :message="generationError"
              show-icon
              ><template #action
                ><a-button
                  size="small"
                  :disabled="isBusy"
                  @click="retryBuild ? rebuildPreview() : retryGeneration()"
                  >{{ retryBuild ? '重新构建' : '重试' }}</a-button
                ></template
              ></a-alert
            >
            <form v-if="isOwner" class="chat-composer" @submit.prevent="sendMessage()">
              <a-alert
                v-if="selectedElement"
                class="selected-element"
                type="info"
                message="已选中元素"
                closable
                @close="removeSelection"
              >
                <template #description>
                  <code>{{ selectedElement.selector }}</code>
                  <div v-if="selectedElement.text">{{ selectedElement.text }}</div>
                </template>
              </a-alert>
              <a-textarea
                v-model:value="input"
                :disabled="isBusy"
                :rows="3"
                :maxlength="10000"
                :placeholder="
                  selectedElement ? '描述对选中元素的修改…' : '描述更多细节，一步步完善你的应用…'
                "
                aria-label="输入消息"
                @keydown="onInputKeydown"
              />
              <div class="chat-composer-footer">
                <span v-if="generating">正在生成，请稍候…</span>
                <span v-else-if="rebuilding">正在构建预览，请稍候…</span>
                <span v-else-if="editing && !selectedElement">点击预览中的元素进行选择</span>
                <span v-else>Enter 发送 · Shift + Enter 换行</span>
                <a-button
                  v-if="generating"
                  class="stop-button"
                  :disabled="!activeGeneration"
                  :loading="stopping"
                  @click="stopGeneration"
                  ><AppIcon name="stop" :size="14" />停止</a-button
                >
                <a-button
                  v-else
                  type="primary"
                  shape="circle"
                  class="send-button"
                  :disabled="!input.trim() || isBusy"
                  html-type="submit"
                  aria-label="发送消息"
                  ><AppIcon name="arrow" :size="20"
                /></a-button>
              </div>
            </form>
            <div v-else class="readonly-note">
              这是其他创作者的应用，仅创建者可以对话生成和部署。
            </div>
          </div>
        </section>
        <section
          class="preview-panel"
          :class="{ 'mobile-hidden': activeTab !== 'preview' }"
          aria-label="网页预览"
        >
          <div class="preview-toolbar">
            <div class="preview-title">
              <AppIcon name="desktop" :size="17" />网页预览<span
                v-if="previewReady"
                class="preview-status"
                >已就绪</span
              >
              <a-button
                v-if="isOwner"
                size="small"
                class="visual-edit-button"
                :class="{ selected: editing }"
                :aria-pressed="editing"
                :disabled="!editorReady || (isBusy && !editing)"
                :title="editorReady ? undefined : '预览支持可视化编辑时可用'"
                @click="toggleVisualEditing"
              >
                可视化编辑
              </a-button>
            </div>
            <div class="preview-actions">
              <a-button
                type="text"
                :class="{ selected: !mobilePreview }"
                aria-label="桌面预览"
                @click="mobilePreview = false"
                ><AppIcon name="desktop" :size="17" /></a-button
              ><a-button
                type="text"
                :class="{ selected: mobilePreview }"
                aria-label="手机预览"
                @click="mobilePreview = true"
                ><AppIcon name="mobile" :size="17" /></a-button
              ><span class="toolbar-divider"></span
              ><a-button
                type="text"
                :disabled="generating || rebuilding || checkingPreview"
                :loading="checkingPreview"
                aria-label="刷新预览"
                @click="previewReady ? refreshPreview() : checkPreview()"
                ><AppIcon v-if="!checkingPreview" name="reload" :size="16" /></a-button
              ><a
                v-if="previewReady"
                :href="iframeUrl"
                target="_blank"
                rel="noopener noreferrer"
                class="preview-external"
                aria-label="在新窗口打开预览"
                ><AppIcon name="external" :size="16"
              /></a>
            </div>
          </div>
          <a-alert
            v-if="previewError"
            type="warning"
            :message="previewError"
            show-icon
            class="preview-error"
          />
          <div class="preview-stage" :class="{ 'mobile-preview': mobilePreview }">
            <div v-if="previewReady" class="iframe-shell">
              <div v-if="previewLoading" class="iframe-loading"><a-spin tip="正在加载预览…" /></div>
              <iframe
                :key="iframeUrl"
                :src="iframeUrl"
                :title="`${app.appName || '应用'}网站预览`"
                sandbox="allow-scripts allow-forms allow-popups allow-modals allow-downloads"
                referrerpolicy="no-referrer"
                @load="onPreviewLoad"
                @error="onPreviewError"
              ></iframe>
            </div>
            <div v-else class="preview-placeholder">
              <div class="preview-symbol" :class="{ generating }">
                <AppIcon :name="generating ? 'sparkle' : 'code'" :size="38" />
              </div>
              <h2>
                {{
                  generating
                    ? '你的想法，正在发生'
                    : checkingPreview
                      ? '正在检查应用预览'
                      : '让创意，在这里呈现'
                }}
              </h2>
              <p>
                {{
                  generating
                    ? 'AI 正在编写网站，完成后将在这里自动展示'
                    : checkingPreview
                      ? '正在确认网站文件是否已生成'
                      : isOwner
                        ? '在左侧开始对话，生成你的网站应用'
                        : '这个应用还没有可用的网页预览'
                }}
              </p>
              <a-spin v-if="generating || checkingPreview" />
              <div v-else class="preview-steps">
                <span>描述想法</span><i>→</i><span>AI 生成</span><i>→</i><span>一键部署</span>
              </div>
            </div>
          </div>
        </section>
      </div>
      <a-modal v-model:open="detailOpen" title="应用详情" :footer="null" :width="680"
        ><AppDetails :app="app"
      /></a-modal>
      <a-modal v-model:open="deployOpen" title="应用部署成功" :footer="null"
        ><div class="deployment-result">
          <div class="success-symbol"><AppIcon name="check" :size="28" /></div>
          <h2>你的应用，已经上线</h2>
          <p>分享下面的链接，让更多人看到你的创意。</p>
          <a-input :value="deployUrl" readonly aria-label="部署访问地址"
            ><template #addonAfter
              ><button class="copy-link" aria-label="复制部署链接" @click="copyText(deployUrl)">
                <AppIcon name="copy" :size="16" /></button></template></a-input
          ><a-space
            ><a :href="deployUrl" target="_blank" rel="noopener noreferrer"
              ><a-button type="primary"
                >立即访问 <AppIcon name="external" :size="14" /></a-button></a
            ><a-button @click="copyText(deployUrl)">复制链接</a-button></a-space
          >
        </div></a-modal
      >
    </template>
  </section>
</template>

<style scoped>
.chat-page {
  flex: 1;
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  color: #26382e;
  background: #fff;
}
.page-error,
.page-loading {
  flex: 1;
  display: grid;
  place-items: center;
}
.workspace-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  min-height: 77px;
  padding: 14px 26px;
  border-bottom: 1px solid #edf0ed;
}
.app-heading {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.app-heading > div {
  min-width: 0;
}
.app-heading img {
  border-radius: 50%;
  flex-shrink: 0;
}
.back-button {
  display: grid;
  place-items: center;
  width: 28px;
  height: 32px;
  margin-right: 4px;
  color: #89988e;
  flex-shrink: 0;
}
.app-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.app-type-tag {
  flex-shrink: 0;
  max-width: 140px;
  margin-inline-end: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}
.app-heading h1 {
  max-width: 370px;
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.app-heading > div > span {
  display: block;
  font-size: 11px;
  color: #9aa59e;
  margin-top: 4px;
}
.workspace-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.workspace-actions :deep(.ant-btn) {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  font-size: 12px;
  border-radius: 8px;
}
.deploy-button {
  background: #243d30;
  border-color: #243d30;
  box-shadow: none;
}
.deploy-button:disabled {
  background: #f2f5f3;
  border-color: #e6ebe7;
}
.deployed-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: #5f8b74;
}
.workspace-body {
  display: grid;
  grid-template-columns: minmax(320px, 36%) minmax(0, 1fr);
  flex: 1;
  min-height: 0;
}
.conversation {
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-right: 1px solid #e8ede9;
}
.conversation-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 17px 23px;
  font-size: 12px;
  border-bottom: 1px solid #f1f4f1;
  color: #788c7e;
}
.conversation-heading > span:first-child {
  display: inline-flex;
  align-items: center;
  gap: 7px;
}
.live-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 10px;
  color: #9ba89f;
}
.live-label i,
.ready-dot {
  display: inline-block;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #75b996;
}
.message-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-anchor: none;
  padding: 25px 22px;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-color: #dde5df transparent;
}
.history-pagination {
  margin: -12px 0 14px;
  text-align: center;
}
.chat-message {
  display: flex;
  gap: 10px;
  margin-bottom: 28px;
}
.chat-message.user {
  flex-direction: row-reverse;
}
.message-body {
  min-width: 0;
  flex: 1;
}
.user .message-body {
  flex: 0 1 auto;
  max-width: calc(100% - 42px);
}
.message-author {
  color: #7f8e84;
  font-size: 11px;
  margin: 0 0 8px;
}
.user .message-author {
  text-align: right;
}
.message-content {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: 13px;
  line-height: 1.9;
  color: #435349;
}
.user .message-content {
  padding: 12px 16px;
  border-radius: 14px 2px 14px 14px;
  background: #edf5ef;
  color: #3e604b;
}
.assistant-avatar {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  flex-shrink: 0;
  color: #559477;
  background: #e8f5ed;
  border-radius: 50%;
}
.message-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 10px;
  color: #a6b0a9;
  font-size: 10px;
}
.message-meta button {
  display: grid;
  place-items: center;
  border: 0;
  background: transparent;
  color: #9aa99f;
  cursor: pointer;
}
.error-text {
  color: #ce6d60;
}
.typing-cursor {
  display: inline-block;
  width: 6px;
  height: 14px;
  margin-left: 4px;
  vertical-align: middle;
  background: #77a68b;
  animation: blink 1s infinite;
}
.conversation-bottom {
  padding: 0 18px 12px;
}
.chat-composer {
  border: 1px solid #e3eae5;
  border-radius: 15px;
  padding: 15px 15px 12px;
  background: #fafcf9;
}
.chat-composer:focus-within {
  border-color: #9dbda9;
}
.chat-composer :deep(textarea.ant-input) {
  padding: 0;
  border: 0;
  box-shadow: none;
  background: transparent;
  resize: none;
  font-size: 13px;
  line-height: 1.7;
}
.chat-composer :deep(textarea::placeholder) {
  color: #a8b1ab;
}
.chat-composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: 8px;
}
.chat-composer-footer > span {
  color: #a1afa5;
  font-size: 10px;
}
.selected-element {
  margin-bottom: 10px;
  overflow-wrap: anywhere;
}
.selected-element :deep(.ant-alert-description) {
  font-size: 12px;
}
.send-button {
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  background: #31523e;
  border-color: #31523e;
  box-shadow: none;
}
.send-button:disabled {
  background: #e7ede8;
  border-color: #e7ede8;
}
.stop-button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
}
.generation-error {
  margin-bottom: 10px;
  font-size: 12px;
}
.conversation-welcome {
  padding: 25px 8px;
  text-align: center;
  color: #8a9b8f;
}
.welcome-symbol {
  display: inline-grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: 17px;
  background: #f0f7f2;
}
.conversation-welcome h2 {
  font-size: 18px;
  color: #536b5c;
  margin: 18px 0 10px;
}
.conversation-welcome p {
  font-size: 12px;
  line-height: 1.8;
}
.conversation-welcome blockquote {
  text-align: left;
  font-size: 13px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  padding: 14px;
  border-radius: 12px;
  background: #f6f8f5;
  color: #657d6d;
  margin: 20px 0;
  max-height: 230px;
  overflow-y: auto;
}
.readonly-note {
  background: #f6f8f6;
  border-radius: 12px;
  padding: 20px;
  text-align: center;
  color: #8a998f;
  font-size: 12px;
}
.preview-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
  background: #f5f7f5;
  padding: 18px;
}
.preview-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 11px 14px;
  min-height: 53px;
  border: 1px solid #e5ebe6;
  border-radius: 12px 12px 0 0;
  background: #fff;
}
.preview-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  color: #75877a;
  font-size: 12px;
  white-space: nowrap;
}
.preview-status {
  color: #90ab9a;
  background: #eef6f0;
  padding: 2px 6px;
  border-radius: 4px;
  font-size: 10px;
  margin-left: 3px;
}
.visual-edit-button {
  height: 28px;
  padding-inline: 9px;
  font-size: 12px;
}
.visual-edit-button:not(:disabled) {
  color: #536f5d;
  border-color: #dce8df;
}
.visual-edit-button:not(:disabled):hover,
.visual-edit-button.selected {
  color: #31523e;
  border-color: #9dbda9;
  background: #eef6f0;
}
.preview-actions {
  display: flex;
  align-items: center;
  gap: 3px;
  margin-left: auto;
}
.preview-actions :deep(.ant-btn) {
  width: 29px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  color: #9ba99f;
}
.preview-actions :deep(.selected) {
  color: #577c62;
  background: #eef4ee;
}
.toolbar-divider {
  width: 1px;
  height: 17px;
  background: #e7ece8;
  margin: 0 6px;
}
.preview-external {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  color: #8d9f92;
}
.preview-stage {
  display: flex;
  justify-content: center;
  flex: 1;
  min-height: 0;
  overflow: hidden;
  border: 1px solid #e5ebe6;
  border-top: none;
  border-radius: 0 0 12px 12px;
  background: #fff;
}
.preview-placeholder {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 16px;
  padding: 28px;
  text-align: center;
}
.preview-symbol {
  display: grid;
  place-items: center;
  width: 100px;
  height: 100px;
  border: 1px solid #e7eee8;
  border-radius: 30px;
  background: radial-gradient(circle at 30% 10%, #f1f9f0, #f9fbf9);
  color: #9ab6a1;
  box-shadow: 0 10px 35px #71907a09;
}
.preview-symbol.generating {
  animation: pulse 2s ease-in-out infinite;
}
.preview-placeholder h2 {
  margin: 8px 0 0;
  color: #697f6f;
  font-size: 21px;
  font-weight: 500;
  letter-spacing: 1px;
}
.preview-placeholder p {
  margin: 0;
  font-size: 12px;
  color: #a6b1a8;
}
.preview-steps {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 15px;
  color: #a9b8ad;
  font-size: 11px;
}
.preview-steps i {
  color: #cbd6ce;
  font-style: normal;
}
.iframe-shell {
  width: 100%;
  height: 100%;
  position: relative;
  background: #fff;
  transition: max-width 0.2s;
}
.iframe-shell iframe {
  display: block;
  width: 100%;
  height: 100%;
  border: none;
}
.mobile-preview {
  background: #eaf0eb;
  padding: 16px 8px;
}
.mobile-preview .iframe-shell {
  max-width: 390px;
  border: 1px solid #dfe8e1;
  border-radius: 18px;
  overflow: hidden;
}
.iframe-loading {
  position: absolute;
  inset: 0;
  z-index: 1;
  display: grid;
  place-items: center;
  background: #ffffffdf;
}
.preview-error {
  margin: 6px 0;
}
.mobile-tabs {
  display: none;
}
.deployment-result {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 18px;
  padding: 16px 0;
  text-align: center;
}
.success-symbol {
  display: grid;
  place-items: center;
  width: 58px;
  height: 58px;
  border-radius: 50%;
  background: #edf8ef;
  color: #65a77d;
}
.deployment-result h2 {
  margin: 0;
  font-size: 21px;
}
.deployment-result p {
  margin: 0;
  color: #8c8c8c;
}
.copy-link {
  display: grid;
  place-items: center;
  border: none;
  background: transparent;
  color: #5d7b68;
  cursor: pointer;
}
@keyframes blink {
  50% {
    opacity: 0;
  }
}
@keyframes pulse {
  50% {
    transform: scale(1.04);
    opacity: 0.7;
  }
}
@media (max-width: 1100px) {
  .workspace-body {
    grid-template-columns: minmax(310px, 40%) minmax(0, 1fr);
  }
  .workspace-header {
    padding: 12px 18px;
  }
  .app-heading h1 {
    max-width: 240px;
  }
  .workspace-actions {
    gap: 6px;
  }
  .workspace-actions :deep(.ant-btn) {
    padding-inline: 10px;
  }
}
@media (max-width: 768px) {
  .workspace-header {
    gap: 12px;
    flex-wrap: wrap;
    padding: 12px 16px;
  }
  .app-heading {
    flex: 1;
  }
  .app-heading h1 {
    max-width: 250px;
    font-size: 14px;
  }
  .app-heading > div > span {
    font-size: 10px;
  }
  .workspace-actions {
    margin-left: auto;
    max-width: 100%;
    flex-wrap: wrap;
    justify-content: flex-end;
  }
  .workspace-actions :deep(.ant-btn) {
    font-size: 11px;
    padding: 0 8px;
  }
  .details-button span {
    display: none;
  }
  .deployed-link {
    font-size: 11px;
  }
  .mobile-tabs {
    display: flex;
    flex-shrink: 0;
    gap: 25px;
    padding: 0 20px;
    border-bottom: 1px solid #e9eee9;
  }
  .mobile-tabs button {
    border: 0;
    border-bottom: 2px solid transparent;
    background: transparent;
    padding: 12px 4px;
    color: #96a49a;
    font: inherit;
    font-size: 12px;
    cursor: pointer;
  }
  .mobile-tabs button.active {
    border-bottom-color: #6a9b7e;
    color: #4f7c60;
  }
  .ready-dot {
    margin-left: 5px;
  }
  .workspace-body {
    display: flex;
  }
  .conversation,
  .preview-panel {
    flex: 1;
    width: 100%;
  }
  .mobile-hidden {
    display: none;
  }
  .conversation {
    border-right: none;
  }
  .preview-panel {
    padding: 12px;
  }
  .preview-toolbar {
    padding-inline: 10px;
    column-gap: 6px;
  }
  .preview-title {
    gap: 5px;
  }
  .preview-status {
    margin-left: 0;
  }
  .visual-edit-button {
    padding-inline: 7px;
  }
  .preview-actions {
    gap: 2px;
  }
  .toolbar-divider {
    margin-inline: 3px;
  }
  .message-list {
    padding: 20px;
  }
  .preview-placeholder h2 {
    font-size: 18px;
  }
}
@media (max-width: 576px) {
  .app-heading {
    flex-basis: 100%;
  }
  .workspace-actions {
    width: 100%;
  }
}
@media (prefers-reduced-motion: reduce) {
  .typing-cursor,
  .preview-symbol.generating {
    animation: none;
  }
  .iframe-shell {
    transition: none;
  }
}
</style>
