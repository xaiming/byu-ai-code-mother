<script setup lang="ts">
import { computed, h, onMounted } from 'vue'
import { Button, Menu, message } from 'ant-design-vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { useLoginUserStore } from '@/stores/loginUser'
import { showError } from '@/utils/error'
import { canAccessRoute } from '@/access/routeAccess'
import UserAvatar from '@/components/UserAvatar.vue'
import logo from '@/assets/logo.png'
import { navigationItems, type NavigationItem } from '@/config/menus'

const props = withDefaults(defineProps<{ menuItems?: NavigationItem[] }>(), {
  menuItems: () => navigationItems,
})
const route = useRoute()
const router = useRouter()
const store = useLoginUserStore()
onMounted(() => {
  if (!store.initialized && !store.loadError) void store.fetchLoginUser()
})
const visibleItems = computed(() =>
  props.menuItems.filter((item) => canAccessRoute(store.user, router.resolve(item.path))),
)
async function logout() {
  try {
    await store.logout()
    message.success('已退出登录')
    await router.replace('/user/login')
  } catch (error) {
    showError(error)
  }
}
const items = computed(() =>
  visibleItems.value.map((item) => ({
    key: item.path,
    label: h(RouterLink, { to: item.path }, () => item.label),
  })),
)
const selectedKeys = computed(() => {
  const item = [...visibleItems.value]
    .sort((a, b) => b.path.length - a.path.length)
    .find(
      (item) =>
        route.path === item.path || (item.path !== '/' && route.path.startsWith(`${item.path}/`)),
    )
  return item ? [item.path] : []
})
</script>

<template>
  <div class="global-header">
    <RouterLink to="/" class="brand" title="冰欲 AI 零代码应用生成平台">
      <img :src="logo" class="brand-logo" alt="冰欲 Logo" width="36" height="36" />
      <span class="brand-title">冰欲 AI 零代码应用生成平台</span>
    </RouterLink>
    <nav class="navigation" aria-label="主导航">
      <Menu mode="horizontal" :items="items" :selected-keys="selectedKeys" />
    </nav>
    <div class="user-actions">
      <a-dropdown v-if="store.user" :trigger="['click']">
        <button class="user-profile" type="button" aria-label="用户菜单">
          <UserAvatar
            :src="store.user.userAvatar"
            :name="store.user.userName || store.user.userAccount || '用户'"
          />
          <span class="user-name">{{ store.user.userName || store.user.userAccount }}</span>
        </button>
        <template #overlay>
          <a-menu>
            <a-menu-item key="profile">
              <RouterLink to="/user/profile">个人资料</RouterLink>
            </a-menu-item>
            <a-menu-item key="logout" @click="logout">退出登录</a-menu-item>
          </a-menu>
        </template>
      </a-dropdown>
      <RouterLink v-else :to="{ path: '/user/login', query: { redirect: route.fullPath } }"
        ><Button type="primary">登录</Button></RouterLink
      >
    </div>
  </div>
  <a-alert
    v-if="store.loadError && route.path !== '/access-error'"
    type="warning"
    message="暂时无法确认登录状态，请检查网络后重试"
    show-icon
  >
    <template #action
      ><Button size="small" :loading="store.loading" @click="store.fetchLoginUser"
        >重试</Button
      ></template
    >
  </a-alert>
</template>

<style scoped>
.global-header {
  display: flex;
  align-items: center;
  gap: 24px;
  min-height: 64px;
  max-width: 1440px;
  margin: 0 auto;
}
.brand {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  color: #1f1f1f;
  text-decoration: none;
}
.brand-logo {
  display: block;
  flex-shrink: 0;
  object-fit: cover;
  clip-path: circle(48%);
}
.brand-title {
  overflow: hidden;
  font-size: 18px;
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.navigation {
  flex: 1;
  min-width: 0;
}
.navigation :deep(.ant-menu) {
  line-height: 63px;
  border-bottom: 0;
}
.user-actions {
  flex-shrink: 0;
  margin-left: auto;
}
.user-profile {
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  background: transparent;
  cursor: pointer;
  color: #333;
}
.user-name {
  max-width: 100px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
@media (max-width: 768px) {
  .global-header {
    flex-wrap: wrap;
    gap: 0 16px;
    padding-top: 14px;
  }
  .brand {
    flex: 1;
  }
  .brand-title {
    font-size: 16px;
  }
  .navigation {
    order: 1;
    flex-basis: 100%;
  }
  .navigation :deep(.ant-menu) {
    line-height: 48px;
  }
}
</style>
