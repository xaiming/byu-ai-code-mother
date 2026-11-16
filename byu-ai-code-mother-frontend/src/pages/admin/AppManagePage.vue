<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { message, type TableProps } from 'ant-design-vue'
import {
  appControllerDeleteAppByAdmin,
  appControllerGetAppById,
  appControllerListAppByPage,
  appControllerUpdateAppByAdmin,
} from '@/api/appController'
import { CODE_GEN_OPTIONS, FEATURED_PRIORITY } from '@/config/app'
import { errorMessage, showError, unwrap } from '@/utils/error'
import { formatTime } from '@/utils/time'
import { PermissionError } from '@/access/permissionError'
import AppCover from '@/components/AppCover.vue'
import AppDetails from '@/components/AppDetails.vue'

const apps = ref<API.App[]>([])
const loading = ref(false)
const loadError = ref('')
const pageNum = ref(1)
const pageSize = ref(10)
const pageSizeInput = ref(10)
const total = ref(0)
const advanced = ref(false)
const filters = reactive({
  id: '',
  appName: '',
  userId: '',
  cover: '',
  initPrompt: '',
  codeGenType: '',
  deployKey: '',
  priority: undefined as number | undefined,
  isDelete: undefined as number | undefined,
})
let appliedFilters: API.AppQueryRequest = {}
const sort = reactive({ sortField: 'createTime', sortOrder: 'descend' })
let requestId = 0
const pagination = computed(() => ({
  current: pageNum.value,
  pageSize: pageSize.value,
  total: total.value,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100'],
  showTotal: (count: number) => `共 ${count} 个应用`,
}))
const columns = [
  { title: 'ID', dataIndex: 'id', width: 180, sorter: true },
  { title: '应用名称', dataIndex: 'appName', width: 180, ellipsis: true, sorter: true },
  { title: '封面', dataIndex: 'cover', width: 130 },
  { title: '初始提示词', dataIndex: 'initPrompt', width: 220, ellipsis: true },
  { title: '生成类型', dataIndex: 'codeGenType', width: 130 },
  { title: '创建者 ID', dataIndex: 'userId', width: 180 },
  { title: '优先级', dataIndex: 'priority', width: 110, sorter: true },
  { title: '部署标识', dataIndex: 'deployKey', width: 150, ellipsis: true },
  { title: '部署时间', dataIndex: 'deployedTime', width: 180, sorter: true },
  { title: '创建时间', dataIndex: 'createTime', width: 180, sorter: true },
  { title: '更新时间', dataIndex: 'updateTime', width: 180, sorter: true },
  { title: '状态', dataIndex: 'isDelete', width: 90 },
  { title: '操作', key: 'actions', width: 240, fixed: 'right' as const },
]

