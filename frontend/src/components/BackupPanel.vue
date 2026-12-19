<template>
  <div>
    <div class="toolbar">
      <el-button type="primary" size="small" @click="dialog = true">创建备份</el-button>
      <el-button size="small" @click="load">刷新</el-button>
    </div>
    <el-table :data="list" v-loading="loading" size="small" empty-text="暂无备份">
      <el-table-column prop="name" label="名称" min-width="200" />
      <el-table-column prop="scope" label="范围" width="110">
        <template #default="{ row }">{{ row.scope === 'WORLD' ? '世界存档' : '完整备份' }}</template>
      </el-table-column>
      <el-table-column label="大小" width="130">
        <template #default="{ row }">{{ formatSize(row.size) }}</template>
      </el-table-column>
      <el-table-column prop="createdAt" label="创建时间" min-width="180" />
      <el-table-column label="操作" width="180">
        <template #default="{ row }">
          <el-button size="small" type="warning" @click="restore(row)">恢复</el-button>
          <el-button size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialog" title="创建备份" width="420">
      <el-form label-width="80px">
        <el-form-item label="名称">
          <el-input v-model="name" placeholder="留空则自动命名" />
        </el-form-item>
        <el-form-item label="范围">
          <el-radio-group v-model="scope">
            <el-radio value="WORLD">仅世界存档</el-radio>
            <el-radio value="FULL">完整备份</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="create">开始备份</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { backupApi } from '../api'

const props = defineProps<{ serverId: number }>()
const list = ref<any[]>([])
const loading = ref(false)
const creating = ref(false)
const dialog = ref(false)
const name = ref('')
const scope = ref('WORLD')

async function load() {
  loading.value = true
  try {
    list.value = (await backupApi.list(props.serverId)) as any
  } finally {
    loading.value = false
  }
}

async function create() {
  creating.value = true
  try {
    await backupApi.create(props.serverId, scope.value, name.value)
    ElMessage.success('备份完成')
    dialog.value = false
    name.value = ''
    load()
  } catch (e) {
  } finally {
    creating.value = false
  }
}

async function restore(row: any) {
  await ElMessageBox.confirm('恢复将覆盖当前存档并重启服务器，确定继续？', '警告', { type: 'warning' })
  await backupApi.restore(props.serverId, row.id)
  ElMessage.success('恢复完成')
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确定删除备份「${row.name}」？`, '提示', { type: 'warning' })
  await backupApi.remove(props.serverId, row.id)
  ElMessage.success('已删除')
  load()
}

function formatSize(size: number) {
  if (size < 1024) return size + ' B'
  if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB'
  if (size < 1024 * 1024 * 1024) return (size / 1024 / 1024).toFixed(1) + ' MB'
  return (size / 1024 / 1024 / 1024).toFixed(2) + ' GB'
}

onMounted(load)
</script>

<style scoped>
.toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}
</style>
