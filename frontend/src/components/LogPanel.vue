<template>
  <div>
    <div class="toolbar">
      <el-select v-model="file" size="small" style="width: 220px" @change="load">
        <el-option v-for="f in files" :key="f.name" :label="f.name" :value="f.name" />
      </el-select>
      <el-select v-model="lines" size="small" style="width: 110px" @change="load">
        <el-option label="200 行" :value="200" />
        <el-option label="500 行" :value="500" />
        <el-option label="1000 行" :value="1000" />
        <el-option label="2000 行" :value="2000" />
      </el-select>
      <el-input v-model="keyword" placeholder="关键词过滤" size="small" style="width: 200px" clearable
        @keyup.enter="load" />
      <el-button size="small" type="primary" @click="load">查询</el-button>
      <el-switch v-model="autoRefresh" size="small" active-text="自动刷新" style="margin-left: 6px" />
      <span class="meta" v-if="info">{{ info }}</span>
    </div>
    <div ref="viewRef" class="log-view" style="height: 62vh">{{ content || '（暂无日志内容）' }}</div>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { logApi } from '../api'

const props = defineProps<{ serverId: number }>()
const files = ref<any[]>([])
const file = ref('latest.log')
const lines = ref(500)
const keyword = ref('')
const content = ref('')
const info = ref('')
const autoRefresh = ref(false)
const viewRef = ref<HTMLElement>()
let timer: any = null

async function loadFiles() {
  try {
    const list: any = await logApi.files(props.serverId)
    files.value = list || []
    if (files.value.length && !files.value.some((f: any) => f.name === file.value)) {
      const latest = files.value.find((f: any) => f.name === 'latest.log')
      file.value = latest ? latest.name : files.value[0].name
    }
  } catch (e) {
  }
}

async function load() {
  if (!file.value) return
  try {
    const r: any = await logApi.read(props.serverId, file.value, lines.value, keyword.value)
    content.value = r.content || ''
    info.value = `${r.matchedLines} / ${r.totalLines} 行 · ${formatSize(r.size)}`
    await nextTick()
    if (viewRef.value) {
      viewRef.value.scrollTop = viewRef.value.scrollHeight
    }
  } catch (e) {
    content.value = ''
  }
}

function formatSize(size: number) {
  if (size < 1024) return size + ' B'
  if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB'
  return (size / 1024 / 1024).toFixed(1) + ' MB'
}

watch(autoRefresh, (on) => {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
  if (on) {
    timer = setInterval(load, 5000)
  }
})

onMounted(async () => {
  await loadFiles()
  load()
})

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
  align-items: center;
  flex-wrap: wrap;
}
.meta {
  color: var(--mc-text-2);
  font-size: 12px;
  margin-left: 4px;
}
</style>
