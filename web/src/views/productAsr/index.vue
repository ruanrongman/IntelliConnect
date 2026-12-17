<template>
  <div class="product-container">
    <HeaderCard :device="homeData" />
    <div class="product-content">
      <div class="action-bar">
        <product @created="table?.refresh()" />
        <ProductFilter id="asr-product-filter" @change="table?.filterByProduct($event)" />
      </div>
      <Mytable ref="table" />
    </div>
  </div>
</template>

<script setup>
import HeaderCard from './HeaderCard.vue'
import product from './product.vue'
import Mytable from './Mytable.vue'
import ProductFilter from '@/components/ProductFilter.vue'
import { getConnectedNum } from '@/api/connectedNum'
import { reactive, ref, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'

const table = ref(null)
const router = useRouter()
let homeData = reactive({
  num: 0,
  connected: 0,
  disconnected: 0
})

let intervalId = setInterval(
  function () {
    getConnectedNum().then((res) => {
      const { data, errorCode } = res.data
      if (errorCode == 2001) {
        router.push('/login')
      } else if (errorCode == 200) {
        const { num, connectedNum, disconnectedNum } = data.data
        homeData.num = num
        homeData.connected = connectedNum
        homeData.disconnected = disconnectedNum
      }
    })
      .catch((err) => {
        console.log(err)
      })
  },
  5000
);
onUnmounted(() => {
  clearInterval(intervalId)
  console.log(`the component is now unmounted.`)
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
