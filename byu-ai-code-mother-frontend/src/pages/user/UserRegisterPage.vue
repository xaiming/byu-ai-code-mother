<script setup lang="ts">
import { reactive, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { userControllerUserRegister } from '@/api/userController'
import { showError, unwrap } from '@/utils/error'

const router = useRouter()
const route = useRoute()
const loading = ref(false)
const form = reactive({ userAccount: '', userPassword: '', checkPassword: '' })
async function validateConfirmation(_rule: unknown, value: string) {
  if (value !== form.userPassword) throw new Error('两次输入的密码不一致')
}
async function submit() {
  if (loading.value) return
  loading.value = true
  try {
    const { data } = await userControllerUserRegister(form)
    unwrap(data)
    message.success('注册成功，请登录')
    await router.replace({
      path: '/user/login',
      query: { account: form.userAccount, redirect: route.query.redirect },
    })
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
      <h1>创建账号</h1>
      <p class="auth-description">加入冰欲，让灵感成为应用</p>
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
            placeholder="至少 4 位账号"
          />
        </a-form-item>
        <a-form-item
          label="密码"
          name="userPassword"
          :rules="[
            { required: true, whitespace: true, message: '请输入密码' },
            { min: 8, message: '密码至少 8 位' },
          ]"
        >
          <a-input-password
            v-model:value="form.userPassword"
            size="large"
            autocomplete="new-password"
            placeholder="至少 8 位密码"
          />
        </a-form-item>
        <a-form-item
          label="确认密码"
          name="checkPassword"
          :dependencies="['userPassword']"
          :rules="[
            { required: true, message: '请再次输入密码' },
            { validator: validateConfirmation },
          ]"
        >
          <a-input-password
            v-model:value="form.checkPassword"
            size="large"
            autocomplete="new-password"
            placeholder="请再次输入密码"
          />
        </a-form-item>
        <a-button type="primary" html-type="submit" size="large" block :loading="loading"
          >注册</a-button
        >
      </a-form>
      <p class="auth-switch">
        已有账号？
        <RouterLink :to="{ path: '/user/login', query: { redirect: route.query.redirect } }"
          >去登录</RouterLink
        >
      </p>
    </a-card>
  </section>
</template>
