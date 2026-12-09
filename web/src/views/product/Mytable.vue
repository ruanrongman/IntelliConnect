<template>    
  <div
    class="table-container"
    @pointerdown.capture="handleTablePointerDown"
    @focusin.capture="handleTableFocusIn"
    @focusout.capture="resumePaginationRefreshSoon"
  >    
    <a-table     
      :columns="columns"     
      :data-source="dataSource"     
      :pagination="pagination"    
      :loading="tableLoading"
      :row-key="(record) => record.id"
      class="custom-table"    
      @change="handleTableChange"
    >    
      <template #headerCell="{ column }">
        <template v-if="column.key === 'secret'">
          {{ column.title }}
          <a-tooltip title="复制密钥后，可用于微信服务号绑定产品。" :trigger="['hover', 'focus']">
            <span class="secret-help" tabindex="0" aria-label="产品密钥用途">
              <QuestionCircleOutlined />
            </span>
          </a-tooltip>
        </template>
      </template>
      <template #secret="{ text, record }">
        <a-space v-if="text" :size="4" wrap>
          <span v-if="visibleSecretId === record.id" class="secret-value">{{ text }}</span>
          <span v-else aria-label="密钥已隐藏">••••••••</span>
          <a-button type="link" aria-label="复制密钥" @click="copyToClipboard(text)">
            <template #icon><CopyOutlined /></template>
            复制
          </a-button>
          <a-button
            type="link"
            :aria-label="visibleSecretId === record.id ? '隐藏密钥' : '显示密钥'"
            @click="visibleSecretId = visibleSecretId === record.id ? null : record.id"
          >
            <template #icon>
              <EyeOutlined v-if="visibleSecretId === record.id" />
              <EyeInvisibleOutlined v-else />
            </template>
          </a-button>
        </a-space>
        <span v-else>—</span>
      </template>
      <template #action="{ record }">    
        <a-space>
          <a-button
            type="link"
            @click="handleGetMcpUrl(record)"
          >
            <template #icon><LinkOutlined /></template>
            获取MCP端点
          </a-button>
          <a-button
            type="link"
            @click="handleToolManage(record)"
          >
            <template #icon><SettingOutlined /></template>
            工具管理
          </a-button>
          <a-button
            type="link"
            @click="handleRuntimeConfig(record)"
          >
            <template #icon><ControlOutlined /></template>
            运行参数
          </a-button>
          <a-button
            type="link"
            danger
            @click="handleDelete(record)"
          >
            <template #icon><DeleteOutlined /></template>
            删除信息
          </a-button>
        </a-space>   
      </template>    
    </a-table>    
      
    <!-- MCP URL 显示弹窗 -->  
    <a-modal  
      v-model:visible="mcpUrlModalVisible"  
      title="MCP端点信息"  
      :footer="null"  
      width="800px"  
    >  
      <div v-if="currentProductId">  
        <a-card
          title="MCP端点选择"
          size="small"
          style="margin-bottom: 16px;"
        >
          <a-radio-group
            v-model:value="currentEndpointIndex"
            button-style="solid"
            :disabled="mcpCompatibilitySaving"
            @change="handleEndpointChange"
          >
            <a-radio-button
              v-for="endpoint in endpointOptions"
              :key="endpoint"
              :value="endpoint"
            >
              端点 {{ endpoint }}
            </a-radio-button>
          </a-radio-group>
        </a-card>
        <!-- MCP端点URL部分 -->  
        <a-card 
          :title="`MCP端点URL（端点 ${currentEndpointIndex}）`"
          size="small" 
          style="margin-bottom: 16px;"
        >  
          <a-spin :spinning="mcpUrlLoading">
            <div style="display: flex; align-items: center; gap: 8px;">  
              <a-input   
                :value="mcpUrlData && mcpUrlData.url ? mcpUrlData.url : ''"   
                readonly   
                style="font-family: monospace; flex: 1;"  
              />  
              <a-button   
                type="primary"
                :disabled="!mcpUrlData || !mcpUrlData.url"
                @click="copyToClipboard(mcpUrlData.url)"  
              >  
                <template #icon><CopyOutlined /></template>  
                复制  
              </a-button>  
            </div>
            <div class="mcp-compatibility-setting">
              <span id="mcp-compatibility-label">强力兼容模式</span>
              <a-tooltip
                title="开启后，此端点将在客户端下次连接时直接使用旧版 MCP 协议（2025-03-26）握手。关闭时，先尝试新版协议，必要时自动回退。"
                :trigger="['hover', 'focus']"
              >
                <QuestionCircleOutlined tabindex="0" aria-label="强力兼容模式说明" />
              </a-tooltip>
              <a-switch
                aria-labelledby="mcp-compatibility-label"
                :checked="mcpUrlData?.legacyHandshakeEnabled ?? false"
                :disabled="!mcpUrlData || mcpUrlLoading || mcpCompatibilitySaving"
                :loading="mcpCompatibilitySaving"
                @change="saveMcpCompatibility"
              />
            </div>
          </a-spin>
        </a-card>  
          
        <!-- MCP工具列表部分 -->  
        <a-card   
          v-if="mcpToolsData && mcpToolsData.length > 0"   
          :title="`可用MCP工具（端点 ${currentEndpointIndex}）`"
          size="small"  
        >  
          <template #extra>
            <a-button 
              size="small" 
              type="text" 
              :loading="mcpToolsLoading || mcpToolsRefreshing"
              @click="refreshMcpTools"
            >
              <template #icon><ReloadOutlined /></template>
              刷新工具
            </a-button>
          </template>
          <a-spin :spinning="mcpToolsLoading">
          <div class="tools-container">  
            <a-collapse v-model:activeKey="activeToolKeys" ghost>  
              <a-collapse-panel  
                v-for="(tool, index) in mcpToolsData"  
                :key="index"  
                :header="tool.name"  
              >  
                <template #extra>  
                  <a-tag color="blue">工具</a-tag>  
                </template>  
                  
                <div class="tool-detail">  
                  <!-- 工具描述 -->  
                  <div class="tool-section">  
                    <h4>描述</h4>  
                    <p class="tool-description">{{ tool.description }}</p>  
                  </div>  
                    
                  <!-- 输入参数 -->  
                  <div class="tool-section" v-if="tool.inputSchema">  
                    <h4>输入参数</h4>  
                    <div class="schema-container">  
                      <!-- 参数列表 -->  
                      <div v-if="tool.inputSchema.properties" class="properties-list">  
                        <a-descriptions   
                          :column="1"   
                          bordered   
                          size="small"  
                          title="参数列表"  
                        >  
                          <a-descriptions-item   
                            v-for="(prop, propName) in tool.inputSchema.properties"   
                            :key="propName"  
                            :label="propName"  
                          >  
                            <div class="property-info">  
                              <a-tag :color="getTypeColor(prop.type)">{{ prop.type }}</a-tag>  
                              <span v-if="tool.inputSchema.required && tool.inputSchema.required.includes(propName)">  
                                <a-tag color="red" size="small">必填</a-tag>  
                              </span>  
                              <div v-if="prop.title" class="property-title">{{ prop.title }}</div>  
                              <div v-if="prop.description" class="property-description">{{ prop.description }}</div>  
                            </div>  
                          </a-descriptions-item>  
                        </a-descriptions>  
                      </div>  
                        
                      <!-- JSON Schema原始数据 -->  
                      <div class="schema-raw" style="margin-top: 16px;">  
                        <a-collapse size="small">  
                          <a-collapse-panel header="查看完整Schema" key="schema">  
                            <pre class="json-schema">{{ JSON.stringify(tool.inputSchema, null, 2) }}</pre>  
                          </a-collapse-panel>  
                        </a-collapse>  
                      </div>  
                    </div>  
                  </div>  
                    
                  <!-- 使用示例 -->  
                  <div class="tool-section">  
                    <h4>调用示例</h4>  
                    <div class="example-container">  
                      <pre class="tool-example">{{generateToolExample(tool)}}</pre>  
                      <a-button   
                        size="small"   
                        @click="copyToClipboard(generateToolExample(tool))"  
                      >  
                        <template #icon><CopyOutlined /></template>  
                        复制示例  
                      </a-button>  
                    </div>  
                  </div>  
                </div>  
              </a-collapse-panel>  
            </a-collapse>  
          </div>  
          </a-spin>
        </a-card>  
          
        <!-- 无工具提示 -->  
        <a-card v-else :title="`MCP工具（端点 ${currentEndpointIndex}）`" size="small">  
          <template #extra>
            <a-button 
              size="small" 
              type="text" 
              :loading="mcpToolsLoading || mcpToolsRefreshing"
              @click="refreshMcpTools"
            >
              <template #icon><ReloadOutlined /></template>
              刷新工具
            </a-button>
          </template>
          <a-spin :spinning="mcpToolsLoading">
            <a-empty :description="`端点 ${currentEndpointIndex} 暂无可用的MCP工具`" />
          </a-spin>
        </a-card>  
      </div>  
    </a-modal>  

    <!-- 运行参数配置弹窗 -->
    <a-modal
      v-model:visible="runtimeConfigModalVisible"
      :title="runtimeConfigTitle"
      :width="620"
      :confirm-loading="runtimeConfigSaving"
      ok-text="保存设置"
      cancel-text="取消"
      :body-style="{ maxHeight: 'calc(100vh - 220px)', overflowY: 'auto' }"
      @ok="submitRuntimeConfig"
    >
      <a-spin :spinning="runtimeConfigLoading">
        <a-alert
          message="产品级运行参数"
          description="这些配置会按产品生效。未配置或配置非法时，会自动使用默认值"
          type="info"
          show-icon
          style="margin-bottom: 16px;"
        />
        <a-form
          ref="runtimeConfigFormRef"
          :model="runtimeConfigForm"
          :rules="runtimeConfigRules"
          layout="vertical"
        >
          <div class="runtime-toggle-row">
            <a-form-item name="webSearchEnabled" class="runtime-toggle-item">
              <template #label>
                <span>联网搜索</span>
                <a-tooltip title="影响 FunctionCallingRouter、Router（Classifier/Chat 路径）、ChatTool、Agent 和 MCP Agent；不是所有模型都支持联网搜索，开启后仍可能因模型能力限制而调用失败。">
                  <QuestionCircleOutlined class="web-search-help" />
                </a-tooltip>
              </template>
              <a-switch v-model:checked="runtimeConfigForm.webSearchEnabled" />
            </a-form-item>
            <a-form-item name="youthProtectionEnabled" class="runtime-toggle-item">
              <template #label>
                <span>青少年模式</span>
                <a-tooltip title="开启后，保存产品角色时会检查角色名称和角色介绍是否适合未成年人。">
                  <QuestionCircleOutlined class="web-search-help" />
                </a-tooltip>
              </template>
              <a-switch v-model:checked="runtimeConfigForm.youthProtectionEnabled" />
            </a-form-item>
          </div>
          <a-form-item label="长期记忆">
            <div class="long-memory-init-actions">
              <a-button
                type="primary"
                :disabled="longMemoryStatus !== 'empty' || longMemoryInitializing"
                :loading="longMemoryStatus === 'loading' || longMemoryInitializing"
                @click="openLongMemoryInitModal"
              >
                一键初始化长期记忆
              </a-button>
              <a-button v-if="longMemoryStatus === 'error'" type="link" @click="retryLongMemoryStatus">
                重新检查
              </a-button>
            </div>
            <div class="long-memory-hint" role="status">
              <template v-if="longMemoryStatus === 'exists'">该产品已存在长期记忆</template>
              <template v-else-if="longMemoryStatus === 'error'">长期记忆状态获取失败</template>
              <template v-else-if="longMemoryStatus === 'loading'">正在检查长期记忆…</template>
              <template v-else-if="longMemoryInitializing">正在初始化长期记忆…</template>
              <template v-else>该产品尚未初始化长期记忆</template>
            </div>
          </a-form-item>
          <a-form-item label="Agent 最大轮次" name="agentEpochLimit">
            <a-input
              v-model:value="runtimeConfigForm.agentEpochLimit"
              inputmode="numeric"
              placeholder="请输入 1 到 100 的整数"
              @input="validateRuntimeConfigField('agentEpochLimit')"
              @blur="validateRuntimeConfigField('agentEpochLimit')"
              :disabled="runtimeConfigForm.agentUnlimited"
            />
          </a-form-item>
          <a-form-item label="Agent 取消工具调用次数限制" name="agentUnlimited">
            <a-switch v-model:checked="runtimeConfigForm.agentUnlimited" />
          </a-form-item>
          <a-form-item label="Agent 任务上下文窗口（Tokens）" name="agentMemoryContextWindowTokens">
            <a-input
              v-model:value="runtimeConfigForm.agentMemoryContextWindowTokens"
              inputmode="numeric"
              placeholder="请输入 1 到 1000000 的整数"
              @input="validateRuntimeConfigField('agentMemoryContextWindowTokens')"
              @blur="validateRuntimeConfigField('agentMemoryContextWindowTokens')"
            />
          </a-form-item>
          <a-form-item label="Agent 摘要触发阈值" name="agentMemorySummaryThresholdRatio">
            <a-slider v-model:value="runtimeConfigForm.agentMemorySummaryThresholdRatio" :min="0.1" :max="1" :step="0.05" />
          </a-form-item>
          <a-form-item label="Agent 保留最近工具轮次" name="agentMemoryRecentTurns">
            <a-input
              v-model:value="runtimeConfigForm.agentMemoryRecentTurns"
              inputmode="numeric"
              placeholder="请输入 1 到 100 的整数"
              @input="validateRuntimeConfigField('agentMemoryRecentTurns')"
              @blur="validateRuntimeConfigField('agentMemoryRecentTurns')"
            />
          </a-form-item>
          <a-form-item label="MCP Agent 最大轮次" name="mcpAgentEpochLimit">
            <a-input
              v-model:value="runtimeConfigForm.mcpAgentEpochLimit"
              inputmode="numeric"
              placeholder="请输入 1 到 100 的整数"
              @input="validateRuntimeConfigField('mcpAgentEpochLimit')"
              @blur="validateRuntimeConfigField('mcpAgentEpochLimit')"
              :disabled="runtimeConfigForm.mcpAgentUnlimited"
            />
          </a-form-item>
          <a-form-item label="MCP Agent 取消工具调用次数限制" name="mcpAgentUnlimited">
            <a-switch v-model:checked="runtimeConfigForm.mcpAgentUnlimited" />
          </a-form-item>
          <a-form-item label="MCP Agent 任务上下文窗口（Tokens）" name="mcpAgentMemoryContextWindowTokens">
            <a-input
              v-model:value="runtimeConfigForm.mcpAgentMemoryContextWindowTokens"
              inputmode="numeric"
              placeholder="请输入 1 到 1000000 的整数"
              @input="validateRuntimeConfigField('mcpAgentMemoryContextWindowTokens')"
              @blur="validateRuntimeConfigField('mcpAgentMemoryContextWindowTokens')"
            />
          </a-form-item>
          <a-form-item label="MCP Agent 摘要触发阈值" name="mcpAgentMemorySummaryThresholdRatio">
            <a-slider v-model:value="runtimeConfigForm.mcpAgentMemorySummaryThresholdRatio" :min="0.1" :max="1" :step="0.05" />
          </a-form-item>
          <a-form-item label="MCP Agent 保留最近工具轮次" name="mcpAgentMemoryRecentTurns">
            <a-input
              v-model:value="runtimeConfigForm.mcpAgentMemoryRecentTurns"
              inputmode="numeric"
              placeholder="请输入 1 到 100 的整数"
              @input="validateRuntimeConfigField('mcpAgentMemoryRecentTurns')"
              @blur="validateRuntimeConfigField('mcpAgentMemoryRecentTurns')"
            />
          </a-form-item>
          <a-form-item label="MCP 工具调用超时（秒）" name="mcpTimeOutLimit">
            <a-input
              v-model:value="runtimeConfigForm.mcpTimeOutLimit"
              inputmode="numeric"
              placeholder="请输入 1 到 3600 的整数"
              @input="validateRuntimeConfigField('mcpTimeOutLimit')"
              @blur="validateRuntimeConfigField('mcpTimeOutLimit')"
            />
          </a-form-item>
          <a-form-item label="记忆上下文窗口（Tokens）" name="memoryContextWindowTokens">
            <a-input
              v-model:value="runtimeConfigForm.memoryContextWindowTokens"
              inputmode="numeric"
              placeholder="请输入 1 到 1000000 的整数"
              @input="validateRuntimeConfigField('memoryContextWindowTokens')"
              @blur="validateRuntimeConfigField('memoryContextWindowTokens')"
            />
          </a-form-item>
          <a-form-item label="记忆摘要触发阈值" name="memorySummaryThresholdRatio">
            <div class="memory-summary-threshold-slider">
              <a-slider
                v-model:value="runtimeConfigForm.memorySummaryThresholdRatio"
                :min="0.1"
                :max="1"
                :step="0.1"
                :marks="memorySummaryThresholdMarks"
                @change="validateRuntimeConfigField('memorySummaryThresholdRatio')"
              />
            </div>
          </a-form-item>
          <a-form-item label="保留最近对话轮次" name="memoryRecentTurns">
            <a-input
              v-model:value="runtimeConfigForm.memoryRecentTurns"
              inputmode="numeric"
              placeholder="请输入 1 到 100 的整数"
              @input="validateRuntimeConfigField('memoryRecentTurns')"
              @blur="validateRuntimeConfigField('memoryRecentTurns')"
            />
          </a-form-item>
          <a-form-item label="青少年模式最大对话轮次" name="youthProtectionTalkMaxLimit">
            <a-input
              v-model:value="runtimeConfigForm.youthProtectionTalkMaxLimit"
              inputmode="numeric"
              placeholder="请输入 1 到 3000 的整数"
              @input="validateRuntimeConfigField('youthProtectionTalkMaxLimit')"
              @blur="validateRuntimeConfigField('youthProtectionTalkMaxLimit')"
            />
          </a-form-item>
        </a-form>
      </a-spin>
    </a-modal>

    <a-modal
      v-model:visible="longMemoryInitModalVisible"
      title="初始化长期记忆"
      ok-text="确认初始化"
      cancel-text="取消"
      :confirm-loading="longMemoryInitializing"
      @ok="handleFastInitLongMemory"
    >
      <a-form layout="vertical">
        <a-form-item label="所在城市" required>
          <a-input
            v-model:value="longMemoryCity"
            placeholder="请输入您的城市"
            :maxlength="255"
            @press-enter="handleFastInitLongMemory"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 工具管理弹窗 -->
    <a-modal
      v-model:visible="toolManageModalVisible"
      title="工具管理"
      :width="700"
      :footer="null"
    >
      <a-spin :spinning="toolManageLoading">
        <div class="tool-manage-header">
          <a-alert
            message="选择要禁用的工具"
            description="默认不禁用任何工具，勾选后该工具将被禁用。已禁用的工具显示为灰色。"
            type="info"
            show-icon
            style="margin-bottom: 16px;"
          />
          <div class="tool-manage-actions">
            <a-space>
              <a-button size="small" @click="selectAllTools">全选</a-button>
              <a-button size="small" @click="clearAllTools">清空</a-button>
              <a-button size="small" type="primary" :loading="toolSubmitLoading" @click="submitToolBans">
                保存设置
              </a-button>
              <a-button
                size="small"
                danger
                :loading="toolClearLoading"
                @click="clearAllBannedTools"
              >
                清除所有禁用
              </a-button>
            </a-space>
          </div>

          <!-- 统计信息 -->
          <div class="tool-stats">
            <a-space>
              <a-tag color="green">可用: {{ availableToolsCount }}</a-tag>
              <a-tag color="red">已禁用: {{ selectedBannedTools.length }}</a-tag>
              <a-tag color="blue">总计: {{ Object.keys(availableTools).length }}</a-tag>
            </a-space>
          </div>
        </div>
        <div class="tools-list">
          <div class="tool-item" v-for="(tool, key) in availableTools" :key="key">
            <div 
              class="tool-content" 
              :class="{ 'tool-banned': selectedBannedTools.includes(key) }"
            >
              <div class="tool-checkbox">
                <a-checkbox 
                  :checked="selectedBannedTools.includes(key)"
                  @change="(e) => handleToolChange(key, e.target.checked)"
                />
              </div>
              <div class="tool-info">
                <div class="tool-header">
                  <div class="tool-name">
                    <a-tag :color="selectedBannedTools.includes(key) ? 'default' : 'blue'">
                      {{ key }}
                    </a-tag>
                    <span class="tool-title" :class="{ 'banned-title': selectedBannedTools.includes(key) }">
                      {{ tool.name }}
                    </span>
                    <a-tag v-if="selectedBannedTools.includes(key)" color="red" size="small">
                      已禁用
                    </a-tag>
                  </div>
                </div>
                <div class="tool-desc" :class="{ 'banned-desc': selectedBannedTools.includes(key) }">
                  {{ tool.description }}
                </div>
              </div>
            </div>
          </div>
        </div>

        <div class="tool-manage-footer">
          <a-space>
            <span>已选择 {{ selectedBannedTools.length }} 个工具禁用</span>
            <a-button type="primary" :loading="toolSubmitLoading" @click="submitToolBans">
              保存设置
            </a-button>
            <a-button @click="toolManageModalVisible = false">取消</a-button>
          </a-space>
        </div>
      </a-spin>
    </a-modal>
  </div>    
