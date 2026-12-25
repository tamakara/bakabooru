import apiClient from './client'

export interface AuthStatus {
  initialized: boolean
  passwordSet: boolean
  siteTitle: string
}

export const authApi = {
  status: async () => (await apiClient.get<AuthStatus>('/auth/status')).data,
  setup: async (password: string) => (await apiClient.post<{ token: string }>('/auth/setup', { password })).data,
  login: async (password: string) => (await apiClient.post<{ token: string }>('/auth/login', { password })).data,
  updatePassword: async (password: string) => (await apiClient.post('/auth/password', { password })).data,
}
