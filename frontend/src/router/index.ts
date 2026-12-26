import { createRouter, createWebHistory } from 'vue-router'
import { useAppConfigStore } from '../stores/appConfig'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/gallery' },
    { path: '/gallery', name: 'gallery', component: () => import('../views/GalleryView.vue') },
    { path: '/upload', name: 'upload', component: () => import('../views/UploadView.vue') },
    { path: '/models', name: 'models', component: () => import('../views/ModelsView.vue') },
    { path: '/settings', name: 'settings', component: () => import('../views/SettingsView.vue') },
    { path: '/login', name: 'login', component: () => import('../views/LoginView.vue') },
    { path: '/boot', name: 'boot', component: () => import('../views/BootView.vue') },
  ],
})

let statusChecked = false

router.beforeEach(async (to) => {
  const config = useAppConfigStore()
  if (!statusChecked || !config.backendReachable || !config.systemReady) {
    statusChecked = true
    await config.refreshStatus()
  }

  // While Nginx is up but Spring Boot core is still starting (502/503), stay on /boot
  if (!config.backendReachable) {
    if (to.name !== 'boot') {
      return { name: 'boot' }
    }
    return true
  }

  const hasToken = !!localStorage.getItem('token')
  const needsAuth = !config.initialized || (config.passwordSet && !hasToken)

  if (to.name !== 'login' && needsAuth) {
    return { name: 'login' }
  }
  if (to.name === 'login' && !needsAuth) {
    return config.systemReady ? { name: 'gallery' } : { name: 'boot' }
  }
  if (!needsAuth && !config.systemReady && to.name !== 'boot') {
    return { name: 'boot' }
  }
  if (!needsAuth && config.systemReady && to.name === 'boot') {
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
