<template>
  <main class="file-download">
    <h1>下载工作区文件</h1>
    <p class="file-name">{{ fileName }}</p>
    <p v-if="loading" role="status">正在获取文件…</p>
    <p v-else-if="error" role="alert">{{ error }}</p>
    <template v-else-if="url">
      <p role="status">文件已准备好。如果浏览器没有开始下载，请点下方按钮。</p>
      <a ref="downloadLink" class="download-button" :href="url" :download="fileName">下载文件</a>
    </template>
    <button v-if="error && valid" class="download-button" type="button" @click="prepareDownload">重试</button>
  </main>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useStore } from 'vuex'
import { fetchWorkspaceFile, workspaceError } from '@/api/workspace'

const route = useRoute()
const router = useRouter()
const store = useStore()
const url = ref('')
const error = ref('')
const loading = ref(false)
const downloadLink = ref(null)
let requestId = 0

const fileName = computed(() => typeof route.query.name === 'string' && route.query.name.trim()
  ? route.query.name
  : '工作区文件')
const valid = computed(() => {
  const { productId, chatId, fileId } = route.query
  return typeof productId === 'string' && /^[1-9]\d*$/.test(productId) &&
    typeof chatId === 'string' && !!chatId && typeof fileId === 'string' && !!fileId
})

function releaseUrl() {
  if (url.value) URL.revokeObjectURL(url.value)
  url.value = ''
}

async function prepareDownload() {
  const current = ++requestId
  releaseUrl()
  error.value = ''
  loading.value = false
  if (!valid.value) {
    error.value = '下载链接缺少文件信息，请在小程序中重新复制。'
    return
  }
  const { productId, chatId, fileId, name } = route.query
  loading.value = true
  try {
    const blob = await fetchWorkspaceFile(fileId, { productId, chatId })
    if (current !== requestId) return
    url.value = URL.createObjectURL(blob)
    loading.value = false
    await nextTick()
    if (current === requestId) downloadLink.value?.click()
  } catch (err) {
    if (current !== requestId) return
    if (err.errorCode === 2001 || err.response?.status === 401) {
      store.commit('auth/CLEAR_AUTH')
      await router.replace({ name: 'Login', query: { productId, chatId, fileId, name, resume: 'workspace-download' } })
      return
    }
    const detail = await workspaceError(err)
    if (current === requestId) error.value = detail
  } finally {
    if (current === requestId) loading.value = false
  }
}

watch(() => route.query, prepareDownload, { immediate: true })
onBeforeUnmount(() => {
  requestId++
  releaseUrl()
})
</script>

<style scoped>
.file-download {
  box-sizing: border-box;
  width: min(100% - 32px, 480px);
  margin: 48px auto;
  padding: 24px;
  border: 1px solid #e7e7e7;
  border-radius: 12px;
  background: #fff;
  overflow-wrap: anywhere;
}
.file-download h1 { font-size: 22px; }
.file-name { font-weight: 600; }
.download-button {
  display: inline-block;
  padding: 12px 18px;
  border: 0;
  border-radius: 8px;
  background: #1aad19;
  color: #fff;
  cursor: pointer;
}
</style>
