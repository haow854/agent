<template>
  <div class="agent-workbench">
    <header class="workbench-header">
      <h2>◈ 文档 Agent 工作台</h2>
      <p>工具、Agent 运行、审批和任务历史，集中在这里。</p>
    </header>

    <!-- 整个页面用 el-scrollbar 包裹 -->
    <el-scrollbar class="workbench-scrollbar">
      <div class="workbench-content">
        <el-card class="overview-card" shadow="hover">
          <div class="overview-header">
            <span>概览</span>
            <div class="actions">
              <el-button type="primary" size="small" @click="fetchOverview" :loading="loading">刷新</el-button>
            </div>
          </div>
          <el-row :gutter="20" class="stat-row" v-if="overviewData">
            <el-col :span="4"><div class="stat-box"><div class="num">{{ overviewData.tools?.length || 0 }}</div><div class="label">工具</div></div></el-col>
            <el-col :span="4"><div class="stat-box"><div class="num">{{ overviewData.tasks?.length || 0 }}</div><div class="label">Agent 任务</div></div></el-col>
          </el-row>
        </el-card>

        <el-row :gutter="20" class="main-layout">
          <el-col :span="8">
            <el-card class="box-card" shadow="hover">
              <template #header>
                <div class="card-title">1. 工具定义（{{ toolsList.length }}）</div>
              </template>
              <!-- 工具列表用 el-scrollbar -->
              <el-scrollbar max-height="400px" v-loading="loading">
                <div class="tools-list">
                  <div v-for="tool in toolsList" :key="tool.name" class="tool-item">
                    <div class="tool-head">
                      <span class="tool-name">{{ tool.name }}</span>
                      <el-tag size="small" :type="tool.riskLevel === 'HIGH' ? 'danger' : 'success'">
                        {{ tool.riskLevel || 'LOW' }}
                      </el-tag>
                    </div>
                    <div class="tool-desc">{{ tool.description }}</div>
                  </div>
                </div>
              </el-scrollbar>
            </el-card>

            <el-card class="box-card mt-20" shadow="hover">
              <template #header>
                <div class="card-title">2. 待审批操作</div>
              </template>
              <el-input v-model="approvalTaskId" placeholder="taskId" style="margin-bottom: 10px;" />
              <div class="approval-actions">
                <el-button type="primary" @click="handleConfirmApproval" :loading="executing">批准</el-button>
                <el-button type="danger" plain @click="handleCancelApproval">拒绝</el-button>
              </div>
            </el-card>
          </el-col>

          <el-col :span="16">
            <el-card class="box-card" shadow="hover">
              <template #header>
                <div class="card-title">3. 运行 Agent 任务</div>
              </template>
              <el-input
                  v-model="agentPrompt"
                  type="textarea"
                  :rows="4"
                  placeholder="例如：总结会议纪要，并列出待办事项…"
                  style="margin-bottom: 15px;"
              />
              <div class="execute-actions">
                <el-button type="primary" size="large" @click="executeAgent" :loading="executing">
                  <el-icon><VideoPlay /></el-icon> 运行
                </el-button>
              </div>

              <!-- 执行结果用 el-scrollbar -->
              <div class="result-viewer" v-if="executionResult">
                <h4>结果 / 时间线</h4>
                <el-scrollbar max-height="300px">
                  <pre class="json-code">{{ JSON.stringify(executionResult, null, 2) }}</pre>
                </el-scrollbar>
              </div>
            </el-card>

            <el-card class="box-card mt-20" shadow="hover">
              <template #header>
                <div class="card-title">4. 任务历史</div>
              </template>
              <!-- 任务历史表格用 el-scrollbar -->
              <el-scrollbar max-height="400px">
                <el-table :data="tasksHistory" stripe style="width: 100%" size="small">
                  <el-table-column prop="taskId" label="任务 ID" width="220" show-overflow-tooltip />
                  <el-table-column prop="task" label="任务" show-overflow-tooltip />
                  <el-table-column prop="status" label="状态" width="100">
                    <template #default="{ row }">
                      <el-tag :type="row.status === 'completed' ? 'success' : (row.status === 'action_required' ? 'warning' : 'info')">
                        {{ row.status }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="100">
                    <template #default="{ row }">
                      <el-button type="primary" link @click="viewTaskDetail(row.taskId)">详情</el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </el-scrollbar>
            </el-card>
          </el-col>
        </el-row>
      </div>
    </el-scrollbar>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { agentApi } from '../../api/agent'
import { approvalsOf } from '../../utils/agentResult'
import { ElMessage } from 'element-plus'

// 数据状态
const loading = ref(false)
const executing = ref(false)
const overviewData = ref(null)
const toolsList = ref([])
const tasksHistory = ref([])

// 表单输入
const agentPrompt = ref('')
const approvalTaskId = ref('')
const approvedCallIds = ref([])
const executionResult = ref(null)

// 1. 获取全局大盘数据
const fetchOverview = async () => {
  loading.value = true
  try {
    const [tools, tasks] = await Promise.all([agentApi.listTools(), agentApi.listTasks()])
    toolsList.value = tools.data || []
    tasksHistory.value = tasks.data || []
    overviewData.value = { tools: toolsList.value, tasks: tasksHistory.value }
  } catch (e) {
    ElMessage.error('加载工作台数据失败')
  } finally {
    loading.value = false
  }
}

// 2. 发起 Agent tasks
const executeAgent = async () => {
  if (!agentPrompt.value.trim()) return ElMessage.warning('请输入指令')

  executing.value = true
  executionResult.value = null
  try {
    const result = await agentApi.startTask({ task: agentPrompt.value })
    executionResult.value = result

    // 如果需要审批
    if (result.status === 'action_required') {
      ElMessage.warning('有高风险操作需要审批，请看左侧面板')
      approvalTaskId.value = result.taskId || ''
      approvedCallIds.value = approvalsOf(result).map((a) => a.toolCallId)
    } else {
      ElMessage.success('已完成')
    }

    fetchOverview() // 刷新列表
  } catch (e) {
    ElMessage.error('运行失败')
  } finally {
    executing.value = false
  }
}

// 3. 审批通过
const handleConfirmApproval = async () => {
  if (!approvalTaskId.value) return ElMessage.warning('请输入 taskId')
  executing.value = true
  try {
    executionResult.value = await agentApi.continueTask(approvalTaskId.value,
        { approvedToolCallIds: approvedCallIds.value })
    ElMessage.success('已批准，任务继续执行')
    approvalTaskId.value = ''
    approvedCallIds.value = []
    fetchOverview()
  } catch (e) {
    ElMessage.error('审批凭证无效，或执行失败')
  } finally {
    executing.value = false
  }
}

// 4. 审批拒绝
const handleCancelApproval = async () => {
  if (!approvalTaskId.value) return
  try {
    await agentApi.cancelApproval(approvalTaskId.value)
    ElMessage.success('已拒绝该操作')
    approvalTaskId.value = ''
    approvedCallIds.value = []
    fetchOverview()
  } catch (e) {
    ElMessage.error('取消失败')
  }
}

// 查看任务详情
const viewTaskDetail = async (taskId) => {
  try {
    const res = await agentApi.getTaskHistory(taskId)
    executionResult.value = res.data // 直接在右侧的 JSON 框里展示快照
    ElMessage.success('已加载任务快照')
  } catch (e) {}
}

onMounted(() => {
  fetchOverview()
})
</script>

<style scoped>
.agent-workbench {
  height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--bg-sunken);
  overflow: hidden; /* 防止整个页面出现双滚动条 */
}

