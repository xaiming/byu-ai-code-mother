<script setup lang="ts">
import { ref, watch } from 'vue'
import { Avatar } from 'ant-design-vue'

const props = withDefaults(defineProps<{ src?: string; name?: string; size?: number }>(), {
  name: '用户',
  size: 32,
})
const emit = defineEmits<{ loadError: [] }>()
const failed = ref(false)
watch(
  () => props.src,
  () => {
    failed.value = false
  },
)
function onError() {
  failed.value = true
  emit('loadError')
}
</script>

<template>
  <img
    v-if="src && !failed"
    :key="src"
    :src="src"
    :alt="`${name}的头像`"
    :width="size"
    :height="size"
    referrerpolicy="no-referrer"
    class="user-avatar"
    @error="onError"
  />
  <Avatar v-else :size="size">{{ name.slice(0, 1) }}</Avatar>
</template>

<style scoped>
.user-avatar {
  display: inline-block;
  flex-shrink: 0;
  border-radius: 50%;
  object-fit: cover;
  vertical-align: middle;
}
</style>