</template>    
    
    
<script setup>    
import { ref, onMounted, onUnmounted, computed } from 'vue';    
import { message } from 'ant-design-vue'    
import { getProductPage, deleteProduct } from '@/api/product';    
import { getMcpPointUrl, getMcpPointTools, updateMcpPointCompatibility } from '@/api/mcpPoint'
import { getProductToolsBan, postProductToolsBan, deleteProductToolsBan } from '@/api/productToolsBan'; // 导入工具管理API
import { getUserConfigByName, updateUserConfig } from '@/api/userConfig'
import { getLongMemoryByProductId, fastInitLongMemory } from '@/api/agentLongMemory'
import { useRouter } from 'vue-router'    
import {
  ControlOutlined,
  CopyOutlined,
  DeleteOutlined,
  EyeInvisibleOutlined,
  EyeOutlined,
  LinkOutlined,
  QuestionCircleOutlined,
  ReloadOutlined,
  SettingOutlined,
} from '@ant-design/icons-vue'
    
    
const router = useRouter()    
    
// MCP URL 相关状态  
const mcpUrlModalVisible = ref(false)  
const mcpUrlData = ref(null)  
const mcpToolsData = ref([])  
const mcpUrlLoading = ref(false)  
const mcpToolsLoading = ref(false)
const mcpToolsRefreshing = ref(false) // 新增：刷新工具的loading状态
const mcpCompatibilitySaving = ref(false)
let mcpEndpointRequestId = 0
const activeToolKeys = ref([]) // 控制工具面板展开状态  
const currentProductId = ref(null) // 新增：保存当前产品ID用于刷新
const currentEndpointIndex = ref(1)
const endpointCount = ref(5)
const endpointOptions = computed(() => Array.from({ length: endpointCount.value }, (_, index) => index + 1))