.workbench-header {
  background: var(--bg-sunken);
  color: var(--text-primary);
  padding: 20px 30px;
  flex-shrink: 0; /* 固定头部 */
}

.workbench-header h2 {
  margin: 0 0 8px 0;
  display: flex;
  align-items: center;
  gap: 10px;
}

.workbench-header p {
  margin: 0;
  font-size: 14px;
  opacity: 0.9;
}

/* 👇 整个内容区域的滚动容器 */
.workbench-scrollbar {
  flex: 1;
  overflow: hidden;
}

.workbench-content {
  padding: 20px 30px;
}

.mt-20 {
  margin-top: 20px;
}

/* 概览卡片 */
.overview-card {
  margin-bottom: 20px;
  border-radius: 8px;
}

.overview-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 15px;
  font-weight: 500;
}

.stat-box {
  background: var(--bg-sunken);
  padding: 15px;
  border-radius: 6px;
  text-align: center;
}

.stat-box .num {
  font-size: 24px;
  font-weight: 500;
  color: var(--brand);
}

.stat-box .label {
  font-size: 12px;
  color: var(--text-muted);
  margin-top: 5px;
}

/* 工具列表 */
.tools-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-right: 10px;
}

.tool-item {
  border: 1px solid var(--border);
  padding: 10px 15px;
  border-radius: 6px;
  background: #fff;
  transition: all 0.2s;
}

.tool-item:hover {
  border-color: var(--brand);
  box-shadow: 0 2px 8px rgba(217, 119, 87, 0.1);
}

.tool-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}

.tool-name {
  font-weight: 500;
  color: var(--text-primary);
}

.tool-desc {
  font-size: 12px;
  color: var(--text-secondary);
  line-height: 1.5;
}

/* 审批操作 */
.approval-actions {
  display: flex;
  gap: 10px;
}

/* 执行与代码展示区 */
.execute-actions {
  display: flex;
  justify-content: flex-end;
}

.result-viewer {
  margin-top: 20px;
  background: #1e1e1e;
  border-radius: 8px;
  padding: 15px;
}

.result-viewer h4 {
  color: var(--text-muted);
  margin: 0 0 10px 0;
  font-size: 13px;
}

.json-code {
  margin: 0;
  color: #a9b7c6;
  font-family: 'Consolas', 'Monaco', 'Courier New', monospace;
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 13px;
  line-height: 1.6;
}

/* 卡片样式 */
.box-card {
  border-radius: 8px;
}

.card-title {
  font-weight: 500;
  color: var(--text-primary);
}
</style>
