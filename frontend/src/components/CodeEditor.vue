<template>
  <div ref="host" class="code-editor"></div>
</template>

<script setup lang="ts">
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
import monaco, { languageOf } from '../monaco-setup'
import { currentTheme } from '../theme'

const props = defineProps<{
  modelValue: string
  filename?: string
  height?: string
}>()
const emit = defineEmits<{ (e: 'update:modelValue', v: string): void }>()

const host = ref<HTMLElement>()
let editor: any = null
let themeObserver: MutationObserver | null = null

function themeName() {
  return currentTheme() === 'dark' ? 'vs-dark' : 'vs'
}

onMounted(() => {
  editor = monaco.editor.create(host.value!, {
    value: props.modelValue || '',
    language: languageOf(props.filename || 'file.txt'),
    theme: themeName(),
    fontSize: 13,
    lineNumbers: 'on',
    minimap: { enabled: false },
    scrollBeyondLastLine: false,
    automaticLayout: true,
    tabSize: 2,
    wordWrap: 'off',
    renderWhitespace: 'selection',
    padding: { top: 8, bottom: 8 }
  })
  editor.onDidChangeModelContent(() => {
    emit('update:modelValue', editor.getValue())
  })
  if (props.height) {
    host.value!.style.height = props.height
  }
  themeObserver = new MutationObserver(() => {
    monaco.editor.setTheme(themeName())
  })
  themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
})

watch(
  () => props.modelValue,
  (v) => {
    if (editor && editor.getValue() !== v) {
      editor.setValue(v || '')
    }
  }
)

watch(
  () => props.filename,
  (name) => {
    if (editor) {
      monaco.editor.setModelLanguage(editor.getModel(), languageOf(name || 'file.txt'))
    }
  }
)

onBeforeUnmount(() => {
  themeObserver?.disconnect()
  editor?.dispose()
})
</script>

<style scoped>
.code-editor {
  width: 100%;
  height: 100%;
  min-height: 300px;
  border: 1px solid var(--mc-border);
}
</style>
