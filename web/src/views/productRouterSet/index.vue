<template>
  <div class="product-container">
    <HeaderCard :device="homeData" />
    <div class="product-content">
      <div class="action-bar">
        <a-button type="primary" @click="openEditor()">新建配置</a-button>
        <ProductFilter id="router-product-filter" omit-label @change="filterByProduct" />
      </div>
      <a-alert v-if="loadError" :message="loadError" type="error" show-icon />
      <Mytable
        :records="records"
        :pagination="pagination"
        :loading="loading"
        @change="changePage"
        @edit="openEditor"
        @delete="confirmRemoveConfig"
      />
      <ConfigForm
        v-model:open="editorOpen"
        :record="editingRecord"
        @refresh="refreshConfigs()"
      />
    </div>
  </div>
</template>

<script setup>
import HeaderCard from './HeaderCard.vue'
import ConfigForm from './product.vue'
import Mytable from './Mytable.vue'
import { getConnectedNum } from '@/api/connectedNum'
import ProductFilter from '@/components/ProductFilter.vue'
import { getProductRouterSetPage, deleteProductRouterSet } from '@/api/productRouterSet'
import { useProductTablePage } from '@/hooks/useProductTablePage'
import { confirmDeletion } from '@/utils/confirmDeletion'
import { message } from 'ant-design-vue'
import { onMounted, onUnmounted, reactive, ref } from 'vue'

const homeData = reactive({ num: 0, connected: 0, disconnected: 0 })
const { records, pagination, loading, loadError, changePage, filterByProduct, refresh: refreshConfigs } =
  useProductTablePage(getProductRouterSetPage, 5)
const editorOpen = ref(false)
const editingRecord = ref(null)

let statsPoll

onMounted(() => {
  refreshStats()
  statsPoll = setInterval(refreshStats, 5000)
})
onUnmounted(() => {
  clearInterval(statsPoll)
})

function openEditor(record = null) {
  editingRecord.value = record
  editorOpen.value = true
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

function confirmRemoveConfig({ id, productId, productName }) {
  const product = productName ? `「${productName}」` : ` ID 为 ${productId} 的产品`
  confirmDeletion(`${product}的语义路由配置`, () => removeConfig(id))
}

async function removeConfig(id) {
  try {
    const { data } = await deleteProductRouterSet({ id })
    if (data.errorCode === 200) {
      message.success('删除成功')
      refreshConfigs()
    } else {
      message.error(data.errorMsg || '删除失败')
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
      display: flex;
      flex-wrap: wrap;
      gap: 16px;
      margin-bottom: 24px;
      padding-bottom: 24px;
      border-bottom: 1px solid #f0f0f0;
    }
  }
}
</style>
