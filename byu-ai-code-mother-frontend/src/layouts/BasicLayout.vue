<script setup lang="ts">
import { Layout, LayoutHeader, LayoutContent } from 'ant-design-vue'
import { computed } from 'vue'
import { RouterView, useRoute } from 'vue-router'
import GlobalHeader from '@/components/GlobalHeader.vue'
import GlobalFooter from '@/components/GlobalFooter.vue'
const route = useRoute()
const wide = computed(() => route.path === '/' || route.meta.workspace)
</script>

<template>
  <Layout
    class="basic-layout"
    :class="{ 'workspace-layout': route.meta.workspace, 'home-layout': route.path === '/' }"
  >
    <LayoutHeader class="layout-header">
      <GlobalHeader />
    </LayoutHeader>
    <LayoutContent class="layout-content" :class="{ 'wide-content': wide }">
      <RouterView />
    </LayoutContent>
    <GlobalFooter v-if="!route.meta.workspace" />
  </Layout>
</template>

<style scoped>
.basic-layout {
  --footer-height: 64px;
  min-height: 100vh;
  min-height: 100dvh;
  padding-bottom: calc(var(--footer-height) + env(safe-area-inset-bottom, 0px));
}

.layout-header {
  height: auto;
  padding: 0 32px;
  line-height: normal;
  background: #fff;
  border-bottom: 1px solid #f0f0f0;
}

.layout-content {
  width: 100%;
  max-width: 1200px;
  margin: 0 auto;
  padding: 32px;
  overflow-wrap: anywhere;
}

.wide-content {
  max-width: none;
  padding: 0;
}
.workspace-layout {
  height: 100dvh;
  min-height: 0;
  padding-bottom: 0;
}
.workspace-layout .layout-content {
  display: flex;
  flex-direction: column;
  min-height: 0;
}
.home-layout {
  padding-bottom: 0;
}
.home-layout :deep(.global-footer) {
  position: static;
}

@media (max-width: 576px) {
  .layout-header {
    padding: 0 16px;
  }
  .layout-content {
    padding: 24px 16px;
  }
  .wide-content {
    padding: 0;
  }
}
</style>
