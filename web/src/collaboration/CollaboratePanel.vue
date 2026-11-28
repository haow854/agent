<template>
  <div class="collaborate-bar">
    <div class="bar-item">
      <el-icon><Connection /></el-icon>
      <span class="bar-title">协同</span>
    </div>

    <div class="bar-item bar-error" v-if="connectionError">
      <el-icon><WarningFilled /></el-icon>
      <span>{{ connectionError }}</span>
      <button class="retry-btn" type="button" @click="emit('retry')">重试</button>
    </div>

    <div
      class="bar-item"
      title="共享的文档会出现在对方的文档列表里，文件仍保存在所有者的存储中。"
    >
      <el-input
        v-model="collaboratorQuery"
        size="small"
        clearable
        placeholder="输入用户名或 ID 共享"
        style="width: 160px;"
        @keyup.enter="handleGrant"
      />
      <el-select v-model="collaboratorRole" size="small" style="width: 96px;">
        <el-option label="可编辑" value="editor" />
        <el-option label="只读" value="viewer" />
      </el-select>
      <el-button type="primary" size="small" :loading="granting" @click="handleGrant">
        共享
      </el-button>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { docApi } from '../api/document'
import { userApi } from '../api/user'
import { useCollaboration } from './useCollaboration'

const props = defineProps({
  documentId: { type: String, required: true },
  userId: { type: String, default: '1' }
})

const emit = defineEmits(['retry'])

const { connectionError } = useCollaboration()

const collaboratorQuery = ref('')
const collaboratorRole = ref('editor')
const granting = ref(false)

async function handleGrant() {
  const query = collaboratorQuery.value.trim()
  if (!query) {
    ElMessage.warning('请输入用户名或用户 ID')
    return
  }

  granting.value = true
  try {
    let collaboratorUserId = query
    if (!/^\d+$/.test(query)) {
      const userRes = await userApi.getUserByUsername(query)
      collaboratorUserId = userRes?.data?.id
    }

    if (!collaboratorUserId) {
      ElMessage.error('用户不存在')
      return
    }
    if (String(collaboratorUserId) === String(props.userId)) {
      ElMessage.warning('不能把文档共享给自己')
      return
    }

    await docApi.grantCollaborator(props.documentId, collaboratorUserId, collaboratorRole.value)
    ElMessage.success('已共享')
    collaboratorQuery.value = ''
  } catch (e) {
    ElMessage.error(e?.message || '共享失败')
  } finally {
    granting.value = false
  }
}

</script>

<style scoped>
.collaborate-bar {
  display: flex;
  align-items: center;
  gap: 12px;
}

.bar-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--text-secondary);
}

.bar-item .el-icon {
  color: var(--brand);
  font-size: 14px;
}

.bar-title {
  font-size: 14px;
  font-weight: 500;
  color: var(--text-primary);
}

.bar-error {
  color: var(--danger);
  background: var(--danger-soft);
  border-radius: 4px;
  padding: 2px 8px;
}

.bar-error .el-icon {
  color: var(--danger);
}

.retry-btn {
  border: none;
  background: transparent;
  color: var(--danger);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  padding: 0 2px;
}

</style>
