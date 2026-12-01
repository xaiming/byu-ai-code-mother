<script setup lang="ts">
import { formatTime } from '@/utils/time'
import { getCodeGenTypeLabel, httpUrl } from '@/config/app'
defineProps<{ app: API.AppVO & Pick<API.App, 'isDelete'> }>()
</script>

<template>
  <a-descriptions bordered :column="1" size="small">
    <a-descriptions-item label="应用 ID">{{ app.id }}</a-descriptions-item>
    <a-descriptions-item label="应用名称">{{ app.appName || '未命名应用' }}</a-descriptions-item>
    <a-descriptions-item label="创建者">{{
      app.user?.userName || app.userId || '—'
    }}</a-descriptions-item>
    <a-descriptions-item label="生成类型">{{
      getCodeGenTypeLabel(app.codeGenType) || '—'
    }}</a-descriptions-item>
    <a-descriptions-item label="优先级"
      >{{ app.priority ?? 0
      }}<a-tag v-if="app.priority === 99" color="green" style="margin-left: 8px"
        >精选</a-tag
      ></a-descriptions-item
    >
    <a-descriptions-item label="初始提示词"
      ><div class="prompt">{{ app.initPrompt || '—' }}</div></a-descriptions-item
    >
    <a-descriptions-item label="封面地址"
      ><a
        v-if="httpUrl(app.cover)"
        :href="httpUrl(app.cover)"
        target="_blank"
        rel="noopener noreferrer"
        >{{ app.cover }}</a
      ><span v-else>—</span></a-descriptions-item
    >
    <a-descriptions-item label="部署标识">{{ app.deployKey || '尚未部署' }}</a-descriptions-item>
    <a-descriptions-item v-if="httpUrl(app.deployUrl)" label="访问地址"
      ><a :href="httpUrl(app.deployUrl)" target="_blank" rel="noopener noreferrer">{{
        app.deployUrl
      }}</a></a-descriptions-item
    >
    <a-descriptions-item label="部署时间">{{ formatTime(app.deployedTime) }}</a-descriptions-item>
    <a-descriptions-item label="创建时间">{{ formatTime(app.createTime) }}</a-descriptions-item>
    <a-descriptions-item label="编辑时间">{{ formatTime(app.editTime) }}</a-descriptions-item>
    <a-descriptions-item label="更新时间">{{ formatTime(app.updateTime) }}</a-descriptions-item>
    <a-descriptions-item v-if="app.isDelete !== undefined" label="删除状态">{{
      app.isDelete === 1 ? '已删除' : '正常'
    }}</a-descriptions-item>
  </a-descriptions>
</template>

<style scoped>
.prompt {
  white-space: pre-wrap;
  max-height: 240px;
  overflow: auto;
}
:deep(.ant-descriptions-item-label) {
  width: 110px;
}
:deep(.ant-descriptions-item-content) {
  overflow-wrap: anywhere;
}
</style>
