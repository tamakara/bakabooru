<script setup lang="ts">
import { NScrollbar } from 'naive-ui'
import GeneralSettingsCard from '../components/settings/GeneralSettingsCard.vue'
</script>

<template>
  <n-scrollbar class="h-full">
    <main class="mx-auto max-w-4xl space-y-4 p-4 sm:p-6">
      <GeneralSettingsCard />
    </main>
  </n-scrollbar>
</template>
