<template>
  <section class="open-platform">
    <header>
      <div>
        <h1>API Key 管理</h1>
        <p>
          创建应用，选择要授权的产品与模型供应商，再为第三方创建 API Key。调用地址
          <code>/open/v1</code>
        </p>
      </div>
      <a-space wrap>
        <a-button v-if="isAdmin" @click="show('ticket')">签发硬件激活凭证</a-button>
        <a-button type="primary" @click="show('app')">新建应用</a-button>
      </a-space>
    </header>
    <a-alert v-if="error" :message="error" type="error" show-icon closable @close="error = ''" />
    <a-card :title="isAdmin ? '我的应用与系统应用' : '我的应用'" :loading="busy && !apps.length">
      <a-table
        :columns="appColumns"
        :data-source="apps"
        row-key="id"
        :scroll="{ x: 710 }"
        :pagination="{ current: page, pageSize: 10, total, showSizeChanger: false }"
        @change="(p) => run(() => load(p.current))"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <a-button type="link" @click="run(() => select(record.id))">{{ record.name }}</a-button>
            <a-tag v-if="record.id === current?.id" color="blue">当前</a-tag>
          </template>
          <a-tag v-if="column.key === 'state'" :color="record.enabled ? 'green' : 'default'">{{
            record.enabled ? '启用' : '停用'
          }}</a-tag>
          <a-space v-if="column.key === 'action'">
            <a-button type="link" @click="run(() => select(record.id))">管理</a-button>
            <a-popconfirm
              :title="
                record.enabled ? '停用后，此应用的全部密钥将无法调用开放接口。' : '启用此应用？'
              "
              @confirm="run(() => toggle(record))"
            >
              <a-button type="link" :danger="record.enabled">{{
                record.enabled ? '停用' : '启用'
              }}</a-button>
            </a-popconfirm>
          </a-space>
        </template>
      </a-table>
    </a-card>
    <a-card v-if="current" :title="current.name + ' · 应用 #' + current.id">
      <template #extra
        ><a-button type="primary" :disabled="!current.enabled" @click="show('key')"
          >创建 API Key</a-button
        ></template
      >
      <div class="summary">
        <span
          >授权产品 <b>{{ detail.productIds.length }} / {{ current.productLimit }}</b></span
        >
        <span
          >授权供应商 <b>{{ (detail.providerIds || []).length }}</b></span
        >
        <span
          >设备 <b>{{ detail.deviceCount }} / {{ current.deviceLimit }}</b></span
        >
        <span
          >每日请求上限 <b>{{ current.dailyLimit.toLocaleString() }}</b></span
        >
      </div>
      <a-tabs v-model:activeKey="tab" @change="(v) => v === 'logs' && run(() => logs(1))">
        <a-tab-pane key="keys" tab="API Key">
          <a-table
            row-key="id"
            :columns="keyColumns"
            :data-source="detail.keys"
            :scroll="{ x: 880 }"
          >
            <template #bodyCell="{ column, record }">
              <code v-if="column.key === 'prefix'">{{ record.prefix }}…</code>
              <template v-if="column.key === 'state'">{{ state(record) }}</template>
              <template v-if="column.key === 'expires'">{{ date(record.expiresAt) }}</template>
              <a-space v-if="column.key === 'action' && !record.revoked">
                <a-button
                  type="link"
                  @click="change(record, record.enabled ? 'DISABLE' : 'ENABLE')"
                  >{{ record.enabled ? '停用' : '启用' }}</a-button
                >
                <a-popconfirm
                  title="撤销后无法恢复，请确认调用方已更换密钥。"
                  @confirm="change(record, 'REVOKE')"
                >
                  <a-button danger type="link">撤销</a-button>
                </a-popconfirm>
              </a-space>
            </template>
            <template #expandedRowRender="{ record }">
              <a-tag v-for="scope in record.scopes.split(',')" :key="scope">{{ scope }}</a-tag>
            </template>
          </a-table>
        </a-tab-pane>
        <a-tab-pane key="products" tab="产品授权">
          <p>只有已授权的产品可供当前应用使用。应用下的每把密钥还受各自权限限制。</p>
          <a-space wrap>
            <a-select
              v-if="!isAdmin"
              v-model:value="productId"
              class="product-picker"
              show-search
              option-filter-prop="label"
              :options="availableProducts"
              placeholder="选择我的产品"
              :not-found-content="detail.products.length ? '没有可选产品' : '请先创建或绑定产品'"
            />
            <a-input-number
              v-else
              v-model:value="productId"
              :min="1"
              :precision="0"
              placeholder="产品 ID"
            />
            <a-popconfirm title="确认将该产品授权给当前应用？" @confirm="grant(productId, true)">
              <a-button :disabled="!productId">添加授权</a-button>
            </a-popconfirm>
          </a-space>
          <a-list :data-source="detail.productIds">
            <template #renderItem="{ item }">
              <a-list-item
                >{{ productLabel(item) }}
                <a-popconfirm
                  title="移除授权将停止应用对该产品的访问，产品和设备会保留。"
                  @confirm="grant(item, false)"
                >
                  <a-button danger type="link">移除授权</a-button>
                </a-popconfirm>
              </a-list-item>
            </template>
          </a-list>
        </a-tab-pane>
        <a-tab-pane key="providers" tab="供应商授权">
          <p>
            只有已授权的模型供应商可供当前应用通过 Open API 选择模型。撤销授权后将立即失效，不会泄露供应商密钥。
          </p>
          <a-space wrap>
            <a-select
              v-model:value="providerId"
              class="product-picker"
              show-search
              option-filter-prop="label"
              :options="availableProviders"
              placeholder="选择模型供应商"
              :not-found-content="
                (detail.providers || []).length ? '没有可选供应商' : '请先在供应商管理中配置供应商'
              "
            />
            <a-popconfirm
              title="确认将该供应商授权给当前应用？"
              @confirm="grantProvider(providerId, true)"
            >
              <a-button :disabled="!providerId">添加授权</a-button>
            </a-popconfirm>
          </a-space>
          <a-list :data-source="detail.providerIds || []">
            <template #renderItem="{ item }">
              <a-list-item
                >{{ providerLabel(item) }}
                <a-popconfirm
                  title="撤销后该应用将立即失去调用该供应商模型的权限。"
                  @confirm="grantProvider(item, false)"
                >
                  <a-button danger type="link">撤销授权</a-button>
                </a-popconfirm>
              </a-list-item>
            </template>
          </a-list>
        </a-tab-pane>
        <a-tab-pane key="logs" tab="调用记录">
          <a-table
            :columns="logColumns"
            :data-source="records.content"
            row-key="id"
            :scroll="{ x: 740 }"
            :pagination="{
              current: logPage,
              pageSize: 20,
              total: records.totalElements,
              showSizeChanger: false,
            }"
            @change="(p) => run(() => logs(p.current))"
          />
        </a-tab-pane>
      </a-tabs>
    </a-card>
    <a-modal
      :open="!!dialog"
      :title="titles[dialog]"
      :confirm-loading="busy"
      ok-text="确认"
      cancel-text="取消"
      :mask-closable="false"
      @ok="submit"
      @cancel="dialog = ''"
    >
      <a-form layout="vertical">
        <a-form-item :label="dialog === 'ticket' ? '设备 ID' : '名称'" required>
          <a-input v-model:value="form.name" :maxlength="80" />
        </a-form-item>
        <template v-if="dialog === 'app' && isAdmin">
          <a-form-item v-for="(label, field) in limits" :key="field" :label="label">
            <a-input-number v-model:value="form[field]" :precision="0" :min="1" />
          </a-form-item>
        </template>
        <template v-if="dialog === 'key'">
          <a-form-item label="每分钟请求上限"
            ><a-input-number
              v-model:value="form.requestsPerMinute"
              :max="isAdmin ? 100000 : 60"
              :min="1"
              :precision="0"
          /></a-form-item>
          <a-form-item label="权限范围" required>
            <a-checkbox-group v-model:value="form.scopes" class="scopes" :options="detail.scopes" />
          </a-form-item>
        </template>
        <a-form-item v-if="dialog !== 'app'" label="有效期">
          <a-select v-model:value="form.days">
            <a-select-option v-for="days in [1, 7, 30, 90, 365]" :key="days" :value="days"
              >{{ days }} 天</a-select-option
            >
            <a-select-option v-if="dialog === 'key'" :value="0">长期有效</a-select-option>
          </a-select>
        </a-form-item>
        <a-alert v-if="error" :message="error" type="error" show-icon />
      </a-form>
    </a-modal>
    <a-modal
      :open="!!secret"
      title="请立即保存凭证"
      :closable="false"
      :mask-closable="false"
      :keyboard="false"
    >
      <a-alert
        type="warning"
        message="完整凭证仅显示一次。请妥善保管，不要写入公开代码或通用固件。"
        show-icon
      />
      <a-textarea :value="secret" readonly :rows="3" class="secret" />
      <template #footer>
        <a-button @click="copy">复制凭证</a-button>
        <a-button type="primary" @click="secret = ''">已保存，关闭</a-button>
      </template>
    </a-modal>
  </section>