async function loadApps() {
  const current = ++requestId
  loading.value = true
  loadError.value = ''
  try {
    const { data } = await appControllerListAppByPage({
      ...appliedFilters,
      ...sort,
      pageNum: pageNum.value,
      pageSize: pageSize.value,
    })
    const page = unwrap(data)
    if (current !== requestId) return
    apps.value = page.records || []
    total.value = Number(page.totalRow) || 0
    if (!apps.value.length && total.value && pageNum.value > 1) {
      pageNum.value = Math.max(1, Math.ceil(total.value / pageSize.value))
      void loadApps()
    }
  } catch (error) {
    if (current !== requestId) return
    apps.value = []
    total.value = 0
    if (!(error instanceof PermissionError && error.handled)) loadError.value = errorMessage(error)
  } finally {
    if (current === requestId) loading.value = false
  }
}
function search() {
  if (
    [filters.id, filters.userId].some((value) => value.trim() && !/^[1-9]\d*$/.test(value.trim()))
  ) {
    message.warning('应用 ID 和创建者 ID 必须是正整数')
    return
  }
  if (!Number.isInteger(pageSizeInput.value) || pageSizeInput.value < 1) {
    message.warning('每页数量必须是正整数')
    return
  }
  appliedFilters = Object.fromEntries(
    Object.entries(filters).map(([key, value]) => [
      key,
      typeof value === 'string' ? value.trim() || undefined : value,
    ]),
  )
  pageNum.value = 1
  pageSize.value = pageSizeInput.value
  void loadApps()
}
function reset() {
  Object.assign(filters, {
    id: '',
    appName: '',
    userId: '',
    cover: '',
    initPrompt: '',
    codeGenType: '',
    deployKey: '',
    priority: undefined,
    isDelete: undefined,
  })
  search()
}
const changePage: TableProps['onChange'] = (page, _filters, sorter) => {
  pageNum.value = page.pageSize !== pageSize.value ? 1 : page.current || 1
  pageSize.value = page.pageSize || 10
  pageSizeInput.value = pageSize.value
  const selected = Array.isArray(sorter) ? sorter[0] : sorter
  sort.sortField = selected?.order ? String(selected.field) : 'createTime'
  sort.sortOrder = selected?.order || 'descend'
  void loadApps()
}
const deletingIds = ref<string[]>([])
const featuringIds = ref<string[]>([])
async function deleteApp(app: API.App) {
  if (!app.id || deletingIds.value.includes(app.id)) return
  const id = app.id
  deletingIds.value.push(id)
  try {
    const { data } = await appControllerDeleteAppByAdmin({ id })
    if (!unwrap(data)) throw new Error('删除失败，请重试')
    message.success('应用已删除')
    if (apps.value.length === 1 && pageNum.value > 1) pageNum.value--
    await loadApps()
  } catch (error) {
    showError(error)
  } finally {
    deletingIds.value = deletingIds.value.filter((value) => value !== id)
  }
}
async function featureApp(app: API.App) {
  if (!app.id || featuringIds.value.includes(app.id)) return
  const id = app.id
  featuringIds.value.push(id)
  try {
    const { data } = await appControllerUpdateAppByAdmin({ id, priority: FEATURED_PRIORITY })
    if (!unwrap(data)) throw new Error('设置精选失败，请重试')
    message.success('已设为精选应用')
    await loadApps()
  } catch (error) {
    showError(error)
  } finally {
    featuringIds.value = featuringIds.value.filter((value) => value !== id)
  }
}
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detailApp = ref<API.App>()
let detailRequest = 0
async function openDetail(app: API.App) {
  const current = ++detailRequest
  detailOpen.value = true
  detailError.value = ''
  detailApp.value = undefined
  // 删除记录只在管理员分页接口中返回，详情接口会排除逻辑删除记录。
  if (app.isDelete === 1) {
    detailApp.value = app
    detailLoading.value = false
    return
  }
  if (!app.id) return
  detailLoading.value = true
  try {
    const { data } = await appControllerGetAppById({ id: app.id })
    const result = unwrap(data)
    if (current === detailRequest) detailApp.value = result
  } catch (error) {
    if (current === detailRequest) detailError.value = errorMessage(error)
  } finally {
    if (current === detailRequest) detailLoading.value = false
  }
}
onMounted(loadApps)
onBeforeUnmount(() => {
  requestId++
  detailRequest++
})
</script>

