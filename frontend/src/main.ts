import { createApp, watchEffect } from 'vue'
import { createPinia } from 'pinia'
import { ElDropdown, ElDropdownItem, ElDropdownMenu, ElSlider, ElSwitch, ElTooltip } from 'element-plus'
import 'element-plus/es/components/base/style/css'
import 'element-plus/es/components/dropdown/style/css'
import 'element-plus/es/components/dropdown-item/style/css'
import 'element-plus/es/components/dropdown-menu/style/css'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/slider/style/css'
import 'element-plus/es/components/switch/style/css'
import 'element-plus/es/components/tooltip/style/css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import './styles/tokens.css'
import './styles/global.css'
import App from './App.vue'
import { makeRouter } from './router'
import { useAuthStore } from './stores/useAuthStore'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)
app.component(ElDropdown.name!, ElDropdown)
app.component(ElDropdownItem.name!, ElDropdownItem)
app.component(ElDropdownMenu.name!, ElDropdownMenu)
app.component(ElSlider.name!, ElSlider)
app.component(ElSwitch.name!, ElSwitch)
app.component(ElTooltip.name!, ElTooltip)
const auth = useAuthStore(pinia)
const router = makeRouter(auth)
const permissionEffects = new WeakMap<HTMLElement, () => void>()
function bindPermission(element: HTMLElement, value: string | string[]) {
  permissionEffects.get(element)?.()
  permissionEffects.set(element, watchEffect(() => {
    element.toggleAttribute('data-no-permission', !(Array.isArray(value) ? value.some(auth.can) : auth.can(value)))
  }))
}
app.directive<HTMLElement, string | string[]>('permission', {
  mounted: (element, binding) => bindPermission(element, binding.value),
  updated: (element, binding) => {
    if (binding.value !== binding.oldValue) bindPermission(element, binding.value)
  },
  unmounted: element => permissionEffects.get(element)?.(),
})
app.use(router)
app.mount('#app')
