<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { message, type FormInstance, type TableProps } from 'ant-design-vue'
import {
  userControllerAddUser,
  userControllerDeleteUser,
  userControllerListUserVoByPage,
  userControllerUpdateUser,
} from '@/api/userController'
import { errorMessage, showError, unwrap } from '@/utils/error'
import { PermissionError } from '@/access/permissionError'
import { useLoginUserStore } from '@/stores/loginUser'
import UserAvatar from '@/components/UserAvatar.vue'

const store = useLoginUserStore()
const loading = ref(false)
const loadError = ref('')
const users = ref<API.UserVO[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const filters = reactive({
  userAccount: '',
  userName: '',
  userRole: undefined as string | undefined,
})
let appliedFilters: Pick<API.UserQueryRequest, 'userAccount' | 'userName' | 'userRole'> = {}
let requestId = 0
const pagination = computed(() => ({
  current: pageNum.value,
  pageSize: pageSize.value,
  total: total.value,
  showSizeChanger: true,
  showTotal: (count: number) => `共 ${count} 位用户`,
}))
const columns = [
  { title: 'ID', dataIndex: 'id', width: 180 },
  { title: '账号', dataIndex: 'userAccount', width: 160, ellipsis: true },
  { title: '用户名', dataIndex: 'userName', width: 140, ellipsis: true },
  { title: '头像', dataIndex: 'userAvatar', width: 90 },
  { title: '简介', dataIndex: 'userProfile', width: 220, ellipsis: true },
  { title: '用户角色', dataIndex: 'userRole', width: 110 },
  { title: '创建时间', dataIndex: 'createTime', width: 180 },
  { title: '更新时间', dataIndex: 'updateTime', width: 180 },
  { title: '操作', key: 'actions', width: 150, fixed: 'right' as const },
]
const roleOptions = [
  { label: '普通用户', value: 'user' },
  { label: '管理员', value: 'admin' },
]

async function loadUsers() {
  const currentRequest = ++requestId
  loading.value = true
  loadError.value = ''
  try {
    const { data } = await userControllerListUserVoByPage({
      ...appliedFilters,
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      sortField: 'createTime',
      sortOrder: 'descend',
    })
    const page = unwrap(data)
    if (currentRequest !== requestId) return
    users.value = page.records || []
    total.value = Number(page.totalRow) || 0
  } catch (error) {
    if (currentRequest !== requestId) return
    if (error instanceof PermissionError && error.handled) return
    loadError.value = errorMessage(error)
    users.value = []
    total.value = 0
  } finally {
    if (currentRequest === requestId) loading.value = false
  }
}
function search() {
  appliedFilters = {
    userAccount: filters.userAccount.trim() || undefined,
    userName: filters.userName.trim() || undefined,
    userRole: filters.userRole,
  }
  pageNum.value = 1
  void loadUsers()
}
function reset() {
  Object.assign(filters, { userAccount: '', userName: '', userRole: undefined })
  search()
}
const changePage: TableProps['onChange'] = (page) => {
  pageNum.value = page.pageSize !== pageSize.value ? 1 : page.current || 1
  pageSize.value = page.pageSize || 10
  void loadUsers()
}

const modalOpen = ref(false)
const saving = ref(false)
const editingId = ref<string>()
const formRef = ref<FormInstance>()
const form = reactive({
  userAccount: '',
  userName: '',
  userAvatar: '',
  userProfile: '',
  userRole: 'user',
})
const avatarPreviewError = ref(false)
watch(
  () => form.userAvatar,
  () => {
    avatarPreviewError.value = false
  },
)
function onAvatarPreviewError() {
  avatarPreviewError.value = true
}
function openEditor(user?: API.UserVO) {
  editingId.value = user?.id
  Object.assign(form, {
    userAccount: user?.userAccount || '',
    userName: user?.userName || '',
    userAvatar: user?.userAvatar || '',
    userProfile: user?.userProfile || '',
    userRole: user?.userRole || 'user',
  })
  formRef.value?.clearValidate()
  modalOpen.value = true
}
async function save() {
  if (saving.value) return
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  saving.value = true
  try {
    if (editingId.value !== undefined) {
      const { data } = await userControllerUpdateUser({
        id: editingId.value,
        userName: form.userName.trim(),
        userAvatar: form.userAvatar.trim(),
        userProfile: form.userProfile,
        userRole: form.userRole,
      })
      if (!unwrap(data)) throw new Error('更新失败')
    } else {
      const { data } = await userControllerAddUser({
        ...form,
        userAccount: form.userAccount.trim(),
        userName: form.userName.trim(),
      })
      unwrap(data)
    }
    message.success(editingId.value !== undefined ? '用户已更新' : '用户已创建')
    modalOpen.value = false
    if (editingId.value === store.user?.id) {
      await store.fetchLoginUser()
      if (!store.isAdmin) {
        window.location.href = '/'
        return
      }
    }
    await loadUsers()
  } catch (error) {
    showError(error)
  } finally {
    saving.value = false
  }
}
const deletingIds = ref<string[]>([])
async function deleteUser(user: API.UserVO) {
  if (user.id === undefined || deletingIds.value.includes(user.id)) return
  const id = user.id
  deletingIds.value.push(id)
  try {
    const { data } = await userControllerDeleteUser({ id })
    if (!unwrap(data)) throw new Error('删除失败')
    message.success('用户已删除')
    if (users.value.length === 1 && pageNum.value > 1) pageNum.value--
    await loadUsers()
  } catch (error) {
    showError(error)
  } finally {
    deletingIds.value = deletingIds.value.filter((value) => value !== id)
  }
}
function formatTime(value?: string) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false })
}
onMounted(loadUsers)
</script>

