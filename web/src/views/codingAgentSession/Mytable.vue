<template>
  <div class="table-container">
    <a-table :columns="columns" :data-source="dataSource" :pagination="pagination">
      <template #status="{ record }">
        <a-tag :color="getStatusMeta(record.finalStatus).color" class="status-tag">
          <span class="status-dot" :class="`status-dot-${getStatusMeta(record.finalStatus).tone}`"></span>
          {{ getStatusMeta(record.finalStatus).label }}
        </a-tag>
      </template>

      <template #action="{ record }">
        <a-space>
          <a-button type="link" @click="handleEdit(record)">
            <template #icon><EditOutlined /></template>
            修改
          </a-button>
          <a-button type="link" danger @click="handleDelete(record)">
            <template #icon><DeleteOutlined /></template>
            删除
          </a-button>
        </a-space>
      </template>
    </a-table>

    <a-modal
      v-model:visible="editVisible"
      title="修改编码代理会话"
      :footer="null"
      @cancel="handleEditCancel"
    >
      <a-form :model="editForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 16 }" @finish="handleEditSubmit">
        <a-form-item
          label="代理设备"
          name="agentId"
          :rules="[{ required: true, message: '请选择代理设备!' }]"
        >
          <a-select
            v-model:value="editForm.agentId"
            :options="agentOptions"
            :loading="agentOptionsLoading"
            show-search
            option-filter-prop="label"
            placeholder="请选择代理设备"
            allowClear
          />
        </a-form-item>
        <a-form-item
          label="sessionId"
          name="sessionId"
          :rules="[{ required: true, message: '请输入sessionId!' }]"
        >
          <a-input v-model:value="editForm.sessionId" />
        </a-form-item>
        <a-form-item label="cwd" name="cwd" :rules="[{ required: true, message: '请输入cwd!' }]">
          <a-input v-model:value="editForm.cwd" />
        </a-form-item>
        <a-form-item
          label="状态"
          name="finalStatus"
          :rules="[{ required: true, message: '请选择状态!' }]"
        >
          <a-select
            v-model:value="editForm.finalStatus"
            :options="statusOptions"
            placeholder="请选择状态"
            allowClear
          />
        </a-form-item>
        <a-form-item :wrapper-col="{ offset: 8, span: 16 }">
          <a-button @click="handleEditCancel">取消</a-button>
          <a-button type="primary" html-type="submit" style="margin-left: 8px">提交</a-button>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { message, Modal } from 'ant-design-vue'
import { EditOutlined, DeleteOutlined } from '@ant-design/icons-vue'
import { getCodingAgentDeviceOptions } from '@/api/codingAgentDevice'
import {
  getCodingAgentSession,
  putCodingAgentSession,
  deleteCodingAgentSession,
} from '@/api/codingAgentSession'

const router = useRouter()
const pagination = { pageSize: 5 }
const dataSource = ref([])
const agentOptions = ref([])
const agentOptionsLoading = ref(false)
const editVisible = ref(false)

const statusOptions = [
  { value: 'READY', label: 'READY' },
  { value: 'THINKING', label: 'THINKING' },
  { value: 'WORKING', label: 'WORKING' },
  { value: 'PROCESSING', label: 'PROCESSING' },
  { value: 'WARNING', label: 'WARNING' },
  { value: 'FINISHED', label: 'FINISHED' },
  { value: 'ERROR', label: 'ERROR' },
  { value: 'OFFLINE', label: 'OFFLINE' },
]

const editForm = reactive({
  id: null,
  agentId: null,
  sessionId: '',
  cwd: '',
  finalStatus: '',
})

const columns = [
  { title: 'ID', dataIndex: 'id', key: 'id' },
  { title: '代理设备ID', dataIndex: 'agentId', key: 'agentId' },
  { title: 'sessionId', dataIndex: 'sessionId', key: 'sessionId' },
  { title: 'cwd', dataIndex: 'cwd', key: 'cwd' },
  { title: '状态', dataIndex: 'finalStatus', key: 'finalStatus', slots: { customRender: 'status' } },
  { title: '更新时间', dataIndex: 'lastUpdate', key: 'lastUpdate' },
  { title: '操作', key: 'action', slots: { customRender: 'action' } },
]