</template>

<script setup>
import { computed, ref, onMounted, onDeactivated } from 'vue'
import { useStore } from 'vuex'
import { jwtDecode } from 'jwt-decode'
import { message } from 'ant-design-vue'
import { platform } from '@/api/openPlatform'

const store = useStore()
const isAdmin = computed(() => {
  const token = store.getters['auth/token']
  return token && jwtDecode(token).role === '[ROLE_admin]'
})
const apps = ref([]),
  page = ref(1),
  total = ref(0),
  detail = ref(null),
  tab = ref('keys')
const form = ref({}),
  dialog = ref(''),
  secret = ref(''),
  busy = ref(false),
  error = ref('')
const records = ref({ content: [] }),
  logPage = ref(1),
  productId = ref(null),
  providerId = ref(null)
const current = computed(() => detail.value?.application)
const productLabel = (id) => {
  const product = detail.value.products.find((item) => item.productId === id)
  return (product?.name || '产品') + ' #' + id
}
const availableProducts = computed(() =>
  detail.value.products
    .filter((item) => !detail.value.productIds.includes(item.productId))
    .map((item) => ({ value: item.productId, label: item.name + ' #' + item.productId }))
)
const providerLabel = (id) => {
  const provider = (detail.value.providers || []).find((item) => item.providerId === id)
  return (provider?.providerName || '供应商') + ' #' + id
}
const availableProviders = computed(() =>
  (detail.value.providers || [])
    .filter((item) => !(detail.value.providerIds || []).includes(item.providerId))
    .map((item) => ({
      value: item.providerId,
      label: item.providerName + ' (' + item.type + ') #' + item.providerId,
    }))
)
const path = () => 'applications/' + current.value.id
const titles = { app: '新建应用', key: '创建 API Key', ticket: '签发硬件激活凭证' }
const limits = { productLimit: '最大产品数', deviceLimit: '最大设备数', dailyLimit: '每日请求上限' }
const date = (value) => (value ? new Date(value).toLocaleString() : '长期有效')
const state = (k) =>
  k.revoked
    ? '已撤销'
    : k.expiresAt && Date.parse(k.expiresAt) <= Date.now()
    ? '已过期'
    : k.enabled
    ? '启用'
    : '停用'
