<script setup lang="ts">
import { NScrollbar, NText } from 'naive-ui'
import GeneralSettingsCard from '../components/settings/GeneralSettingsCard.vue'
</script>

<template>
  <n-scrollbar class="h-full">
    <main class="mx-auto max-w-3xl space-y-5 p-4 sm:p-6">
      <div>
        <h1 class="text-lg font-semibold m-0">系统设置</h1>
        <n-text depth="3" class="text-xs mt-1 block">管理站点信息、模型凭证与访问安全配置</n-text>
      </div>
      <GeneralSettingsCard />
    </main>
  </n-scrollbar>
</template>
