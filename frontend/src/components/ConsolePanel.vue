<template>
  <div class="console-panel">
    <div ref="termRef" class="term"></div>
    <div class="cmd-bar">
      <el-input v-model="cmd" placeholder="输入命令，回车发送（如 list / say hello / stop）" @keyup.enter="send" />
      <el-button type="primary" @click="send">发送</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { Terminal } from '@xterm/xterm'
import { FitAddon } from '@xterm/addon-fit'
import '@xterm/xterm/css/xterm.css'
import { currentTheme } from '../theme'

const props = defineProps<{ serverId: number }>()
const termRef = ref<HTMLElement>()
const cmd = ref('')
let term: Terminal | null = null
let fit: FitAddon | null = null
let ws: WebSocket | null = null
let isFirstMessage = true
let observer: MutationObserver | null = null
let resizeObserver: ResizeObserver | null = null

const LIGHT_THEME = {
  background: '#ffffff', foreground: '#1a1a1a', cursor: '#1a1a1a',
  selectionBackground: '#d8d8d8',
  red: '#c0392b', green: '#2e7d32', yellow: '#a67c00', blue: '#1565c0',
  magenta: '#7b1fa2', cyan: '#00707a', white: '#5f6368',
  brightBlack: '#9aa0a8', brightRed: '#e74c3c', brightGreen: '#2e7d32',
  brightYellow: '#a67c00', brightCyan: '#00707a'
}
const DARK_THEME = {
  background: '#17191d', foreground: '#e6e8ec', cursor: '#e6e8ec',
  selectionBackground: '#3a3d45',
  red: '#f07167', green: '#7ec87e', yellow: '#e0b34d', blue: '#6aa9e9',
  magenta: '#c792ea', cyan: '#56c8d8', white: '#c9ccd1',
  brightBlack: '#6b7280', brightRed: '#ff8a80', brightGreen: '#a5d6a7',
  brightYellow: '#ffd54f', brightCyan: '#80deea'
}

const LEVEL_COLOR: Record<string, string> = {
  INFO: '36',
  WARN: '33',
  ERROR: '31',
  DEBUG: '90',
  TRACE: '90'
}

/** 剥离日志自带的 ANSI / § 颜色码，改由面板统一着色，避免颜色冲突 */
function stripAnsi(s: string): string {
  return s.replace(/\x1b\[[0-9;]*m/g, '').replace(/§[0-9a-fk-or]/gi, '')
}

/** 对消息体做语义着色：聊天、插件来源、玩家进出、死亡、关键事件 */
function paintBody(text: string): string {
  let t = text
  const chat = t.match(/^(<[^>]+>)(\s?)([\s\S]*)$/)
  if (chat) {
    return `\x1b[1;92m${chat[1]}\x1b[0m${chat[2]}\x1b[97m${chat[3]}\x1b[0m`
  }
  const plugin = t.match(/^(\[[A-Za-z0-9_.\-\s]{1,24}\])(\s?)([\s\S]*)$/)
  if (plugin) {
    return `\x1b[35m${plugin[1]}\x1b[0m${plugin[2]}${paintKeywords(plugin[3])}`
  }
  return paintKeywords(t)
}

function paintKeywords(text: string): string {
  if (/joined the game/i.test(text)) {
    return `\x1b[92m${text}\x1b[0m`
  }
  if (/left the game/i.test(text)) {
    return `\x1b[93m${text}\x1b[0m`
  }
  if (/was slain|was shot|drowned|blew up|fell |hit the ground|died|burned|withered|starved|suffocated|was killed/i.test(text)) {
    return `\x1b[33m${text}\x1b[0m`
  }
  if (/Done \(|Starting minecraft server|RCON running|Preparing level|Loading properties/i.test(text)) {
    return `\x1b[96m${text}\x1b[0m`
  }
  return text
}

function colorize(text: string): string {
  return text
    .split('\n')
    .filter((line) => !/Thread RCON Client .*(started|shutting down)/.test(line))
    .map((raw) => {
      const line = stripAnsi(raw)
      if (!line.trim()) return line
      const m = line.match(/^\[(\d{2}:\d{2}:\d{2})\s+(INFO|WARN|ERROR|DEBUG|TRACE)\]:?\s?([\s\S]*)$/)
      if (m) {
        const [, ts, lvl, rest] = m
        const lc = LEVEL_COLOR[lvl] || '37'
        return `\x1b[90m[${ts}]\x1b[0m \x1b[1;${lc}m${lvl}\x1b[0m\x1b[90m:\x1b[0m ${paintBody(rest)}`
      }
      if (/^\s+at [\w.$]+\(/.test(line) || /Caused by:/.test(line)) {
        return `\x1b[31m${line}\x1b[0m`
      }
      if (/\bERROR\b/.test(line)) {
        return `\x1b[31m${line}\x1b[0m`
      }
      if (/\bWARN\b/.test(line)) {
        return `\x1b[33m${line}\x1b[0m`
      }
      return paintBody(line)
    })
    .join('\n')
}

function writeIncremental(text: string) {
  if (!term) return
  if (isFirstMessage) {
    term.reset()
    isFirstMessage = false
  }
  term.write(colorize(text))
}

function applyTheme() {
  if (term) {
    term.options.theme = currentTheme() === 'dark' ? DARK_THEME : LIGHT_THEME
  }
}

function onResize() {
  requestAnimationFrame(() => {
    try {
      fit?.fit()
    } catch (e) {
    }
  })
}

onMounted(() => {
  term = new Terminal({
    convertEol: true,
    fontSize: 13,
    fontFamily: 'Consolas, monospace',
    theme: currentTheme() === 'dark' ? DARK_THEME : LIGHT_THEME
  })
  fit = new FitAddon()
  term.loadAddon(fit)
  term.open(termRef.value!)
  fit.fit()
  term.writeln('\x1b[90m[面板] 正在连接控制台...\x1b[0m')

  const proto = location.protocol === 'https:' ? 'wss' : 'ws'
  const token = localStorage.getItem('mc_token') || ''
  ws = new WebSocket(`${proto}://${location.host}/ws/console/${props.serverId}?token=${encodeURIComponent(token)}`)
  isFirstMessage = true
  ws.onmessage = (e) => writeIncremental(e.data)
  ws.onclose = () => {
    term?.writeln('\r\n\x1b[31m[面板] 控制台连接已断开\x1b[0m')
  }
  ws.onerror = () => {
    term?.writeln('\r\n\x1b[31m[面板] 控制台连接错误\x1b[0m')
  }
  window.addEventListener('resize', onResize)

  resizeObserver = new ResizeObserver(onResize)
  resizeObserver.observe(termRef.value!)

  observer = new MutationObserver(applyTheme)
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
})

function send() {
  const text = cmd.value.trim()
  if (!text || !ws || ws.readyState !== WebSocket.OPEN) {
    return
  }
  term?.writeln(`\x1b[1;96m> ${text}\x1b[0m`)
  ws.send(text)
  cmd.value = ''
}

onBeforeUnmount(() => {
  ws?.close()
  term?.dispose()
  observer?.disconnect()
  resizeObserver?.disconnect()
  window.removeEventListener('resize', onResize)
})
</script>

<style scoped>
.console-panel {
  display: flex;
  flex-direction: column;
  height: 65vh;
}
.term {
  flex: 1;
  background: var(--mc-bg);
  border: 1px solid var(--mc-border);
  overflow: hidden;
  min-height: 0;
}
.cmd-bar {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}
.cmd-bar .el-input {
  flex: 1;
}
</style>
