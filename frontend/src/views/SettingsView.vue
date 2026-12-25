<script setup lang="ts">
import AppHeader from '../components/layout/AppHeader.vue'
import ModelManagerCard from '../components/settings/ModelManagerCard.vue'
import GeneralSettingsCard from '../components/settings/GeneralSettingsCard.vue'
import UploadProgressDock from '../components/upload/UploadProgressDock.vue'
</script>

<template>
  <div class="flex h-full w-full flex-col">
    <AppHeader>
      <span class="text-sm font-medium text-slate-500">系统设置与模型管理</span>
    </AppHeader>

    <div class="min-h-0 flex-1 overflow-y-auto px-4 py-6">
      <div class="mx-auto max-w-4xl space-y-5">
        <ModelManagerCard />
        <GeneralSettingsCard />
      </div>
    </div>

    <UploadProgressDock />
  </div>
</template>