const runtimeConfigModalVisible = ref(false)
const runtimeConfigFormRef = ref(null)
const runtimeConfigLoading = ref(false)
const runtimeConfigSaving = ref(false)
const currentRuntimeProduct = ref(null)
const longMemoryStatus = ref('loading')
const longMemoryInitializing = ref(false)
const longMemoryInitModalVisible = ref(false)
const longMemoryCity = ref('')
let runtimeConfigRequestSequence = 0
const runtimeConfigForm = ref({
  webSearchEnabled: false,
  youthProtectionEnabled: false,
  agentEpochLimit: 5,
  agentUnlimited: false,
  agentMemoryContextWindowTokens: 300000,
  agentMemorySummaryThresholdRatio: 0.75,
  agentMemoryRecentTurns: 4,
  mcpAgentEpochLimit: 5,
  mcpAgentUnlimited: false,
  mcpAgentMemoryContextWindowTokens: 300000,
  mcpAgentMemorySummaryThresholdRatio: 0.75,
  mcpAgentMemoryRecentTurns: 4,
  mcpTimeOutLimit: 12,
  memoryContextWindowTokens: 300000,
  memorySummaryThresholdRatio: 0.5,
  memoryRecentTurns: 4,
  youthProtectionTalkMaxLimit: 1000
})
const runtimeConfigTitle = computed(() => {
  const product = currentRuntimeProduct.value
  return product ? `运行参数 - ${product.name || ('产品 ' + product.id)}` : '运行参数'
})
const memorySummaryThresholdMarks = {
  0.1: '0.1',
  0.5: '0.5',
  1: '1.0'
}

