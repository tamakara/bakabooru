import apiClient from './client'

export interface AuthStatus {
  initialized: boolean
  passwordSet: boolean
  siteTitle: string
  systemReady: boolean
}

export const authApi = {
  status: async () => (await apiClient.get<AuthStatus>('/auth/status')).data,
  setup: async (password: string, hfToken: string) =>
    (await apiClient.post<{ token: string }>('/auth/setup', { password, hfToken })).data,
  login: async (password: string) => (await apiClient.post<{ token: string }>('/auth/login', { password })).data,
  updatePassword: async (password: string) => (await apiClient.post('/auth/password', { password })).data,
}
