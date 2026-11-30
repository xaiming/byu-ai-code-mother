<script setup lang="ts">
withDefaults(defineProps<{ name: string; size?: number }>(), { size: 20 })
const paths: Record<string, string> = {
  arrow: 'M12 19V5m-6 6 6-6 6 6',
  back: 'M19 12H5m6-6-6 6 6 6',
  sparkle: 'm12 3 2.8 6.2L21 12l-6.2 2.8L12 21l-2.8-6.2L3 12l6.2-2.8L12 3Z',
  grid: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
  external: 'M14 3h7v7m0-7L10 14M10 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-5',
  reload: 'M20 7v5h-5M4 17v-5h5M5.6 6a8 8 0 0 1 13.2 1L20 12M4 12l1.2 5a8 8 0 0 0 13.2 1',
  desktop: 'M3 4h18v12H3zM8 21h8m-4-5v5',
  mobile: 'M7 2h10v20H7zM11 18h2',
  info: 'M12 11v6m0-10v.1M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z',
  rocket: 'M14 5c3-3 7-3 7-3s0 4-3 7l-6 6-5-5 7-5ZM7 10H3l-1 5h5m5 0v6l5-1v-5M6 18l-3 3m0-3v3h3',
  stop: 'M6 6h12v12H6z',
  copy: 'M9 9h12v12H9zM15 5V3H3v12h2',
  download: 'M12 3v12m-5-5 5 5 5-5M4 16v5h16v-5',
  check: 'm5 12 4 4L19 6',
  code: 'm8 6-6 6 6 6m8-12 6 6-6 6m-3-15-2 18',
}
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    stroke-width="1.7"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
    class="app-icon"
  >
    <path :d="paths[name] || paths.sparkle" />
  </svg>
</template>

<style scoped>
.app-icon {
  display: inline-block;
  flex-shrink: 0;
  vertical-align: middle;
}
</style>
