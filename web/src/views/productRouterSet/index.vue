<template>
  <div class="product-container">
    <HeaderCard :device="homeData" />
    <div class="product-content">
      <div class="action-bar">
        <a-button type="primary" @click="openEditor()">新建配置</a-button>
      </div>
      <Mytable :records="records" @edit="openEditor" @delete="removeConfig" />
      <ConfigForm
        v-model:open="editorOpen"
        :record="editingRecord"
        :configured-products="configuredProducts"
        @refresh="refreshConfigs"
      />
    </div>
  </div>
</template>

<script setup>
import HeaderCard from './HeaderCard.vue'
import ConfigForm from './product.vue'
import Mytable from './Mytable.vue'
import { getConnectedNum } from '@/api/connectedNum'
import { getProductRouterSet, deleteProductRouterSet } from '@/api/productRouterSet'
import { message } from 'ant-design-vue'
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'

const homeData = reactive({ num: 0, connected: 0, disconnected: 0 })
const records = ref([])
const configuredProducts = computed(() => records.value.map((record) => record.productId))
const editorOpen = ref(false)
const editingRecord = ref(null)

let configPoll
let statsPoll
let configRequest = 0
let loadingConfigs = false

onMounted(() => {
  refreshConfigs()
  refreshStats()
  configPoll = setInterval(() => {
    if (!loadingConfigs) refreshConfigs()
  }, 1000)
  statsPoll = setInterval(refreshStats, 5000)
})
onUnmounted(() => {
  clearInterval(configPoll)
  clearInterval(statsPoll)
})

function openEditor(record = null) {
  editingRecord.value = record
  editorOpen.value = true
}

async function refreshConfigs() {
  const request = ++configRequest
  loadingConfigs = true
  try {
    const { data } = await getProductRouterSet()
    if (request === configRequest) {
      records.value = data.errorCode === 200 && Array.isArray(data.data) ? data.data : []
    }
  } catch (error) {
    console.error(error)
  } finally {
    if (request === configRequest) loadingConfigs = false
  }
}

async function refreshStats() {
  try {
    const { data } = await getConnectedNum()
    if (data.errorCode === 200) {
      const { num, connectedNum, disconnectedNum } = data.data.data
      Object.assign(homeData, { num, connected: connectedNum, disconnected: disconnectedNum })
    }
  } catch (error) {
    console.error(error)
  }
}

async function removeConfig(id) {
  try {
    const { data } = await deleteProductRouterSet({ id })
    if (data.errorCode === 200) {
      message.success('删除成功')
      refreshConfigs()
    } else {
      message.error('删除失败')
    }
  } catch {
    message.error('删除失败，请重试')
  }
}
</script>

<style lang="scss" scoped>
.product-container {
  padding: 24px;
  background-color: #f0f2f5;
  min-height: 100vh;

  .product-content {
    background: #fff;
    border-radius: 8px;
    padding: 24px;
    box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03);

    .action-bar {
      margin-bottom: 24px;
      padding-bottom: 24px;
      border-bottom: 1px solid #f0f0f0;
    }
  }
}
</style>
