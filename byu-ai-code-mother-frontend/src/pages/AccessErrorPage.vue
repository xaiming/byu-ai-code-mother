<script setup lang="ts">
import { ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { safeRedirect } from '@/utils/redirect'
const router = useRouter()
const route = useRoute()
const retrying = ref(false)
async function retry() {
  retrying.value = true
  try {
    await router.replace(safeRedirect(route.query.redirect))
  } finally {
    retrying.value = false
  }
}
</script>

<template>
  <a-result
    status="warning"
    title="暂时无法确认登录状态"
    sub-title="网络或服务暂时不可用，请稍后重试。"
  >
    <template #extra
      ><a-space
        ><a-button type="primary" :loading="retrying" @click="retry">重试</a-button
        ><RouterLink to="/">返回首页</RouterLink></a-space
      ></template
    >
  </a-result>
</template>
