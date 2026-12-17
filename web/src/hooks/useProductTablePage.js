import { onMounted, onUnmounted, reactive, ref } from 'vue'

export function useProductTablePage(requestPage, pageSize) {
  const records = ref([])
  const loading = ref(false)
  const loadError = ref('')
  const pagination = reactive({
    current: 1,
    pageSize,
    total: 0,
    showSizeChanger: true,
    pageSizeOptions: ['5', '10', '20', '50'],
    showTotal: (total) => `共 ${total} 条`,
  })

  let sequence = 0
  let pending = false
  let intervalId
  let productId

  function hasOpenDropdown() {
    if (typeof document === 'undefined') return false
    return Array.from(document.querySelectorAll('.ant-select-dropdown')).some((dropdown) =>
      !dropdown.classList.contains('ant-select-dropdown-hidden') &&
      dropdown.getClientRects().length > 0,
    )
  }

  async function refresh(showLoading = true) {
    const id = ++sequence
    pending = true
    if (showLoading) loading.value = true
    try {
      const { data: result } = await requestPage({
        productId,
        pageNum: pagination.current,
        pageSize: pagination.pageSize,
      })
      if (id !== sequence) return
      if (!showLoading && hasOpenDropdown()) return
      if (result.errorCode !== 200) throw new Error(result.errorMsg || '获取列表失败')

      const data = result.data
      const page = data.page ?? data
      pagination.total = page.totalElements
      const lastPage = Math.max(page.totalPages, 1)
      if (pagination.current > lastPage) {
        pagination.current = lastPage
        return await refresh(showLoading)
      }
      records.value = data.content
      loadError.value = ''
    } catch (error) {
      if (id === sequence && showLoading) {
        records.value = []
        pagination.total = 0
        loadError.value = error.message || '获取列表失败'
      }
    } finally {
      if (id === sequence) {
        pending = false
        loading.value = false
      }
    }
  }

  function changePage({ current, pageSize }) {
    pagination.current = pagination.pageSize === pageSize ? current : 1
    pagination.pageSize = pageSize
    records.value = []
    loadError.value = ''
    refresh()
  }

  function filterByProduct(id) {
    productId = id
    pagination.current = 1
    pagination.total = 0
    records.value = []
    loadError.value = ''
    refresh()
  }

  onMounted(() => {
    refresh()
    intervalId = setInterval(() => {
      if (!pending && !hasOpenDropdown()) refresh(false)
    }, 1000)
  })

  onUnmounted(() => {
    clearInterval(intervalId)
    sequence += 1
  })

  return { records, pagination, loading, loadError, changePage, filterByProduct, refresh }
}
