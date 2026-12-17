<template>
  <a-modal
    :open="open"
    :title="editing ? '修改配置' : '新建配置'"
    ok-text="保存"
    cancel-text="取消"
    :confirm-loading="saving"
    :ok-button-props="{
      htmlType: 'submit',
      form: 'product-router-config',
      disabled: !editing && (loadingProducts || !options.length),
    }"
    :closable="!saving"
    :keyboard="!saving"
    :mask-closable="!saving"
    destroy-on-close
    @cancel="close"
  >
    <a-form id="product-router-config" :model="formState" layout="vertical" @finish="save">
      <a-form-item
        label="产品"
        name="productId"
        :rules="[{ required: true, message: '请选择产品' }]"
      >
        <a-input v-if="editing" :value="record.productName || formState.productId" disabled />
        <a-select
          v-else
          v-model:value="formState.productId"
          :options="options"
          :loading="loadingProducts"
          not-found-content="没有可新建配置的产品"
          placeholder="请选择产品"
          allow-clear
        />
      </a-form-item>
      <a-form-item
        label="偏好设置"
        name="prompt"
        :rules="[
          { required: true, whitespace: true, message: '请输入偏好设置' },
          { max: 2000, message: '输入内容不能超过 2000 字符' },
        ]"
      >
        <a-textarea
          v-model:value="formState.prompt"
          :rows="6"
          :maxlength="2000"
          show-count
          placeholder="请输入偏好设置"
        />
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { getProduct } from '@/api/product'
import {
  getProductRouterSet, postProductRouterSet, updateProductRouterSet,
} from '@/api/productRouterSet'

const props = defineProps({
  open: Boolean,
  record: { type: Object, default: null },
})
const emit = defineEmits(['update:open', 'refresh'])

const formState = ref({})
const products = ref([])
const configuredProducts = ref(new Set())
const loadingProducts = ref(false)
const saving = ref(false)
const editing = computed(() => props.record !== null)

const options = computed(() => {
  return products.value
    .filter((product) => !configuredProducts.value.has(product.id))
    .map((product) => ({ value: product.id, label: product.productName }))
})

watch(
  () => props.open,
  (open, _, onCleanup) => {
    if (!open) return
    formState.value = {
      productId: props.record?.productId,
      prompt: props.record?.prompt ?? '',
    }
    if (editing.value) return

    let active = true
    onCleanup(() => {
      active = false
    })
    products.value = []
    configuredProducts.value = new Set()
    loadingProducts.value = true
    Promise.all([getProduct(), getProductRouterSet()])
      .then(([{ data: productsResult }, { data: configsResult }]) => {
        if (!active) return
        if (productsResult.errorCode !== 200) {
          throw new Error('获取产品列表失败')
        }
        if (configsResult.errorCode !== 200) {
          throw new Error('获取语义路由配置失败')
        }
        products.value = productsResult.data ?? []
        configuredProducts.value = new Set((configsResult.data ?? []).map(({ productId }) => productId))
      })
      .catch((error) => {
        if (active) message.error(error.message || '获取产品列表失败')
      })
      .finally(() => {
        if (active) loadingProducts.value = false
      })
  }
)

function close() {
  if (!saving.value) emit('update:open', false)
}

async function save({ productId, prompt }) {
  if (saving.value) return
  if (!editing.value && !options.value.some((option) => option.value === productId)) {
    message.warning('请选择尚未配置语义路由的产品')
    return
  }

  const id = props.record?.id
  const action = editing.value ? '修改' : '新建'
  saving.value = true
  try {
    const payload = { productId, prompt }
    const { data } =
      id === undefined
        ? await postProductRouterSet(payload)
        : await updateProductRouterSet(id, payload)
    if (data.errorCode === 3005) {
      message.warning('该产品已有语义路由配置，请在列表中修改')
      configuredProducts.value.add(productId)
      formState.value.productId = undefined
      emit('refresh')
      return
    }
    if (data.errorCode !== 200) {
      message.error(data.errorMsg ? `${action}失败：${data.errorMsg}` : `${action}失败，请重试`)
      return
    }
    message.success(`${action}成功`)
    emit('update:open', false)
    emit('refresh')
  } catch {
    message.error(`${action}失败，请重试`)
  } finally {
    saving.value = false
  }
}
</script>
