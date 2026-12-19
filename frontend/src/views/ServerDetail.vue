<template>
  <div class="page">
    <div class="header">
      <div class="left">
        <el-button @click="back">返回</el-button>
        <h1>{{ server?.name || '加载中' }}</h1>
        <el-tag :type="status.running ? 'success' : 'info'">
          {{ status.running ? '运行中' : '已停止' }}
        </el-tag>
        <el-tag v-if="!status.sshState" type="info">检测中</el-tag>
        <el-tag v-else-if="status.sshState === 'DOWN'" type="danger">SSH 不通</el-tag>
        <el-tag v-else-if="status.sshState === 'UNSTABLE'" type="warning">网络波动</el-tag>
        <el-tag v-else-if="status.javaVersion" type="info">Java {{ status.javaVersion }}</el-tag>
        <el-tag v-else type="warning">未装 Java</el-tag>
      </div>
      <div class="ops">
        <el-button size="small" type="warning" v-if="!status.javaVersion" :loading="installingJava" @click="installJava">
          一键安装 Java
        </el-button>
        <el-button size="small" type="success" @click="act('start')">启动</el-button>
        <el-button size="small" type="warning" @click="act('stop')">停止</el-button>
        <el-button size="small" @click="act('restart')">重启</el-button>
        <el-button size="small" type="danger" @click="act('kill')">强制停止</el-button>
        <el-button size="small" @click="switchTheme">{{ themeLabel }}</el-button>
      </div>
    </div>

    <el-alert v-if="dirWarning" :title="dirWarning" type="warning" :closable="false" style="margin-bottom:12px" />

    <div class="metrics-bar" v-if="status.sshState !== 'DOWN'">
      <div class="metric">
        <span class="m-label">进程 CPU</span>
        <span class="m-value">{{ metrics.procCpu ?? '-' }}<small>%</small></span>
      </div>
      <div class="metric">
        <span class="m-label">进程内存</span>
        <span class="m-value">{{ metrics.procMemMb ? metrics.procMemMb : '-' }}<small>MB</small></span>
      </div>
      <div class="metric">
        <span class="m-label">线程数</span>
        <span class="m-value">{{ metrics.procThreads ?? '-' }}</span>
      </div>
      <div class="metric">
        <span class="m-label">运行时长</span>
        <span class="m-value">{{ uptimeText }}</span>
      </div>
      <div class="metric">
        <span class="m-label">系统内存</span>
        <span class="m-value">{{ metrics.sysMemFreeMb ?? '-' }}<small>/ {{ metrics.sysMemTotalMb ?? '-' }} MB</small></span>
      </div>
      <div class="metric">
        <span class="m-label">磁盘可用</span>
        <span class="m-value">{{ metrics.diskFreeGb ?? '-' }}<small>GB</small></span>
      </div>
      <div class="metric players">
        <span class="m-label">在线玩家 ({{ status.online ?? 0 }})</span>
        <span class="m-players">
          <el-tag v-for="p in status.players || []" :key="p" size="small" effect="plain">{{ p }}</el-tag>
          <span v-if="!status.players || status.players.length === 0" class="m-empty">暂无</span>
        </span>
      </div>
    </div>

    <el-tabs v-model="tab">
      <el-tab-pane label="开服部署" name="provision">
        <ProvisionPanel v-if="tab === 'provision'" :server-id="id" :instance-dir="server?.instanceDir || ''"
          :current-core="server?.coreType" :current-version="server?.version" @switched="load" />
      </el-tab-pane>
      <el-tab-pane label="控制台" name="console">
        <ConsolePanel v-if="tab === 'console'" :server-id="id" />
      </el-tab-pane>
      <el-tab-pane label="文件管理" name="files">
        <FilePanel v-if="tab === 'files'" :server-id="id" :instance-dir="server?.instanceDir || ''" />
      </el-tab-pane>
      <el-tab-pane label="服务器配置" name="config">
        <ConfigPanel v-if="tab === 'config'" :server-id="id" :instance-dir="server?.instanceDir || ''" />
      </el-tab-pane>
      <el-tab-pane label="备份" name="backup">
        <BackupPanel v-if="tab === 'backup'" :server-id="id" />
      </el-tab-pane>
      <el-tab-pane label="插件 / 模组" name="plugin">
        <PluginPanel v-if="tab === 'plugin'" :server-id="id" />
      </el-tab-pane>
      <el-tab-pane label="日志" name="logs">
        <LogPanel v-if="tab === 'logs'" :server-id="id" />
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="javaDialog" title="正在安装 Java 21" width="480" :close-on-click-modal="false">
      <div style="color: var(--mc-text-2); font-size: 13px; margin-bottom: 10px">
        {{ javaProgress.message || '处理中...' }}
      </div>
      <el-progress :percentage="javaProgress.percent >= 0 ? javaProgress.percent : 50"
        :indeterminate="javaProgress.percent < 0" :stroke-width="12" striped striped-flow />
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { serverApi, provisionApi, type Server } from '../api'
import ConsolePanel from '../components/ConsolePanel.vue'
import FilePanel from '../components/FilePanel.vue'
import ConfigPanel from '../components/ConfigPanel.vue'
import BackupPanel from '../components/BackupPanel.vue'
import PluginPanel from '../components/PluginPanel.vue'
import ProvisionPanel from '../components/ProvisionPanel.vue'
import LogPanel from '../components/LogPanel.vue'
import { currentTheme, toggleTheme } from '../theme'

