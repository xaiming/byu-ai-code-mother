<script setup lang="ts">
import BasicLayout from '@/layouts/BasicLayout.vue'
import zhCN from 'ant-design-vue/es/locale/zh_CN'
</script>

<template>
  <a-config-provider :locale="zhCN"><BasicLayout /></a-config-provider>
</template>

<style>
html,
body,
#app {
  min-width: 320px;
  min-height: 100%;
  margin: 0;
}

body {
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif;
}

.auth-page {
  display: flex;
  justify-content: center;
  padding: 32px 0;
}
.auth-card {
  width: 100%;
  max-width: 420px;
  border-radius: 16px;
}
.auth-card h1 {
  margin-bottom: 8px;
  font-size: 26px;
  font-weight: 600;
}
.auth-description {
  margin-bottom: 28px;
  color: #8c8c8c;
}
.auth-switch {
  margin: 24px 0 0;
  text-align: center;
  color: #666;
}
@media (max-width: 576px) {
  .auth-page {
    padding: 8px 0;
  }
}

*,
*::before,
*::after {
  box-sizing: border-box;
}
</style>
