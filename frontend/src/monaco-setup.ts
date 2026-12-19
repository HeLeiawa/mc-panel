import * as monaco from 'monaco-editor'
import editorWorker from 'monaco-editor/editor/editor.worker.js?worker'
import jsonWorker from 'monaco-editor/language/json/json.worker.js?worker'

;(self as any).MonacoEnvironment = {
  getWorker(_: any, label: string) {
    if (label === 'json') {
      return new jsonWorker()
    }
    return new editorWorker()
  }
}

const EXT_LANG: Record<string, string> = {
  properties: 'ini',
  ini: 'ini',
  conf: 'ini',
  cfg: 'ini',
  yml: 'yaml',
  yaml: 'yaml',
  json: 'json',
  json5: 'json',
  sh: 'shell',
  bash: 'shell',
  ps1: 'powershell',
  bat: 'bat',
  cmd: 'bat',
  js: 'javascript',
  ts: 'typescript',
  java: 'java',
  xml: 'xml',
  html: 'html',
  css: 'css',
  md: 'markdown',
  log: 'plaintext',
  txt: 'plaintext'
}

export function languageOf(filename: string): string {
  const name = filename.toLowerCase()
  if (name.endsWith('server.properties') || name.endsWith('.properties')) {
    return 'ini'
  }
  const ext = name.includes('.') ? name.substring(name.lastIndexOf('.') + 1) : ''
  return EXT_LANG[ext] || 'plaintext'
}

export default monaco
