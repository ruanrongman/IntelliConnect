<template>
  <div class="model-container">
    <HeaderCard :device="homeData"/>
    <div class="model-content">
      <div class="model-bar">
        <addMemory @created="table?.refresh()" />
        <ProductFilter
          id="long-memory-product-filter"
          search-by-id
          omit-label
          @change="table?.filterByProduct($event)"
        />
      </div>
      <Mytable ref="table" />
    </div>
  </div>
</template>

<script setup>
import HeaderCard from './HeaderCard.vue'
import addMemory from './add_memory.vue'
import Mytable from './Mytable.vue';
import ProductFilter from '@/components/ProductFilter.vue'
import { getConnectedNum } from '@/api/connectedNum'
import { reactive, ref, onUnmounted } from 'vue'
const table = ref(null)
let homeData = reactive({
      num: 0,
      connected: 0,
      disconnected: 0
    })

let intervalId = setInterval(  //设置定时器，1s更新一次
	function(){
    //option.series[0].data[0] = option.series[0].data[0]+5
    //console.log(option)
		//setOption(option)
    getConnectedNum().then((res) => {
          const { data ,errorCode} = res.data
          if(errorCode==2001){
           router.push('/login')
          }else if(errorCode==200){
            const {num,connectedNum,disconnectedNum} = data.data
            homeData.num = num
            homeData.connected = connectedNum
            homeData.disconnected = disconnectedNum
            console.log(num)
          }
         
        })
        .catch((err) => {
          console.log(err)
        })
	},5000
);
onUnmounted(() => {
  clearInterval(intervalId)
  console.log(`the component is now unmounted.`)
})
</script>
<style lang="scss" scoped>
  .model-container {
    padding: 24px;
    background-color: #f0f2f5;
    min-height: 100vh;

  .model-content {
    background: #fff;
    border-radius: 12px;
    padding: 24px;
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.06);

  .model-bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 16px;
      margin-bottom: 24px;
      padding-bottom: 24px;
      border-bottom: 1px solid #f0f0f0;
    }
  }
}
</style>
