<template>
  <div class="aiops-container">
    <div class="aiops-header">
      <h1>
        <el-icon :size="28"><Monitor /></el-icon>
        智能运维
      </h1>
      <div class="header-actions">
        <el-radio-group v-model="windowKey" size="small">
          <el-radio-button v-for="w in WINDOWS" :key="w" :value="w">近 {{ w.replace('m', ' 分钟') }}</el-radio-button>
        </el-radio-group>
        <el-button type="primary" @click="refreshAll" :loading="loading">
          <el-icon><Refresh /></el-icon> 刷新
        </el-button>
        <el-button type="warning" @click="handleResetMetrics">
          <el-icon><Delete /></el-icon> 重置指标
        </el-button>
      </div>
    </div>

    <el-row :gutter="20" class="metrics-row">
      <el-col :span="6">
        <el-card shadow="hover" class="metric-card">
          <div class="metric-label">AI 请求数</div>
          <div class="metric-value">{{ getMetricValue('ai.requests.count') }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="metric-card">
          <div class="metric-label">AI 错误数</div>
          <div class="metric-value error">{{ getMetricValue('ai.errors.count') }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="metric-card">
          <div class="metric-label">平均延迟</div>
          <div class="metric-value">{{ getAvgResponseTime() }} ms</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover" class="metric-card">
          <div class="metric-label">系统健康</div>
          <div class="metric-value" :class="healthStatus === 'UP' ? 'success' : 'error'">
            {{ { UP: '正常', DOWN: '异常', UNKNOWN: '未知' }[healthStatus] || healthStatus }}
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="20" class="detail-row">
      <el-col :span="12">
        <el-card shadow="hover" class="section-card">
          <template #header>
            <div class="card-header">
              <span><el-icon><DataLine /></el-icon> 指标</span>
            </div>
          </template>
          <el-table :data="metricsTableData" stripe size="small" empty-text="暂无指标">
            <el-table-column prop="name" label="指标" />
            <el-table-column prop="value" label="数值" width="120" />
          </el-table>
        </el-card>
      </el-col>

      <el-col :span="12">
        <el-card shadow="hover" class="section-card">
          <template #header>
            <div class="card-header">
              <span><el-icon><WarningFilled /></el-icon> 故障</span>
              <el-button type="primary" size="small" text @click="detectFaults">
                <el-icon><Search /></el-icon> 运行检测
              </el-button>
            </div>
          </template>
          <el-table :data="faults" stripe size="small" empty-text="暂无故障">
            <el-table-column prop="type" label="类型" width="160" />
            <el-table-column prop="message" label="描述" show-overflow-tooltip />
            <el-table-column prop="status" label="状态" width="100">
              <template #default="{ row }">
                <el-tag :type="row.status === 'resolved' ? 'success' : 'danger'" size="small">
                  {{ row.status === 'resolved' ? '已解决' : '待处理' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="100">
              <template #default="{ row }">
                <el-button
                  v-if="row.status !== 'resolved'"
                  type="primary"
                  size="small"
                  text
                  @click="resolveFault(row.faultId)"
                >
                  解决
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiopsApi } from '../../api/aiops'

// 服务端按这几个时间窗口各算一份指标
const WINDOWS = ['1m', '5m', '15m']

const loading = ref(false)
const metrics = ref({})
const windowKey = ref('15m')
const healthStatus = ref('UNKNOWN')
const faults = ref([])

const windowMetrics = computed(() => metrics.value.windows?.[windowKey.value] || {})

const metricsTableData = computed(() => {
  return Object.entries(windowMetrics.value)
    .filter(([name]) => name !== 'windowMs')
    .map(([name, value]) => {
      if (typeof value === 'object') {
        return { name, value: JSON.stringify(value) }
      }
      return { name, value }
    })
})

const getMetricValue = (key) => {
  return windowMetrics.value[key] ?? 0
}

const getAvgResponseTime = () => {
  const stats = windowMetrics.value['ai.request.stats']
  if (stats && stats.avg !== undefined) {
    return Math.round(stats.avg)
  }
  return 0
}

const fetchMetrics = async () => {
  try {
    const res = await aiopsApi.getMetrics()
    metrics.value = res.data || {}
  } catch {
    ElMessage.error('加载指标失败')
  }
}

const fetchHealth = async () => {
  try {
    const res = await aiopsApi.healthCheck()
    healthStatus.value = res.data?.status || 'UNKNOWN'
  } catch {
    healthStatus.value = 'DOWN'
  }
}

const fetchFaults = async () => {
  try {
    const res = await aiopsApi.getAllFaults()
    faults.value = res.data || []
  } catch {
    ElMessage.error('加载故障失败')
  }
}

const detectFaults = async () => {
  loading.value = true
  try {
    const res = await aiopsApi.detectFaults()
    ElMessage.success(`检测完成，发现 ${res.data?.length || 0} 个故障`)
    await fetchFaults()
  } catch {
    ElMessage.error('检测失败')
  } finally {
    loading.value = false
  }
}

const resolveFault = async (faultId) => {
  loading.value = true
  try {
    await aiopsApi.resolveFault(faultId)
    ElMessage.success('故障已解决')
    await fetchFaults()
  } catch {
    ElMessage.error('解决故障失败')
  } finally {
    loading.value = false
  }
}

const handleResetMetrics = () => {
  ElMessageBox.confirm('确定重置全部指标？').then(async () => {
    loading.value = true
    try {
      await aiopsApi.resetMetrics()
      ElMessage.success('指标已重置')
      await fetchMetrics()
    } catch {
      ElMessage.error('重置失败')
    } finally {
      loading.value = false
    }
  }).catch(() => {})
}

const refreshAll = async () => {
  loading.value = true
  await Promise.all([fetchMetrics(), fetchHealth(), fetchFaults()])
  loading.value = false
  ElMessage.success('已刷新')
}

onMounted(() => {
  refreshAll()
})
</script>

<style scoped>
.aiops-container {
  padding: 24px 32px;
  max-width: 1400px;
  margin: 0 auto;
}

.aiops-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 28px;
}

.aiops-header h1 {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 22px;
  font-weight: 500;
  color: var(--text-primary);
  margin: 0;
}

.header-actions {
  display: flex;
  gap: 10px;
}

.metrics-row {
  margin-bottom: 20px;
}

.metric-card {
  text-align: center;
  border-radius: 12px;
}

.metric-label {
  font-size: 13px;
  color: var(--text-muted);
  margin-bottom: 8px;
}

.metric-value {
  font-size: 28px;
  font-weight: 500;
  color: var(--text-primary);
}

.metric-value.error {
  color: var(--danger);
}

.metric-value.success {
  color: var(--success);
}

.detail-row {
  margin-top: 0;
}

.section-card {
  border-radius: 12px;
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-weight: 500;
  font-size: 15px;
}

.card-header span {
  display: flex;
  align-items: center;
  gap: 6px;
}
</style>