<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { message, type TableProps } from 'ant-design-vue'
import { chatHistoryControllerListHistoryByAdmin } from '@/api/chatHistoryController'
import { PermissionError } from '@/access/permissionError'
import { errorMessage, unwrap } from '@/utils/error'
import { formatTime } from '@/utils/time'

const messageTypes = [
  { label: '用户', value: 'user', color: 'blue' },
  { label: 'AI', value: 'ai', color: 'green' },
  { label: '普通回复', value: 'chat', color: 'cyan' },
  { label: '生成失败', value: 'error', color: 'red' },
]
const records = ref<API.ChatHistoryVO[]>([])
const loading = ref(false)
const loadError = ref('')
const pageNum = ref(1)
const pageSize = ref(10)
const pageSizeInput = ref<number | null>(10)
const total = ref(0)
const filters = reactive({ appId: '', userId: '', messageType: undefined as string | undefined })
let appliedFilters: API.ChatHistoryAdminQueryRequest = {}
let requestId = 0

const pagination = computed(() => ({
  current: pageNum.value,
  pageSize: pageSize.value,
  total: total.value,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100'],
  showTotal: (count: number) => `共 ${count} 条消息`,
}))
const columns = [
  { title: 'ID', dataIndex: 'id', width: 180 },
  { title: '应用 ID', dataIndex: 'appId', width: 180 },
  { title: '用户 ID', dataIndex: 'userId', width: 180 },
  { title: '消息类型', dataIndex: 'messageType', width: 105 },
  { title: '消息内容', dataIndex: 'message', ellipsis: true },
  { title: '创建时间', dataIndex: 'createTime', width: 180 },
  { title: '操作', key: 'actions', width: 90, fixed: 'right' as const },
]
const detailOpen = ref(false)
const detailRecord = ref<API.ChatHistoryVO>()
const detailType = computed(() =>
  messageTypes.find((type) => type.value === detailRecord.value?.messageType),
)

async function loadHistory() {
  const current = ++requestId
  loading.value = true
  loadError.value = ''
  try {
    const { data } = await chatHistoryControllerListHistoryByAdmin({
      ...appliedFilters,
      pageNum: pageNum.value,
      pageSize: pageSize.value,
    })
    const page = unwrap(data)
    if (current !== requestId) return
    records.value = page.records || []
    total.value = Number(page.totalRow) || 0
  } catch (error) {
    if (current !== requestId) return
    records.value = []
    total.value = 0
    if (!(error instanceof PermissionError && error.handled)) loadError.value = errorMessage(error)
  } finally {
    if (current === requestId) loading.value = false
  }
}
function search() {
  const appId = filters.appId.trim()
  const userId = filters.userId.trim()
  if ([appId, userId].some((value) => value && !/^[1-9]\d*$/.test(value))) {
    message.warning('应用 ID 和用户 ID 必须是正整数')
    return
  }
  const size = pageSizeInput.value
  if (size === null || !Number.isInteger(size) || size < 1 || size > 100) {
    message.warning('每页数量必须是 1 到 100 之间的整数')
    return
  }
  appliedFilters = {
    appId: appId || undefined,
    userId: userId || undefined,
    messageType: filters.messageType,
  }
  pageNum.value = 1
  pageSize.value = size
  void loadHistory()
}
function reset() {
  Object.assign(filters, { appId: '', userId: '', messageType: undefined })
  pageSizeInput.value = pageSize.value
  search()
}
const changePage: TableProps['onChange'] = (page) => {
  pageNum.value = page.pageSize !== pageSize.value ? 1 : page.current || 1
  pageSize.value = page.pageSize || 10
  pageSizeInput.value = pageSize.value
  void loadHistory()
}
function openDetail(record: API.ChatHistoryVO) {
  detailRecord.value = record
  detailOpen.value = true
}
onMounted(loadHistory)
onBeforeUnmount(() => {
  requestId++
})
</script>

