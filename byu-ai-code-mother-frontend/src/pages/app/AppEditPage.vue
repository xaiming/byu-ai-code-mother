<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { message, type FormInstance } from 'ant-design-vue'
import {
  appControllerGetAppById,
  appControllerGetAppVoById,
  appControllerUpdateApp,
  appControllerUpdateAppByAdmin,
} from '@/api/appController'
import { useLoginUserStore } from '@/stores/loginUser'
import { errorMessage, showError, unwrap } from '@/utils/error'
import { formatTime } from '@/utils/time'
import AppCover from '@/components/AppCover.vue'
import AppIcon from '@/components/AppIcon.vue'

const route = useRoute()
const router = useRouter()
const store = useLoginUserStore()
const app = ref<API.AppVO>()
const loading = ref(false)
const loadError = ref('')
const saving = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ appName: '', cover: '', priority: 0 })
const canEdit = computed(
  () => !!app.value && (store.isAdmin || (!!store.user?.id && app.value.userId === store.user.id)),
)
const previewApp = computed(() => ({
  ...app.value,
  appName: form.appName,
  cover: store.isAdmin ? form.cover : app.value?.cover,
}))
let requestId = 0
async function loadApp() {
  const current = ++requestId
  app.value = undefined
  loadError.value = ''
  const id = String(route.params.id || '')
  if (!/^[1-9]\d*$/.test(id)) {
    loadError.value = '无效的应用 ID'
    return
  }
  loading.value = true
  try {
    const { data } = await (store.isAdmin
      ? appControllerGetAppById({ id })
      : appControllerGetAppVoById({ id }))
    const result = unwrap(data)
    if (current !== requestId) return
    app.value = result
    if (!canEdit.value) {
      await router.replace('/403')
      return
    }
    Object.assign(form, {
      appName: result.appName || '',
      cover: result.cover || '',
      priority: result.priority ?? 0,
    })
    formRef.value?.clearValidate()
  } catch (error) {
    if (current === requestId) loadError.value = errorMessage(error)
  } finally {
    if (current === requestId) loading.value = false
  }
}
async function save() {
  if (saving.value || !canEdit.value || !app.value?.id) return
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  const id = app.value.id
  saving.value = true
  try {
    const { data } = await (store.isAdmin
      ? appControllerUpdateAppByAdmin({
          id,
          appName: form.appName.trim(),
          cover: form.cover.trim(),
          priority: form.priority,
        })
      : appControllerUpdateApp({ id, appName: form.appName.trim() }))
    if (!unwrap(data)) throw new Error('保存失败，请重试')
    message.success('应用信息已保存')
    if (id === route.params.id) await loadApp()
  } catch (error) {
    showError(error)
  } finally {
    saving.value = false
  }
}
watch(() => route.params.id, loadApp, { immediate: true })
onBeforeUnmount(() => {
  requestId++
})
</script>

<template>
  <section class="app-edit-page">
    <div class="page-heading">
      <div>
        <h1>编辑应用信息</h1>
        <p>{{ store.isAdmin ? '更新应用名称、封面和推荐优先级' : '为你的创意起一个好名字' }}</p>
      </div>
      <RouterLink :to="store.isAdmin ? '/admin/appManage' : '/'"
        ><a-button
          ><AppIcon name="back" :size="15" /> 返回{{
            store.isAdmin ? '应用管理' : '首页'
          }}</a-button
        ></RouterLink
      >
    </div>
    <a-alert v-if="loadError" type="error" :message="loadError" show-icon
      ><template #action><a-button size="small" @click="loadApp">重试</a-button></template></a-alert
    >
    <a-spin :spinning="loading">
      <div v-if="app && canEdit && !loading" class="edit-grid">
        <a-card :bordered="false">
          <a-form ref="formRef" :model="form" layout="vertical" @finish="save">
            <a-form-item
              label="应用名称"
              name="appName"
              :rules="[
                { required: true, whitespace: true, message: '请输入应用名称' },
                { max: 256, message: '应用名称最多 256 个字符' },
              ]"
              ><a-input
                v-model:value="form.appName"
                :maxlength="256"
                show-count
                placeholder="请输入应用名称"
                :disabled="saving"
            /></a-form-item>
            <template v-if="store.isAdmin">
              <a-form-item
                label="应用封面地址"
                name="cover"
                :rules="[
                  { type: 'url', message: '请输入有效的图片 URL' },
                  { pattern: /^https?:\/\//i, message: '封面地址需以 http:// 或 https:// 开头' },
                  { max: 512, message: '封面地址最多 512 个字符' },
                ]"
                ><a-input
                  v-model:value="form.cover"
                  :maxlength="512"
                  allow-clear
                  placeholder="https://example.com/cover.png"
                  :disabled="saving"
                /><template #extra>留空可移除封面，右侧可预览当前图片。</template></a-form-item
              >
              <a-form-item
                label="优先级"
                name="priority"
                :rules="[{ required: true, type: 'integer', message: '请输入整数优先级' }]"
                ><a-input-number
                  v-model:value="form.priority"
                  :precision="0"
                  :min="-2147483648"
                  :max="2147483647"
                  :disabled="saving"
                  style="width: 100%"
                /><template #extra
                  >优先级为 99 时，应用会展示在首页精选列表中。</template
                ></a-form-item
              >
            </template>
            <a-space
              ><a-button type="primary" html-type="submit" :loading="saving">保存修改</a-button
              ><a-button :disabled="saving" @click="loadApp">重置</a-button
              ><RouterLink :to="`/app/chat/${app.id}`"
                ><a-button :disabled="saving">查看应用</a-button></RouterLink
              ></a-space
            >
          </a-form>
        </a-card>
        <a-card :bordered="false" class="preview-card"
          ><AppCover :app="previewApp" />
          <h2>{{ form.appName.trim() || '未命名应用' }}</h2>
          <a-descriptions :column="1" size="small"
            ><a-descriptions-item label="应用 ID">{{ app.id }}</a-descriptions-item
            ><a-descriptions-item label="创建者 ID">{{ app.userId }}</a-descriptions-item
            ><a-descriptions-item label="创建时间">{{
              formatTime(app.createTime)
            }}</a-descriptions-item></a-descriptions
          ></a-card
        >
      </div>
      <div v-else-if="loading" class="loading-space"></div>
    </a-spin>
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
.page-heading :deep(.ant-btn) {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.edit-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
  gap: 24px;
  align-items: start;
}
.preview-card h2 {
  font-size: 20px;
  margin: 20px 0 16px;
  overflow-wrap: anywhere;
}
.loading-space {
  min-height: 300px;
}
@media (max-width: 768px) {
  .edit-grid {
    grid-template-columns: 1fr;
  }
  .page-heading {
    align-items: flex-start;
  }
  .page-heading h1 {
    font-size: 22px;
  }
}
</style>
