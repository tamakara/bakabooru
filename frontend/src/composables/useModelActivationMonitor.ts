import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { useNotification } from 'naive-ui'
import { modelsApi } from '../api/models'

const STORAGE_KEY = 'bakabooru:pending_model_activations'
const STALE_GRACE_MS = 3000
const MAX_TRACK_AGE_MS = 5 * 60 * 1000

interface PendingEntry {
  name: string
  startedAt: number
}

function loadPending(): Record<string, PendingEntry> {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return {}
    const parsed = JSON.parse(raw) as Record<string, PendingEntry>
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
}

function savePending(map: Record<string, PendingEntry>) {
  try {
    if (Object.keys(map).length === 0) {
      sessionStorage.removeItem(STORAGE_KEY)
    } else {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify(map))
    }
  } catch {
    // ignore storage quota errors
  }
}

const pendingActivations = ref<Record<string, PendingEntry>>(loadPending())

export function trackPendingActivation(modelId: string, modelName: string) {
  pendingActivations.value = {
    ...pendingActivations.value,
    [modelId]: { name: modelName, startedAt: Date.now() },
  }
  savePending(pendingActivations.value)
}

export function clearPendingActivation(modelId: string) {
  if (!(modelId in pendingActivations.value)) return
  const next = { ...pendingActivations.value }
  delete next[modelId]
  pendingActivations.value = next
  savePending(next)
}

/**
 * Global monitor mounted in MainLayout so model activation status survives
 * page refreshes / route navigation and delivers a notification on completion.
 */
export function useModelActivationMonitor() {
  const route = useRoute()
  const notification = useNotification()

  const { data: models } = useQuery({
    queryKey: ['models'],
    queryFn: modelsApi.list,
    enabled: () => route.name !== 'login',
    refetchInterval: (query) => {
      const items = query.state.data ?? []
      const hasPending = Object.keys(pendingActivations.value).length > 0
      const hasServerWork = items.some((m) => m.activating || m.state === 'DOWNLOADING')
      return hasPending || hasServerWork ? 1000 : false
    },
    retry: 0,
  })

  watch(
    () => models.value,
    (list) => {
      if (!list) return
      const now = Date.now()
      const next = { ...pendingActivations.value }
      let changed = false

      // Adopt any server-side activating models (covers F5 refresh and other tabs)
      for (const model of list) {
        if (model.activating && !next[model.id]) {
          next[model.id] = { name: model.name, startedAt: now }
          changed = true
        }
      }

      // Detect activation completion / failure
      for (const [id, entry] of Object.entries(next)) {
        const model = list.find((item) => item.id === id)
        if (!model) {
          if (now - entry.startedAt > MAX_TRACK_AGE_MS) {
            delete next[id]
            changed = true
          }
          continue
        }

        if (model.activating) {
          continue
        }

        const succeeded = model.active && model.loadState === 'LOADED'
        const failed = model.loadState === 'FAILED' || Boolean(model.loadError)

        // Ignore a pre-enable stale poll response within the brief grace window
        if (!succeeded && !failed && now - entry.startedAt < STALE_GRACE_MS) {
          continue
        }

        delete next[id]
        changed = true

        if (succeeded) {
          notification.success({
            title: '模型切换成功',
            content: `已启动并切换为 ${model.name}`,
            duration: 4500,
          })
        } else if (failed) {
          notification.error({
            title: '模型启动失败',
            content: `${model.name}：${model.loadError || '请检查模型文件或推理服务日志'}`,
            duration: 6000,
          })
        }
      }

      if (changed) {
        pendingActivations.value = next
        savePending(next)
      }
    },
    { immediate: true },
  )
}
