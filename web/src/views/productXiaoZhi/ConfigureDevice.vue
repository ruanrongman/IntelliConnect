<template>
  <a-button @click="show"><UsbOutlined />配置设备</a-button>
  <a-modal
    :open="visible"
    :footer="null"
    :width="1060"
    :closable="!busy"
    :mask-closable="false"
    :keyboard="!busy"
    @cancel="close"
  >
    <template #title><UsbOutlined /> 配置设备</template>
    <p>通过 USB 将小智 OTA 服务器地址写入设备，保留 Wi-Fi 和其他设置。</p>
    <div class="device-grid">
      <div class="settings">
        <a-alert type="info" show-icon message="开始之前">
          <template #description>
            使用桌面 Chrome 或 Edge（支持 Web Serial），通过 USB 数据线连接已烧录小智固件的设备。
            关闭其他串口工具，必要时按住 BOOT 并点按 RESET。
          </template>
        </a-alert>
        <a-alert v-if="unsupported" type="warning" :message="unsupported" show-icon />
        <div>
          <strong>OTA 服务器</strong>
          <div class="address">
            <code>{{ url || (loading ? '正在获取地址…' : '地址不可用') }}</code>
            <a-button v-if="url" type="link" size="small" @click="copy"
              ><CopyOutlined />复制</a-button
            >
            <a-button v-else type="link" :loading="loading" @click="fetchUrl">重试</a-button>
          </div>
          <a-alert
            v-if="loopback"
            type="warning"
            show-icon
            message="回环地址指向设备自身，请将后端 baseurl 改为设备可访问的 IP 或域名。"
          />
        </div>
        <div class="confirm">
          <div
            >写入位置 · NVS
            <code>{{ partition ? hex(partition.offset) : '连接后识别' }} · wifi/ota_url</code></div
          >
          <a-checkbox v-model:checked="confirmed" :disabled="!connected || busy">
            我已确认设备、OTA 地址和写入位置
          </a-checkbox>
        </div>
        <a-steps
          direction="vertical"
          size="small"
          :current="step"
          :status="error ? 'error' : 'process'"
        >
          <a-step title="连接设备" />
          <a-step title="更新配置" />
          <a-step title="写入设备" :description="progress" />
        </a-steps>
        <a-alert v-if="error" type="error" :message="error" show-icon />
        <a-alert v-else-if="done" type="success" :message="done" show-icon />
        <a-space wrap>
          <a-button
            v-if="!connected"
            type="primary"
            :loading="busy"
            :disabled="!!unsupported || !url"
            @click="connect"
          >
            {{ busy ? '正在连接' : done ? '连接下一台' : error ? '重试连接' : '连接设备' }}
          </a-button>
          <template v-else>
            <a-button type="primary" :loading="busy" :disabled="!confirmed" @click="start">
              {{ busy ? '配置中，请勿拔线' : '开始配置' }}
            </a-button>
            <a-button :disabled="busy" @click="disconnect">断开连接</a-button>
          </template>
        </a-space>
      </div>
      <section class="terminal">
        <header>
          <span><a-badge :status="connected ? 'success' : 'default'" /> 设备串口日志</span>
          <button type="button" @click="logs = []">清空</button>
        </header>
        <div ref="output" class="output" role="log">
          <span v-if="!logs.length">连接设备后，这里会显示串口操作日志。</span>
          <div v-for="(line, index) in logs" :key="index">{{ line }}</div>
        </div>
      </section>
    </div>
  </a-modal>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { message } from 'ant-design-vue'
import ASteps, { Step as AStep } from 'ant-design-vue/es/steps'
import ABadge from 'ant-design-vue/es/badge'
import { UsbOutlined, CopyOutlined } from '@ant-design/icons-vue'
import { getXiaoZhiConfig } from '@/api/xiaoZhi'
import { configure, identify, hex } from './deviceFlash.mjs'
import { DeviceError, encodeUrl } from './nvs.mjs'

const visible = ref(false)
const loading = ref(false)
const busy = ref(false)
const confirmed = ref(false)
const url = ref('')
const partition = ref(null)
const connected = computed(() => !!partition.value)
const logs = ref([])
const output = ref(null)
const step = ref(0)
const progress = ref('')
const done = ref('')
const error = ref('')
const unsupported = !window.isSecureContext
  ? 'Web Serial 需要安全环境，请通过 HTTPS 或 localhost 访问。'
  : !navigator.serial
  ? '浏览器不支持 Web Serial，请使用桌面 Chrome 或 Edge。'
  : ''
const loopback = computed(
  () => url.value && /^(localhost|127\..*|\[::1\]|0\.0\.0\.0)$/i.test(new URL(url.value).hostname)
)
let port, transport, loader
let requestId = 0

function log(text) {
  logs.value.push('[' + new Date().toLocaleTimeString() + '] ' + text)
  if (logs.value.length > 300) logs.value.shift()
  nextTick(() => {
    if (output.value) output.value.scrollTop = output.value.scrollHeight
  })
}

