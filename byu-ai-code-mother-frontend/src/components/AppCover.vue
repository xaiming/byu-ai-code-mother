<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { httpUrl } from '@/config/app'
import AppIcon from '@/components/AppIcon.vue'
const props = defineProps<{ app: API.AppVO }>()
const failed = ref(false)
const cover = computed(() => httpUrl(props.app.cover))
watch(cover, () => {
  failed.value = false
})
</script>

<template>
  <div class="app-cover">
    <img
      v-if="cover && !failed"
      :src="cover"
      :alt="`${app.appName || '应用'}封面`"
      loading="lazy"
      referrerpolicy="no-referrer"
      @error="failed = true"
    />
    <div v-else class="cover-placeholder" aria-label="暂无应用封面">
      <div class="window-dots"><i></i><i></i><i></i><span></span></div>
      <div class="mini-page">
        <AppIcon name="code" :size="28" /><span>{{ app.appName || '新的创意，即将呈现' }}</span>
        <div class="mini-lines"><i></i><i></i></div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.app-cover {
  aspect-ratio: 16 / 9;
  overflow: hidden;
  background: #eff6f4;
  border: 1px solid #edf0ef;
  border-radius: 16px;
}
.app-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.cover-placeholder {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 14px 18px;
  background: linear-gradient(135deg, #f0f9f5, #f1f5fc);
}
.window-dots {
  display: flex;
  align-items: center;
  gap: 5px;
}
.window-dots i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #c9d9d4;
}
.window-dots span {
  width: 42%;
  height: 6px;
  background: #e0eae6;
  border-radius: 4px;
  margin: 0 auto;
}
.mini-page {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 9px;
  color: #6a8b80;
}
.mini-page > span {
  max-width: 100%;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-weight: 600;
  font-size: 14px;
}
.mini-lines {
  display: grid;
  justify-items: center;
  gap: 6px;
  width: 65%;
}
.mini-lines i {
  width: 100%;
  height: 5px;
  background: #dbe8e3;
  border-radius: 3px;
}
.mini-lines i:last-child {
  width: 70%;
}
</style>