<template>
  <section class="user-manage-page">
    <div class="page-heading">
      <div>
        <h1>用户管理</h1>
        <p>管理平台账号、用户资料和角色权限</p>
      </div>
      <a-button type="primary" @click="openEditor()">新增用户</a-button>
    </div>
    <a-card :bordered="false">
      <a-form layout="inline" :model="filters" class="search-form" @finish="search">
        <a-form-item label="账号"
          ><a-input v-model:value="filters.userAccount" allow-clear placeholder="搜索账号"
        /></a-form-item>
        <a-form-item label="昵称"
          ><a-input v-model:value="filters.userName" allow-clear placeholder="搜索昵称"
        /></a-form-item>
        <a-form-item label="角色"
          ><a-select
            v-model:value="filters.userRole"
            :options="roleOptions"
            allow-clear
            placeholder="全部角色"
            style="width: 130px"
        /></a-form-item>
        <a-form-item
          ><a-space
            ><a-button type="primary" html-type="submit">搜索</a-button
            ><a-button @click="reset">重置</a-button
            ><a-button :loading="loading" @click="loadUsers">刷新</a-button></a-space
          ></a-form-item
        >
      </a-form>
      <a-alert v-if="loadError" type="error" :message="loadError" show-icon class="load-error">
        <template #action><a-button size="small" @click="loadUsers">重试</a-button></template>
      </a-alert>
      <a-table
        :columns="columns"
        :data-source="users"
        row-key="id"
        :loading="loading"
        :pagination="pagination"
        table-layout="fixed"
        :scroll="{ x: 1410 }"
        @change="changePage"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'userAvatar'">
            <UserAvatar
              :src="record.userAvatar || undefined"
              :size="40"
              :name="record.userName || record.userAccount || '用户'"
            />
          </template>
          <template
            v-else-if="column.dataIndex === 'userAccount' || column.dataIndex === 'userName'"
          >
            {{ record[column.dataIndex] || '—' }}
          </template>
          <template v-else-if="column.dataIndex === 'userRole'"
            ><a-tag :color="record.userRole === 'admin' ? 'blue' : 'default'">{{
              record.userRole === 'admin'
                ? '管理员'
                : record.userRole === 'user'
                  ? '普通用户'
                  : record.userRole || '—'
            }}</a-tag></template
          >
          <template
            v-else-if="column.dataIndex === 'createTime' || column.dataIndex === 'updateTime'"
            >{{ formatTime(record[column.dataIndex]) }}</template
          >
          <template v-else-if="column.dataIndex === 'userProfile'">{{
            record.userProfile || '—'
          }}</template>
          <template v-else-if="column.key === 'actions'">
            <a-space>
              <a-button type="link" size="small" @click="openEditor(record)">编辑</a-button>
              <a-popconfirm
                title="确定删除此用户吗？"
                description="删除后无法在此页面恢复。"
                ok-text="删除"
                cancel-text="取消"
                :disabled="record.id === store.user?.id"
                @confirm="deleteUser(record)"
              >
                <a-button
                  type="link"
                  danger
                  size="small"
                  :disabled="record.id === store.user?.id"
                  :loading="deletingIds.includes(record.id)"
                  >删除</a-button
                >
              </a-popconfirm>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>
    <a-modal
      v-model:open="modalOpen"
      :title="editingId !== undefined ? '编辑用户' : '新增用户'"
      :confirm-loading="saving"
      :closable="!saving"
      :mask-closable="!saving"
      :keyboard="!saving"
      :cancel-button-props="{ disabled: saving }"
      ok-text="保存"
      cancel-text="取消"
      @ok="save"
    >
      <a-alert
        v-if="editingId === undefined"
        type="info"
        message="新用户的初始密码为 12345678，请及时告知用户。"
        show-icon
        style="margin-bottom: 20px"
      />
      <a-form ref="formRef" :model="form" layout="vertical">
        <a-form-item
          label="账号"
          name="userAccount"
          :rules="[
            { required: true, whitespace: true, message: '请输入账号' },
            { min: 4, message: '账号至少 4 位' },
          ]"
          ><a-input
            v-model:value="form.userAccount"
            :disabled="editingId !== undefined"
            placeholder="至少 4 位账号"
        /></a-form-item>
        <a-form-item
          label="昵称"
          name="userName"
          :rules="[{ required: true, whitespace: true, message: '请输入昵称' }]"
          ><a-input v-model:value="form.userName" placeholder="用户昵称"
        /></a-form-item>
        <a-form-item
          label="头像地址"
          name="userAvatar"
          :rules="[{ type: 'url', message: '请输入有效的图片 URL' }]"
        >
          <a-input v-model:value="form.userAvatar" placeholder="https://..." allow-clear />
          <div v-if="form.userAvatar.trim()" class="avatar-preview">
            <UserAvatar
              :src="form.userAvatar.trim()"
              :size="48"
              :name="form.userName || '用户'"
              @load-error="onAvatarPreviewError"
            />
            <span :class="{ 'avatar-error': avatarPreviewError }">{{
              avatarPreviewError ? '图片加载失败，请使用可直接访问的图片链接' : '头像预览'
            }}</span>
          </div>
        </a-form-item>
        <a-form-item label="简介" name="userProfile"
          ><a-textarea v-model:value="form.userProfile" :rows="3" placeholder="用户简介"
        /></a-form-item>
        <a-form-item
          label="角色"
          name="userRole"
          :rules="[{ required: true, message: '请选择角色' }]"
          ><a-select
            v-model:value="form.userRole"
            :options="roleOptions"
            :disabled="editingId !== undefined && editingId === store.user?.id"
        /></a-form-item>
      </a-form>
    </a-modal>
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
}
.page-heading p {
  margin-bottom: 0;
}
.search-form {
  gap: 16px 0;
  margin-bottom: 24px;
}
.user-manage-page :deep(.ant-table-thead > tr > th) {
  white-space: nowrap;
}
.load-error {
  margin-bottom: 16px;
}
.avatar-preview {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
  color: #8c8c8c;
}
.avatar-error {
  color: #ff4d4f;
}
@media (max-width: 576px) {
  .page-heading {
    align-items: flex-start;
  }
  .page-heading h1 {
    font-size: 22px;
  }
  .search-form :deep(.ant-form-item) {
    width: 100%;
    margin-right: 0;
  }
}
</style>
