<template>
  <div>
    <div class="toolbar">
      <span class="path">文件：{{ filePath }}</span>
      <el-button type="primary" size="small" :loading="saving" @click="save">保存配置</el-button>
      <el-button size="small" @click="load">刷新</el-button>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" style="margin-bottom:12px" />
    <el-table :data="rows" v-loading="loading" size="small" empty-text="未找到 server.properties">
      <el-table-column prop="key" label="配置项" min-width="220" />
      <el-table-column label="值" min-width="240">
        <template #default="{ row }">
          <el-select v-if="OPTIONS[row.key]" v-model="row.value" size="small" style="width: 100%">
            <el-option v-for="o in OPTIONS[row.key]" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
          <el-input v-else v-model="row.value" size="small" />
        </template>
      </el-table-column>
      <el-table-column label="说明" min-width="300">
        <template #default="{ row }">
          <span class="desc">{{ DESC[row.key] || '—' }}</span>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { fileApi } from '../api'

const props = defineProps<{ serverId: number; instanceDir: string }>()
const rows = ref<{ key: string; value: string }[]>([])
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const filePath = computed(() => joinPath(props.instanceDir, 'server.properties'))

const DESC: Record<string, string> = {
  'server-port': '服务器端口，玩家连接时使用',
  'server-ip': '绑定的本机 IP，留空表示监听所有网卡',
  'motd': '服务器列表里显示的一句话介绍',
  'enable-rcon': '开启 RCON 远程控制（面板发送命令依赖此项）',
  'rcon.port': 'RCON 端口',
  'rcon.password': 'RCON 密码，务必修改',
  'broadcast-rcon-to-ops': 'RCON 命令的执行结果也发给在线 OP',
  'online-mode': '正版验证：开启后仅正版账号可进，离线服请关闭',
  'difficulty': '游戏难度',
  'gamemode': '新玩家默认游戏模式',
  'force-gamemode': '玩家上线时强制切换到默认游戏模式',
  'hardcore': '极限模式，死亡后只能旁观',
  'pvp': '是否允许玩家互相伤害',
  'max-players': '最大在线玩家数',
  'view-distance': '视距（区块），越大越吃性能',
  'simulation-distance': '实体模拟距离（区块）',
  'level-name': '世界文件夹名称',
  'level-seed': '世界种子，留空则随机生成',
  'level-type': '世界生成类型',
  'generate-structures': '是否生成村庄、遗迹等结构',
  'allow-nether': '是否允许玩家进入下界',
  'allow-flight': '是否允许飞行（关闭可防作弊）',
  'spawn-protection': '出生点保护半径（格），0 为关闭',
  'spawn-monsters': '是否生成怪物',
  'spawn-animals': '是否生成动物',
  'spawn-npcs': '是否生成村民等 NPC',
  'enable-command-block': '是否启用命令方块',
  'op-permission-level': 'OP 权限等级 1-4，4 为最高',
  'function-permission-level': '函数与命令的权限等级',
  'white-list': '是否开启白名单（只允许名单内玩家进入）',
  'enforce-whitelist': '强制白名单，重载时踢出不在名单的玩家',
  'player-idle-timeout': '挂机自动踢出时间（分钟），0 为不踢',
  'network-compression-threshold': '网络压缩阈值（字节），-1 关闭压缩',
  'enable-query': '开启 GameSpy4 服务器查询协议',
  'query.port': '查询协议端口',
  'enable-status': '是否在服务器列表显示在线状态',
  'hide-online-players': '是否隐藏在线玩家列表',
  'max-world-size': '世界边界半径（格）',
  'entity-broadcast-range-percentage': '实体广播范围百分比，越大同步越远',
  'sync-chunk-writes': '同步写入区块，关闭可提升性能但可能丢档',
  'prevent-proxy-connections': '阻止通过代理/VPN 的连接',
  'rate-limit': '玩家连接速率限制（次/秒），0 为关闭',
  'bug-report-link': '服务器列表里显示的 bug 反馈链接',
  'accepts-transfers': '是否接受从其他服务器转移来的玩家',
  'enforce-secure-profile': '强制安全聊天签名（仅正版有效）',
  'initial-enabled-packs': '首次启动时启用的数据包',
  'initial-disabled-packs': '首次启动时禁用的数据包',
  'generator-settings': '自定义世界生成参数（JSON 格式）',
  'resource-pack': '资源包下载地址',
  'resource-pack-sha1': '资源包 SHA1 校验值',
  'require-resource-pack': '强制玩家使用资源包',
  'debug': '调试模式，输出更多日志',
  'enable-jmx-monitoring': '开启 JMX 性能监控',
  'enable-code-of-conduct': '启用行为准则确认'
}

const OPTIONS: Record<string, { label: string; value: string }[]> = {
  'online-mode': [
    { label: '开启（正版验证）', value: 'true' },
    { label: '关闭（离线模式）', value: 'false' }
  ],
  'difficulty': [
    { label: '和平', value: 'peaceful' },
    { label: '简单', value: 'easy' },
    { label: '普通', value: 'normal' },
    { label: '困难', value: 'hard' }
  ],
  'gamemode': [
    { label: '生存', value: 'survival' },
    { label: '创造', value: 'creative' },
    { label: '冒险', value: 'adventure' },
    { label: '旁观', value: 'spectator' }
  ],
  'level-type': [
    { label: '默认', value: 'minecraft:normal' },
    { label: '超平坦', value: 'minecraft:flat' },
    { label: '放大化', value: 'minecraft:large_biomes' },
    { label: '巨型生物群系', value: 'minecraft:amplified' }
  ],
  'pvp': [
    { label: '允许', value: 'true' },
    { label: '禁止', value: 'false' }
  ],
  'white-list': [
    { label: '开启', value: 'true' },
    { label: '关闭', value: 'false' }
  ],
  'allow-nether': [
    { label: '允许', value: 'true' },
    { label: '禁止', value: 'false' }
  ],
  'allow-flight': [
    { label: '允许', value: 'true' },
    { label: '禁止', value: 'false' }
  ],
  'enable-command-block': [
    { label: '启用', value: 'true' },
    { label: '禁用', value: 'false' }
  ],
  'enable-rcon': [
    { label: '开启', value: 'true' },
    { label: '关闭', value: 'false' }
  ],
  'spawn-monsters': [
    { label: '生成', value: 'true' },
    { label: '不生成', value: 'false' }
  ]
}

function joinPath(dir: string, file: string) {
  return dir.endsWith('/') ? dir + file : dir + '/' + file
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const content: any = await fileApi.read(props.serverId, filePath.value)
    rows.value = parseProperties(content)
  } catch (e: any) {
    error.value = e.message || '读取配置失败'
    rows.value = []
  } finally {
    loading.value = false
  }
}

function parseProperties(content: string) {
  const list: { key: string; value: string }[] = []
  for (const line of content.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed || trimmed.startsWith('#')) {
      continue
    }
    const idx = trimmed.indexOf('=')
    if (idx > 0) {
      list.push({ key: trimmed.slice(0, idx).trim(), value: trimmed.slice(idx + 1).trim() })
    }
  }
  return list
}

async function save() {
  saving.value = true
  try {
    const content = rows.value.map((r) => `${r.key}=${r.value}`).join('\n') + '\n'
    await fileApi.write(props.serverId, filePath.value, content)
    ElMessage.success('配置已保存，重启服务器后生效')
  } catch (e) {
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.path {
  color: var(--mc-text-2);
  font-size: 13px;
}
.desc {
  color: var(--mc-text-2);
  font-size: 12px;
}
</style>