<template>
  <section class="chat-history-manage-page">
    <div class="page-heading">
      <h1>对话管理</h1>
    </div>
    <a-card :bordered="false">
      <a-form layout="inline" :model="filters" class="search-form" @finish="search">
        <a-form-item label="应用 ID" name="appId">
          <a-input v-model:value="filters.appId" allow-clear placeholder="应用 ID" />
        </a-form-item>
        <a-form-item label="用户 ID" name="userId">
          <a-input v-model:value="filters.userId" allow-clear placeholder="用户 ID" />
        </a-form-item>
        <a-form-item label="消息类型" name="messageType">
          <a-select
            v-model:value="filters.messageType"
            :options="messageTypes"
            allow-clear
            placeholder="全部类型"
            style="width: 120px"
          />
        </a-form-item>
        <a-form-item>
          <a-space>
            <a-button type="primary" html-type="submit">搜索</a-button>
            <a-button @click="reset">重置</a-button>
            <a-button :loading="loading" @click="loadHistory">刷新</a-button>
          </a-space>
        </a-form-item>
        <a-form-item label="每页数量">
          <a-input-number
            v-model:value="pageSizeInput"
            aria-label="每页数量"
            :min="1"
            :max="100"
            :precision="0"
            style="width: 120px"
          />
        </a-form-item>
      </a-form>
      <a-alert v-if="loadError" type="error" :message="loadError" show-icon class="load-error">
        <template #action><a-button size="small" @click="loadHistory">重试</a-button></template>
      </a-alert>
      <a-table
        :columns="columns"
        :data-source="records"
        row-key="id"
        :loading="loading"
        :pagination="pagination"
        table-layout="fixed"
        :scroll="{ x: 1150 }"
        @change="changePage"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'messageType'">
            <a-tag :color="messageTypes.find((type) => type.value === record.messageType)?.color">
              {{
                messageTypes.find((type) => type.value === record.messageType)?.label ||
                record.messageType ||
                '—'
              }}
            </a-tag>
          </template>
          <template v-else-if="column.dataIndex === 'createTime'">
            {{ formatTime(record.createTime) }}
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-button type="link" size="small" @click="openDetail(record)">详情</a-button>
          </template>
          <template v-else>{{ record[column.dataIndex] || '—' }}</template>
        </template>
      </a-table>
    </a-card>
    <a-modal v-model:open="detailOpen" title="对话详情" :footer="null" :width="680">
      <a-descriptions v-if="detailRecord" bordered size="small" :column="1">
        <a-descriptions-item label="ID">{{ detailRecord.id || '—' }}</a-descriptions-item>
        <a-descriptions-item label="应用 ID">{{ detailRecord.appId || '—' }}</a-descriptions-item>
        <a-descriptions-item label="用户 ID">{{ detailRecord.userId || '—' }}</a-descriptions-item>
        <a-descriptions-item label="消息类型">
          <a-tag :color="detailType?.color">{{
            detailType?.label || detailRecord.messageType || '—'
          }}</a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="创建时间">{{
          formatTime(detailRecord.createTime)
        }}</a-descriptions-item>
        <a-descriptions-item label="消息内容">
          <div class="message-detail">{{ detailRecord.message || '—' }}</div>
        </a-descriptions-item>
      </a-descriptions>
    </a-modal>
  </section>
</template>

<style scoped>
.page-heading {
  margin-bottom: 24px;
}
.page-heading h1 {
  font-size: 26px;
  font-weight: 600;
  margin-bottom: 8px;
}
.search-form {
  gap: 16px 0;
  margin-bottom: 24px;
}
.chat-history-manage-page :deep(.ant-table-thead > tr > th) {
  white-space: nowrap;
}
.load-error {
  margin-bottom: 16px;
}
.message-detail {
  max-height: 50vh;
  overflow-y: auto;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
@media (max-width: 576px) {
  .page-heading h1 {
    font-size: 22px;
  }
  .search-form :deep(.ant-form-item) {
    width: 100%;
    margin-right: 0;
  }
}
</style>
