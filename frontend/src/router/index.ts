import { createRouter, createWebHistory } from 'vue-router'
import { useAppConfigStore } from '../stores/appConfig'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/gallery' },
    { path: '/gallery', name: 'gallery', component: () => import('../views/GalleryView.vue') },
    { path: '/settings', name: 'settings', component: () => import('../views/SettingsView.vue') },
    { path: '/login', name: 'login', component: () => import('../views/LoginView.vue') },
  ],
})

let statusChecked = false

router.beforeEach(async (to) => {
  const config = useAppConfigStore()
  if (!statusChecked) {
    statusChecked = true
    await config.refreshStatus()
  }
  const hasToken = !!localStorage.getItem('token')
  const needsAuth = !config.initialized || (config.passwordSet && !hasToken)

  if (to.name !== 'login' && needsAuth) {
    return { name: 'login' }
  }
  if (to.name === 'login' && !needsAuth) {
    return { name: 'gallery' }
  }
  return true
})

window.addEventListener('auth:unauthorized', () => {
  if (router.currentRoute.value.name !== 'login') {
    router.push({ name: 'login' })
  }
})

export default router