const route = useRoute()
const router = useRouter()
const id = Number(route.params.id)
const tab = ref('console')
const server = ref<Server | null>(null)
const status = reactive<any>({ running: false })
const metrics = reactive<any>({})
const uptimeText = computed(() => {
  const min = metrics.procUptimeMin
  if (min === undefined || min === null) return '-'
  if (min < 60) return min + ' 分钟'
  const h = Math.floor(min / 60)
  const m = min % 60
  if (h < 24) return m > 0 ? `${h} 小时 ${m} 分` : `${h} 小时`
  return `${Math.floor(h / 24)} 天 ${h % 24} 小时`
})

const dirWarning = computed(() => {
  if (server.value && server.value.osType === 'WINDOWS') {
    const dir = server.value.instanceDir || ''
    if (dir.startsWith('/') || dir === '/opt/mc') {
      const home = status.homeDir || 'C:\\Users\\Administrator'
      return `实例目录「${dir}」是 Linux 路径，Windows 服务器请改成实际路径（当前登录目录 ${home}），例如 ${home}\\mcserver`
    }
  }
  return ''
})
const installingJava = ref(false)
const javaDialog = ref(false)
const javaProgress = reactive<any>({ percent: 0, message: '' })
const themeLabel = ref(currentTheme() === 'dark' ? '浅色' : '深色')
let timer: any = null
let javaTimer: any = null

function switchTheme() {
  const t = toggleTheme()
  themeLabel.value = t === 'dark' ? '浅色' : '深色'
}

async function installJava() {
  installingJava.value = true
  javaDialog.value = true
  javaProgress.percent = 0
  javaProgress.message = '提交任务...'
  try {
    const r: any = await provisionApi.installJava(id)
    javaTimer = setInterval(async () => {
      try {
        const p: any = await provisionApi.progress(r.taskId)
        javaProgress.percent = p.percent
        javaProgress.message = p.message
        if (p.phase === 'DONE') {
          stopJavaPoll()
          ElMessage.success(p.message || 'Java 安装完成')
          refreshStatus()
        } else if (p.phase === 'FAILED') {
          stopJavaPoll()
          ElMessage.error(p.error || 'Java 安装失败')
        }
      } catch (e) {
        stopJavaPoll()
      }
    }, 1000)
  } catch (e) {
    stopJavaPoll()
  }
}

function stopJavaPoll() {
  installingJava.value = false
  javaDialog.value = false
  if (javaTimer) {
    clearInterval(javaTimer)
    javaTimer = null
  }
}

async function load() {
  server.value = (await serverApi.get(id)) as any
  refreshStatus()
  // 后台巡检一次：同步 RCON 密码/端口、核心类型等实例配置（不阻塞界面）
  serverApi.inspect(id).catch(() => {})
}

async function refreshStatus() {
  try {
    Object.assign(status, await serverApi.status(id))
  } catch (e) {
  }
  if (status.sshState !== 'DOWN') {
    try {
      Object.assign(metrics, await serverApi.metrics(id))
    } catch (e) {
    }
  }
}

async function act(op: string) {
  try {
    if (op === 'start') await serverApi.start(id)
    else if (op === 'stop') await serverApi.stop(id)
    else if (op === 'restart') await serverApi.restart(id)
    else if (op === 'kill') await serverApi.kill(id)
    ElMessage.success('指令已发送')
    setTimeout(refreshStatus, 1500)
  } catch (e) {
  }
}

function back() {
  router.push('/')
}

onMounted(() => {
  load()
  timer = setInterval(refreshStatus, 15000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
  if (javaTimer) clearInterval(javaTimer)
})
</script>

<style scoped>
.page {
  padding: 28px;
  max-width: 1300px;
  margin: 0 auto;
}
.header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--mc-border);
}
.left {
  display: flex;
  align-items: center;
  gap: 14px;
}
.left h1 {
  font-size: 20px;
  font-weight: 600;
  letter-spacing: 0.3px;
}
.ops {
  display: flex;
  gap: 6px;
}
.metrics-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 16px;
}
.metric {
  flex: 1 1 130px;
  border: 1px solid var(--mc-border);
  border-radius: var(--mc-radius-sm);
  padding: 12px 14px;
  min-width: 120px;
  background: var(--mc-panel);
  box-shadow: var(--el-box-shadow-light);
}
.m-label {
  display: block;
  font-size: 12px;
  color: var(--mc-text-2);
  margin-bottom: 4px;
}
.m-value {
  font-size: 18px;
  font-weight: 500;
  color: var(--mc-text);
}
.m-value small {
  font-size: 11px;
  color: var(--mc-text-2);
  margin-left: 2px;
  font-weight: 400;
}
.metric.players {
  flex: 2 1 260px;
}
.m-players {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.m-empty {
  color: var(--mc-text-2);
  font-size: 13px;
}
</style>
