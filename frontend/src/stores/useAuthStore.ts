import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { ApiError, loginRequest, onSessionChange, readSession, setSession } from '../api/http'
import { profile } from '../api/prism'
import type { Profile } from '../api/models'

export const useAuthStore = defineStore('auth', () => {
  const tokens = ref(readSession())
  const user = ref<Profile | null>(null)
  const checked = ref(false)
  const online = ref(false)
  let checking: Promise<void> | undefined

  onSessionChange(value => {
    tokens.value = value
    if (!value) { user.value = null; online.value = false }
  })
  function can(code: string) { return !!user.value?.permissions.includes(code) }
  const defaultPath = computed(() => {
    if (can('radar:workbench:view') || can('analytics:risk:view')) return '/radar'
    const root = user.value?.menus.find(menu => !menu.parentCode && can(menu.code))
    return root?.code === 'menu:ops' ? '/ops' : (root ? '/' + root.code.slice(5).replace('alerts-cases', 'alerts') : '/access')
  })
  async function syncProfile() {
    user.value = await profile()
    online.value = true
  }
  async function restore() {
    if (checked.value) return
    if (checking) return checking
    checking = (async () => {
      try { if (tokens.value) await syncProfile() }
      catch (error) {
        online.value = false
        if (error instanceof ApiError && [401, 403].includes(error.status || 0)) setSession(null)
      } finally { checked.value = true; checking = undefined }
    })()
    return checking
  }
  async function signIn(username: string, password: string) {
    setSession(await loginRequest(username, password))
    try { await syncProfile(); checked.value = true }
    catch (error) { setSession(null); throw error }
  }
  function signOut() { setSession(null); checked.value = true }
  return { tokens, user, checked, online, can, defaultPath, restore, signIn, signOut, syncProfile }
})
