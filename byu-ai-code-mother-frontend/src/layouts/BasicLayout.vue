<script setup lang="ts">
import { Layout, LayoutHeader, LayoutContent } from 'ant-design-vue'
import { RouterView } from 'vue-router'
import GlobalHeader from '@/components/GlobalHeader.vue'
import GlobalFooter from '@/components/GlobalFooter.vue'
</script>

<template>
  <Layout class="basic-layout">
    <LayoutHeader class="layout-header">
      <GlobalHeader />
    </LayoutHeader>
    <LayoutContent class="layout-content">
      <RouterView />
    </LayoutContent>
    <GlobalFooter />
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

@media (max-width: 576px) {
  .layout-header {
    padding: 0 16px;
  }
  .layout-content {
    padding: 24px 16px;
  }
}
</style>
