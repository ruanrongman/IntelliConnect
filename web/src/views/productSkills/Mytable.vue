<template>
  <div class="table-container">
    <a-alert v-if="loadError" :message="loadError" type="error" show-icon />
    <a-table
      :columns="columns"
      :data-source="records"
      :pagination="pagination"
      :loading="loading"
      row-key="id"
      class="custom-table"
      @change="changePage"
    >
      <template #bodyCell="{ column, record }">
        <a-button v-if="column.key === 'action'" type="link" danger @click="handleDelete(record)">
          <template #icon><DeleteOutlined /></template>
          删除
        </a-button>
      </template>
    </a-table>
  </div>
</template>

<script setup>
import { message, Modal } from 'ant-design-vue'
import { DeleteOutlined } from '@ant-design/icons-vue'
import { getProductSkillPage, deleteProductSkill } from '@/api/productSkills'
import { useProductTablePage } from '@/hooks/useProductTablePage'

const { records, pagination, loading, loadError, changePage, filterByProduct, refresh } =
  useProductTablePage(getProductSkillPage, 10)

defineExpose({ refresh, filterByProduct })

const columns = [
  { title: 'ID', dataIndex: 'id', width: 80 },
  { title: '产品ID', dataIndex: 'productId', width: 100 },
  { title: '产品名称', dataIndex: 'productName' },
  { title: '技能名称', dataIndex: 'name' },
  { title: '描述', dataIndex: 'description', ellipsis: true },
  { title: '文件路径', dataIndex: 'filePath' },
  { title: '操作', key: 'action', width: 120 },
]

function handleDelete(record) {
  Modal.confirm({
    title: '确认删除',
    content: '确定要删除技能 "' + record.name + '"？',
    okText: '确认',
    cancelText: '取消',
    onOk: async () => {
      try {
        const { data } = await deleteProductSkill(record.id)
        if (data.errorCode === 200) {
          message.success('删除成功')
          refresh()
        } else {
          message.error('删除失败')
        }
      } catch {
        message.error('删除时出错')
      }
    },
  })
}
</script>

<style lang="scss" scoped>
.table-container {
  width: 100%;
}

.custom-table {
  :deep(.ant-table) {
    font-size: 14px;
  }
}
</style>