const runtimeConfigItems = [
  {
    field: 'webSearchEnabled',
    key: 'web-search.enabled',
    defaultValue: 'false',
    valueType: 'boolean',
    label: '联网搜索',
    des: 'Enable web search for FunctionCallingRouter, Router and Chat'
  },
  {
    field: 'youthProtectionEnabled',
    key: 'youth-protection.enabled',
    defaultValue: 'false',
    valueType: 'boolean',
    label: '青少年模式',
    des: 'Enable youth protection checks when saving product roles'
  },
  {
    field: 'agentEpochLimit',
    key: 'agent.epoch_limit',
    defaultValue: '5',
    min: '1',
    max: '100',
    valueType: 'integer',
    label: 'Agent 最大轮次',
    des: 'Agent maximum epoch limit'
  },
  {
    field: 'agentUnlimited',
    key: 'agent.unlimited',
    defaultValue: 'false',
    valueType: 'boolean',
    label: 'Agent 取消工具调用次数限制',
    des: 'Remove the Agent tool-call epoch limit; task context compaction remains active'
  },
  {
    field: 'agentMemoryContextWindowTokens',
    key: 'agent.memory.context-window-tokens',
    defaultValue: '300000',
    min: '1',
    max: '1000000',
    valueType: 'integer',
    label: 'Agent 任务上下文窗口（Tokens）',
    des: 'Agent task context token budget'
  },
  {
    field: 'agentMemorySummaryThresholdRatio',
    key: 'agent.memory.summary-threshold-ratio',
    defaultValue: '0.75',
    min: '0.1',
    max: '1',
    valueType: 'decimal',
    label: 'Agent 摘要触发阈值',
    des: 'Agent task context compaction threshold ratio'
  },
  {
    field: 'agentMemoryRecentTurns',
    key: 'agent.memory.recent-turns',
    defaultValue: '4',
    min: '1',
    max: '100',
    valueType: 'integer',
    label: 'Agent 保留最近工具轮次',
    des: 'Recent Agent tool turns retained after compaction'
  },
  {
    field: 'mcpAgentEpochLimit',
    key: 'mcp.agent.epoch_limit',
    defaultValue: '5',
    min: '1',
    max: '100',
    valueType: 'integer',
    label: 'MCP Agent 最大轮次',
    des: 'MCP Agent maximum epoch limit'
  },
  {
    field: 'mcpAgentUnlimited',
    key: 'mcp.agent.unlimited',
    defaultValue: 'false',
    valueType: 'boolean',
    label: 'MCP Agent 取消工具调用次数限制',
    des: 'Remove the MCP Agent tool-call epoch limit; task context compaction remains active'
  },
  {
    field: 'mcpAgentMemoryContextWindowTokens',
    key: 'mcp.agent.memory.context-window-tokens',
    defaultValue: '300000',
    min: '1',
    max: '1000000',
    valueType: 'integer',
    label: 'MCP Agent 任务上下文窗口（Tokens）',
    des: 'MCP Agent task context token budget'
  },
  {
    field: 'mcpAgentMemorySummaryThresholdRatio',
    key: 'mcp.agent.memory.summary-threshold-ratio',
    defaultValue: '0.75',
    min: '0.1',
    max: '1',
    valueType: 'decimal',
    label: 'MCP Agent 摘要触发阈值',
    des: 'MCP Agent task context compaction threshold ratio'
  },
  {
    field: 'mcpAgentMemoryRecentTurns',
    key: 'mcp.agent.memory.recent-turns',
    defaultValue: '4',
    min: '1',
    max: '100',
    valueType: 'integer',
    label: 'MCP Agent 保留最近工具轮次',
    des: 'Recent MCP Agent tool turns retained after compaction'
  },
  {
    field: 'mcpTimeOutLimit',
    key: 'mcp.time_out_limit',
    defaultValue: '12',
    min: '1',
    max: '3600',
    valueType: 'integer',
    label: 'MCP 工具调用超时（秒）',
    des: 'MCP tool call timeout seconds'
  },
  {
    field: 'memoryContextWindowTokens',
    key: 'memory.context-window-tokens',
    defaultValue: '300000',
    min: '1',
    max: '1000000',
    valueType: 'integer',
    label: '记忆上下文窗口（Tokens）',
    des: 'Memory context window tokens'
  },
  {
    field: 'memorySummaryThresholdRatio',
    key: 'memory.summary-threshold-ratio',
    defaultValue: '0.5',
    min: '0.1',
    max: '1',
    valueType: 'decimal',
    label: '记忆摘要阈值比例',
    des: 'Memory summary threshold ratio'
  },
  {
    field: 'memoryRecentTurns',
    key: 'memory.recent-turns',
    defaultValue: '4',
    min: '1',
    max: '100',
    valueType: 'integer',
    label: '保留最近对话轮次',
    des: 'Recent memory turns to retain'
  },
  {
    field: 'youthProtectionTalkMaxLimit',
    key: 'youth-protection-talk.maxLimit',
    defaultValue: '1000',
    min: '1',
    max: '3000',
    valueType: 'integer',
    label: '青少年模式最大对话轮次',
    des: 'Maximum youth-protection conversation epochs within the timeout window'
  }
]

const getRuntimeConfigItem = (field) => runtimeConfigItems.find((item) => item.field === field)

const createRuntimeConfigValidator = (field) => {
  return async (_rule, value) => {
    const item = getRuntimeConfigItem(field)
    const parsed = parseConfigValue(value, item?.valueType)
    if (item?.valueType === 'boolean') {
      return typeof parsed === 'boolean'
        ? Promise.resolve()
        : Promise.reject(new Error(`${item.label}必须是 true 或 false`))
    }
    if (!item || !isConfigValueInRange(parsed, item)) {
      const valueDescription = item?.valueType === 'decimal' ? '数字' : '整数'
      return Promise.reject(new Error(`${item?.label || '配置项'}必须是 ${item?.min} 到 ${item?.max} 之间的${valueDescription}`))
    }
    return Promise.resolve()
  }
}

const runtimeConfigRules = runtimeConfigItems.reduce((rules, item) => {
  rules[item.field] = [
    {
      validator: createRuntimeConfigValidator(item.field),
      trigger: ['change', 'blur']
    }
  ]
  return rules
}, {})
// 工具管理相关状态
const toolManageModalVisible = ref(false)
const toolManageLoading = ref(false)
const toolSubmitLoading = ref(false)
const toolClearLoading = ref(false)
const selectedBannedTools = ref([])
const currentManageProductId = ref(null)

// 可用工具列表
const availableTools = {
  '1': { name: 'Query weather', description: '查询天气信息' },
  '2': { name: 'Control electrical', description: '控制和查询电器（不包括播放音乐和小智设备）' },
  '3': { name: 'Music control', description: '点歌或播放音乐（包括推荐音乐）' },
  '4': { name: 'Complex tasks', description: '需要深度规划和思考的复杂任务（关闭后内部工具将无法与外部工具协同）' },
  '6': { name: 'Product binding', description: '绑定或解绑产品(微信环境才会自动启用，设备聊天无需手动禁用)' },
  '7': { name: 'Switch products', description: '切换控制的产品(微信环境才会自动启用，设备聊天无需手动禁用)' },
  '8': { name: 'Schedule management', description: '日程管理和提醒任务(微信环境才会自动启用，设备聊天无需手动禁用)' },
  '9': { name: 'Role and voice', description: '所有关于角色和语音的功能' },
  '10': { name: 'MCP', description: '外部MCP总开关' },
  'knowledge': {name: '知识库', description: '知识库开关'},
  'markdownToPdf': { name: 'Markdown 转 PDF', description: '将云电脑中的 Markdown 文件转换为 PDF，自动保存到会话工作区' }
}

