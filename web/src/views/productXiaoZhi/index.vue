<template>
  <div class="product-container">
    <HeaderCard :device="deviceStats" />
    <a-alert v-if="statsError" :message="statsError" type="error" show-icon />
    <div class="product-content">
      <div class="action-bar">
        <product @created="handleCreated" />
      </div>
      <Mytable ref="table" @unbound="refreshStats" />
    </div>
  </div>
</template>

<script setup>
import HeaderCard from './HeaderCard.vue'
import product from './product.vue'
import Mytable from './Mytable.vue'
import { onMounted, onUnmounted, ref } from 'vue'
import { getXiaoZhiManagerStats } from '@/api/xiaoZhi'

const table = ref(null)
const deviceStats = ref({ num: 0, connected: 0, disconnected: 0 })
const statsError = ref('')
let requestSequence = 0
let requestPending = false
let intervalId

const refreshStats = async () => {
  const requestId = ++requestSequence
  requestPending = true
  try {
    const { data: result } = await getXiaoZhiManagerStats()
    if (requestId !== requestSequence) return
    if (result.errorCode !== 200) {
      throw new Error(result.errorMsg || '加载小智设备统计失败')
    }
    const { total, connected, disconnected } = result.data
    deviceStats.value = { num: total, connected, disconnected }
    statsError.value = ''
  } catch (error) {
    if (requestId === requestSequence) {
      statsError.value = error.message || '加载小智设备统计失败'
    }
  } finally {
    if (requestId === requestSequence) requestPending = false
  }
}

const handleCreated = () => {
  table.value?.refresh()
  refreshStats()
}

onMounted(() => {
  refreshStats()
  intervalId = setInterval(() => {
    if (!requestPending) refreshStats()
  }, 5000)
})

onUnmounted(() => {
  clearInterval(intervalId)
  requestSequence += 1
})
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
