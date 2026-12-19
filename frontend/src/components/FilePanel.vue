<template>
  <div>
    <div class="toolbar">
      <div class="path-info">
        <span class="muted">根目录：{{ rootPath }}</span>
        <span class="muted" v-if="diskText"> · {{ diskText }}</span>
      </div>
      <div class="ops">
        <el-upload :show-file-list="false" :http-request="doUpload">
          <el-button size="small" type="primary">上传到此目录</el-button>
        </el-upload>
        <el-button size="small" @click="openMkdir">新建目录</el-button>
        <el-button size="small" @click="reload">刷新</el-button>
      </div>
    </div>

    <div class="tree-wrap">
      <el-alert v-if="!rootPath" title="未获取到实例目录，请先在「服务器信息」里填写正确的实例目录" type="warning"
        :closable="false" />
      <el-tree v-else ref="treeRef" :key="treeKey" lazy :load="loadNode" :props="{ label: 'name', isLeaf: 'leaf' }"
        node-key="path" highlight-current :expand-on-click-node="false" @node-click="onNodeClick">
        <template #default="{ data }">
          <span class="tree-row">
            <span class="node-icon">{{ data.isDir ? '▸' : '·' }}</span>
            <span class="node-name" :class="{ dir: data.isDir }">{{ data.name }}</span>
            <span class="node-size" v-if="!data.isDir">{{ formatSize(data.size) }}</span>
            <span class="node-ops">
              <el-button v-if="!data.isDir" link size="small" @click.stop="editFile(data)">编辑</el-button>
              <el-button link size="small" @click.stop="rename(data)">重命名</el-button>
              <el-button link size="small" type="danger" @click.stop="remove(data)">删除</el-button>
            </span>
          </span>
        </template>
      </el-tree>
    </div>

    <el-dialog v-model="editDialog" :title="'编辑 ' + editingName" width="82%" top="4vh" destroy-on-close>
      <CodeEditor v-model="editContent" :filename="editingName" height="66vh" />
      <template #footer>
        <span class="edit-hint">{{ editingPath }}</span>
        <el-button @click="editDialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveEdit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { fileApi } from '../api'
import CodeEditor from './CodeEditor.vue'

const props = defineProps<{ serverId: number; instanceDir: string }>()
const treeRef = ref<any>()
const editDialog = ref(false)
const editContent = ref('')
const editingName = ref('')
const editingPath = ref('')
const saving = ref(false)
const diskText = ref('')
const currentDir = ref('')
const treeKey = ref(0)

const rootPath = ref('')

function normalize(p: string) {
  return (p || '').replace(/\\/g, '/')
}

function join(dir: string, name: string) {
  const d = normalize(dir)
  return d.endsWith('/') ? d + name : d + '/' + name
}

async function loadNode(node: any, resolve: any) {
  const path = node.level === 0 ? rootPath.value : node.data.path
  if (!path) {
    resolve([])
    return
  }
  try {
    const list: any = await fileApi.list(props.serverId, path)
    resolve(
      (list || []).map((f: any) => ({
        name: f.name,
        path: join(path, f.name),
        isDir: f.isDir,
        size: f.size,
        leaf: !f.isDir
      }))
    )
  } catch (e) {
    resolve([])
  }
}

function onNodeClick(data: any) {
  if (data.isDir) {
    currentDir.value = data.path
  }
}

function targetDir() {
  return currentDir.value || rootPath.value
}

async function loadDisk() {
  try {
    const d: any = await fileApi.disk(props.serverId)
    if (d.drives && d.drives.length > 0) {
      diskText.value = '磁盘：' + d.drives.map((x: any) => `${x.name} 盘 ${x.freeGb}GB 可用`).join(' · ')
    } else if (d.raw) {
      diskText.value = `磁盘：${d.raw}`
    } else {
      diskText.value = ''
    }
  } catch (e) {
    diskText.value = ''
  }
}

function reload() {
  currentDir.value = rootPath.value
  treeKey.value++
  loadDisk()
}

async function editFile(row: any) {
  editingName.value = row.name
  editingPath.value = row.path || join(targetDir(), row.name)
  try {
    editContent.value = (await fileApi.read(props.serverId, editingPath.value)) as any
    editDialog.value = true
  } catch (e) {
  }
}

async function saveEdit() {
  saving.value = true
  try {
    await fileApi.write(props.serverId, editingPath.value, editContent.value)
    ElMessage.success('已保存')
    editDialog.value = false
    reload()
  } catch (e) {
  } finally {
    saving.value = false
  }
}

async function doUpload(option: any) {
  try {
    await fileApi.upload(props.serverId, targetDir(), option.file)
    ElMessage.success('上传成功')
    reload()
  } catch (e) {
  }
}

async function openMkdir() {
  const { value } = await ElMessageBox.prompt(`在 ${targetDir()} 下新建目录`, '新建目录')
  if (value) {
    await fileApi.mkdir(props.serverId, targetDir(), value)
    ElMessage.success('已创建')
    reload()
  }
}

async function rename(row: any) {
  const { value } = await ElMessageBox.prompt('输入新名称', '重命名', { inputValue: row.name })
  if (value && value !== row.name) {
    const parent = row.path.substring(0, row.path.lastIndexOf('/'))
    await fileApi.rename(props.serverId, row.path, join(parent, value))
    ElMessage.success('已重命名')
    reload()
  }
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确定删除「${row.name}」？此操作不可恢复`, '警告', { type: 'warning' })
  await fileApi.remove(props.serverId, row.path)
  ElMessage.success('已删除')
  reload()
}

function formatSize(size: number) {
  if (size === undefined || size === null) return ''
  if (size < 1024) return size + ' B'
  if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB'
  if (size < 1024 * 1024 * 1024) return (size / 1024 / 1024).toFixed(1) + ' MB'
  return (size / 1024 / 1024 / 1024).toFixed(2) + ' GB'
}

watch(
  () => props.instanceDir,
  (v) => {
    const next = normalize(v)
    if (next && next !== rootPath.value) {
      rootPath.value = next
      reload()
    }
  }
)

onMounted(() => {
  rootPath.value = normalize(props.instanceDir)
  currentDir.value = rootPath.value
  loadDisk()
})
</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
  gap: 12px;
}
.path-info {
  font-size: 12px;
  color: var(--mc-text-2);
  word-break: break-all;
}
.muted {
  color: var(--mc-text-2);
}
.ops {
  display: flex;
  gap: 6px;
  flex-shrink: 0;
}
.tree-wrap {
  border: 1px solid var(--mc-border);
  padding: 8px;
  max-height: 62vh;
  overflow: auto;
}
.tree-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding-right: 8px;
}
.node-icon {
  color: var(--mc-text-2);
  width: 12px;
  display: inline-block;
}
.node-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-name.dir {
  font-weight: 600;
}
.node-size {
  color: var(--mc-text-2);
  font-size: 12px;
  width: 80px;
  text-align: right;
}
.node-ops {
  display: none;
  gap: 2px;
}
.tree-row:hover .node-ops {
  display: inline-flex;
}
.edit-hint {
  float: left;
  color: var(--mc-text-2);
  font-size: 12px;
  line-height: 32px;
}
</style>