// 计算可用工具数量
const availableToolsCount = computed(() => {
  return Object.keys(availableTools).length - selectedBannedTools.value.length
})
    
const tableLoading = ref(false)
const silentRefreshing = ref(false)
const paginationInteracting = ref(false)
const pagination = ref({
  current: 1,
  pageSize: 5,
  total: 0,
  showSizeChanger: true,
  pageSizeOptions: ['5', '10', '20', '50'],
  showTotal: (total) => `共 ${total} 条`
})
    
    
const dataSource = ref([]);
const visibleSecretId = ref(null)
    
    
const columns = [    
  {    
    title: '产品id',    
    dataIndex: 'id',    
    key: 'id',    
  },    
  {    
    title: '产品名称',    
    dataIndex: 'name',    
    key: 'name',    
  },    
  {    
    title: '密钥',    
    dataIndex: 'secret',
    key: 'secret',
    slots: { customRender: 'secret' },
  },    
  {    
    title: '注册状态',    
    dataIndex: 'register',    
    key: 'register',    
  },    
  {    
    title: 'Action',    
    key: 'action',    
    slots: { customRender: 'action' },    
    width: 360,
  },    
];    
    
    
let intervalId
let paginationInteractionTimer

onMounted(() => {
  fetchProduct()
  intervalId = setInterval(() => {
    if (canSilentRefresh()) {
      fetchProduct({ silent: true })
    }
  }, 1000)
})

onUnmounted(() => {
  clearInterval(intervalId)
  clearTimeout(paginationInteractionTimer)
})

let requestSequence = 0

const fetchProduct = (options = {}) => {
  if ((tableLoading.value || silentRefreshing.value) && !options.force) {
    return
  }
  const currentRequest = ++requestSequence
  if (options.silent) {
    silentRefreshing.value = true
  } else {
    tableLoading.value = true
  }
  getProductPage({
    pageNum: pagination.value.current,
    pageSize: pagination.value.pageSize
  })    
    .then((res) => {    
      if (currentRequest !== requestSequence) {
        return
      }
      const { data, errorCode } = res.data;    
      if(errorCode===2001){
        router.push('/login')    
      }    
      if(errorCode===200&& data){
        const productList = getPageContent(data)
        const total = getPageTotal(data, productList.length)
        const current = getPageCurrent(data, pagination.value.current)
        pagination.value = {
          ...pagination.value,
          current,
          pageSize: getPageSize(data, pagination.value.pageSize),
          total
        }
        dataSource.value = productList.map((item, index) => ({
          id: item.id,    
          name: item.productName,    
          secret: item.keyvalue,
          register: item.register,    
          mqttUser: item.mqttUser
        }));
        const maxPage = Math.max(1, Math.ceil(total / pagination.value.pageSize))
        if (pagination.value.current > maxPage) {
          pagination.value = {
            ...pagination.value,
            current: maxPage
          }
          fetchProduct({ force: true })
        }
      } else {    
        // 当没有数据时，设置为空数组    
        dataSource.value = [];    
        pagination.value = {
          ...pagination.value,
          total: 0
        }
      }    
    })    
    .catch((err) => {    
      console.log(err);    
    })
    .finally(() => {
      if (currentRequest === requestSequence) {
        tableLoading.value = false
        silentRefreshing.value = false
      }
    });    
};    

const loadLongMemoryStatus = async (productId, requestId) => {
  longMemoryStatus.value = 'loading'
  try {
    const response = await getLongMemoryByProductId({ productId })
    if (requestId !== runtimeConfigRequestSequence) return
    const { data, errorCode } = response.data || {}
    if (errorCode === 200 && Array.isArray(data)) {
      longMemoryStatus.value = data.length > 0 ? 'exists' : 'empty'
    } else {
      longMemoryStatus.value = 'error'
      if (errorCode === 2001) router.push('/login')
    }
  } catch (error) {
    if (requestId !== runtimeConfigRequestSequence) return
    longMemoryStatus.value = 'error'
    console.log('获取长期记忆状态失败:', error)
  }
}

const retryLongMemoryStatus = () => {
  if (currentRuntimeProduct.value && longMemoryStatus.value === 'error') {
    loadLongMemoryStatus(currentRuntimeProduct.value.id, runtimeConfigRequestSequence)
  }
}

const openLongMemoryInitModal = () => {
  if (!currentRuntimeProduct.value || longMemoryStatus.value !== 'empty' || longMemoryInitializing.value) {
    return
  }
  longMemoryCity.value = ''
  longMemoryInitModalVisible.value = true
}

const handleFastInitLongMemory = async () => {
  if (!currentRuntimeProduct.value || longMemoryInitializing.value || longMemoryStatus.value !== 'empty') {
    return
  }
  const city = longMemoryCity.value.trim()
  if (!city) {
    message.warning('请输入您的城市')
    return
  }
  const productId = currentRuntimeProduct.value.id
  const requestId = runtimeConfigRequestSequence
  longMemoryInitializing.value = true
  try {
    const response = await fastInitLongMemory({ productId, city })
    if (requestId !== runtimeConfigRequestSequence) return
    const { errorCode } = response.data || {}
    if (errorCode === 200) {
      longMemoryStatus.value = 'exists'
      longMemoryInitModalVisible.value = false
      message.success('长期记忆初始化成功')
    } else if (errorCode === 2001) {
      router.push('/login')
    } else if (errorCode === 3005) {
      longMemoryStatus.value = 'exists'
      longMemoryInitModalVisible.value = false
      message.info('该产品已存在长期记忆')
    } else {
      message.error('长期记忆初始化失败')
    }
  } catch (error) {
    if (requestId !== runtimeConfigRequestSequence) return
    console.log('初始化长期记忆失败:', error)
    message.error('长期记忆初始化失败')
    await loadLongMemoryStatus(productId, requestId)
  } finally {
    if (requestId === runtimeConfigRequestSequence) longMemoryInitializing.value = false
  }
}

const getPageContent = (pageData) => {
  if (Array.isArray(pageData)) {
    return pageData
  }
  if (Array.isArray(pageData?.content)) {
    return pageData.content
  }
  if (Array.isArray(pageData?.data)) {
    return pageData.data
  }
  return []
}

const getPageTotal = (pageData, fallback) => {
  const total = pageData?.totalElements ?? pageData?.page?.totalElements ?? pageData?.total
  const totalNumber = Number(total)
  return Number.isFinite(totalNumber) ? totalNumber : fallback
}

const getPageCurrent = (pageData, fallback) => {
  const number = pageData?.number ?? pageData?.page?.number
  const currentNumber = Number(number)
  return Number.isFinite(currentNumber) ? currentNumber + 1 : fallback
}

const getPageSize = (pageData, fallback) => {
  const size = pageData?.size ?? pageData?.page?.size
  const sizeNumber = Number(size)
  return Number.isFinite(sizeNumber) ? sizeNumber : fallback
}

const pausePaginationRefresh = () => {
  paginationInteracting.value = true
  clearTimeout(paginationInteractionTimer)
}

const resumePaginationRefreshSoon = () => {
  clearTimeout(paginationInteractionTimer)
  paginationInteractionTimer = setTimeout(() => {
    paginationInteracting.value = false
  }, 800)
}

const hasOpenPaginationDropdown = () => {
  if (typeof document === 'undefined') {
    return false
  }
  return Array.from(document.querySelectorAll('.ant-select-dropdown')).some((dropdown) => {
    if (dropdown.classList.contains('ant-select-dropdown-hidden')) {
      return false
    }
    const style = window.getComputedStyle(dropdown)
    const rect = dropdown.getBoundingClientRect()
    return style.display !== 'none' && style.visibility !== 'hidden' && rect.width > 0 && rect.height > 0
  })
}

