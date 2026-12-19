<template>
  <div>
    <el-tabs v-model="tab">
      <el-tab-pane label="本地插件 / 模组" name="local">
        <div class="toolbar">
          <el-upload :show-file-list="false" :http-request="doUpload">
            <el-button type="primary" size="small">上传插件 / 模组</el-button>
          </el-upload>
          <el-button size="small" @click="load">刷新</el-button>
        </div>
        <el-table :data="list" v-loading="loading" size="small" empty-text="暂无插件或模组">
          <el-table-column prop="name" label="文件名" min-width="300" />
          <el-table-column label="状态" width="120">
            <template #default="{ row }">
              <el-tag :type="row.name.endsWith('.disabled') ? 'info' : 'success'">
                {{ row.name.endsWith('.disabled') ? '已禁用' : '已启用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="大小" width="130">
            <template #default="{ row }">{{ formatSize(row.size) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="200">
            <template #default="{ row }">
              <el-button size="small" @click="toggle(row)">
                {{ row.name.endsWith('.disabled') ? '启用' : '禁用' }}
              </el-button>
              <el-button size="small" type="danger" @click="remove(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="在线下载（Minlight）" name="online">
        <div class="toolbar">
          <el-radio-group v-model="lib" size="small">
            <el-radio-button value="library">模组库</el-radio-button>
            <el-radio-button value="plugins">插件库</el-radio-button>
          </el-radio-group>
          <el-input v-model="keyword" placeholder="搜索" size="small" style="width: 220px" clearable />
          <el-button size="small" type="primary" @click="loadOnline">刷新</el-button>
        </div>
        <el-table :data="filteredOnline" v-loading="loadingOnline" size="small" empty-text="暂无资源">
          <el-table-column prop="title" label="名称" min-width="200" />
          <el-table-column label="标识" min-width="180">
            <template #default="{ row }">
              <span class="muted">{{ lib === 'library' ? row.slug : row.author + ' / ' + row.name }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="110">
            <template #default="{ row }">
              <el-button size="small" type="primary" :loading="installingKey === rowKey(row)" @click="install(row)">
                安装
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { pluginApi, minlightApi, provisionApi } from '../api'

const props = defineProps<{ serverId: number }>()
const tab = ref('local')
const list = ref<any[]>([])
const loading = ref(false)

const lib = ref('library')
const keyword = ref('')
const onlineList = ref<any[]>([])
const loadingOnline = ref(false)
const installingKey = ref('')
let pollTimer: any = null

const filteredOnline = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return onlineList.value
  return onlineList.value.filter((r: any) =>
    (r.title || '').toLowerCase().includes(kw) ||
    (r.slug || '').toLowerCase().includes(kw) ||
    (r.author || '').toLowerCase().includes(kw) ||
    (r.name || '').toLowerCase().includes(kw)
  )
})

function rowKey(row: any) {
  return lib.value === 'library' ? 'mod:' + row.slug : 'plugin:' + row.author + '/' + row.name
}

async function load() {
  loading.value = true
  try {
    list.value = (await pluginApi.list(props.serverId)) as any
  } finally {
    loading.value = false
  }
}

async function loadOnline() {
  loadingOnline.value = true
  try {
    const r: any = lib.value === 'library'
      ? await minlightApi.library()
      : await minlightApi.plugins()
    onlineList.value = r.list || []
  } catch (e) {
    onlineList.value = []
  } finally {
    loadingOnline.value = false
  }
}

async function doUpload(option: any) {
  try {
    await pluginApi.upload(props.serverId, option.file)
    ElMessage.success('上传成功，重启服务器后生效')
    load()
  } catch (e) {
  }
}

async function install(row: any) {
  installingKey.value = rowKey(row)
  try {
    const r: any = lib.value === 'library'
      ? await minlightApi.installLibrary(props.serverId, row.slug)
      : await minlightApi.installPlugin(props.serverId, row.author, row.name)
    pollTimer = setInterval(async () => {
      try {
        const p: any = await provisionApi.progress(r.taskId)
        if (p.phase === 'DONE') {
          stopPoll()
          ElMessage.success(p.message || '安装完成，重启服务器后生效')
          load()
        } else if (p.phase === 'FAILED') {
          stopPoll()
          ElMessage.error(p.error || '安装失败')
        }
      } catch (e) {
        stopPoll()
      }
    }, 1000)
  } catch (e) {
    installingKey.value = ''
  }
}

function stopPoll() {
  installingKey.value = ''
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function toggle(row: any) {
  const disabled = row.name.endsWith('.disabled')
  await pluginApi.toggle(props.serverId, row.name, disabled)
  ElMessage.success(disabled ? '已启用' : '已禁用')
  load()
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确定删除「${row.name}」？`, '提示', { type: 'warning' })
  await pluginApi.remove(props.serverId, row.name)
  ElMessage.success('已删除')
  load()
}

function formatSize(size: number) {
  if (size < 1024) return size + ' B'
  if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB'
  return (size / 1024 / 1024).toFixed(1) + ' MB'
}

onMounted(() => {
  load()
  loadOnline()
})

onBeforeUnmount(stopPoll)
</script>

<style scoped>
.toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
  align-items: center;
}
.muted {
  color: var(--mc-text-2);
  font-size: 12px;
}
</style>
