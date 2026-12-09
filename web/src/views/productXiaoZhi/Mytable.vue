<template>
  <div class="table-container">
    <a-select
      v-model:value="selectedProductId"
      aria-label="按产品筛选"
      :options="productOptions"
      placeholder="全部产品"
      allow-clear
      show-search
      option-filter-prop="label"
      class="product-filter"
      @change="handleProductChange"
    />
    <a-alert v-if="loadError" :message="loadError" type="error" show-icon />
    <a-table
      row-key="id"
      :columns="columns"
      :data-source="dataSource"
      :pagination="pagination"
      :loading="loading"
      class="custom-table"
      @change="handlePageChange"
    >
      <template #status="{ record }">
        <a-tag
          :key="record.status"
          :color="record.status === 'connected' ? 'success' : 'error'"
          class="status-tag"
        >
          {{ record.status === 'connected' ? '在线' : '离线' }}
        </a-tag>
      </template>
      <template #action="{ record }">
        <a-button
          type="link"
          @click="handleEdit(record)"
        >
          <template #icon><EditOutlined /></template>
          编辑
        </a-button>
        <a-button
          type="link"
          danger
          @click="handleDelete(record)"
        >
          <template #icon><DeleteOutlined /></template>
          解除绑定
        </a-button>
      </template>
    </a-table>

    <!-- 编辑弹窗 -->
    <a-modal
      v-model:visible="editVisible"
      title="编辑设备昵称"
      @ok="handleEditOk"
      @cancel="handleEditCancel"
    >
      <a-form :label-col="{ span: 6 }" :wrapper-col="{ span: 16 }">
        <a-form-item label="设备昵称">
          <a-input v-model:value="editForm.nickName" placeholder="请输入设备昵称" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted, reactive } from 'vue';
import { message , Modal } from 'ant-design-vue'
import { getXiaoZhiManagerPage, deleteXiaoZhiManager, putXiaoZhiManager } from '@/api/xiaoZhi'
import { getProduct } from '@/api/product'
import { useRouter } from 'vue-router'
import { DeleteOutlined, EditOutlined } from '@ant-design/icons-vue'

const router = useRouter()
const emit = defineEmits(['unbound'])

const pagination = reactive({ current: 1, pageSize: 5, total: 0, showSizeChanger: false })
const selectedProductId = ref()
const productOptions = ref([])
const loading = ref(false)
const loadError = ref('')

const dataSource = ref([]);
const editVisible = ref(false);
const editForm = reactive({
  id: null,
  nickName: ''
});

const columns = [
  {
    title: '产品名称',
    dataIndex: 'productName',
    key: 'productName',
    customRender: ({ text }) => text || '—',
  },
  {
    title: '产品id',
    dataIndex: 'productId',
    key: 'productId',
  },
  {
    title: '产品mac地址',
    dataIndex: 'deviceId',
    key: 'deviceId',
  },
  {
    title: '设备昵称',
    dataIndex: 'nickName',
    key: 'nickName',
    customRender: ({ text }) => text || '无'
  },
  {
    title: '板子类型',
    dataIndex: 'boardType',
    key: 'boardType',
  },
  {
    title: '板子名称',
    dataIndex: 'boardName',
    key: 'boardName',
  },
  {
    title: '绑定用户名',
    dataIndex: 'userName',
    key: 'userName',
  },
  {
    title: '连接状态',
    dataIndex: 'status',
    key: 'status',
    slots: { customRender: 'status' },
  },
  {
    title: 'Action',
    key: 'action',
    slots: { customRender: 'action' },
  },
];

let intervalId
let requestSequence = 0
let requestPending = false

onMounted(() => {
  loadProductOptions()
  refresh()
  intervalId = setInterval(() => {
    if (!requestPending) refresh(true)
  }, 5000)
})

onUnmounted(() => {
  clearInterval(intervalId)
  requestSequence += 1
})

