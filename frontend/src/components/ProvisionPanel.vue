<template>
  <div class="provision-panel">
    <div class="inspect-box" v-loading="inspecting">
      <template v-if="inspection">
        <el-alert v-if="inspection.deployed" type="success" :closable="false" show-icon>
          <template #title>
            已检测到现成服务端：{{ inspection.coreLabel || '未知核心' }}{{ inspection.version ? ' ' + inspection.version : '' }}
            <span v-if="inspection.running">（正在运行）</span>
          </template>
          <div class="inspect-detail">
            启动 jar：{{ inspection.jarFile }} · 世界：{{ inspection.hasWorld ? '已生成' : '未生成' }}
            · 插件 {{ inspection.pluginCount }} 个 · 模组 {{ inspection.modCount }} 个
            <br />
            <span v-if="inspection.evidence">识别依据：{{ inspection.evidence }}</span>
            <br />
            <b>无需重新开服</b>，可直接使用控制台、文件管理、服务器配置等功能。
          </div>
        </el-alert>
        <el-alert v-else-if="inspection.error" type="warning" :closable="false" show-icon :title="inspection.error" />
        <el-alert v-else type="info" :closable="false" show-icon
          title="实例目录为空（未发现服务端），可使用下方一键开服" />
      </template>
    </div>

    <div class="redeploy-toggle" v-if="inspection?.deployed">
      <el-button link type="primary" @click="showDeployForm = !showDeployForm">
        {{ showDeployForm ? '收起' : '确实需要重新部署 / 覆盖核心？点击展开' }}
      </el-button>
    </div>

    <div v-show="!inspection?.deployed || showDeployForm">
      <el-alert
        title="将在服务器实例目录下载并部署服务端核心，首次会写入 eula.txt（同意协议）和 server.properties。"
        type="info" :closable="false" style="margin: 12px 0 16px" />
      <el-form label-width="100px" style="max-width:560px">
        <el-form-item label="下载源">
          <el-radio-group v-model="source">
            <el-radio value="OFFICIAL">官方源</el-radio>
            <el-radio value="MINLIGHT">Minlight 镜像</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="服务端核心">
          <el-radio-group v-model="core" :disabled="source === 'MINLIGHT'">
            <el-radio value="PAPER">Paper（推荐）</el-radio>
            <el-radio value="VANILLA">Vanilla 原版</el-radio>
            <el-radio value="FABRIC">Fabric</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="MC 版本">
          <el-select v-model="version" filterable placeholder="请先选择核心" :loading="loadingVersions"
            style="width:260px">
            <el-option v-for="v in versions" :key="v" :label="v" :value="v" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="provisioning" :disabled="!version || provisioning" @click="start">
            {{ provisioning ? '部署中...' : '开始开服' }}
          </el-button>
        </el-form-item>
      </el-form>

      <div v-if="provisioning" class="progress-box">
        <div class="progress-msg">{{ progress.message || '处理中...' }}</div>
        <el-progress :percentage="progress.percent >= 0 ? progress.percent : 50" :indeterminate="progress.percent < 0"
          :stroke-width="12" striped striped-flow />
        <div class="progress-size" v-if="progress.total > 0">
          {{ formatSize(progress.downloaded) }} / {{ formatSize(progress.total) }}
        </div>
      </div>
    </div>

    <el-divider />

    <div class="switch-section">
      <h4>更换服务端核心</h4>
      <p class="switch-hint">
        当前：<b>{{ coreLabel(currentCore) }} {{ currentVersion || '未知' }}</b>。
        换核心只替换服务端 jar，世界存档、server.properties、plugins/mods 目录都保留不动。
      </p>
      <el-form label-width="100px" style="max-width:560px">
        <el-form-item label="目标核心">
          <el-radio-group v-model="targetCore">
            <el-radio value="PAPER">Paper</el-radio>
            <el-radio value="VANILLA">Vanilla 原版</el-radio>
            <el-radio value="FABRIC">Fabric</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="目标版本">
          <el-select v-model="targetVersion" filterable placeholder="选择版本" :loading="loadingTarget"
            style="width:260px">
            <el-option v-for="v in targetVersions" :key="v" :label="v" :value="v" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="ecoWarning">
          <el-alert :title="ecoWarning" type="warning" :closable="false" show-icon />
        </el-form-item>
        <el-form-item>
          <el-button type="warning" :loading="switching" :disabled="!targetVersion || switching" @click="doSwitch">
            {{ switching ? '切换中...' : '开始切换核心' }}
          </el-button>
        </el-form-item>
      </el-form>
      <div v-if="switching" class="progress-box">
        <div class="progress-msg">{{ switchProgress.message || '处理中...' }}</div>
        <el-progress :percentage="switchProgress.percent >= 0 ? switchProgress.percent : 50"
          :indeterminate="switchProgress.percent < 0" :stroke-width="12" striped striped-flow />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { provisionApi, serverApi } from '../api'

