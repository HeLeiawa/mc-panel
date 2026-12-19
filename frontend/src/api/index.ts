import axios from 'axios'
import { ElMessage } from 'element-plus'

const api = axios.create({
  baseURL: '',
  timeout: 60000
})

api.interceptors.request.use((config) => {
  const token = localStorage.getItem('mc_token')
  if (token) {
    config.headers.Authorization = 'Bearer ' + token
  }
  return config
})

api.interceptors.response.use(
  (res) => {
    const body = res.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 0) {
        return body.data
      }
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message))
    }
    return body
  },
  (err) => {
    const msg = err.response?.data?.message || err.message || '网络错误'
    if (err.response?.status === 401) {
      localStorage.removeItem('mc_token')
      window.location.href = '/login'
      return Promise.reject(err)
    }
    ElMessage.error(msg)
    return Promise.reject(err)
  }
)

export interface Server {
  id?: number
  name: string
  host: string
  sshPort: number
  sshUsername: string
  secret?: string
  authType: string
  osType: string
  coreType: string
  version: string
  memory: string
  gamePort: number
  rconPort: number
  rconPassword: string
  instanceDir: string
  jarFile: string
  javaArgs: string
}

export const authApi = {
  login: (username: string, password: string) => api.post('/api/auth/login', { username, password }),
  changePassword: (oldPassword: string, newPassword: string) =>
    api.post('/api/auth/password', { oldPassword, newPassword })
}

export const serverApi = {
  list: () => api.get('/api/servers'),
  get: (id: number) => api.get(`/api/servers/${id}`),
  create: (s: Server) => api.post('/api/servers', s),
  update: (id: number, s: Server) => api.put(`/api/servers/${id}`, s),
  remove: (id: number) => api.delete(`/api/servers/${id}`),
  test: (id: number) => api.post(`/api/servers/${id}/test`),
  inspect: (id: number) => api.get(`/api/servers/${id}/inspect`),
  metrics: (id: number) => api.get(`/api/servers/${id}/metrics`),
  status: (id: number) => api.get(`/api/servers/${id}/status`),
  start: (id: number) => api.post(`/api/servers/${id}/start`),
  stop: (id: number) => api.post(`/api/servers/${id}/stop`),
  restart: (id: number) => api.post(`/api/servers/${id}/restart`),
  kill: (id: number) => api.post(`/api/servers/${id}/kill`)
}

export const fileApi = {
  list: (id: number, path: string) => api.get(`/api/files/${id}/list`, { params: { path } }),
  read: (id: number, path: string) => api.get(`/api/files/${id}/read`, { params: { path } }),
  write: (id: number, path: string, content: string) =>
    api.put(`/api/files/${id}/write`, { content }, { params: { path } }),
  upload: (id: number, path: string, file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return api.post(`/api/files/${id}/upload`, fd, { params: { path } })
  },
  mkdir: (id: number, path: string, name: string) => api.post(`/api/files/${id}/mkdir`, { path, name }),
  remove: (id: number, path: string) => api.delete(`/api/files/${id}`, { params: { path } }),
  rename: (id: number, oldPath: string, newPath: string) => api.post(`/api/files/${id}/rename`, { oldPath, newPath }),
  disk: (id: number) => api.get(`/api/files/${id}/disk`)
}

export const backupApi = {
  list: (serverId: number) => api.get(`/api/backups/${serverId}`),
  create: (serverId: number, scope: string, name: string) => api.post(`/api/backups/${serverId}`, { scope, name }),
  restore: (serverId: number, backupId: number) => api.post(`/api/backups/${serverId}/${backupId}/restore`),
  remove: (serverId: number, backupId: number) => api.delete(`/api/backups/${serverId}/${backupId}`)
}

export const pluginApi = {
  list: (id: number) => api.get(`/api/plugins/${id}`),
  upload: (id: number, file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return api.post(`/api/plugins/${id}/upload`, fd)
  },
  remove: (id: number, name: string) => api.delete(`/api/plugins/${id}`, { params: { name } }),
  toggle: (id: number, name: string, enabled: boolean) => api.post(`/api/plugins/${id}/toggle`, { name, enabled })
}

export const provisionApi = {
  versions: (core: string, source: string) => api.get(`/api/mc/versions`, { params: { core, source } }),
  provision: (id: number, coreType: string, version: string, source: string) =>
    api.post(`/api/mc/servers/${id}/provision`, { coreType, version, source }),
  switchCore: (id: number, coreType: string, version: string) =>
    api.post(`/api/mc/servers/${id}/switch-core`, { coreType, version }),
  installJava: (id: number) => api.post(`/api/mc/servers/${id}/install-java`),
  progress: (taskId: string) => api.get(`/api/mc/tasks/${taskId}/progress`)
}

export const logApi = {
  files: (id: number) => api.get(`/api/servers/${id}/logs/files`),
  read: (id: number, file: string, lines: number, keyword: string) =>
    api.get(`/api/servers/${id}/logs`, { params: { file, lines, keyword } })
}

export const minlightApi = {  library: () => api.get(`/api/minlight/library`),
  plugins: () => api.get(`/api/minlight/plugins`),
  installLibrary: (id: number, slug: string) =>
    api.post(`/api/minlight/servers/${id}/install-library`, { slug }),
  installPlugin: (id: number, author: string, name: string) =>
    api.post(`/api/minlight/servers/${id}/install-plugin`, { author, name }),
  games: () => api.get(`/api/minlight/games`)
}

export default api
