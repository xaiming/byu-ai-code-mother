<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter, RouterLink } from 'vue-router'
import { message } from 'ant-design-vue'
import { useLoginUserStore } from '@/stores/loginUser'
import { showError } from '@/utils/error'
import { safeRedirect } from '@/utils/redirect'

const route = useRoute()
const router = useRouter()
const store = useLoginUserStore()
const loading = ref(false)
const form = reactive({
  userAccount: typeof route.query.account === 'string' ? route.query.account : '',
  userPassword: '',
})
async function submit() {
  if (loading.value) return
  loading.value = true
  try {
    await store.login(form)
    message.success('登录成功')
    await router.replace(safeRedirect(route.query.redirect))
  } catch (error) {
    showError(error)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <section class="auth-page">
    <a-card class="auth-card">
      <h1>欢迎回来</h1>
      <p class="auth-description">登录冰欲，开启你的创作之旅</p>
      <a-form :model="form" layout="vertical" @finish="submit">
        <a-form-item
          label="账号"
          name="userAccount"
          :rules="[
            { required: true, whitespace: true, message: '请输入账号' },
            { min: 4, message: '账号至少 4 位' },
          ]"
        >
          <a-input
            v-model:value="form.userAccount"
            size="large"
            autocomplete="username"
            placeholder="请输入账号"
          />
        </a-form-item>
        <a-form-item
          label="密码"
          name="userPassword"
          :rules="[
            { required: true, message: '请输入密码' },
            { min: 8, message: '密码至少 8 位' },
          ]"
        >
          <a-input-password
            v-model:value="form.userPassword"
            size="large"
            autocomplete="current-password"
            placeholder="请输入密码"
          />
        </a-form-item>
        <a-button type="primary" html-type="submit" size="large" block :loading="loading"
          >登录</a-button
        >
      </a-form>
      <p class="auth-switch">
        还没有账号？
        <RouterLink :to="{ path: '/user/register', query: { redirect: route.query.redirect } }"
          >立即注册</RouterLink
        >
      </p>
    </a-card>
  </section>
</template>
