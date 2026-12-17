<template>
  <div class="table-container">
    <a-table
      :columns="columns"
      :data-source="records"
      :pagination="pagination"
      :loading="loading"
      row-key="id"
      class="custom-table"
      @change="$emit('change', $event)"
    >
      <template #bodyCell="{ column, record }">
        <a-space v-if="column.key === 'action'">
          <a-button type="link" @click="$emit('edit', record)">
            <template #icon><EditOutlined /></template>
            修改
          </a-button>
          <a-button type="link" danger @click="$emit('delete', record)">
            <template #icon><DeleteOutlined /></template>
            删除
          </a-button>
        </a-space>
      </template>
    </a-table>
  </div>
</template>

<script setup>
import { DeleteOutlined, EditOutlined } from '@ant-design/icons-vue'

defineProps({
  records: { type: Array, required: true },
  pagination: { type: Object, required: true },
  loading: Boolean,
})
defineEmits(['change', 'edit', 'delete'])

const columns = [
  { title: '产品 ID', dataIndex: 'productId' },
  { title: '产品名称', dataIndex: 'productName' },
  { title: '偏好设置', dataIndex: 'prompt' },
  { title: '操作', key: 'action', width: 160 },
]
</script>

<style lang="scss" scoped>
.table-container {
  .custom-table {
    :deep(.ant-table) {
      border-radius: 8px;
    }

    :deep(.ant-table-thead > tr > th) {
      background: #fafafa;
      font-weight: 500;
    }

    :deep(.ant-table-tbody > tr > td) {
      padding: 16px;
      overflow-wrap: anywhere;
    }

    :deep(.ant-btn-link) {
      padding: 4px 0;
      height: auto;
    }
  }
}
</style>
