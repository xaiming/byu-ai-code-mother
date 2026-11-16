<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  appControllerDeleteApp,
  appControllerListGoodAppVoByPage,
  appControllerListMyAppVoByPage,
} from '@/api/appController'
import { useLoginUserStore } from '@/stores/loginUser'
import { USER_PAGE_SIZES } from '@/config/app'
import { errorMessage, showError, unwrap } from '@/utils/error'
import { PermissionError } from '@/access/permissionError'
import AppCard from '@/components/AppCard.vue'
import AppIcon from '@/components/AppIcon.vue'

const props = defineProps<{ mine?: boolean }>()
const emit = defineEmits<{ deleted: [] }>()
const store = useLoginUserStore()
const apps = ref<API.AppVO[]>([])
const loading = ref(false)
const loadError = ref('')
const searchText = ref('')
const appliedName = ref('')
const pageNum = ref(1)
const pageSize = ref(6)
const total = ref(0)
const deletingIds = ref<string[]>([])
const title = computed(() => (props.mine ? '我的应用' : '精选应用'))
let requestId = 0

async function loadApps() {
  const current = ++requestId
  if (!store.user?.id) {
    apps.value = []
    total.value = 0
    loading.value = false
    loadError.value = ''
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    const load = props.mine ? appControllerListMyAppVoByPage : appControllerListGoodAppVoByPage
    const { data } = await load({
      pageNum: pageNum.value,
      pageSize: Math.min(pageSize.value, 20),
      appName: appliedName.value || undefined,
      sortField: 'createTime',
      sortOrder: 'descend',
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
  appliedName.value = searchText.value.trim()
  pageNum.value = 1
  void loadApps()
}
function clearSearch() {
  searchText.value = ''
  search()
}
function changePage(page: number, size: number) {
  pageNum.value = size !== pageSize.value ? 1 : page
  pageSize.value = Math.min(size, 20)
  void loadApps()
}
async function deleteApp(app: API.AppVO) {
  if (!app.id || deletingIds.value.includes(app.id)) return
  const id = app.id
  deletingIds.value.push(id)
  try {
    const { data } = await appControllerDeleteApp({ id })
    if (!unwrap(data)) throw new Error('删除失败，请重试')
    message.success('应用已删除')
    if (apps.value.length === 1 && pageNum.value > 1) pageNum.value--
    await loadApps()
    emit('deleted')
  } catch (error) {
    showError(error)
  } finally {
    deletingIds.value = deletingIds.value.filter((value) => value !== id)
  }
}
watch(
  () => store.user?.id,
  () => {
    pageNum.value = 1
    void loadApps()
  },
  { immediate: true },
)
onBeforeUnmount(() => {
  requestId++
})
defineExpose({ reload: loadApps })
</script>

<template>
  <section class="gallery" :aria-label="title">
    <div class="section-heading">
      <div class="section-title">
        <div class="title-icon"><AppIcon :name="mine ? 'grid' : 'sparkle'" :size="19" /></div>
        <h2>{{ title }}</h2>
        <span v-if="store.user && !loading" class="total">{{ total }}</span>
      </div>
      <a-input-search
        v-if="store.user"
        v-model:value="searchText"
        allow-clear
        :placeholder="`搜索${title}`"
        :aria-label="`搜索${title}名称`"
        class="gallery-search"
        @search="search"
      />
    </div>
    <a-alert v-if="loadError" type="error" :message="loadError" show-icon
      ><template #action
        ><a-button size="small" @click="loadApps">重试</a-button></template
      ></a-alert
    >
    <div v-else-if="!store.user" class="empty-state">
      <AppIcon :name="mine ? 'grid' : 'sparkle'" :size="30" />
      <p>{{ mine ? '让你的第一个创意，在这里变成应用' : '发现更多由 AI 创造的灵感' }}</p>
      <RouterLink :to="{ path: '/user/login', query: { redirect: '/' } }"
        ><a-button>{{ mine ? '登录后开始创作' : '登录查看精选' }}</a-button></RouterLink
      >
    </div>
    <div v-else-if="loading" class="app-grid" aria-label="正在加载应用">
      <div v-for="index in 3" :key="index" class="skeleton-card">
        <a-skeleton-image active /><a-skeleton active :paragraph="{ rows: 1 }" />
      </div>
    </div>
    <div v-else-if="apps.length" class="app-grid">
      <AppCard
        v-for="app in apps"
        :key="app.id"
        :app="app"
        :mine="mine"
        :deleting="!!app.id && deletingIds.includes(app.id)"
        @delete="deleteApp"
      />
    </div>
    <div v-else class="empty-state">
      <AppIcon :name="mine ? 'grid' : 'sparkle'" :size="30" />
      <p>
        {{
          appliedName
            ? '没有找到匹配的应用，试试其他名称吧'
            : mine
              ? '还没有应用，在上方输入你的第一个想法吧'
              : '精选应用即将登场，敬请期待'
        }}
      </p>
      <a-button v-if="appliedName" @click="clearSearch">清除搜索</a-button>
    </div>
    <a-pagination
      v-if="store.user && total > 0"
      class="gallery-pagination"
      :current="pageNum"
      :page-size="pageSize"
      :total="total"
      :page-size-options="USER_PAGE_SIZES.map(String)"
      :show-size-changer="true"
      :show-total="(count: number) => `共 ${count} 个应用`"
      @change="changePage"
    />
  </section>
</template>

<style scoped>
.gallery + .gallery {
  margin-top: 52px;
}
.section-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 25px;
}
.section-title {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.title-icon {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  background: #eff7f3;
  color: #498b70;
  border-radius: 10px;
}
h2 {
  margin: 0;
  font-size: 22px;
  font-weight: 650;
  letter-spacing: -0.5px;
  color: #202d26;
}
.total {
  color: #89978e;
  font-size: 13px;
  margin-left: 3px;
}
.gallery-search {
  max-width: 245px;
}
.gallery-search :deep(.ant-input-affix-wrapper),
.gallery-search :deep(.ant-input-search-button) {
  border-color: #e8ece9;
}
.app-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 28px 24px;
}
.gallery-pagination {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px 0;
  margin-top: 28px;
}
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  min-height: 190px;
  background: #f8faf9;
  border: 1px dashed #e2eae5;
  border-radius: 16px;
  color: #89a294;
  text-align: center;
  padding: 24px;
}
.empty-state p {
  color: #89958e;
  margin: 0;
  font-size: 14px;
}
.skeleton-card :deep(.ant-skeleton-element),
.skeleton-card :deep(.ant-skeleton-image) {
  width: 100%;
  height: auto;
  aspect-ratio: 16 / 9;
  border-radius: 16px;
}
.skeleton-card > .ant-skeleton {
  margin-top: 10px;
}
@media (max-width: 900px) {
  .app-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 576px) {
  .app-grid {
    grid-template-columns: 1fr;
  }
  .section-heading {
    align-items: flex-start;
    flex-direction: column;
    gap: 16px;
  }
  .gallery-search {
    max-width: none;
  }
  h2 {
    font-size: 20px;
  }
  .gallery + .gallery {
    margin-top: 36px;
  }
}
</style>
