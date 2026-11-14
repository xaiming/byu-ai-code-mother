<script setup lang="ts">
import { LayoutFooter } from 'ant-design-vue'
</script>

<template>
  <LayoutFooter class="global-footer">冰欲 3248166029@qq.com</LayoutFooter>
</template>

<style scoped>
.global-footer {
  position: fixed;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  justify-content: center;
  height: calc(var(--footer-height, 64px) + env(safe-area-inset-bottom, 0px));
  padding: 16px 16px calc(16px + env(safe-area-inset-bottom, 0px));
  color: #666;
  text-align: center;
  background: #fff;
  border-top: 1px solid #f0f0f0;
}
</style>
