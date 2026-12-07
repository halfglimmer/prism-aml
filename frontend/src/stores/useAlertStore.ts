import { computed, ref, shallowRef, watch } from 'vue'
import { defineStore } from 'pinia'
import { Client } from '@stomp/stompjs'
import SockJS from 'sockjs-client'
import { refreshSession, readSession } from '../api/http'
import type { Alert } from '../api/models'
import { useAuthStore } from './useAuthStore'

function expiresAt(token: string | undefined) {
  if (!token) return 0
  try {
    const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')))
    return typeof payload.exp === 'number' ? payload.exp * 1000 : 0
  } catch { return 0 }
}

export const useAlertStore = defineStore('live-alerts', () => {
  const auth = useAuthStore()
  const queue = ref<Alert[]>([])
  const unread = ref(0)
  const selected = ref(false)
  const toast = shallowRef<Alert | null>(null)
  const connection = ref<'offline' | 'connecting' | 'connected'>('offline')
  let client: Client | undefined
  let activeToken: string | undefined
  let dismissTimer: number | undefined
  let refreshTimer: number | undefined
  const eligible = computed(() => auth.can('alerts:subscribe') && !!auth.user)
  function receive(alert: Alert) {
    if (alert.id > 0 && queue.value.some(previous => previous.alertNo === alert.alertNo)) return
    queue.value = [alert, ...queue.value].slice(0, 100)
    if (!selected.value) unread.value++
    toast.value = alert
    clearTimeout(dismissTimer)
    dismissTimer = window.setTimeout(() => { toast.value = null }, 8_000)
  }
  function disconnect() {
    const previous = client
    client = undefined
    activeToken = undefined
    clearTimeout(refreshTimer)
    if (previous) void previous.deactivate()
  }
  function connect() {
    const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    let useSockJS = import.meta.env.VITE_PRISM_WS_TRANSPORT === 'sockjs'
    let connected = false
    const next = new Client({
      webSocketFactory: () => useSockJS ? new SockJS('/ws') : new WebSocket(protocol + '//' + location.host + '/ws'),
      reconnectDelay: 3000, connectionTimeout: 7000, heartbeatIncoming: 0, heartbeatOutgoing: 0,
      beforeConnect: async () => {
        let token = readSession()?.accessToken
        if (token && expiresAt(token) - Date.now() < 20_000) {
          try { token = (await refreshSession()).accessToken }
          catch { token = readSession()?.accessToken }
        }
        if (client !== next) return
        activeToken = token
        next.connectHeaders = token ? { Authorization: 'Bearer ' + token } : {}
      },
      onConnect: () => {
        if (client !== next) return
        connected = true
        connection.value = 'connected'
        next.subscribe('/topic/alerts', frame => {
          try {
            const alert = JSON.parse(frame.body) as Alert
            if (client === next && alert.alertNo && alert.riskLevel) receive(alert)
          } catch { /* Ignore non-alert STOMP messages. */ }
        })
        clearTimeout(refreshTimer)
        refreshTimer = window.setTimeout(() => {
          if (client === next) void refreshSession().catch(() => { /* The HTTP client also refreshes on demand. */ })
        }, Math.max(0, expiresAt(activeToken) - Date.now() - 18_000))
      },
      onStompError: () => { if (client === next) connection.value = 'offline' },
      onWebSocketClose: () => {
        if (client !== next) return
        if (!connected) useSockJS = true
        connection.value = 'connecting'
      },
    })
    client = next
    connection.value = 'connecting'
    next.activate()
  }
  watch([eligible, () => auth.user?.userId], ([allowed]) => {
    disconnect()
    queue.value = []
    toast.value = null
    unread.value = 0
    selected.value = false
    connection.value = 'offline'
    if (allowed) connect()
  }, { immediate: true })
  watch(() => auth.tokens?.accessToken, token => {
    if (eligible.value && connection.value === 'connected' && token && token !== activeToken) {
      disconnect()
      connect()
    }
  })
  function toggleDrawer() {
    selected.value = !selected.value
    if (selected.value) unread.value = 0
  }
  return { queue, unread, selected, toast, connection, eligible, toggleDrawer }
})
