<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { NButton, NCard, NForm, NFormItem, NInput, NSpace, NText, useMessage } from 'naive-ui'
import { settingsApi } from '../../api/settings'
import { authApi } from '../../api/auth'
import { useAppConfigStore } from '../../stores/appConfig'
import { extractErrorMessage } from '../../api/client'

const message = useMessage()
const queryClient = useQueryClient()
const appConfig = useAppConfigStore()

const siteTitle = ref('智能数字资产管理系统')
const hfEndpoint = ref('')
const hfToken = ref('')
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
    hfEndpoint.value = val['model.hf-endpoint'] || ''
    hfToken.value = val['model.hf-token'] || ''
  },
  { immediate: true }
)

const saveSettingsMutation = useMutation({
  mutationFn: () =>
    settingsApi.update({
      'app.site-title': siteTitle.value.trim(),
      'model.hf-endpoint': hfEndpoint.value.trim(),
      'model.hf-token': hfToken.value.trim(),
    }),
  onSuccess: async (updated) => {
    await queryClient.invalidateQueries({ queryKey: ['settings'] })
    appConfig.setSiteTitle(updated['app.site-title'])
    message.success('设置已保存')
  },
  onError: (err) => message.error(extractErrorMessage(err, '保存失败')),
})

const savePasswordMutation = useMutation({
  mutationFn: () => authApi.updatePassword(passwordForm.value.password),
  onSuccess: async () => {
    passwordForm.value = { password: '', confirm: '' }
    await appConfig.refreshStatus()
    message.success('密码已更新')
  },
  onError: (err) => message.error(extractErrorMessage(err, '更新密码失败')),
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
    <n-card size="small" title="基础设置">
      <n-form label-placement="top" size="medium">
        <div class="grid grid-cols-1 gap-x-5 sm:grid-cols-2">
          <n-form-item label="站点名称">
            <n-input v-model:value="siteTitle" placeholder="例如：智能数字资产管理系统 或 BaKaBooru" />
          </n-form-item>

          <n-form-item label="Hugging Face Token（受限模型下载需填写）">
            <n-input
              v-model:value="hfToken"
              type="password"
              show-password-on="click"
              placeholder="hf_...（建议使用 Read 只读 Token）"
              clearable
            />
          </n-form-item>
        </div>

        <n-form-item label="模型下载源（留空默认官方 https://huggingface.co）">
          <div class="flex w-full flex-col gap-2">
            <n-input v-model:value="hfEndpoint" placeholder="https://huggingface.co 或 https://hf-mirror.com" clearable />
            <div class="flex flex-wrap items-center justify-between gap-2">
              <n-space size="small">
                <n-button size="tiny" secondary @click="hfEndpoint = ''">官方源</n-button>
                <n-button size="tiny" secondary @click="hfEndpoint = 'https://hf-mirror.com'">国内镜像 (hf-mirror.com)</n-button>
              </n-space>
              <n-text depth="3" class="text-xs">标签模型的置信度阈值请在上方「模型管理」中按模型单独调整</n-text>
            </div>
          </div>
        </n-form-item>
      </n-form>

      <template #footer>
        <n-space justify="end">
          <n-button type="primary" :loading="saveSettingsMutation.isPending.value" @click="saveSettingsMutation.mutate()">
            保存设置
          </n-button>
        </n-space>
      </template>
    </n-card>

    <n-card size="small" title="安全设置">
      <n-form label-placement="top" size="medium">
        <div class="grid grid-cols-1 gap-x-5 sm:grid-cols-2">
          <n-form-item label="新密码（留空则关闭登录校验）">
            <n-input v-model:value="passwordForm.password" type="password" show-password-on="click" placeholder="输入新密码" />
          </n-form-item>
          <n-form-item label="确认密码">
            <n-input v-model:value="passwordForm.confirm" type="password" show-password-on="click" placeholder="再次输入密码" @keyup.enter="handleUpdatePassword" />
          </n-form-item>
        </div>
      </n-form>
      <template #footer>
        <n-space justify="end">
          <n-button type="primary" :loading="savePasswordMutation.isPending.value" @click="handleUpdatePassword">
            更新密码
          </n-button>
        </n-space>
      </template>
    </n-card>
  </div>
</template>
