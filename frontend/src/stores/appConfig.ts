import { defineStore } from 'pinia'
import { ref } from 'vue'
import { authApi } from '../api/auth'

export const useAppConfigStore = defineStore('appConfig', () => {
  const siteTitle = ref('智能数字资产管理系统')
  const backendReachable = ref(false)
  const initialized = ref(true)
  const passwordSet = ref(false)
  const systemReady = ref(false)

  async function refreshStatus() {
    try {
      const status = await authApi.status()
      backendReachable.value = true
      initialized.value = status.initialized
      passwordSet.value = status.passwordSet
      systemReady.value = Boolean(status.systemReady)
      if (status.siteTitle) {
        siteTitle.value = status.siteTitle
        document.title = status.siteTitle
      }
      return status
    } catch {
      backendReachable.value = false
      return null
    }
  }

  function setSiteTitle(title: string) {
    siteTitle.value = title
    document.title = title
  }

  function setSystemReady(ready: boolean) {
    systemReady.value = ready
  }

  return {
    siteTitle,
    backendReachable,
    initialized,
    passwordSet,
    systemReady,
    refreshStatus,
    setSiteTitle,
    setSystemReady,
  }
})