const loadProductOptions = async () => {
  try {
    const { data: result } = await getProduct()
    if (result.errorCode === 200) {
      productOptions.value = result.data.map(({ id, productName }) => ({
        value: id,
        label: productName || String(id),
      }))
    }
  } catch (error) {
    message.error(error.message || '加载产品失败')
  }
}

const refresh = async (background = false) => {
  const requestId = ++requestSequence
  requestPending = true
  if (!background) loading.value = true
  try {
    const { data: result } = await getXiaoZhiManagerPage({
      pageNum: pagination.current,
      pageSize: pagination.pageSize,
      productId: selectedProductId.value,
    })
    if (requestId !== requestSequence) return
    if (result.errorCode !== 200) {
      throw new Error(result.errorMsg || '加载小智设备失败')
    }
    const { data } = result
    const page = data.page ?? data
    pagination.total = page.totalElements
    const lastPage = Math.max(1, page.totalPages)
    if (pagination.current > lastPage) {
      pagination.current = lastPage
      return await refresh()
    }
    dataSource.value = data.content
    loadError.value = ''
  } catch (error) {
    if (requestId === requestSequence) {
      loadError.value = error.message || '加载小智设备失败'
    }
  } finally {
    if (requestId === requestSequence) {
      requestPending = false
      loading.value = false
    }
  }
}

const handleProductChange = () => {
  pagination.total = 0
  handlePageChange({ current: 1 })
}

const handlePageChange = ({ current }) => {
  pagination.current = current
  dataSource.value = []
  loadError.value = ''
  refresh()
}

defineExpose({ refresh })

const handleEdit = (record) => {
  editForm.id = record.id;
  editForm.nickName = record.nickName || '';
  editVisible.value = true;
};

const handleEditOk = () => {
  if (!editForm.nickName.trim()) {
    message.warning('请输入设备昵称');
    return;
  }

  putXiaoZhiManager({
    id: editForm.id,
    nickName: editForm.nickName
  }).then((res) => {
    const { data, errorCode } = res.data;
    if(errorCode==200){
      message.success("修改成功");
      editVisible.value = false;
      refresh()
    } else if(errorCode==2001){
      router.push('/login')
    } else {
      message.error("修改失败");
    }
  }).catch((err) => {
    console.log(err);
    message.error("修改失败");
  });
};

const handleEditCancel = () => {
  editVisible.value = false;
  editForm.id = null;
  editForm.nickName = '';
};

const handleDelete = (record) => {
  // 实现删除功能
  Modal.confirm({
    title: '确认解绑',
    // 使用 record.productName 来获取产品名称
    content: `确定要解绑"${record.deviceId}"的设备吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk() {
    console.log('Deleting record:', record);
    deleteXiaoZhiManager({id:record.id}).then((res) => {
        const { data, errorCode } = res.data;
        if(errorCode==200){
          message.success("解绑成功")
          refresh()
          emit('unbound')
        }else if(errorCode==2001){
          router.push('/login')
        }
        console.log(data)
      })
      .catch((err) => {
        console.log(err);
      });
  }});
};
</script>

<style lang="scss" scoped>
.table-container {
  .product-filter {
    width: 220px;
    max-width: 100%;
    margin-bottom: 16px;
  }

  .custom-table {
    :deep(.ant-table) {
      border-radius: 12px;
      overflow: hidden;
    }

    :deep(.ant-table-thead > tr > th) {
      background: #fafafa;
      font-weight: 500;
      padding: 16px;
    }

    :deep(.ant-table-tbody > tr > td) {
      padding: 16px;
      transition: background 0.3s;
    }

    :deep(.ant-table-tbody > tr:hover > td) {
      background: #fafafa;
    }

    .status-tag {
      border-radius: 4px;
      padding: 4px 8px;
      font-size: 13px;
    }

    :deep(.ant-btn-link) {
      padding: 4px 0;
      height: auto;

      .anticon {
        margin-right: 4px;
      }
    }
  }
}
</style>
