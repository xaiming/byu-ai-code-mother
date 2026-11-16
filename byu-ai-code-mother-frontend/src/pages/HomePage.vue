<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { appControllerAddApp } from '@/api/appController'
import { useLoginUserStore } from '@/stores/loginUser'
import { showError, unwrap } from '@/utils/error'
import { readSession, writeSession } from '@/utils/session'
import AppIcon from '@/components/AppIcon.vue'
import AppGallery from '@/components/AppGallery.vue'
import logo from '@/assets/logo.png'

const router = useRouter()
const store = useLoginUserStore()
const prompt = ref(readSession('app:create-draft') || '')
const creating = ref(false)
const featuredGallery = ref<InstanceType<typeof AppGallery>>()
const promptInput = ref<{ focus: () => void }>()
const suggestions = [
  {
    label: '个人博客',
    prompt: '帮我创建一个简约的个人博客，包含首页、文章列表和关于我，采用清新的配色和响应式布局。',
  },
  {
    label: '企业官网',
    prompt: '创建一个现代风格的企业官网，包含品牌介绍、服务展示、成功案例和联系我们。',
  },
  {
    label: '灵感作品集',
    prompt: '帮我设计一个有创意的设计师作品集网站，包含个人介绍、作品展示和联系方式。',
  },
  {
    label: '效率小工具',
    prompt: '创建一个好用的番茄钟工具，支持专注倒计时、休息提醒和今日专注统计。',
  },
]
watch(prompt, (value) => writeSession('app:create-draft', value))
function useSuggestion(value: string) {
  prompt.value = value
  promptInput.value?.focus()
}
async function createApp() {
  if (!prompt.value.trim() || creating.value) return
  if (!store.user?.id) {
    await router.push({ path: '/user/login', query: { redirect: '/' } })
    return
  }
  creating.value = true
  try {
    const { data } = await appControllerAddApp({ initPrompt: prompt.value.trim() })
    const id = unwrap(data)
    // 新建标记在对话页发送前移除，刷新页面不会重复发起生成。
    await router.push({ path: `/app/chat/${id}`, query: { generate: '1' } })
    prompt.value = ''
    writeSession('app:create-draft', null)
  } catch (error) {
    showError(error)
  } finally {
    creating.value = false
  }
}
function onPromptKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void createApp()
  }
}
</script>

<template>
  <main class="home-page" aria-label="首页">
    <section class="hero">
      <div class="hero-eyebrow"><span></span> 让每一个想法，都有无限可能</div>
      <h1>
        <span>一句话</span><img :src="logo" alt="" width="62" height="62" /><span>呈所想</span>
      </h1>
      <p class="hero-description">与 AI 对话，轻松创建属于你的应用和网站</p>
      <form class="prompt-composer" @submit.prevent="createApp">
        <a-textarea
          ref="promptInput"
          v-model:value="prompt"
          :disabled="creating"
          aria-label="描述你想创建的应用"
          placeholder="描述你的想法，让 AI 帮你实现。比如：一个记录生活的个人博客…"
          :rows="4"
          :maxlength="10000"
          @keydown="onPromptKeydown"
        />
        <div class="composer-footer">
          <span
            ><AppIcon name="sparkle" :size="16" />
            {{ creating ? '正在创建你的应用…' : '从一个想法，开始你的创作' }}</span
          ><a-button
            class="create-button"
            type="primary"
            html-type="submit"
            shape="circle"
            :loading="creating"
            :disabled="!prompt.trim()"
            aria-label="创建应用"
            ><AppIcon v-if="!creating" name="arrow" :size="23"
          /></a-button>
        </div>
      </form>
      <div class="suggestions">
        <span>试试这些灵感</span
        ><button
          v-for="suggestion in suggestions"
          :key="suggestion.label"
          type="button"
          :disabled="creating"
          @click="useSuggestion(suggestion.prompt)"
        >
          {{ suggestion.label }}<span>↗</span>
        </button>
      </div>
      <p class="input-hint">Enter 发送 · Shift + Enter 换行</p>
    </section>
    <div class="galleries">
      <AppGallery mine @deleted="featuredGallery?.reload()" /><AppGallery ref="featuredGallery" />
    </div>
  </main>
</template>

