<script setup lang="ts">
import { computed } from 'vue'
import CodeBlock from '@/components/CodeBlock.vue'
import { parseMessageContent } from '@/utils/messageContent'
const props = defineProps<{ content: string; streaming?: boolean }>()
const parts = computed(() => parseMessageContent(props.content))
</script>

<template>
  <div class="message-parts">
    <template v-for="(part, index) in parts" :key="index"
      ><CodeBlock
        v-if="part.type === 'code'"
        :code="part.content"
        :language="part.language"
        :streaming="streaming && !part.closed"
      />
      <div v-else class="message-text">{{ part.content }}</div></template
    >
  </div>
</template>

<style scoped>
.message-parts {
  min-width: 0;
  max-width: 100%;
  white-space: normal;
}
.message-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
