import axios, { AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'
import type { Result, Tokens } from './models'

const key = 'prism.session'
function initialSession(): Tokens | null {
  try { return JSON.parse(sessionStorage.getItem(key) || 'null') as Tokens | null }
  catch { return null }
}
let session = initialSession()
let generation = 0
let refreshFlight: { generation: number; request: Promise<Tokens> } | undefined
const listeners = new Set<(value: Tokens | null) => void>()
const transport = axios.create({ timeout: 30_000 })
export const http = axios.create({ timeout: 30_000 })

export class ApiError extends Error {
  constructor(message: string, public status?: number) { super(message) }
}

export function readSession() { return session }
export function onSessionChange(listener: (value: Tokens | null) => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}
export function setSession(value: Tokens | null, replace = true) {
  if (replace) generation++
  session = value
  if (value) sessionStorage.setItem(key, JSON.stringify(value))
  else sessionStorage.removeItem(key)
  listeners.forEach(listener => listener(value))
}

function unwrap<T>(result: Result<T>, status: number): T {
  if (result?.code !== 0) throw new ApiError(result?.message || '服务返回了无效响应', status)
  return result.data
}
function asApiError(error: unknown): ApiError {
  if (error instanceof ApiError) return error
  if (axios.isAxiosError(error)) {
    const data = (error as AxiosError<Result<unknown>>).response?.data
    return new ApiError(data?.message || (error.response ? '请求未完成' : '无法连接情报服务'), error.response?.status)
  }
  return new ApiError(error instanceof Error ? error.message : '请求未完成')
}

type ReplayConfig = InternalAxiosRequestConfig & { prismGeneration?: number; prismAccess?: string; prismRetried?: boolean }
http.interceptors.request.use((config: ReplayConfig) => {
  config.prismGeneration = generation
  config.prismAccess = session?.accessToken
  if (session) config.headers.set('Authorization', 'Bearer ' + session.accessToken)
  return config
})
http.interceptors.response.use(response => response, async (error: AxiosError) => {
  const config = error.config as ReplayConfig | undefined
  if (error.response?.status !== 401 || !config || config.prismRetried || !session || config.prismGeneration !== generation) {
    throw asApiError(error)
  }
  config.prismRetried = true
  if (config.prismAccess === session.accessToken) await refreshSession()
  if (config.signal?.aborted || config.prismGeneration !== generation || !session) throw new ApiError('请求已取消')
  return http.request(config)
})

export function refreshSession(): Promise<Tokens> {
  if (refreshFlight?.generation === generation) return refreshFlight.request
  const expected = generation
  const refreshToken = session?.refreshToken
  if (!refreshToken) return Promise.reject(new ApiError('请重新登录', 401))
  const request = (async () => {
    try {
      const response = await transport.post<Result<Tokens>>('/api/auth/refresh', { refreshToken })
      const next = unwrap(response.data, response.status)
      if (generation !== expected) throw new ApiError('会话已切换')
      setSession(next, false)
      return next
    } catch (error) {
      const failure = asApiError(error)
      if (generation === expected && (failure.status === 401 || failure.status === 403)) setSession(null)
      throw failure
    } finally {
      if (refreshFlight?.generation === expected) refreshFlight = undefined
    }
  })()
  refreshFlight = { generation: expected, request }
  return request
}
export async function loginRequest(username: string, password: string) {
  try {
    const response = await transport.post<Result<Tokens>>('/api/auth/login', { username, password })
    return unwrap(response.data, response.status)
  } catch (error) { throw asApiError(error) }
}
export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await http.request<Result<T>>(config)
  return unwrap(response.data, response.status)
}
