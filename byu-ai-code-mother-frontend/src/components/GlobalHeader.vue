<script setup lang="ts">
import { computed, h } from 'vue'
import { Button, Menu } from 'ant-design-vue'
import { RouterLink, useRoute } from 'vue-router'
import logo from '@/assets/logo.png'
import { navigationItems, type NavigationItem } from '@/config/menus'

const props = withDefaults(defineProps<{ menuItems?: NavigationItem[] }>(), {
  menuItems: () => navigationItems,
})
const route = useRoute()
const items = computed(() =>
  props.menuItems.map((item) => ({
    key: item.path,
    label: h(RouterLink, { to: item.path }, () => item.label),
  })),
)
const selectedKeys = computed(() => {
  const item = [...props.menuItems]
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
      <Button type="primary">登录</Button>
    </div>
  </div>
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
