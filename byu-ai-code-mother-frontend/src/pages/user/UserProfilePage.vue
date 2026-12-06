<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { message } from 'ant-design-vue'
import UserAvatar from '@/components/UserAvatar.vue'
import { useLoginUserStore } from '@/stores/loginUser'
import { errorMessage } from '@/utils/error'

const store = useLoginUserStore()
const form = reactive({ userName: '', userProfile: '' })
const avatarInput = ref<HTMLInputElement>()
const avatar = shallowRef<File>()
const preview = ref('')
const saving = ref(false)
const error = ref('')
const displayName = computed(() => form.userName.trim() || store.user?.userAccount || '用户')
const hasChanges = computed(
  () =>
    !!avatar.value ||
    form.userName.trim() !== (store.user?.userName ?? '') ||
    form.userProfile.trim() !== (store.user?.userProfile ?? ''),
)

function clearAvatar() {
  if (preview.value) URL.revokeObjectURL(preview.value)
  preview.value = ''
  avatar.value = undefined
}

function resetForm() {
  form.userName = store.user?.userName ?? ''
  form.userProfile = store.user?.userProfile ?? ''
  error.value = ''
  clearAvatar()
}

function chooseAvatar(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (file.type && !['image/jpeg', 'image/png'].includes(file.type)) {
    error.value = '请选择 JPG 或 PNG 图片'
    return
  }
  if (file.size === 0 || file.size > 2 * 1024 * 1024) {
    error.value = '请选择不超过 2 MB 的头像图片'
    return
  }
  clearAvatar()
  avatar.value = file
  preview.value = URL.createObjectURL(file)
  error.value = ''
}

async function save() {
  if (saving.value || !hasChanges.value) return
  const body = new FormData()
  const name = form.userName.trim()
  const profile = form.userProfile.trim()
  if (name !== (store.user?.userName ?? '')) {
    if (!name) {
      error.value = '请输入昵称'
      return
    }
    body.append('userName', name)
  }
  if (profile !== (store.user?.userProfile ?? '')) body.append('userProfile', profile)
  if (avatar.value) body.append('avatar', avatar.value)

  saving.value = true
  error.value = ''
  try {
    if (await store.updateProfile(body)) {
      resetForm()
      message.success('个人资料已保存')
    }
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    saving.value = false
  }
}

watch(() => store.user?.id, resetForm, { immediate: true })
onBeforeUnmount(clearAvatar)
</script>

<template>
  <section class="profile-page">
    <h1>个人资料</h1>
    <a-card :bordered="false" class="profile-card">
      <form @submit.prevent="save">
        <div class="avatar-section">
          <UserAvatar :src="preview || store.user?.userAvatar" :name="displayName" :size="72" />
          <div class="avatar-settings">
            <div class="avatar-actions">
              <a-button html-type="button" :disabled="saving" @click="avatarInput?.click()">
                更换头像
              </a-button>
              <a-button
                v-if="avatar"
                type="link"
                html-type="button"
                :disabled="saving"
                @click="clearAvatar"
              >取消选择</a-button>
            </div>
            <input
              ref="avatarInput"
              type="file"
              accept="image/jpeg,image/png"
              aria-label="头像图片"
              hidden
              @change="chooseAvatar"
            />
            <div class="field-help">JPG 或 PNG，最大 2 MB</div>
          </div>
        </div>

        <div class="profile-fields">
          <div class="profile-field">
            <label for="profile-account">账号</label>
            <a-input id="profile-account" :value="store.user?.userAccount" readonly />
          </div>
          <div class="profile-field">
            <label for="profile-name">昵称</label>
            <a-input id="profile-name" v-model:value="form.userName" :maxlength="256" :disabled="saving" />
          </div>
          <div class="profile-field">
            <label for="profile-about">个人简介</label>
            <a-textarea
              id="profile-about"
              v-model:value="form.userProfile"
              :rows="4"
              :maxlength="512"
              :disabled="saving"
              show-count
            />
          </div>
        </div>
        <a-alert v-if="error" :message="error" type="error" show-icon class="profile-error" />
        <div class="profile-actions">
          <a-button html-type="button" :disabled="saving || !hasChanges" @click="resetForm">重置</a-button>
          <a-button type="primary" html-type="submit" :loading="saving" :disabled="!hasChanges">
            保存修改
          </a-button>
        </div>
      </form>
    </a-card>
  </section>
</template>

<style scoped>
.profile-page {
  max-width: 680px;
  margin: 0 auto;
}
.profile-page h1 {
  margin-bottom: 20px;
  font-size: 26px;
  font-weight: 600;
}
.profile-card :deep(.ant-card-body) {
  padding: clamp(16px, 4vw, 32px);
}
.avatar-section {
  display: flex;
  align-items: center;
  gap: 18px;
  padding-bottom: 24px;
  border-bottom: 1px solid rgba(0, 0, 0, 0.08);
}
.avatar-settings {
  min-width: 0;
}
.avatar-actions,
.profile-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.field-help {
  margin-top: 6px;
  color: #65776d;
  font-size: 13px;
}
.profile-fields {
  display: grid;
  gap: 18px;
  padding-top: 24px;
}
.profile-field label {
  display: block;
  margin-bottom: 8px;
  font-weight: 500;
}
.profile-field input[readonly] {
  background-color: #f6f8f7;
}
.profile-actions {
  justify-content: flex-end;
  margin-top: 30px;
}
.profile-error {
  margin-top: 24px;
}
</style>