const canSilentRefresh = () => {
  return !paginationInteracting.value && !hasOpenPaginationDropdown()
}

const isPaginationElement = (target) => {
  return target?.closest?.('.ant-pagination')
}

const handleTablePointerDown = (event) => {
  if (isPaginationElement(event.target)) {
    pausePaginationRefresh()
  }
}

const handleTableFocusIn = (event) => {
  if (isPaginationElement(event.target)) {
    pausePaginationRefresh()
  }
}

const handleTableChange = (paginationInfo) => {
  visibleSecretId.value = null
  const pageSizeChanged = paginationInfo.pageSize !== pagination.value.pageSize
  pagination.value = {
    ...pagination.value,
    current: pageSizeChanged ? 1 : paginationInfo.current,
    pageSize: paginationInfo.pageSize
  }
  paginationInteracting.value = false
  fetchProduct({ force: true })
}

defineExpose({
  fetchProduct: () => fetchProduct({ force: true })
})
  
  
const normalizeMcpUrlData = (urlData) => {
  if (urlData && typeof urlData === 'object') {
    endpointCount.value = Number(urlData.endpointCount) || endpointCount.value
    currentEndpointIndex.value = Number(urlData.endpointIndex) || currentEndpointIndex.value
    return {
      url: urlData.url || '',
      legacyHandshakeEnabled: urlData.legacyHandshakeEnabled === true
    }
  }
  return {
    url: urlData || ''
  }
}

const loadMcpEndpoint = async (productId, endpointIndex) => {
  const requestId = ++mcpEndpointRequestId
  try {  
    currentEndpointIndex.value = endpointIndex
    mcpUrlLoading.value = true  
    mcpToolsLoading.value = true
    mcpToolsRefreshing.value = false
    mcpUrlData.value = null  
    mcpToolsData.value = []  
    activeToolKeys.value = []  
  
    // 获取MCP端点URL  
    const urlResponse = await getMcpPointUrl({ productId, endpointIndex })  
    if (requestId !== mcpEndpointRequestId) return
    const { data: urlData, errorCode: urlErrorCode } = urlResponse.data  
  
  
    if (urlErrorCode === 200) {  
      mcpUrlData.value = normalizeMcpUrlData(urlData)
      mcpUrlLoading.value = false
        
      // 同时获取工具列表  
      try {  
        const toolsResponse = await getMcpPointTools({ productId, endpointIndex })  
        if (requestId !== mcpEndpointRequestId) return
        const { data: toolsData, errorCode: toolsErrorCode } = toolsResponse.data  
          
        if (toolsErrorCode === 200 && toolsData && Array.isArray(toolsData)) {  
          mcpToolsData.value = toolsData  
          // 默认展开第一个工具  
          if (toolsData.length > 0) {  
            activeToolKeys.value = ['0']  
          }  
        }  
      } catch (toolsError) {  
        if (requestId !== mcpEndpointRequestId) return
        console.log('获取工具列表失败:', toolsError)  
        message.warning('获取MCP工具列表失败，但端点URL获取成功')  
      }  
        
    } else if (urlErrorCode === 2001) {  
      router.push('/login')  
      return  
    } else {  
      message.error('获取MCP端点失败')  
    }  
  } catch (error) {  
    if (requestId !== mcpEndpointRequestId) return
    console.log('获取MCP端点错误:', error)  
    message.error('获取MCP端点失败')  
  } finally {  
    if (requestId === mcpEndpointRequestId) {
      mcpUrlLoading.value = false
      mcpToolsLoading.value = false
    }
  }  
}

const saveMcpCompatibility = async (legacyHandshakeEnabled) => {
  if (!mcpUrlData.value || mcpCompatibilitySaving.value) return
  const productId = currentProductId.value
  const endpointIndex = currentEndpointIndex.value
  mcpCompatibilitySaving.value = true
  try {
    const { data } = await updateMcpPointCompatibility({
      productId,
      endpointIndex,
      legacyHandshakeEnabled
    })
    if (data.errorCode === 2001) {
      router.push('/login')
    } else if (data.errorCode !== 200) {
      message.error(data.errorMsg || '保存强力兼容模式失败')
    } else {
      if (productId === currentProductId.value && endpointIndex === currentEndpointIndex.value && mcpUrlData.value) {
        mcpUrlData.value.legacyHandshakeEnabled = legacyHandshakeEnabled
      }
      message.success(`端点 ${endpointIndex} 已保存，客户端重连后生效`)
    }
  } catch {
    message.error('保存强力兼容模式失败')
  } finally {
    mcpCompatibilitySaving.value = false
  }
}

// 获取MCP端点URL  
const handleGetMcpUrl = async (record) => {  
  mcpUrlModalVisible.value = true  
  currentProductId.value = record.id // 保存当前产品ID
  currentEndpointIndex.value = 1
  endpointCount.value = 5
  await loadMcpEndpoint(record.id, 1)
}  

const handleEndpointChange = async (event) => {
  if (!currentProductId.value) {
    return
  }
  await loadMcpEndpoint(currentProductId.value, event.target.value)
}


// 新增：刷新MCP工具列表
const refreshMcpTools = async () => {
  if (!currentProductId.value) {
    message.error('无法获取产品信息，请重新打开弹窗')
    return
  }
  const requestId = mcpEndpointRequestId

  try {
    mcpToolsRefreshing.value = true
    
    const toolsResponse = await getMcpPointTools({
      productId: currentProductId.value,
      endpointIndex: currentEndpointIndex.value
    })
    if (requestId !== mcpEndpointRequestId) return
    const { data: toolsData, errorCode: toolsErrorCode } = toolsResponse.data
    
    if (toolsErrorCode === 200 && toolsData && Array.isArray(toolsData)) {
      mcpToolsData.value = toolsData
      // 保持之前展开的工具面板状态，或默认展开第一个
      if (toolsData.length > 0 && activeToolKeys.value.length === 0) {
        activeToolKeys.value = ['0']
      }
      message.success(`端点 ${currentEndpointIndex.value} 已刷新，共获取到 ${toolsData.length} 个MCP工具`)
    } else if (toolsErrorCode === 2001) {
      router.push('/login')
      return
    } else {
      mcpToolsData.value = []
      message.warning('刷新成功，但未获取到MCP工具')
    }
  } catch (error) {
    if (requestId !== mcpEndpointRequestId) return
    console.log('刷新MCP工具列表错误:', error)
    message.error('刷新MCP工具列表失败')
  } finally {
    if (requestId === mcpEndpointRequestId) mcpToolsRefreshing.value = false
  }
}

const parseConfigValue = (value, valueType = 'integer') => {
  if (value === null || value === undefined) {
    return null
  }
  const normalizedValue = typeof value === 'string' ? value.trim() : value
  if (valueType === 'boolean') {
    if (typeof normalizedValue === 'boolean') {
      return normalizedValue
    }
    if (/^(true|false)$/.test(String(normalizedValue))) {
      return normalizedValue === 'true'
    }
    return null
  }
  const pattern = valueType === 'decimal' ? /^\d+(?:\.\d+)?$/ : /^\d+$/
  if (normalizedValue === '' || !pattern.test(String(normalizedValue))) {
    return null
  }
  const parsed = Number(normalizedValue)
  if (valueType === 'decimal' ? !Number.isFinite(parsed) : !Number.isSafeInteger(parsed)) {
    return null
  }
  return parsed
}

const isConfigValueInRange = (value, item) => {
  if (item?.valueType === 'boolean') {
    return typeof value === 'boolean'
  }
  return value !== null && value >= Number(item.min) && value <= Number(item.max)
}

const validateRuntimeConfigField = (field) => {
  runtimeConfigFormRef.value?.validateFields([field]).catch(() => {})
}

const getInvalidRuntimeConfigItem = () => {
  return runtimeConfigItems.find((item) => !isConfigValueInRange(getRuntimeConfigValue(item), item))
}