const statusMetaMap = {
  READY: { label: 'READY', color: 'default', tone: 'default' },
  THINKING: { label: 'THINKING', color: 'processing', tone: 'processing' },
  WORKING: { label: 'WORKING', color: 'processing', tone: 'processing' },
  PROCESSING: { label: 'PROCESSING', color: 'processing', tone: 'processing' },
  WARNING: { label: 'WARNING', color: 'warning', tone: 'warning' },
  FINISHED: { label: 'FINISHED', color: 'success', tone: 'success' },
  ERROR: { label: 'ERROR', color: 'error', tone: 'error' },
  OFFLINE: { label: 'OFFLINE', color: 'default', tone: 'offline' },
}

const getStatusMeta = (status) =>
  statusMetaMap[status] || { label: status || 'UNKNOWN', color: 'default', tone: 'default' }

const formatLocalDateTime = (value) => {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return value
  }
  const pad = (num) => String(num).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(
    date.getHours()
  )}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

const fetchCodingAgentDevice = async () => {
  if (agentOptionsLoading.value) return
  agentOptionsLoading.value = true
  try {
    agentOptions.value = await getCodingAgentDeviceOptions()
  } catch (error) {
    message.error(error.message || '加载代理设备失败')
  } finally {
    agentOptionsLoading.value = false
  }
}

const fetchCodingAgentSession = () => {
  getCodingAgentSession()
    .then((res) => {
      const { data, errorCode } = res.data
      if (errorCode === 2001) {
        router.push('/login')
        return
      }
      if (errorCode === 200 && Array.isArray(data)) {
        dataSource.value = data.map((item, index) => ({
          key: index,
          id: item.id,
          agentId: item.agentId,
          sessionId: item.sessionId,
          cwd: item.cwd,
          finalStatus: item.finalStatus,
          lastUpdate: formatLocalDateTime(item.lastUpdate),
        }))
      } else {
        dataSource.value = []
      }
    })
    .catch((err) => {
      console.log(err)
    })
}

let intervalId

onMounted(() => {
  fetchCodingAgentSession()
  intervalId = setInterval(fetchCodingAgentSession, 5000)
})

onUnmounted(() => {
  clearInterval(intervalId)
})

const handleEdit = (record) => {
  fetchCodingAgentDevice()
  editForm.id = record.id
  editForm.agentId = record.agentId
  editForm.sessionId = record.sessionId
  editForm.cwd = record.cwd
  editForm.finalStatus = record.finalStatus
  editVisible.value = true
}

const handleEditSubmit = () => {
  putCodingAgentSession({
    id: editForm.id,
    agentId: editForm.agentId,
    sessionId: editForm.sessionId,
    cwd: editForm.cwd,
    finalStatus: editForm.finalStatus,
  })
    .then((res) => {
      const { errorCode } = res.data
      if (errorCode === 200) {
        message.success('修改成功')
        editVisible.value = false
        fetchCodingAgentSession()
      } else if (errorCode === 2001) {
        router.push('/login')
      } else {
        message.error('修改失败')
      }
    })
    .catch((err) => {
      console.log(err)
      message.error('修改失败')
    })
}

const handleEditCancel = () => {
  editVisible.value = false
}

const handleDelete = (record) => {
  Modal.confirm({
    title: '确认删除',
    content: '确定要删除这条编码代理会话记录吗？',
    okText: '删除',
    okType: 'danger',
    cancelText: '取消',
    onOk() {
      deleteCodingAgentSession({ id: record.id })
        .then((res) => {
          const { errorCode } = res.data
          if (errorCode === 200) {
            message.success('删除成功')
            fetchCodingAgentSession()
          } else if (errorCode === 2001) {
            router.push('/login')
          } else {
            message.error('删除失败')
          }
        })
        .catch((err) => {
          console.log(err)
          message.error('删除失败')
        })
    },
  })
}

defineExpose({
  fetchCodingAgentSession,
})
</script>

<style lang="scss" scoped>
.status-tag {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 92px;
  justify-content: center;
  border-radius: 4px;
  padding: 4px 8px;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.4;
}

.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #8c8c8c;
}

.status-dot-success {
  background: #52c41a;
}

.status-dot-processing {
  background: #1890ff;
}

.status-dot-warning {
  background: #faad14;
}

.status-dot-error {
  background: #ff4d4f;
}

.status-dot-offline {
  background: #8c8c8c;
}
</style>
