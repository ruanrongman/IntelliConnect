<template>
  <div class="product-filter">
    <label v-if="!omitLabel" :for="id">{{ searchById ? '按产品名称或 ID 检索' : '按产品名称检索' }}</label>
    <a-select
      :id="id"
      placeholder="选择产品"
      :options="options"
      :loading="loading"
      :filter-option="matchesProduct"
      class="product-select"
      :show-arrow="true"
      show-search
      allow-clear
      @change="$emit('change', $event)"
    >
      <template #notFoundContent>
        {{ loading ? '正在加载产品' : '没有匹配的产品' }}
      </template>
    </a-select>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { message } from 'ant-design-vue'
import { getProduct } from '@/api/product'

const props = defineProps({
  id: { type: String, required: true },
  searchById: Boolean,
  omitLabel: Boolean,
})
defineEmits(['change'])

const options = ref([])
const loading = ref(true)

function matchesProduct(input, option) {
  const keyword = input.trim().toLowerCase()
  return option.label.toLowerCase().includes(keyword) ||
    (props.searchById && String(option.value).includes(keyword))
}

onMounted(async () => {
  try {
    const { data: result } = await getProduct()
    if (result.errorCode !== 200) throw new Error(result.errorMsg || '获取产品列表失败')
    options.value = result.data.map(({ id, productName }) => ({
      value: id,
      label: productName || String(id),
    }))
  } catch (error) {
    message.error(error.message || '获取产品列表失败')
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.product-filter {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  max-width: 100%;
}

.product-select {
  width: 260px;
  max-width: 100%;
}
</style>