const columns = (items) =>
  Object.entries(items).map(([key, title]) => ({ key, title, dataIndex: key }))
const appColumns = columns({
  name: '应用名称',
  id: 'ID',
  state: '状态',
  dailyLimit: '每日请求上限',
  createdBy: '创建人',
  action: '操作',
})
const keyColumns = columns({
  name: '名称',
  prefix: '密钥前缀',
  id: 'ID',
  state: '状态',
  requestsPerMinute: '请求 / 分钟',
  expires: '到期时间',
  action: '操作',
})
const logColumns = columns({
  createdAt: '时间',
  keyId: '密钥 ID',
  method: '方法',
  route: '接口',
  status: 'HTTP 状态',
  durationMs: '耗时 (ms)',
})
logColumns[0].customRender = ({ text }) => date(text)
async function run(action) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (e) {
    error.value =
      e.response?.status === 409
        ? '操作冲突，请检查资源数量或密钥状态。'
        : e.response?.status === 400
        ? '请检查必填项、权限和有效期。'
        : e.message || '操作失败'
  } finally {
    busy.value = false
  }
}
async function load(p = 1, selected) {
  const list = await platform('applications', 'get', null, { page: p, size: 10 })
  apps.value = list.content
  page.value = p
  total.value = list.totalElements
  const id = selected || apps.value[0]?.id
  if (id) await select(id)
  else detail.value = null
}
async function select(id) {
  const next = await platform('applications/' + id)
  if (current.value?.id !== id) {
    tab.value = next.productIds.length || next.keys.length ? 'keys' : 'products'
    productId.value = null
    providerId.value = null
    records.value = { content: [] }
  }
  detail.value = next
}
async function logs(p) {
  records.value = await platform(path() + '/logs', 'get', null, { page: p, size: 20 })
  logPage.value = p
}
async function toggle(app) {
  await platform('applications/' + app.id + '/enabled', 'put', null, { enabled: !app.enabled })
  await load(page.value, app.id)
}
function change(key, state) {
  run(async () => {
    await platform(path() + '/keys/' + key.id, 'put', null, { state })
    await select(current.value.id)
  })
}
function grant(id, add) {
  run(async () => {
    await platform(path() + '/products/' + id, add ? 'put' : 'delete')
    productId.value = null
    await select(current.value.id)
  })
}
function grantProvider(id, add) {
  run(async () => {
    await platform(path() + '/providers/' + id, add ? 'put' : 'delete')
    providerId.value = null
    await select(current.value.id)
  })
}
function show(kind) {
  error.value = ''
  dialog.value = kind
  form.value = {
    name: '',
    productLimit: 10,
    deviceLimit: 100,
    dailyLimit: 10000,
    requestsPerMinute: 60,
    scopes: ['product:read'],
    days: kind === 'ticket' ? 1 : 30,
  }
}
function submit() {
  run(async () => {
    const { name, productLimit, deviceLimit, dailyLimit, requestsPerMinute, scopes, days } =
      form.value
    if (!name.trim()) throw new Error('请填写名称或设备 ID')
    if (dialog.value === 'app') {
      const created = await platform(
        'applications',
        'post',
        isAdmin.value ? { name, productLimit, deviceLimit, dailyLimit } : { name }
      )
      dialog.value = ''
      await load(1, created.id)
      return
    }
    const expiresAt = days ? new Date(Date.now() + days * 86400000).toISOString() : null
    const issue = dialog.value === 'key'
    const result = issue
      ? await platform(path() + '/keys', 'post', { name, scopes, expiresAt, requestsPerMinute })
      : await platform('activation-tickets', 'post', { deviceId: name, expiresAt })
    dialog.value = ''
    secret.value = result.secret
    if (issue) {
      tab.value = 'keys'
      await select(current.value.id)
    }
  })
}
async function copy() {
  try {
    await navigator.clipboard.writeText(secret.value)
    message.success('已复制')
  } catch {
    message.warning('请手动选择并复制凭证')
  }
}
onMounted(() => run(() => load()))
onDeactivated(() => {
  secret.value = ''
  dialog.value = ''
})
</script>

<style scoped>
.open-platform {
  display: grid;
  gap: 18px;
  padding: 22px;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}

header,
.summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

h1 {
  font-size: 24px;
  margin: 0 0 6px;
}

p {
  color: #667085;
  margin: 0 0 10px;
}

.summary {
  background: #f5f8fc;
  padding: 16px 22px;
  border-radius: 8px;
  justify-content: flex-start;
  gap: 32px;
}

.summary b {
  margin-left: 8px;
  color: #183558;
}

.product-picker {
  width: 260px;
}

.secret {
  margin: 18px 0;
  font-family: monospace;
}

.scopes {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}

@media (max-width: 640px) {
  .open-platform {
    padding: 10px;
  }

  .scopes {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
