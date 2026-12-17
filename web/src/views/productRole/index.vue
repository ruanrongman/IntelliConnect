<template>
  <div class="product-container">
    <HeaderCard :device="homeData" />
    <a-alert v-if="statsError" :message="statsError" type="error" show-icon />
    <div class="product-content">
      <div class="action-bar">
        <product />
        <ProductFilter
          id="role-product-filter"
          search-by-id
          omit-label
          @change="selectedProductId = $event"
        />
      </div>
      <Mytable :product-id="selectedProductId" />
    </div>
  </div>
</template>

<script setup>
import HeaderCard from './HeaderCard.vue'
import product from './product.vue'
import Mytable from './Mytable.vue'
import ProductFilter from '@/components/ProductFilter.vue'
import { getXiaoZhiManagerStats } from '@/api/xiaoZhi'
import { onMounted, onUnmounted, reactive, ref } from 'vue'

const homeData = reactive({ num: 0, connected: 0, disconnected: 0 })
const selectedProductId = ref(undefined)
const statsError = ref('')
let statsPoll
let pending = false

async function refreshStats() {
  if (pending) return
  pending = true
  try {
    const { data: result } = await getXiaoZhiManagerStats()
    if (result.errorCode !== 200) {
      throw new Error(result.errorMsg || '加载小智设备统计失败')
    }
    const { total, connected, disconnected } = result.data
    Object.assign(homeData, { num: total, connected, disconnected })
    statsError.value = ''
  } catch (error) {
    statsError.value = error.message || '加载小智设备统计失败'
  } finally {
    pending = false
  }
}

onMounted(() => {
  refreshStats()
  statsPoll = setInterval(refreshStats, 5000)
})

onUnmounted(() => clearInterval(statsPoll))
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