const props = defineProps<{
  serverId: number
  instanceDir: string
  currentCore?: string
  currentVersion?: string
}>()

const emit = defineEmits<{ (e: 'switched'): void }>()

const source = ref('OFFICIAL')
const core = ref('PAPER')
const version = ref('')
const versions = ref<string[]>([])
const loadingVersions = ref(false)
const provisioning = ref(false)
const progress = reactive<any>({ percent: 0, message: '', total: 0, downloaded: 0 })
const inspection = ref<any>(null)
const inspecting = ref(false)
const showDeployForm = ref(false)
let pollTimer: any = null

async function loadInspection() {
  inspecting.value = true
  try {
    inspection.value = await serverApi.inspect(props.serverId)
  } catch (e) {
    inspection.value = null
  } finally {
    inspecting.value = false
  }
}

const SUPPORTED = ['PAPER', 'VANILLA', 'FABRIC']
const initCore = (props.currentCore || '').toUpperCase()
const targetCore = ref(SUPPORTED.includes(initCore) ? initCore : 'PAPER')
const targetVersion = ref('')
const targetVersions = ref<string[]>([])
const loadingTarget = ref(false)
const switching = ref(false)
const switchProgress = reactive<any>({ percent: 0, message: '' })
let switchTimer: any = null

const CORE_LABEL: Record<string, string> = {
  PAPER: 'Paper',
  SPIGOT: 'Spigot',
  VANILLA: 'Vanilla 原版',
  FABRIC: 'Fabric',
  FORGE: 'Forge',
  NEOFORGE: 'NeoForge',
  QUILT: 'Quilt'
}

function coreLabel(c?: string) {
  return CORE_LABEL[(c || '').toUpperCase()] || c || '未知'
}

function ecosystem(c?: string) {
  const u = (c || '').toUpperCase()
  if (['FABRIC', 'QUILT', 'FORGE', 'NEOFORGE'].includes(u)) return 'MOD'
  if (u === 'VANILLA') return 'VANILLA'
  return 'PLUGIN'
}

const ecoWarning = computed(() => {
  const from = ecosystem(props.currentCore)
  const to = ecosystem(targetCore.value)
  if (from === to) {
    return from === 'PLUGIN' ? '' : ''
  }
  if (from === 'VANILLA' || to === 'VANILLA') {
    return '目标或当前为原版核心：插件与模组都不会被加载，世界与配置不受影响。'
  }
  const fromName = from === 'PLUGIN' ? '插件服（plugins/）' : '模组服（mods/）'
  const toName = to === 'PLUGIN' ? '插件' : '模组'
  const dir = from === 'PLUGIN' ? 'plugins/' : 'mods/'
  return `当前是${fromName}，目标核心属于${toName}生态。切换后现有的 ${dir} 内容不会被加载，需要换成对应生态的${toName}。世界存档与配置不会丢。`
})

async function loadVersions() {
  loadingVersions.value = true
  version.value = ''
  versions.value = []
  try {
    versions.value = (await provisionApi.versions(core.value, source.value)) as any
  } catch (e) {
  } finally {
    loadingVersions.value = false
  }
}

