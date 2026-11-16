<script setup lang="ts">
import { RouterLink } from 'vue-router'
import AppCover from '@/components/AppCover.vue'
import UserAvatar from '@/components/UserAvatar.vue'
import { relativeTime } from '@/utils/time'
withDefaults(defineProps<{ app: API.AppVO; mine?: boolean; deleting?: boolean }>(), {
  mine: false,
  deleting: false,
})
defineEmits<{ delete: [app: API.AppVO] }>()
</script>

<template>
  <article class="app-card">
    <RouterLink
      :to="`/app/chat/${app.id}`"
      class="cover-link"
      :aria-label="`查看${app.appName || '应用'}`"
      ><AppCover :app="app" /><span class="cover-action">{{
        mine ? '继续创作 ↗' : '查看应用 ↗'
      }}</span></RouterLink
    >
    <div class="card-details">
      <UserAvatar
        v-if="!mine"
        :src="app.user?.userAvatar"
        :name="app.user?.userName || '创作者'"
        :size="34"
      />
      <div class="card-copy">
        <RouterLink :to="`/app/chat/${app.id}`" class="app-name">{{
          app.appName || '未命名应用'
        }}</RouterLink>
        <p v-if="mine">创建于 {{ relativeTime(app.createTime) }}</p>
        <p v-else>{{ app.user?.userName || '创作者' }}</p>
      </div>
      <a-tag v-if="!mine" class="type-tag">{{
        app.codeGenType === 'html' ? '网页' : '网站'
      }}</a-tag>
    </div>
    <div v-if="mine" class="card-actions">
      <RouterLink :to="`/app/edit/${app.id}`">编辑信息</RouterLink
      ><a-popconfirm
        title="确定删除这个应用吗？"
        ok-text="删除"
        cancel-text="取消"
        @confirm="$emit('delete', app)"
        ><a-button type="text" danger size="small" :loading="deleting">删除</a-button></a-popconfirm
      ><a-tag v-if="app.deployKey" color="green">已部署</a-tag>
    </div>
  </article>
</template>

<style scoped>
.app-card {
  min-width: 0;
}
.cover-link {
  display: block;
  position: relative;
  border-radius: 16px;
  overflow: hidden;
}
.cover-link :deep(.app-cover) {
  transition: transform 0.2s ease;
}
.cover-link:hover :deep(.app-cover) {
  transform: scale(1.025);
}
.cover-action {
  position: absolute;
  right: 12px;
  bottom: 12px;
  padding: 7px 12px;
  background: #fff;
  color: #263b32;
  border-radius: 9px;
  font-size: 12px;
  box-shadow: 0 2px 8px #152a1f12;
  opacity: 0;
  transition: opacity 0.2s;
}
.cover-link:hover .cover-action,
.cover-link:focus-visible .cover-action {
  opacity: 1;
}
.card-details {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 15px 2px 0;
}
.card-copy {
  flex: 1;
  min-width: 0;
}
.app-name {
  display: block;
  color: #202b27;
  font-size: 16px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.app-name:hover {
  color: #167d60;
}
.card-copy p {
  color: #8b9390;
  margin: 5px 0 0;
  font-size: 12px;
}
.type-tag {
  border: none;
  background: #edf6f2;
  color: #4a7c68;
  margin: 0;
}
.card-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 9px;
  font-size: 12px;
}
.card-actions > a {
  color: #698377;
}
.card-actions :deep(.ant-tag) {
  margin-left: auto;
  margin-right: 0;
}
</style>
