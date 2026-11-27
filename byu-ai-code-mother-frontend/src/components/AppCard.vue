<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import AppCover from '@/components/AppCover.vue'
import AppIcon from '@/components/AppIcon.vue'
import UserAvatar from '@/components/UserAvatar.vue'
import { relativeTime } from '@/utils/time'
import { httpUrl } from '@/config/app'
const props = withDefaults(defineProps<{ app: API.AppVO; mine?: boolean; deleting?: boolean }>(), {
  mine: false,
  deleting: false,
})
const deployedUrl = computed(() => httpUrl(props.app.deployUrl))
defineEmits<{ delete: [app: API.AppVO] }>()
</script>

<template>
  <article class="app-card">
    <div class="cover-preview">
      <RouterLink
        :to="`/app/chat/${app.id}`"
        class="cover-link"
        :aria-label="`查看${app.appName || '应用'}`"
        ><AppCover :app="app"
      /></RouterLink>
      <div class="cover-actions">
        <RouterLink :to="`/app/chat/${app.id}`" class="cover-button conversation-action"
          ><AppIcon name="code" :size="15" />查看对话</RouterLink
        >
        <template v-if="app.deployKey">
          <a
            v-if="deployedUrl"
            :href="deployedUrl"
            target="_blank"
            rel="noopener noreferrer"
            class="cover-button work-action"
            ><AppIcon name="external" :size="15" />查看作品</a
          >
          <button
            v-else
            type="button"
            class="cover-button work-action"
            disabled
            title="部署地址暂不可用"
          >
            <AppIcon name="external" :size="15" />查看作品
          </button>
        </template>
      </div>
    </div>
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
.cover-preview {
  position: relative;
  border-radius: 16px;
  overflow: hidden;
}
.cover-link {
  display: block;
}
.cover-preview :deep(.app-cover) {
  transition: transform 0.2s ease;
}
.cover-preview:hover :deep(.app-cover) {
  transform: scale(1.025);
}
.cover-actions {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 10px;
  padding: 12px;
  background: #edf3ffb8;
  backdrop-filter: blur(2px);
  opacity: 0;
  visibility: hidden;
  pointer-events: none;
  transition:
    opacity 0.2s,
    visibility 0.2s;
}
.cover-preview:hover .cover-actions,
.cover-preview:focus-within .cover-actions {
  opacity: 1;
  visibility: visible;
  pointer-events: auto;
}
.cover-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 36px;
  padding: 8px 13px;
  border: 1px solid #d9e3f7;
  border-radius: 9px;
  font: inherit;
  font-size: 12px;
  line-height: 1.5;
  white-space: nowrap;
  text-decoration: none;
  box-shadow: 0 3px 10px #7c96c41a;
}
.conversation-action {
  color: #5674ad;
  background: #fff;
}
.conversation-action:hover {
  color: #405f9e;
  border-color: #9db7e8;
  background: #f6f9ff;
}
.work-action {
  color: #fff;
  border-color: #7895d0;
  background: #7895d0;
}
.work-action:hover {
  color: #fff;
  border-color: #6484c4;
  background: #6484c4;
}
.cover-button:focus-visible {
  outline: 2px solid #7c9cdd;
  outline-offset: 3px;
}
.work-action:disabled {
  color: #8794af;
  border-color: #dce3f0;
  background: #e7edf8;
  cursor: not-allowed;
}
@media (hover: none) {
  .cover-actions {
    position: absolute;
    top: auto;
    opacity: 1;
    visibility: visible;
    pointer-events: auto;
    background: #edf3fff0;
    backdrop-filter: none;
  }
}
@media (prefers-reduced-motion: reduce) {
  .cover-actions,
  .cover-preview :deep(.app-cover) {
    transition: none;
  }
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