async function fetchUrl() {
  const id = ++requestId
  loading.value = true
  error.value = ''
  try {
    const { data } = await getXiaoZhiConfig()
    if (id !== requestId) return
    const address = data.data?.otaUrl
    if (data.errorCode !== 200 || !address || !new URL(address).hostname) throw new Error()
    encodeUrl(address)
    url.value = address
  } catch (e) {
    if (id === requestId)
      error.value = e instanceof DeviceError ? e.message : '获取 OTA 地址失败，请重试'
  } finally {
    if (id === requestId) loading.value = false
  }
}

function reset() {
  step.value = 0
  error.value = done.value = progress.value = ''
  confirmed.value = false
}

function show() {
  reset()
  visible.value = true
  logs.value = []
  url.value = ''
  fetchUrl()
}

async function copy() {
  try {
    await navigator.clipboard.writeText(url.value)
    message.success('已复制 OTA 地址')
  } catch {
    message.warning('请手动选择地址复制')
  }
}

function lost() {
  log('串口已断开')
  if (!busy.value) {
    error.value = '连接已断开，请重新连接设备'
    disconnect()
  }
}

async function disconnect() {
  const previous = transport
  port?.removeEventListener('disconnect', lost)
  port = transport = loader = null
  partition.value = null
  confirmed.value = false
  if (!done.value && !error.value) step.value = 0
  if (previous) {
    try {
      await previous.disconnect()
      log('已释放串口')
    } catch {
      log('串口已断开或无法关闭，请检查设备连接')
    }
  }
}

async function connect() {
  if (busy.value || !url.value || unsupported) return
  reset()
  busy.value = true
  try {
    const selected = await navigator.serial.requestPort()
    if (!visible.value) return
    port = selected
    port.addEventListener('disconnect', lost)
    log('正在连接下载模式…')
    const { ESPLoader, Transport } = await import('esptool-js/bundle.js')
    transport = new Transport(port)
    // Only forward known status messages. Never print raw packets, eFuses or NVS values.
    const ignore = () => undefined
    const terminal = { clean: ignore, write: ignore, writeLine: ignore }
    loader = new ESPLoader({ transport, baudrate: 115200, terminal })
    partition.value = await identify(loader, log)
    step.value = 1
    log('请核对地址并确认写入位置')
  } catch (e) {
    if (e.name === 'NotFoundError' && !port) log('已取消串口选择')
    else {
      error.value =
        e instanceof DeviceError ? e.message : '连接或读取失败，请检查串口占用和下载模式'
      log(error.value)
    }
    await disconnect()
  } finally {
    busy.value = false
  }
}

function guard(event) {
  event.preventDefault()
  event.returnValue = true
}

async function start() {
  if (busy.value || !confirmed.value || !connected.value) return
  busy.value = true
  window.addEventListener('beforeunload', guard)
  try {
    await configure(loader, partition.value, url.value, log, (count, total) => {
      step.value = 2
      progress.value = count === total ? '正在校验' : '正在写入扇区 ' + (count + 1) + ' / ' + total
    })
    step.value = 3
    progress.value = '已校验'
    log('正在重启设备')
    try {
      await loader.after('hard_reset')
      done.value = '配置完成，已发送重启指令。如未启动，请按 RESET。'
    } catch {
      done.value = '配置已校验，请手动按 RESET 重启设备。'
    }
    log(done.value)
  } catch (e) {
    progress.value = ''
    error.value = e instanceof DeviceError ? e.message : '无法读取或解析设备配置，请重新连接'
    log(error.value)
  } finally {
    window.removeEventListener('beforeunload', guard)
    await disconnect()
    busy.value = false
  }
}

function close() {
  if (busy.value) return
  visible.value = false
  requestId++
  disconnect()
}

onBeforeRouteLeave(() => !busy.value)
onBeforeUnmount(close)
</script>

<style scoped>
.device-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 22px;
}
.settings {
  min-width: 0;
  display: grid;
  gap: 16px;
}
.address,
.terminal header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.address {
  gap: 6px;
  margin: 6px 0;
  overflow-wrap: anywhere;
}
.confirm {
  border: 1px solid #faad14;
  border-radius: 8px;
  padding: 12px;
}
.confirm div {
  margin-bottom: 10px;
}
.terminal {
  background: #0c1624;
  color: #dae4ee;
  border-radius: 10px;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.terminal header {
  padding: 14px 18px;
  border-bottom: 1px solid #293849;
}
.terminal button {
  color: #80bcff;
  background: none;
  border: none;
  cursor: pointer;
}
.output {
  flex: 1 1 0;
  min-height: 220px;
  overflow: auto;
  padding: 18px;
  font: 13px/1.9 Consolas, monospace;
  overflow-wrap: anywhere;
}
.output span {
  color: #97a8bd;
}
@media (max-width: 760px) {
  .device-grid {
    grid-template-columns: 1fr;
  }
}
</style>
