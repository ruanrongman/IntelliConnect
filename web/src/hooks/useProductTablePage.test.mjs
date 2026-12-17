import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'

const source = (await readFile(new URL('./useProductTablePage.js', import.meta.url), 'utf8'))
  .replace("import { onMounted, onUnmounted, reactive, ref } from 'vue'", '')
  .replace('export function', 'function')

function mount(request, size = 5) {
  let poll
  let mounted
  let unmounted
  const dropdowns = []
  const context = vm.createContext({
    ref: (value) => ({ value }),
    reactive: (value) => value,
    onMounted: (callback) => { mounted = callback },
    onUnmounted: (callback) => { unmounted = callback },
    setInterval: (callback) => { poll = callback },
    clearInterval: () => {},
    document: { querySelectorAll: () => dropdowns },
  })
  const create = vm.runInContext(source + '\nuseProductTablePage', context)
  const state = create(request, size)
  mounted()
  return { state, poll: () => poll(), unmount: () => unmounted(), dropdowns }
}

function response(content, total, size, nested = true) {
  const metadata = { totalElements: total, totalPages: Math.ceil(total / size) }
  const data = nested ? { content, page: metadata } : { content, ...metadata }
  return { data: { errorCode: 200, data } }
}

function deferred() {
  let resolve
  const promise = new Promise((callback) => { resolve = callback })
  return { promise, resolve }
}

const flush = () => new Promise((resolve) => setImmediate(resolve))

test('Spring Data VIA_DTO metadata preserves total and page navigation', async () => {
  const calls = []
  const content = [{ id: 11 }]
  const { state } = mount(async (params) => {
    calls.push(params)
    return response(content, 21, params.pageSize)
  })
  await flush()
  assert.equal(state.pagination.total, 21)
  assert.equal(state.records.value, content)

  state.changePage({ current: 2, pageSize: 5 })
  await flush()
  assert.equal(state.pagination.current, 2)
  assert.equal(calls.at(-1).pageNum, 2)

  state.changePage({ current: 2, pageSize: 10 })
  await flush()
  assert.equal(state.pagination.current, 1)
  assert.equal(calls.at(-1).pageSize, 10)
  assert.equal(state.pagination.total, 21)
})

test('direct Page metadata remains supported', async () => {
  const { state } = mount(async () => response([{ id: 1 }], 12, 5, false))
  await flush()
  assert.equal(state.pagination.total, 12)
  assert.equal(state.records.value.length, 1)
})

test('filter changes clear old rows and discard responses for previous products', async () => {
  const requests = []
  const { state } = mount((params) => {
    const result = deferred()
    requests.push({ params, ...result })
    return result.promise
  })
  requests[0].resolve(response([{ id: 1 }], 21, 5))
  await flush()
  state.changePage({ current: 3, pageSize: 5 })
  state.filterByProduct(12)
  assert.equal(state.pagination.current, 1)
  assert.equal(state.pagination.total, 0)
  assert.equal(state.records.value.length, 0)
  assert.equal(requests.at(-1).params.productId, 12)

  requests[2].resolve(response([], 0, 5))
  await flush()
  requests[1].resolve(response([{ id: 99 }], 21, 5))
  await flush()
  assert.equal(state.records.value.length, 0)
  assert.equal(state.pagination.total, 0)
  assert.equal(state.loadError.value, '')
})

test('deleting the last row requests the last valid page before clearing loading', async () => {
  const requests = []
  const { state } = mount((params) => {
    const result = deferred()
    requests.push({ params, ...result })
    return result.promise
  })
  requests[0].resolve(response([{ id: 1 }], 6, 5))
  await flush()
  state.changePage({ current: 2, pageSize: 5 })
  requests[1].resolve(response([], 5, 5))
  await flush()
  assert.equal(state.pagination.current, 1)
  assert.equal(state.loading.value, true)
  assert.equal(requests[2].params.pageNum, 1)
  requests[2].resolve(response([{ id: 1 }], 5, 5))
  await flush()
  assert.equal(state.loading.value, false)
  assert.equal(state.records.value[0].id, 1)
})

test('polling preserves open selectors including a response already in flight', async () => {
  const requests = []
  const table = mount(() => {
    const result = deferred()
    requests.push(result)
    return result.promise
  })
  requests[0].resolve(response([{ id: 1 }], 6, 5))
  await flush()
  table.poll()
  table.dropdowns.push({
    classList: { contains: () => false },
    getClientRects: () => [{}],
  })
  requests[1].resolve(response([{ id: 2 }], 10, 5))
  await flush()
  assert.equal(table.state.records.value[0].id, 1)
  table.poll()
  assert.equal(requests.length, 2)
  table.dropdowns.pop()
  table.poll()
  assert.equal(requests.length, 3)
  table.unmount()
  requests[2].resolve(response([{ id: 3 }], 10, 5))
  await flush()
  assert.equal(table.state.records.value[0].id, 1)
})