<style scoped>
.home-page {
  min-height: 100%;
  padding: 0 40px 48px;
  background:
    radial-gradient(ellipse at 16% 25%, #d9f8eb8c, transparent 44%),
    radial-gradient(ellipse at 90% 30%, #d7eef6a6, transparent 48%),
    linear-gradient(180deg, #fafcf9 0%, #eaf8f4 47%, #edf4fc 100%);
}
.hero {
  max-width: 870px;
  margin: 0 auto;
  padding: 67px 0 40px;
  text-align: center;
}
.hero-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 13px;
  color: #608173;
  border: 1px solid #dceae3;
  border-radius: 20px;
  background: #ffffff8c;
  font-size: 12px;
  letter-spacing: 1px;
}
.hero-eyebrow > span {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #55b28c;
}
h1 {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 22px;
  margin: 23px 0 15px;
  color: #182b24;
  font-size: clamp(38px, 4.2vw, 60px);
  font-weight: 750;
  letter-spacing: 3px;
}
h1 img {
  border-radius: 50%;
  object-fit: cover;
}
.hero-description {
  color: #819088;
  font-size: 17px;
  letter-spacing: 2px;
  margin-bottom: 32px;
}
.prompt-composer {
  padding: 20px 22px 16px;
  background: #fff;
  border: 1px solid #e2ece5;
  border-radius: 23px;
  box-shadow: 0 8px 40px #3a73580a;
  text-align: left;
  transition:
    box-shadow 0.2s,
    border-color 0.2s;
}
.prompt-composer:focus-within {
  border-color: #8bc6ab;
  box-shadow: 0 6px 30px #3a735814;
}
.prompt-composer :deep(textarea.ant-input) {
  padding: 0;
  resize: none;
  background: transparent;
  border: none;
  box-shadow: none;
  font-size: 16px;
  line-height: 1.8;
  color: #34483d;
}
.prompt-composer :deep(textarea::placeholder) {
  color: #a5ada9;
}
.composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-top: 15px;
}
.composer-footer > span {
  display: flex;
  align-items: center;
  gap: 7px;
  color: #9aa79f;
  font-size: 12px;
}
.create-button {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  background: #263e33;
  border-color: #263e33;
  box-shadow: none;
}
.create-button:not(:disabled):hover {
  background: #3c644f;
  border-color: #3c644f;
}
.create-button:disabled {
  background: #e6ece8;
  color: #a6b5ac;
  border-color: #e6ece8;
}
.suggestions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 10px;
  margin-top: 22px;
}
.suggestions > span {
  font-size: 12px;
  color: #98a69d;
  margin-right: 3px;
}
.suggestions button {
  display: flex;
  align-items: center;
  gap: 17px;
  padding: 8px 14px;
  border: 1px solid #e0e9e3;
  border-radius: 8px;
  background: #ffffffb5;
  color: #61786b;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: background 0.2s;
}
.suggestions button:hover {
  background: #fff;
  border-color: #94bea7;
}
.suggestions button > span {
  color: #a3b6aa;
}
.input-hint {
  font-size: 11px;
  color: #a5b0aa;
  margin: 15px 0 0;
}
.galleries {
  max-width: 1240px;
  margin: 0 auto;
  padding: 36px;
  background: #fff;
  border: 1px solid #edf1ed;
  border-radius: 25px;
  box-shadow: 0 12px 50px #405b4b04;
}
@media (max-width: 768px) {
  .home-page {
    padding: 0 20px 28px;
  }
  .hero {
    padding-top: 40px;
  }
  .galleries {
    padding: 26px;
  }
  h1 {
    gap: 14px;
  }
  h1 img {
    width: 48px;
    height: 48px;
  }
}
@media (max-width: 576px) {
  .home-page {
    padding: 0 12px 20px;
  }
  .hero {
    padding: 32px 4px;
  }
  h1 {
    font-size: 36px;
    gap: 12px;
    letter-spacing: 1px;
  }
  h1 img {
    width: 42px;
    height: 42px;
  }
  .hero-description {
    font-size: 13px;
    letter-spacing: 1px;
  }
  .hero-eyebrow {
    font-size: 10px;
  }
  .prompt-composer {
    padding: 18px;
    border-radius: 18px;
  }
  .prompt-composer :deep(textarea.ant-input) {
    font-size: 14px;
  }
  .suggestions {
    gap: 8px;
  }
  .suggestions > span {
    width: 100%;
    margin-bottom: 3px;
  }
  .suggestions button {
    padding: 7px 11px;
    gap: 8px;
  }
  .galleries {
    padding: 24px 18px;
    border-radius: 20px;
  }
}
</style>