const showRuntimeConfigValidationError = (item) => {
  runtimeConfigFormRef.value?.validateFields([item.field]).catch(() => {})
  if (item.valueType === 'boolean') {
    message.error(`${item.label}必须是 true 或 false`)
    return
  }
  const valueDescription = item.valueType === 'decimal' ? '数字' : '整数'
  message.error(`${item.label}必须是 ${item.min} 到 ${item.max} 之间的${valueDescription}`)
}

const getRuntimeConfigValue = (item) => {
  return parseConfigValue(runtimeConfigForm.value[item.field], item.valueType)
}

const readRuntimeConfigValue = (payload, item) => {
  const value = parseConfigValue(payload?.data?.value ?? payload?.value, item.valueType)
  if (item.valueType === 'boolean') {
    return typeof value === 'boolean' ? value : item.defaultValue === 'true'
  }
  return isConfigValueInRange(value, item) ? value : Number(item.defaultValue)
}

const handleRuntimeConfig = async (record) => {
  const requestId = ++runtimeConfigRequestSequence
  currentRuntimeProduct.value = record
  longMemoryInitializing.value = false
  longMemoryInitModalVisible.value = false
  longMemoryCity.value = ''
  loadLongMemoryStatus(record.id, requestId)
  runtimeConfigModalVisible.value = true
  runtimeConfigLoading.value = true
  runtimeConfigForm.value = {
    webSearchEnabled: false,
    youthProtectionEnabled: false,
    agentEpochLimit: 5,
    agentUnlimited: false,
    agentMemoryContextWindowTokens: 300000,
    agentMemorySummaryThresholdRatio: 0.75,
    agentMemoryRecentTurns: 4,
    mcpAgentEpochLimit: 5,
    mcpAgentUnlimited: false,
    mcpAgentMemoryContextWindowTokens: 300000,
    mcpAgentMemorySummaryThresholdRatio: 0.75,
    mcpAgentMemoryRecentTurns: 4,
    mcpTimeOutLimit: 12,
    memoryContextWindowTokens: 300000,
    memorySummaryThresholdRatio: 0.5,
    memoryRecentTurns: 4,
    youthProtectionTalkMaxLimit: 1000
  }

  try {
    const responses = await Promise.all(
      runtimeConfigItems.map((item) =>
        getUserConfigByName(item.key, { productId: record.id })
          .then((response) => ({ item, response }))
          .catch(() => ({ item, response: null }))
      )
    )

    if (requestId !== runtimeConfigRequestSequence) return
    responses.forEach(({ item, response }) => {
      const errorCode = response?.data?.errorCode
      if (errorCode === 200) {
        runtimeConfigForm.value[item.field] = readRuntimeConfigValue(response.data, item)
      } else if (errorCode === 2001) {
        router.push('/login')
      }
    })
  } finally {
    if (requestId === runtimeConfigRequestSequence) runtimeConfigLoading.value = false
  }
}

const submitRuntimeConfig = async () => {
  if (!currentRuntimeProduct.value) {
    message.error('无法获取产品信息，请重新打开弹窗')
    return
  }

  try {
    const invalidItem = getInvalidRuntimeConfigItem()
    if (invalidItem) {
      showRuntimeConfigValidationError(invalidItem)
      return
    }
    await runtimeConfigFormRef.value?.validate()
    runtimeConfigSaving.value = true
    const productId = currentRuntimeProduct.value.id
    const responses = await Promise.all(
      runtimeConfigItems.map((item) => {
        const value = getRuntimeConfigValue(item)
        return updateUserConfig({
          productId,
          name: item.key,
          type: item.valueType === 'boolean'
            ? 'toggle'
            : (item.valueType === 'decimal' ? 'decimal' : 'integer'),
          value: String(value),
          defaultValue: item.defaultValue,
          min: item.min,
          max: item.max,
          required: false,
          des: item.des
        })
      })
    )
    if (responses.some((response) => response.data?.errorCode === 2001)) {
      router.push('/login')
      return
    }
    if (responses.some((response) => response.data?.errorCode !== 200)) {
      message.error('部分运行参数保存失败')
      return
    }
    message.success('运行参数已保存')
    runtimeConfigModalVisible.value = false
  } catch (error) {
    if (error?.errorFields) {
      return
    }
    console.log('保存运行参数失败:', error)
    message.error('保存运行参数失败')
  } finally {
    runtimeConfigSaving.value = false
  }
}

// 工具管理相关函数
const handleToolManage = async (record) => {
  try {
    toolManageModalVisible.value = true
    toolManageLoading.value = true
    selectedBannedTools.value = []
    currentManageProductId.value = record.id

    // 获取已禁用的工具列表
    const response = await getProductToolsBan({ productId: record.id })
    const { data, errorCode } = response.data

    if (errorCode === 200 && data && Array.isArray(data)) {
      selectedBannedTools.value = data.filter((toolKey) =>
        Object.prototype.hasOwnProperty.call(availableTools, toolKey))
    } else if (errorCode === 2001) {
      router.push('/login')
      return
    } else {
      // 如果不是200，认为没有禁用的工具
      selectedBannedTools.value = []
    }
  } catch (error) {
    console.log('获取禁用工具列表失败:', error)
    selectedBannedTools.value = []
  } finally {
    toolManageLoading.value = false
  }
}

// 处理工具选择变化
const handleToolChange = (toolKey, checked) => {
  if (checked) {
    if (!selectedBannedTools.value.includes(toolKey)) {
      selectedBannedTools.value.push(toolKey)
    }
  } else {
    const index = selectedBannedTools.value.indexOf(toolKey)
    if (index > -1) {
      selectedBannedTools.value.splice(index, 1)
    }
  }
}

// 全选工具
const selectAllTools = () => {
  selectedBannedTools.value = Object.keys(availableTools)
}

// 清空选择
const clearAllTools = () => {
  selectedBannedTools.value = []
}

// 提交禁用工具设置
const submitToolBans = async () => {
  if (!currentManageProductId.value) {
    message.error('无法获取产品信息，请重新打开弹窗')
    return
  }

  try {
    toolSubmitLoading.value = true
    
    const response = await postProductToolsBan({
      productId: currentManageProductId.value,
      toolsName: selectedBannedTools.value.filter((toolKey) =>
        Object.prototype.hasOwnProperty.call(availableTools, toolKey))
    })
    
    const { errorCode } = response.data
    
    if (errorCode === 200) {
      message.success(`已成功禁用 ${selectedBannedTools.value.length} 个工具`)
    } else if (errorCode === 2001) {
      router.push('/login')
      return
    } else {
      message.error('你没选择禁用任何工具,保存设置失败!')
    }
  } catch (error) {
    console.log('提交禁用工具失败:', error)
    message.error('你没选择禁用任何工具,保存设置失败!')
  } finally {
    toolSubmitLoading.value = false
  }
}

