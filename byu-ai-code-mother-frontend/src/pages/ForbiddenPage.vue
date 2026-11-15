<template>
  <a-result status="403" title="403" sub-title="你没有权限访问此页面">
    <template #extra
      ><RouterLink to="/"><a-button type="primary">返回首页</a-button></RouterLink></template
    >
  </a-result>
</template>
