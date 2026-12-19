<template>
  <div class="page">
    <div class="header">
      <h1>服务器管理</h1>
      <div class="actions">
        <el-button type="primary" @click="openCreate">新增服务器</el-button>
        <el-button @click="openPassword">修改密码</el-button>
        <el-button @click="switchTheme">{{ themeLabel }}</el-button>
        <el-button @click="logout">退出登录</el-button>
      </div>
    </div>

    <el-dialog v-model="passwordVisible" title="修改登录密码" width="420">
      <el-form label-width="90px">
        <el-form-item label="原密码">
          <el-input v-model="pwdForm.oldPassword" type="password" show-password />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input v-model="pwdForm.newPassword" type="password" show-password placeholder="至少 6 位" />
        </el-form-item>
        <el-form-item label="确认密码">
          <el-input v-model="pwdForm.confirm" type="password" show-password />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordVisible = false">取消</el-button>
        <el-button type="primary" :loading="pwdSaving" @click="savePassword">保存</el-button>
      </template>
    </el-dialog>

    <el-table :data="servers" v-loading="loading" class="mc-table" empty-text="暂无服务器，点击右上角新增">
      <el-table-column prop="name" label="名称" min-width="140" />
      <el-table-column label="地址" min-width="200">
        <template #default="{ row }">{{ row.host }}:{{ row.sshPort }}</template>
      </el-table-column>
      <el-table-column prop="coreType" label="核心" width="90" />
      <el-table-column label="连接" width="96">
        <template #default="{ row }">
          <el-tag v-if="!statusMap[row.id]" size="small" type="info">检测中</el-tag>
          <el-tag v-else-if="statusMap[row.id]?.sshState === 'OK'" size="small" type="success">连通</el-tag>
          <el-tooltip v-else-if="statusMap[row.id]?.sshState === 'UNSTABLE'" content="网络波动，正在重试（点击查看排查）"
            placement="top">
            <el-tag size="small" type="warning" style="cursor: pointer" @click="showSshHelp(row)">波动</el-tag>
          </el-tooltip>
          <el-tooltip v-else content="点击查看排查步骤" placement="top">
            <el-tag size="small" type="danger" style="cursor: pointer" @click="showSshHelp(row)">不通 ?</el-tag>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="statusMap[row.id]?.running ? 'success' : 'info'">
            {{ statusMap[row.id]?.running ? '运行中' : '已停止' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="在线" width="70">
        <template #default="{ row }">{{ statusMap[row.id]?.online ?? '-' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="500">
        <template #default="{ row }">
          <el-button size="small" @click="goDetail(row)">管理</el-button>
          <el-button size="small" @click="openEdit(row)">编辑</el-button>
          <el-button size="small" type="success" @click="start(row)">启动</el-button>
          <el-button size="small" type="warning" @click="stop(row)">停止</el-button>
          <el-button size="small" @click="restart(row)">重启</el-button>
          <el-button size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="sshHelpVisible" title="连接失败排查" width="660" top="6vh">
      <div class="help-body">
        <p class="help-lead">
          「{{ sshHelpName }}」连接不上。Windows 服务器最常见的原因是
          <b>没有安装 OpenSSH Server</b>（默认只有客户端，没有服务端）。
        </p>

        <h4>方案一：联网安装（管理员 PowerShell）</h4>
        <pre class="help-code">Add-WindowsCapability -Online -Name OpenSSH.Server~~~~0.0.1.0
Start-Service sshd
Set-Service -Name sshd -StartupType Automatic
netstat -ano | findstr ":22"</pre>
        <p class="help-hint">最后一条能看到 22 端口 LISTENING 即安装成功。回到面板点「编辑」重新保存，会自动检测连通性。</p>

        <h4>方案二：离线安装（DISM 报错时用）</h4>
        <pre class="help-code">curl -L -o %TEMP%\OpenSSH-Win64.zip https://github.com/PowerShell/Win32-OpenSSH/releases/download/v9.5.0.0p1-Beta/OpenSSH-Win64.zip
Expand-Archive %TEMP%\OpenSSH-Win64.zip -DestinationPath "C:\Program Files\OpenSSH"
cd "C:\Program Files\OpenSSH\OpenSSH-Win64"
powershell -ExecutionPolicy Bypass -File .\install-sshd.ps1
New-NetFirewallRule -Name sshd -DisplayName "OpenSSH Server" -Enabled True -Direction Inbound -Protocol TCP -Action Allow -LocalPort 22
Set-Service sshd -StartupType Automatic
Start-Service sshd</pre>

        <h4>其他常见原因</h4>
        <ul class="help-list">
          <li><b>端口填错</b>：SSH 默认 22；NAT/映射环境要填服务商给的<strong>外部映射端口</strong>（不是内网的 22）</li>
          <li><b>防火墙未放行</b>：需允许 TCP 入站对应端口</li>
          <li><b>账号密码错误</b>：这类会提示「认证失败」，不是「连接不通」</li>
          <li><b>IP 填错或服务器离线</b>：先在本地用 <code>ssh 用户名@IP -p 端口</code> 验证</li>
        </ul>
      </div>
      <template #footer>
        <el-button @click="sshHelpVisible = false">知道了</el-button>
        <el-button type="primary" @click="goEditFromHelp">去编辑服务器</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dialogVisible" :title="editing ? '编辑服务器' : '新增服务器'" width="640">
      <el-form :model="form" label-width="110px">
        <el-form-item label="名称" required>
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="服务器 IP" required>
          <el-input v-model="form.host" placeholder="如 1.2.3.4" />
        </el-form-item>
        <el-form-item label="SSH 端口">
          <el-input-number v-model="form.sshPort" :min="1" :max="65535" />
        </el-form-item>
        <el-form-item label="SSH 用户名">
          <el-input v-model="form.sshUsername" />
        </el-form-item>
        <el-form-item label="认证方式">
          <el-radio-group v-model="form.authType">
            <el-radio value="PASSWORD">密码</el-radio>
            <el-radio value="KEY">私钥</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="form.authType === 'KEY' ? '私钥' : '密码'">
          <el-input v-model="form.secret" :type="form.authType === 'KEY' ? 'textarea' : 'password'" show-password
            :placeholder="editing && !form.secret ? '留空则不修改' : ''" />
        </el-form-item>
        <el-form-item label="操作系统">
          <el-radio-group v-model="form.osType">
            <el-radio value="LINUX">Linux</el-radio>
            <el-radio value="WINDOWS">Windows</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="服务端核心">
          <el-select v-model="form.coreType">
            <el-option label="Paper" value="PAPER" />
            <el-option label="Spigot" value="SPIGOT" />
            <el-option label="Vanilla" value="VANILLA" />
            <el-option label="Fabric" value="FABRIC" />
            <el-option label="Forge" value="FORGE" />
          </el-select>
        </el-form-item>
        <el-form-item label="实例目录" required>
          <el-input v-model="form.instanceDir" placeholder="/opt/mc 或 D:\mc" />
        </el-form-item>
        <el-form-item label="启动 jar">
          <el-input v-model="form.jarFile" placeholder="server.jar" />
        </el-form-item>
        <el-form-item label="内存 (MB)">
          <el-input v-model="form.memory" />
        </el-form-item>
        <el-form-item label="游戏端口">
          <el-input-number v-model="form.gamePort" :min="1" :max="65535" />
        </el-form-item>
        <el-form-item label="RCON 端口">
          <el-input-number v-model="form.rconPort" :min="1" :max="65535" />
        </el-form-item>
        <el-form-item label="RCON 密码">
          <el-input v-model="form.rconPassword" />
        </el-form-item>
        <el-form-item label="附加参数">
          <el-input v-model="form.javaArgs" placeholder="如 -XX:+UseG1GC" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, onUnmounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { serverApi, authApi, type Server } from '../api'
import { currentTheme, toggleTheme } from '../theme'

const router = useRouter()
const servers = ref<Server[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const editing = ref(false)
const saving = ref(false)
const statusMap = reactive<Record<number, any>>({})
const themeLabel = ref(currentTheme() === 'dark' ? '浅色' : '深色')
const passwordVisible = ref(false)
const pwdSaving = ref(false)
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirm: '' })

function openPassword() {
  pwdForm.oldPassword = ''
  pwdForm.newPassword = ''
  pwdForm.confirm = ''
  passwordVisible.value = true
}

async function savePassword() {
  if (!pwdForm.oldPassword) {
    ElMessage.warning('请输入原密码')
    return
  }
  if (pwdForm.newPassword.length < 6) {
    ElMessage.warning('新密码至少 6 位')
    return
  }
  if (pwdForm.newPassword !== pwdForm.confirm) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  pwdSaving.value = true
  try {
    await authApi.changePassword(pwdForm.oldPassword, pwdForm.newPassword)
    ElMessage.success('密码已修改，下次登录请用新密码')
    passwordVisible.value = false
  } catch (e) {
  } finally {
    pwdSaving.value = false
  }
}
const sshHelpVisible = ref(false)
const sshHelpName = ref('')
const sshHelpRow = ref<Server | null>(null)
let timer: any = null

function showSshHelp(row: Server) {
  sshHelpRow.value = row
  sshHelpName.value = row.name
  sshHelpVisible.value = true
}

function goEditFromHelp() {
  sshHelpVisible.value = false
  if (sshHelpRow.value) {
    openEdit(sshHelpRow.value)
  }
}

function switchTheme() {
  const t = toggleTheme()
  themeLabel.value = t === 'dark' ? '浅色' : '深色'
}

const defaultForm = (): Server => ({
  name: '',
  host: '',
  sshPort: 22,
  sshUsername: 'root',
  secret: '',
  authType: 'PASSWORD',
  osType: 'LINUX',
  coreType: 'PAPER',
  version: 'latest',
  memory: '2048',
  gamePort: 25565,
  rconPort: 25575,
  rconPassword: 'changeme',
  instanceDir: '/opt/mc',
  jarFile: 'server.jar',
  javaArgs: ''
})
const form = reactive<Server>(defaultForm())

watch(() => form.osType, (os) => {
  // OpenSSH 默认端口统一是 22（Windows 上也是 22）；3389 是远程桌面端口，不能当 SSH 用
  if (os === 'LINUX' && form.sshPort === 3389) {
    form.sshPort = 22
  }
})

async function load() {
  loading.value = true
  try {
    servers.value = (await serverApi.list()) as any
    refreshStatus()
  } finally {
    loading.value = false
  }
}

async function refreshStatus() {
  const tasks = servers.value.filter((s) => s.id).map(async (s) => {
    try {
      statusMap[s.id!] = await serverApi.status(s.id!)
    } catch (e) {
      if (!statusMap[s.id!]) {
        statusMap[s.id!] = { running: false, online: 0, sshOk: false, sshState: 'DOWN' }
      }
    }
  })
  await Promise.allSettled(tasks)
}

function openCreate() {
  editing.value = false
  Object.assign(form, defaultForm())
  dialogVisible.value = true
}

function openEdit(row: Server) {
  editing.value = true
  Object.assign(form, { ...row, secret: '' })
  dialogVisible.value = true
}

async function save() {
  if (!form.name || !form.host || !form.instanceDir) {
    ElMessage.warning('名称、IP、实例目录为必填')
    return
  }
  saving.value = true
  let sid: number | undefined
  try {
    let saved: any
    if (editing.value && form.id) {
      saved = await serverApi.update(form.id, { ...form })
    } else {
      saved = await serverApi.create({ ...form })
    }
    sid = saved?.id || form.id
    dialogVisible.value = false
    load()
  } catch (e) {
  } finally {
    saving.value = false
  }
  if (sid) {
    ElMessage.info('已保存，正在检查服务器连通性...')
    try {
      await serverApi.test(sid)
      ElMessage.success('连通性检查通过，服务器连接正常')
    } catch (e) {
    }
  }
}

async function start(row: Server) {
  await serverApi.start(row.id!)
  ElMessage.success('已发送启动指令')
  setTimeout(refreshStatus, 1500)
}

async function stop(row: Server) {
  await serverApi.stop(row.id!)
  ElMessage.success('已发送停止指令')
  setTimeout(refreshStatus, 1500)
}

async function restart(row: Server) {
  await serverApi.restart(row.id!)
  ElMessage.success('已发送重启指令')
}

async function remove(row: Server) {
  await ElMessageBox.confirm(`确定删除服务器「${row.name}」的面板登记？`, '提示', { type: 'warning' })
  await serverApi.remove(row.id!)
  ElMessage.success('已删除')
  load()
}

function goDetail(row: Server) {
  router.push(`/server/${row.id}`)
}

function logout() {
  localStorage.removeItem('mc_token')
  router.push('/login')
}

onMounted(() => {
  load()
  timer = setInterval(refreshStatus, 15000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.page {
  padding: 28px;
  max-width: 1200px;
  margin: 0 auto;
}
.header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 22px;
  padding-bottom: 18px;
  border-bottom: 1px solid var(--mc-border);
}
.header h1 {
  font-size: 21px;
  font-weight: 600;
  letter-spacing: 0.3px;
}
.help-body {
  font-size: 13px;
  line-height: 1.7;
  max-height: 62vh;
  overflow: auto;
}
.help-lead {
  margin-bottom: 12px;
}
.help-body h4 {
  font-size: 13px;
  font-weight: 600;
  margin: 14px 0 6px;
}
.help-code {
  background: var(--mc-panel-2);
  border: 1px solid var(--mc-border);
  border-radius: var(--mc-radius-sm);
  padding: 10px 12px;
  font-family: Consolas, monospace;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--mc-text);
}
.help-hint {
  color: var(--mc-text-2);
  font-size: 12px;
  margin-top: 6px;
}
.help-list {
  padding-left: 18px;
}
.help-list li {
  margin-bottom: 4px;
}
.help-list code {
  font-family: Consolas, monospace;
  background: var(--mc-panel-2);
  padding: 1px 4px;
}
</style>