<template>
  <section class="app-manage-page">
    <div class="page-heading">
      <div>
        <h1>应用管理</h1>
        <p>管理平台应用、编辑应用信息和推荐精选作品</p>
      </div>
    </div>
    <a-card :bordered="false">
      <a-form layout="inline" :model="filters" class="search-form" @finish="search">
        <a-form-item label="名称" name="appName"
          ><a-input v-model:value="filters.appName" allow-clear placeholder="搜索应用名称"
        /></a-form-item>
        <a-form-item label="创建者 ID" name="userId"
          ><a-input v-model:value="filters.userId" allow-clear placeholder="创建者 ID"
        /></a-form-item>
        <a-form-item label="生成类型" name="codeGenType"
          ><a-auto-complete
            v-model:value="filters.codeGenType"
            :options="
              CODE_GEN_OPTIONS.map((option) => ({
                value: option.value,
                label: `${option.label} (${option.value})`,
              }))
            "
            allow-clear
            placeholder="全部类型"
            style="width: 150px"
        /></a-form-item>
        <a-form-item
          ><a-space
            ><a-button type="primary" html-type="submit">搜索</a-button
            ><a-button @click="reset">重置</a-button
            ><a-button :loading="loading" @click="loadApps">刷新</a-button
            ><a-button type="link" @click="advanced = !advanced">{{
              advanced ? '收起筛选' : '更多筛选'
            }}</a-button></a-space
          ></a-form-item
        >
        <template v-if="advanced">
          <a-form-item label="应用 ID" name="id"
            ><a-input v-model:value="filters.id" allow-clear placeholder="应用 ID"
          /></a-form-item>
          <a-form-item label="封面地址" name="cover"
            ><a-input v-model:value="filters.cover" allow-clear placeholder="搜索封面地址"
          /></a-form-item>
          <a-form-item label="初始提示词" name="initPrompt"
            ><a-input v-model:value="filters.initPrompt" allow-clear placeholder="搜索初始提示词"
          /></a-form-item>
          <a-form-item label="部署标识" name="deployKey"
            ><a-input v-model:value="filters.deployKey" allow-clear placeholder="deployKey"
          /></a-form-item>
          <a-form-item label="优先级" name="priority"
            ><a-input-number
              v-model:value="filters.priority"
              :precision="0"
              :min="-2147483648"
              :max="2147483647"
              placeholder="全部"
              style="width: 120px"
          /></a-form-item>
          <a-form-item label="删除状态" name="isDelete"
            ><a-select
              v-model:value="filters.isDelete"
              allow-clear
              :options="[
                { label: '正常', value: 0 },
                { label: '已删除', value: 1 },
              ]"
              placeholder="正常"
              style="width: 120px"
          /></a-form-item>
        </template>
        <a-form-item label="每页数量"
          ><a-input-number
            v-model:value="pageSizeInput"
            aria-label="每页数量"
            :min="1"
            :precision="0"
            placeholder="自定义数量"
            style="width: 120px"
        /></a-form-item>
      </a-form>
      <a-alert v-if="loadError" type="error" :message="loadError" show-icon class="load-error"
        ><template #action
          ><a-button size="small" @click="loadApps">重试</a-button></template
        ></a-alert
      >
      <a-table
        :columns="columns"
        :data-source="apps"
        row-key="id"
        :loading="loading"
        :pagination="pagination"
        table-layout="fixed"
        :scroll="{ x: 2250 }"
        @change="changePage"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'cover'"><AppCover :app="record" /></template>
          <template v-else-if="column.dataIndex === 'priority'"
            ><a-tag :color="record.priority === FEATURED_PRIORITY ? 'green' : 'default'">{{
              record.priority === FEATURED_PRIORITY ? '99 · 精选' : (record.priority ?? 0)
            }}</a-tag></template
          >
          <template v-else-if="column.dataIndex === 'isDelete'"
            ><a-tag :color="record.isDelete === 1 ? 'red' : 'default'">{{
              record.isDelete === 1 ? '已删除' : '正常'
            }}</a-tag></template
          >
          <template
            v-else-if="['createTime', 'updateTime', 'deployedTime'].includes(column.dataIndex)"
            >{{ formatTime(record[column.dataIndex]) }}</template
          >
          <template v-else-if="column.key === 'actions'">
            <a-space :size="4"
              ><a-button type="link" size="small" @click="openDetail(record)">详情</a-button
              ><RouterLink
                v-if="record.isDelete !== 1"
                :to="`/app/edit/${record.id}`"
                target="_blank"
                rel="noopener noreferrer"
                class="edit-link"
                >编辑 ↗</RouterLink
              ><a-button
                type="link"
                size="small"
                :disabled="record.priority === FEATURED_PRIORITY || record.isDelete === 1"
                :loading="featuringIds.includes(record.id)"
                @click="featureApp(record)"
                >精选</a-button
              ><a-popconfirm
                title="确定删除此应用吗？"
                description="删除后无法在此页面恢复。"
                ok-text="删除"
                cancel-text="取消"
                :disabled="record.isDelete === 1"
                @confirm="deleteApp(record)"
                ><a-button
                  type="link"
                  danger
                  size="small"
                  :disabled="record.isDelete === 1"
                  :loading="deletingIds.includes(record.id)"
                  >删除</a-button
                ></a-popconfirm
              ></a-space
            >
          </template>
          <template v-else>{{ record[column.dataIndex] || '—' }}</template>
        </template>
      </a-table>
    </a-card>
    <a-modal v-model:open="detailOpen" title="应用详情" :footer="null" :width="680"
      ><a-spin :spinning="detailLoading"
        ><a-alert v-if="detailError" type="error" :message="detailError" show-icon /><AppDetails
          v-else-if="detailApp"
          :app="detailApp" /></a-spin
    ></a-modal>
  </section>
</template>

<style scoped>
.page-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 24px;
}
.page-heading h1 {
  font-size: 26px;
  font-weight: 600;
  margin-bottom: 8px;
}
.page-heading p {
  color: #8c8c8c;
  margin-bottom: 0;
}
.search-form {
  gap: 16px 0;
  margin-bottom: 24px;
}
.app-manage-page :deep(.ant-table-thead > tr > th) {
  white-space: nowrap;
}
.app-manage-page :deep(.app-cover) {
  border-radius: 6px;
}
.app-manage-page :deep(.cover-placeholder) {
  padding: 6px;
}
.app-manage-page :deep(.mini-page > span),
.app-manage-page :deep(.mini-lines) {
  display: none;
}
.load-error {
  margin-bottom: 16px;
}
.edit-link {
  font-size: 14px;
  padding: 0 5px;
  white-space: nowrap;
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
