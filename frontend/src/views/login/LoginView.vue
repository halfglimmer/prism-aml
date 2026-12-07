<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowUpRight, Eye, EyeOff, KeyRound, Moon, ScanLine, Shield, Sun, UserRound, Workflow } from 'lucide-vue-next'
import PrismLogo from '../../components/common/PrismLogo.vue'
import { useAuthStore } from '../../stores/useAuthStore'
import { useThemeStore } from '../../stores/useThemeStore'
import { errorMessage } from '../../lib/format'

const auth = useAuthStore()
const theme = useThemeStore()
const router = useRouter()
const username = ref('')
const password = ref('')
const visible = ref(false)
const pending = ref(false)
const error = ref('')
const demos = [
  { name: '风控分析员', login: 'analyst', password: 'Analyst@Prism2026', icon: ScanLine },
  { name: '风控管理员', login: 'risk_admin', password: 'RiskAdmin@Prism2026', icon: Shield },
  { name: '系统管理员', login: 'sys_admin', password: 'SysAdmin@Prism2026', icon: Workflow },
]
async function enter() {
  if (pending.value || !username.value.trim() || !password.value) return
  pending.value = true
  error.value = ''
  try {
    await auth.signIn(username.value.trim(), password.value)
    await router.replace(auth.defaultPath)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { pending.value = false }
}
function demo(account: typeof demos[number]) {
  username.value = account.login
  password.value = account.password
  void enter()
}
</script>

<template>
  <main class="login-page">
    <header class="login-top">
      <PrismLogo />
      <button class="icon-button" type="button" :aria-label="theme.isDark ? '切换亮色' : '切换暗色'" @click="theme.toggle()">
        <Sun v-if="theme.isDark" :size="17" /><Moon v-else :size="17" />
      </button>
    </header>
    <div class="login-grid">
      <section class="brand-side">
        <div class="brand-copy">
          <p class="eyebrow">PRISM AML / INTELLIGENCE WORKSPACE</p>
          <h1>链上反洗钱<br/><span>情报终端</span></h1>
        </div>
        <div class="prism-stage" aria-hidden="true">
          <div class="orbit orbit-one"></div><div class="orbit orbit-two"></div>
          <div class="stage-axis"></div>
          <PrismLogo compact />
        </div>
      </section>

      <section class="login-card panel">
        <div class="seal"><KeyRound :size="21" /></div>
        <h2>登录情报工作台</h2>
        <form @submit.prevent="enter">
          <label for="login-user">账户</label>
          <div class="input-wrap"><UserRound :size="16"/><input id="login-user" v-model="username" autocomplete="username" maxlength="64" placeholder="输入用户名" required /></div>
          <label for="login-password">密码</label>
          <div class="input-wrap"><KeyRound :size="16"/><input id="login-password" v-model="password" :type="visible ? 'text' : 'password'" autocomplete="current-password" maxlength="72" placeholder="输入密码" required /><button type="button" class="reveal" :aria-label="visible ? '隐藏密码' : '显示密码'" @click="visible = !visible"><EyeOff v-if="visible" :size="16"/><Eye v-else :size="16"/></button></div>
          <p v-if="error" class="error-text" role="alert">{{ error }}</p>
          <button class="app-button primary submit" :disabled="pending">{{ pending ? '验证中…' : '进入工作台' }} <ArrowUpRight :size="17"/></button>
        </form>
        <div class="demo-heading"><span></span><p>演示账号</p><span></span></div>
        <div class="demos">
          <button v-for="d in demos" :key="d.login" class="demo-button" :disabled="pending" @click="demo(d)">
            <component :is="d.icon" :size="17"/><strong>{{ d.name }}</strong><small class="mono">{{ d.login }}</small>
          </button>
        </div>
      </section>
    </div>
    <footer class="login-footer"><span class="mono">PRISM AML</span><span>虚拟货币反洗钱监测与预警</span></footer>
  </main>
</template>

<style scoped>
.login-page { min-height:100svh; display:flex; flex-direction:column; position:relative; overflow:hidden; background:radial-gradient(ellipse at 22% 48%,var(--accent-wash),transparent 53%),var(--canvas); }
.login-top { height:76px; padding:0 clamp(24px,5vw,80px); border-bottom:1px solid var(--border); display:flex; align-items:center; justify-content:space-between; position:relative; z-index:1; }
.login-top :deep(svg.prism-logo) { width:186px; height:auto; }
.login-grid { width:min(100% - 64px,1160px); margin:auto; display:grid; grid-template-columns:minmax(0,1fr) minmax(390px,470px); align-items:center; gap:clamp(28px,6vw,96px); padding:48px 0; }
.brand-side { position:relative; min-height:490px; display:flex; flex-direction:column; justify-content:center; }
.brand-copy { position:relative; z-index:1; }
.brand-copy h1 { font-size:clamp(54px,7vw,104px); font-weight:730; line-height:1.03; margin-top:18px; letter-spacing:-.07em; }
.brand-copy h1 span { color:var(--accent); }
.prism-stage { position:absolute; width: min(95%, 450px); aspect-ratio:1; bottom:-40px; right:-45px; display:grid; place-items:center; opacity:.46; pointer-events:none; }
.prism-stage :deep(svg) { width:63%; height:auto; filter:drop-shadow(0 0 26px var(--accent)); animation:drift 6s ease-in-out infinite; }
.orbit { position:absolute; inset:7%; border:1px solid var(--grid); border-radius:50%; }
.orbit-two { inset:20%; border-style:dashed; }
.stage-axis { position:absolute; inset:-22%; border-top:1px solid var(--grid); border-left:1px solid var(--grid); background:linear-gradient(var(--grid) 1px,transparent 1px),linear-gradient(90deg,var(--grid) 1px,transparent 1px); background-size:36px 36px; mask-image:radial-gradient(ellipse,#000,transparent 68%); transform:rotate(-12deg); opacity:.6; }
@keyframes drift { 0%,100% { transform:translateY(0); } 50% { transform:translateY(-12px); } }
.login-card { position:relative; padding:34px; box-shadow:var(--shadow); background:linear-gradient(160deg,var(--accent-wash),transparent 25%),var(--panel); }
.seal { width:44px; height:44px; border:1px solid var(--border); border-radius:11px; background:var(--accent-wash); display:grid; place-items:center; color:var(--accent); margin-bottom:17px; }
.login-card h2 { font-size:24px; margin-bottom:24px; }
label { display:block; margin:15px 0 6px; color:var(--muted); font-size:12px; }
.input-wrap { display:flex; gap:10px; align-items:center; padding:0 12px; min-height:43px; background:var(--field); border:1px solid var(--border); border-radius:7px; color:var(--subtle); }
.input-wrap:focus-within { border-color:var(--accent); }
.input-wrap input { min-width:0; flex:1; background:transparent; border:0; color:var(--text); outline:0; font-size:13px; }
.input-wrap input::placeholder { color:var(--subtle); }
.reveal { background:none; padding:0; border:0; color:var(--muted); display:grid; place-items:center; }
.submit { width:100%; justify-content:space-between; margin-top:19px; height:44px; font-size:13px; }
.error-text { margin-top:10px; }
.demo-heading { display:flex; align-items:center; gap:12px; margin:23px 0 12px; font-size:11px; color:var(--subtle); }
.demo-heading span { height:1px; background:var(--border); flex:1; }
.demos { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:7px; }
.demo-button { display:grid; justify-items:center; gap:5px; border:1px solid var(--border); background:var(--field); padding:9px 4px; border-radius:8px; color:var(--accent); }
.demo-button strong { font-size:11px; color:var(--text); }
.demo-button small { font-size:10px; color:var(--muted); }
.demo-button:hover { border-color:var(--accent); }
.login-footer { display:flex; justify-content:space-between; gap:12px; border-top:1px solid var(--border); padding:13px clamp(24px,5vw,80px); color:var(--subtle); font-size:11px; }
@media (max-width:780px) { .login-grid{ grid-template-columns:1fr; width:min(100% - 32px,470px); gap:24px; padding:28px 0; }.brand-side{min-height:0}.brand-copy h1{font-size:42px}.prism-stage{display:none}.login-card{padding:24px}.login-top{height:60px} }
</style>