async function loadTargetVersions() {
  loadingTarget.value = true
  targetVersion.value = ''
  targetVersions.value = []
  try {
    targetVersions.value = (await provisionApi.versions(targetCore.value, 'OFFICIAL')) as any
  } catch (e) {
  } finally {
    loadingTarget.value = false
  }
}

async function start() {
  if (!version.value) {
    ElMessage.warning('请选择 MC 版本')
    return
  }
  if (!props.instanceDir) {
    ElMessage.warning('请先在服务器信息里填写正确的实例目录')
    return
  }
  provisioning.value = true
  progress.percent = 0
  progress.message = '提交任务...'
  try {
    const r: any = await provisionApi.provision(props.serverId, core.value, version.value, source.value)
    pollTask(r.taskId)
  } catch (e) {
    provisioning.value = false
  }
}

function pollTask(taskId: string) {
  pollTimer = setInterval(async () => {
    try {
      const p: any = await provisionApi.progress(taskId)
      progress.percent = p.percent
      progress.message = p.message
      progress.total = p.total
      progress.downloaded = p.downloaded
      if (p.phase === 'DONE') {
        stopPoll()
        provisioning.value = false
        ElMessage.success(p.message || '服务端部署完成，请到控制台启动')
        loadInspection()
      } else if (p.phase === 'FAILED') {
        stopPoll()
        provisioning.value = false
        ElMessage.error(p.error || '开服失败')
      }
    } catch (e) {
      stopPoll()
      provisioning.value = false
    }
  }, 800)
}

async function doSwitch() {
  const warn = ecoWarning.value
  if (warn) {
    await ElMessageBox.confirm(warn, '跨生态切换确认', { type: 'warning', confirmButtonText: '仍然切换' })
  }
  switching.value = true
  switchProgress.percent = 0
  switchProgress.message = '提交任务...'
  try {
    const r: any = await provisionApi.switchCore(props.serverId, targetCore.value, targetVersion.value)
    switchTimer = setInterval(async () => {
      try {
        const p: any = await provisionApi.progress(r.taskId)
        switchProgress.percent = p.percent
        switchProgress.message = p.message
        if (p.phase === 'DONE') {
          stopSwitch()
          switching.value = false
          ElMessage.success(p.message || '核心切换完成')
          emit('switched')
          loadInspection()
        } else if (p.phase === 'FAILED') {
          stopSwitch()
          switching.value = false
          ElMessage.error(p.error || '切换失败')
        }
      } catch (e) {
        stopSwitch()
        switching.value = false
      }
    }, 1000)
  } catch (e) {
    switching.value = false
  }
}

function stopPoll() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function stopSwitch() {
  if (switchTimer) {
    clearInterval(switchTimer)
    switchTimer = null
  }
}

function formatSize(size: number) {
  if (!size || size < 0) return '0 B'
  if (size < 1024 * 1024) return (size / 1024).toFixed(0) + ' KB'
  if (size < 1024 * 1024 * 1024) return (size / 1024 / 1024).toFixed(1) + ' MB'
  return (size / 1024 / 1024 / 1024).toFixed(2) + ' GB'
}

watch([core, source], loadVersions)
watch(targetCore, loadTargetVersions)
onMounted(() => {
  loadVersions()
  loadTargetVersions()
  loadInspection()
})
onBeforeUnmount(() => {
  stopPoll()
  stopSwitch()
})
</script>

<style scoped>
.provision-panel {
  padding: 4px 0;
}
.inspect-box {
  min-height: 0;
}
.inspect-detail {
  font-size: 12px;
  line-height: 1.8;
  margin-top: 6px;
}
.redeploy-toggle {
  margin-top: 10px;
}
.progress-box {
  max-width: 560px;
  margin-top: 4px;
}
.progress-msg {
  color: var(--mc-text-2);
  font-size: 13px;
  margin-bottom: 8px;
}
.progress-size {
  color: var(--mc-text-2);
  font-size: 12px;
  margin-top: 6px;
}
.switch-section h4 {
  font-size: 14px;
  font-weight: 500;
  margin-bottom: 6px;
}
.switch-hint {
  color: var(--mc-text-2);
  font-size: 12px;
  margin-bottom: 14px;
  line-height: 1.6;
}
</style>