// 清除所有禁用的工具
const clearAllBannedTools = async () => {
  if (!currentManageProductId.value) {
    message.error('无法获取产品信息，请重新打开弹窗')
    return
  }

  try {
    toolClearLoading.value = true
    
    const response = await deleteProductToolsBan({ 
      productId: currentManageProductId.value 
    })
    
    const { errorCode } = response.data
    
    if (errorCode === 200) {
      selectedBannedTools.value = []
      message.success('已清除所有禁用的工具')
    } else if (errorCode === 2001) {
      router.push('/login')
      return
    } else {
      message.error('清除失败')
    }
  } catch (error) {
    console.log('清除禁用工具失败:', error)
    message.error('清除失败')
  } finally {
    toolClearLoading.value = false
  }
}
  
  
// 获取类型颜色  
const getTypeColor = (type) => {  
  const colors = {  
    'string': 'green',  
    'number': 'blue',  
    'object': 'purple',  
    'array': 'orange',  
    'boolean': 'red',  
    'integer': 'cyan'  
  }  
  return colors[type] || 'default'  
}  
  
  
// 生成工具调用示例  
const generateToolExample = (tool) => {  
  if (!tool.inputSchema || !tool.inputSchema.properties) {  
    return `// 调用 ${tool.name} 工具  
{  
  "tool": "${tool.name}",  
  "parameters": {}  
}`  
  }  
    
  const exampleParams = {}  
  Object.keys(tool.inputSchema.properties).forEach(key => {  
    const prop = tool.inputSchema.properties[key]  
    switch (prop.type) {  
      case 'string':  
        exampleParams[key] = `"示例${prop.title || key}"`  
        break  
      case 'number':  
      case 'integer':  
        exampleParams[key] = 42  
        break  
      case 'boolean':  
        exampleParams[key] = true  
        break  
      case 'array':  
        exampleParams[key] = []  
        break  
      case 'object':  
        exampleParams[key] = {}  
        break  
      default:  
        exampleParams[key] = `"${key}值"`  
    }  
  })  
    
  return `// 调用 ${tool.name} 工具  
{  
  "tool": "${tool.name}",  
  "parameters": ${JSON.stringify(exampleParams, null, 2)}  
}`  
}  
  
  
// 复制到剪贴板  
const copyToClipboard = async (text) => {  
  try {  
    await navigator.clipboard.writeText(text)  
    message.success('内容已复制到剪贴板')  
  } catch {
    const activeElement = document.activeElement
    const textArea = document.createElement('textarea')
    textArea.value = text
    textArea.readOnly = true
    textArea.style.position = 'fixed'
    textArea.style.opacity = '0'
    document.body.appendChild(textArea)
    try {
      textArea.select()
      if (!document.execCommand('copy')) {
        message.error('复制失败，请重试')
        return
      }
      message.success('内容已复制到剪贴板')
    } catch {
      message.error('复制失败，请重试')
    } finally {
      textArea.remove()
      activeElement?.focus({ preventScroll: true })
    }
  }  
}  
    
const handleDelete = (record) => {    
  // 实现删除功能    
  console.log('Deleting record:', record);    
  deleteProduct({id:record.id}).then((res) => {    
      const { data, errorCode, errorMsg } = res.data;
      if(errorCode==200){    
        message.success("删除成功")    
        fetchProduct()
      }else if(errorCode==3002){    
        message.warn(errorMsg || "删除失败，产品被绑定或者下面有物模型")
      }else if(errorCode==2001){    
        router.push('/login')    
      }else{    
        message.error("删除失败")    
      }    
      console.log(data)    
    })    
    .catch((err) => {    
      console.log(err);    
    });    
};
</script>    
    
    
<style lang="scss" scoped>    
.secret-help {
  display: inline-block;
  margin-left: 4px;
  color: #8c8c8c;
  cursor: help;
}

.secret-value {
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.mcp-compatibility-setting {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 12px;

  :deep(.anticon) {
    color: #8c8c8c;
    cursor: help;
  }
}

.long-memory-init-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.long-memory-hint {
  margin-top: 8px;
  color: #8c8c8c;
  font-size: 12px;
}

.memory-summary-threshold-slider {
  padding: 0 16px 8px;

  :deep(.ant-slider) {
    margin: 10px 0 24px;
  }
}

.web-search-help {
  margin-left: 6px;
  color: #d48806;
  cursor: help;
}

.runtime-toggle-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 32px;
}

.runtime-toggle-item {
  display: flex;
  flex: 0 0 auto;
  flex-direction: row !important;
  align-items: center;
  width: auto;
  margin-bottom: 16px;
}

.runtime-toggle-item :deep(.ant-form-item-label) {
  flex: 0 0 auto;
  padding: 0;
  line-height: 32px;
}

.runtime-toggle-item :deep(.ant-form-item-control) {
  flex: 0 0 auto;
  margin-left: 10px;
  width: auto;
}

.runtime-toggle-item :deep(.ant-form-item-control-input) {
  min-height: 32px;
}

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
    }    
    
    
    :deep(.ant-btn-link) {    
      padding: 4px 0;    
      height: auto;    
          
      .anticon {    
        margin-right: 4px;    
      }    
    }  
      
    :deep(.ant-space) {  
      .ant-space-item {  
        display: flex;  
        align-items: center;  
      }  
    }  
  }    
}  
  
  
// MCP工具显示样式  
.tools-container {  
  .tool-detail {  
    .tool-section {  
      margin-bottom: 20px;  
        
      h4 {  
        color: #1890ff;  
        margin-bottom: 8px;  
        font-size: 14px;  
        font-weight: 600;  
      }  
        
      .tool-description {  
        background: #f6f8fa;  
        padding: 12px;  
        border-radius: 6px;  
        margin: 0;  
        color: #586069;  
        line-height: 1.5;  
        border-left: 3px solid #1890ff;  
      }  
    }  
  }  
    
  .property-info {  
    .property-title {  
      font-weight: 500;  
      color: #24292e;  
      margin-top: 4px;  
    }  
      
    .property-description {  
      color: #586069;  
      font-size: 12px;  
      margin-top: 2px;  
    }  
  }  
    
  .json-schema {  
    background: #f6f8fa;  
    padding: 12px;  
    border-radius: 6px;  
    font-size: 12px;  
    color: #24292e;  
    margin: 0;  
    max-height: 300px;  
    overflow-y: auto;  
    border: 1px solid #e1e4e8;  
  }  
    
  .example-container {  
    background: #f6f8fa;  
    padding: 12px;  
    border-radius: 6px;  
    border: 1px solid #e1e4e8;  
      
    .tool-example {  
      margin: 0 0 8px 0;  
      font-size: 12px;  
      color: #24292e;  
      background: transparent;  
    }  
  }  
}  
  
  
:deep(.ant-descriptions-item-label) {  
  background: #fafafa !important;  
  font-weight: 500;  
}  
  
  
:deep(.ant-collapse) {  
  .ant-collapse-header {  
    font-weight: 500;  
    color: #1890ff;  
  }  
}

// 新增：刷新按钮样式
:deep(.ant-card-extra) {
  .ant-btn-text {
    color: #1890ff;
    
    &:hover {
      background: #f0f9ff;
    }
    
    .anticon {
      margin-right: 4px;
    }
  }
}

// 工具管理弹窗样式
.tool-manage-header {
  margin-bottom: 20px;
  
  .tool-manage-actions {
    display: flex;
    justify-content: flex-end;
    margin-bottom: 16px;
  }
  
  .tool-stats {
    display: flex;
    justify-content: center;
    padding: 8px;
    background: #f5f5f5;
    border-radius: 6px;
  }
}

.tools-list {
  max-height: 400px;
  overflow-y: auto;
  border: 1px solid #d9d9d9;
  border-radius: 6px;
  padding: 16px;
  background: #fafafa;

  .tool-item {
    margin-bottom: 12px;
    
    &:last-child {
      margin-bottom: 0;
    }

    .tool-content {
      display: flex;
      align-items: flex-start;
      padding: 12px;
      background: white;
      border-radius: 6px;
      border: 1px solid #e8e8e8;
      transition: all 0.3s;

      &:hover {
        border-color: #1890ff;
        box-shadow: 0 2px 8px rgba(24, 144, 255, 0.1);
      }

      &.tool-banned {
        background: #f5f5f5;
        border-color: #d9d9d9;
        opacity: 0.7;

        &:hover {
          border-color: #ff4d4f;
          box-shadow: 0 2px 8px rgba(255, 77, 79, 0.1);
        }
      }

      .tool-checkbox {
        margin-right: 12px;
        padding-top: 2px;
      }

      .tool-info {
        flex: 1;

        .tool-header {
          margin-bottom: 6px;

          .tool-name {
            display: flex;
            align-items: center;
            gap: 8px;

            .tool-title {
              font-weight: 500;
              color: #262626;
              transition: color 0.3s;

              &.banned-title {
                color: #8c8c8c;
                text-decoration: line-through;
              }
            }
          }
        }

        .tool-desc {
          color: #8c8c8c;
          font-size: 12px;
          line-height: 1.4;
          transition: color 0.3s;

          &.banned-desc {
            color: #bfbfbf;
          }
        }
      }
    }
  }
}

.tool-manage-footer {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid #e8e8e8;
  display: flex;
  justify-content: space-between;
  align-items: center;
}

:deep(.ant-checkbox-wrapper) {
  align-items: flex-start;
}
</style>
