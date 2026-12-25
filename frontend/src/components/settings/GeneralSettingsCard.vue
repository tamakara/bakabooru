<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { NButton, NCard, NForm, NFormItem, NInput, NInputNumber, NSpace, useMessage } from 'naive-ui'
import { settingsApi } from '../../api/settings'
import { authApi } from '../../api/auth'
import { useAppConfigStore } from '../../stores/appConfig'
import { extractErrorMessage } from '../../api/client'

const message = useMessage()
const queryClient = useQueryClient()
const appConfig = useAppConfigStore()

const siteTitle = ref('智能数字资产管理系统')
const tagThreshold = ref(0.61)
const hfEndpoint = ref('')

const passwordForm = ref({ password: '', confirm: '' })

const { data } = useQuery({
  queryKey: ['settings'],
  queryFn: settingsApi.get,
})

watch(
  data,
  (val) => {
    if (!val) return
    siteTitle.value = val['app.site-title'] || '智能数字资产管理系统'
    const num = Number(val['analysis.tag-threshold'])
    tagThreshold.value = Number.isFinite(num) ? num : 0.61
    hfEndpoint.value = val['model.hf-endpoint'] || ''
  },
  { immediate: true }
)

const saveSettingsMutation = useMutation({
  mutationFn: () =>
    settingsApi.update({
      'app.site-title': siteTitle.value.trim(),
      'analysis.tag-threshold': String(tagThreshold.value),
      'model.hf-endpoint': hfEndpoint.value.trim(),
    }),
  onSuccess: async (updated) => {
    await queryClient.invalidateQueries({ queryKey: ['settings'] })
    appConfig.setSiteTitle(updated['app.site-title'])
    message.success('设置已保存并即时生效')
  },
  onError: (err) => message.error(extractErrorMessage(err, '保存失败')),
})

const savePasswordMutation = useMutation({
  mutationFn: () => authApi.updatePassword(passwordForm.value.password),
  onSuccess: async () => {
    passwordForm.value = { password: '', confirm: '' }
    await appConfig.refreshStatus()
    message.success('访问密码已更新')
  },
  onError: (err) => message.error(extractErrorMessage(err, '修改密码失败')),
})

function handleUpdatePassword() {
  if (passwordForm.value.password !== passwordForm.value.confirm) {
    message.error('两次输入的密码不一致')
    return
  }
  savePasswordMutation.mutate()
}
</script>

<template>
  <div class="space-y-4">
    <n-card title="基础偏好" size="small">
      <n-form label-placement="top" size="small">
        <div class="grid grid-cols-1 gap-x-5 sm:grid-cols-2">
          <n-form-item label="站点名称（顶部标题）">
            <n-input v-model:value="siteTitle" placeholder="例如：智能数字资产管理系统 或 BaKaBooru" />
          </n-form-item>

          <n-form-item label="自动标签置信度阈值 (0~1)">
            <n-input-number v-model:value="tagThreshold" :min="0" :max="1" :step="0.01" :precision="2" class="w-full" />
          </n-form-item>
        </div>

        <n-form-item label="模型下载镜像源（留空使用 Hugging Face 官方源）">
          <div class="flex w-full flex-col gap-2">
            <n-input v-model:value="hfEndpoint" placeholder="https://hf-mirror.com" clearable />
            <div class="flex gap-2">
              <n-button size="tiny" secondary @click="hfEndpoint = ''">官方源</n-button>
              <n-button size="tiny" secondary @click="hfEndpoint = 'https://hf-mirror.com'">国内镜像 (hf-mirror.com)</n-button>
            </div>
          </div>
        </n-form-item>
      </n-form>

      <template #footer>
        <n-space justify="end">
          <n-button type="primary" size="small" :loading="saveSettingsMutation.isPending.value" @click="saveSettingsMutation.mutate()">
            保存偏好
          </n-button>
        </n-space>
      </template>
    </n-card>

    <n-card title="访问密码" size="small">
      <n-form label-placement="top" size="small">
        <div class="grid grid-cols-1 gap-x-5 sm:grid-cols-2">
          <n-form-item label="新密码（留空则关闭登录校验）">
            <n-input v-model:value="passwordForm.password" type="password" show-password-on="click" placeholder="输入新密码" />
          </n-form-item>
          <n-form-item label="确认新密码">
            <n-input v-model:value="passwordForm.confirm" type="password" show-password-on="click" placeholder="再次输入" @keydown.enter="handleUpdatePassword" />
          </n-form-item>
        </div>
      </n-form>
      <template #footer>
        <n-space justify="end">
          <n-button type="primary" size="small" :loading="savePasswordMutation.isPending.value" @click="handleUpdatePassword">
            更新密码
          </n-button>
        </n-space>
      </template>
    </n-card>
  </div>
</template>
