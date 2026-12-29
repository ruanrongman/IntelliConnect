<template>
  <a-space wrap>
    <a-button type="primary" @click="openForm(false)">新建配置</a-button>
    <ConfigureDevice />
    <a-button @click="openForm(true)">手动添加设备</a-button>
    <BatchBindDevices @created="emit('created')" />
  </a-space>

  <a-modal
    v-model:open="visible"
    :title="manual ? '手动添加设备' : '通过验证码绑定设备'"
    :footer="null"
    :closable="!submitting"
    :mask-closable="!submitting"
    :keyboard="!submitting"
    destroy-on-close
  >
    <a-form
      :model="form"
      :label-col="{ span: 6 }"
      :wrapper-col="{ span: 16 }"
      autocomplete="off"
      @finish="submitBinding"
    >
      <a-form-item v-if="manual" key="mac" label="MAC 地址" name="mac" :rules="macRules">
        <a-input v-model:value="form.mac" placeholder="例如 aa:bb:cc:dd:ee:ff" />
      </a-form-item>

      <a-form-item v-else key="code" label="小智验证码" name="code" :rules="codeRules">
        <a-input v-model:value="form.code" inputmode="numeric" placeholder="请输入设备显示的验证码" />
      </a-form-item>

      <a-form-item label="产品" name="productId" :rules="[{ required: true, message: '请选择产品' }]">
        <a-select
          v-model:value="form.productId"
          :options="options"
          :loading="loadingProducts"
          placeholder="请选择产品"
          allow-clear
        />
      </a-form-item>

      <a-form-item
        label="设备昵称"
        name="nickName"
        :rules="[{ required: true, whitespace: true, message: '请输入设备昵称' }]"
      >
        <a-input v-model:value="form.nickName" :maxlength="255" placeholder="请输入设备昵称" />
      </a-form-item>

      <a-form-item :wrapper-col="{ offset: 6, span: 16 }">
        <a-button type="primary" html-type="submit" :loading="submitting">
          {{ manual ? '添加设备' : '绑定设备' }}
        </a-button>
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { getProduct } from '@/api/product'
import { postXiaoZhiManager } from '@/api/xiaoZhi'
import ConfigureDevice from './ConfigureDevice.vue'
import BatchBindDevices from './BatchBindDevices.vue'

const emit = defineEmits(['created'])
const visible = ref(false)
const manual = ref(false)
const loadingProducts = ref(false)
const submitting = ref(false)
const options = ref([])
const form = reactive({ mac: '', code: '', productId: undefined, nickName: '' })

const macRules = [
  {
    required: true,
    transform: (value) => value.trim(),
    pattern: /^(?:[0-9a-f]{2}:){5}[0-9a-f]{2}$/i,
    message: '请输入完整的 MAC 地址，例如 aa:bb:cc:dd:ee:ff',
  },
]
const codeRules = [
  {
    required: true,
    transform: (value) => value.trim(),
    pattern: /^\d{6}$/,
    message: '请输入设备显示的 6 位数字验证码',
  },
]

async function openForm(useMac) {
  manual.value = useMac
  Object.assign(form, { mac: '', code: '', productId: undefined, nickName: '' })
  visible.value = true
  if (loadingProducts.value) return

  options.value = []
  loadingProducts.value = true
  try {
    const { data: result } = await getProduct()
    if (result.errorCode !== 200) {
      throw new Error(result.errorMsg || '加载产品失败')
    }
    options.value = result.data.map(({ id, productName }) => ({
      value: id,
      label: productName || String(id),
    }))
  } catch (error) {
    message.error(error.message || '加载产品失败')
  } finally {
    loadingProducts.value = false
  }
}

async function submitBinding() {
  if (submitting.value) return
  submitting.value = true
  try {
    const { productId, nickName, mac, code } = form
    const identifier = manual.value ? { mac: mac.trim() } : { code: code.trim() }
    const { data: result } = await postXiaoZhiManager({ productId, nickName, ...identifier })
    if (result.errorCode !== 200) {
      throw new Error(result.errorMsg || '绑定失败')
    }
    visible.value = false
    message.success('设备绑定成功，请重启设备后生效')
    emit('created')
  } catch (error) {
    message.error(error.message || '绑定失败')
  } finally {
    submitting.value = false
  }
}
</script>
