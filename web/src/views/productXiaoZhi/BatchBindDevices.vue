<template>
  <a-button @click="openDialog">批量绑定设备</a-button>
  <a-modal
    v-model:open="visible"
    title="批量绑定设备"
    width="640px"
    ok-text="开始绑定"
    cancel-text="关闭"
    :confirm-loading="importing"
    :ok-button-props="{ disabled: !file || Boolean(result) }"
    :cancel-button-props="{ disabled: importing }"
    :closable="!importing"
    :keyboard="!importing"
    :mask-closable="!importing"
    @ok="submit"
  >
    <a-space direction="vertical" :size="16" class="import-content">
      <div>
        下载模板并替换示例行，填写 MAC 地址、设备昵称和已有的产品名称。
        每个 .xlsx 文件最多 100 台设备，文件大小不超过 1 MB。
      </div>
      <a-space wrap>
        <a-button :loading="downloading" @click="downloadTemplate">下载模板</a-button>
        <a-upload
          accept=".xlsx"
          :before-upload="selectFile"
          :disabled="importing"
          :show-upload-list="false"
        >
          <a-button :disabled="importing">选择文件</a-button>
        </a-upload>
        <a-typography-text v-if="file">{{ file.name }}</a-typography-text>
      </a-space>
      <a-alert v-if="errorMessage" :message="errorMessage" type="error" show-icon />
      <template v-if="result">
        <a-alert
          :message="`绑定成功 ${result.successCount} 台，失败 ${result.failedCount} 台`"
          :description="result.successCount > 0 ? '请重启已绑定的设备使绑定生效。' : undefined"
          :type="result.failedCount > 0 ? 'warning' : 'success'"
          show-icon
        />
        <a-table
          v-if="result.failedCount"
          :columns="columns"
          :data-source="result.errors"
          :pagination="{ pageSize: 5, showSizeChanger: false }"
          row-key="rowNumber"
          size="small"
        />
      </template>
    </a-space>
  </a-modal>
</template>

<script setup>
import { ref } from 'vue'
import { message } from 'ant-design-vue'
import { getXiaoZhiImportTemplate, importXiaoZhiDevices } from '@/api/xiaoZhi'

const emit = defineEmits(['created'])
const visible = ref(false)
const file = ref(null)
const result = ref(null)
const errorMessage = ref('')
const downloading = ref(false)
const importing = ref(false)
const columns = [
  { title: 'Excel 行号', dataIndex: 'rowNumber', width: 100 },
  { title: 'MAC 地址', dataIndex: 'mac', width: 175, ellipsis: true },
  { title: '失败原因', dataIndex: 'message' },
]

function openDialog() {
  file.value = null
  result.value = null
  errorMessage.value = ''
  visible.value = true
}

function selectFile(selectedFile) {
  file.value = null
  result.value = null
  errorMessage.value = ''
  if (!/\.xlsx$/i.test(selectedFile.name)) {
    errorMessage.value = '请上传 .xlsx 文件'
  } else if (selectedFile.size > 1024 * 1024) {
    errorMessage.value = 'Excel 文件不能超过 1 MB'
  } else {
    file.value = selectedFile
  }
  return false
}

async function downloadTemplate() {
  downloading.value = true
  try {
    const { data } = await getXiaoZhiImportTemplate()
    if (data.type.includes('json')) {
      const error = JSON.parse(await data.text())
      throw new Error(error.errorMsg || '下载模板失败')
    }
    const url = URL.createObjectURL(data)
    const link = document.createElement('a')
    link.href = url
    link.download = '小智设备批量绑定模板.xlsx'
    document.body.appendChild(link)
    link.click()
    link.remove()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch (error) {
    message.error(error.message || '下载模板失败')
  } finally {
    downloading.value = false
  }
}

async function submit() {
  if (!file.value || importing.value || result.value) return
  importing.value = true
  errorMessage.value = ''
  try {
    const { data } = await importXiaoZhiDevices(file.value)
    if (data.errorCode !== 200) {
      throw new Error(data.errorMsg || '批量绑定失败')
    }
    result.value = data.data
    if (result.value.successCount > 0) emit('created')
  } catch (error) {
    errorMessage.value =
      error.response?.status === 413
        ? 'Excel 文件不能超过 1 MB'
        : error.response?.data?.errorMsg || error.message || '批量绑定失败'
  } finally {
    importing.value = false
  }
}
</script>

<style scoped>
.import-content {
  display: flex;
}
</style>
