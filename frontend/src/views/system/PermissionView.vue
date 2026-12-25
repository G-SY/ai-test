<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { createPermission, deletePermission, permissionTree, updatePermission } from '@/api/permission'
import { useAuthStore } from '@/stores/auth'
import type {
  CreatePermissionPayload,
  PermissionNode,
  PermissionType,
  UpdatePermissionPayload
} from '@/types'

interface ParentOption {
  id: number
  label: string
}

const auth = useAuthStore()
const loading = ref(false)
const tree = ref<PermissionNode[]>([])

const dialogVisible = ref(false)
const dialogTitle = ref('新建资源')
const editingNode = ref<PermissionNode | null>(null)
const submitting = ref(false)
const formRef = ref<FormInstance>()
const form = reactive<CreatePermissionPayload>({
  parentId: null,
  code: '',
  name: '',
  type: 'MENU',
  path: '',
  component: '',
  icon: '',
  sortNo: 0,
  visible: true
})

const rules: FormRules = {
  code: [
    { required: true, message: '请输入编码', trigger: 'blur' },
    {
      pattern: /^[A-Za-z][A-Za-z0-9:_-]{1,95}$/,
      message: '字母开头，可含字母数字及 : _ -',
      trigger: 'blur'
    }
  ],
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }]
}

const parentOptions = computed<ParentOption[]>(() => {
  const result: ParentOption[] = []
  const walk = (nodes: PermissionNode[], depth: number) => {
    for (const node of nodes) {
      const isEditing = node.id === editingNode.value?.id
      if (node.type !== 'BUTTON' && !isEditing) {
        result.push({ id: node.id, label: `${'　'.repeat(depth)}${node.name}` })
      }
      if (node.children?.length && !isEditing) {
        walk(node.children, depth + 1)
      }
    }
  }
  walk(tree.value, 0)
  return result
})

const typeLabel = (type: PermissionType) =>
  type === 'DIR' ? '目录' : type === 'MENU' ? '菜单' : '按钮'
const typeTag = (type: PermissionType) =>
  type === 'DIR' ? 'info' : type === 'MENU' ? 'success' : 'warning'

onMounted(loadTree)

async function loadTree() {
  loading.value = true
  try {
    tree.value = await permissionTree()
  } finally {
    loading.value = false
  }
}

function openCreate(parent?: PermissionNode) {
  editingNode.value = null
  dialogTitle.value = '新建资源'
  Object.assign(form, {
    parentId: parent?.id ?? null,
    code: '',
    name: '',
    type: parent?.type === 'MENU' ? 'BUTTON' : 'MENU',
    path: '',
    component: '',
    icon: '',
    sortNo: 0,
    visible: true
  })
  dialogVisible.value = true
}

function openEdit(node: PermissionNode) {
  editingNode.value = node
  dialogTitle.value = `编辑资源 · ${node.code}`
  Object.assign(form, {
    parentId: node.parentId ?? null,
    code: node.code,
    name: node.name,
    type: node.type,
    path: node.path ?? '',
    component: node.component ?? '',
    icon: node.icon ?? '',
    sortNo: node.sortNo,
    visible: node.visible
  })
  dialogVisible.value = true
}

async function submitForm() {
  if (!formRef.value) {
    return
  }
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  submitting.value = true
  try {
    if (editingNode.value) {
      const payload: UpdatePermissionPayload = {
        parentId: form.parentId ?? null,
        name: form.name,
        path: form.path,
        component: form.component,
        icon: form.icon,
        sortNo: form.sortNo,
        visible: form.visible
      }
      await updatePermission(editingNode.value.id, payload)
      ElMessage.success('更新成功')
    } else {
      await createPermission({ ...form })
      ElMessage.success('创建成功')
    }
    dialogVisible.value = false
    await loadTree()
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    submitting.value = false
  }
}

async function handleDelete(node: PermissionNode) {
  try {
    await ElMessageBox.confirm(`确认删除资源「${node.name}」？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deletePermission(node.id)
    ElMessage.success('已删除')
    await loadTree()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}
</script>

<template>
  <div class="permission-page">
    <el-card shadow="never">
      <div class="toolbar">
        <div class="toolbar-title">资源管理</div>
        <div class="toolbar-actions">
          <el-button :icon="Refresh" @click="loadTree">刷新</el-button>
          <el-button
            v-if="auth.hasPerm('system:permission:create')"
            type="primary"
            :icon="Plus"
            @click="openCreate()"
          >
            新建资源
          </el-button>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="tree"
        row-key="id"
        border
        default-expand-all
        :tree-props="{ children: 'children' }"
      >
        <el-table-column prop="name" label="名称" min-width="160" />
        <el-table-column prop="code" label="编码" min-width="190" />
        <el-table-column label="类型" width="90">
          <template #default="{ row }">
            <el-tag :type="typeTag(row.type)" size="small">{{ typeLabel(row.type) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="path" label="路由" min-width="140" />
        <el-table-column prop="component" label="组件" min-width="150" />
        <el-table-column prop="sortNo" label="排序" width="80" />
        <el-table-column label="可见" width="80">
          <template #default="{ row }">
            <el-tag :type="row.visible ? 'success' : 'info'" size="small">
              {{ row.visible ? '是' : '否' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.type !== 'BUTTON' && auth.hasPerm('system:permission:create')"
              link
              type="primary"
              @click="openCreate(row)"
            >
              新增子项
            </el-button>
            <el-button
              v-if="auth.hasPerm('system:permission:update')"
              link
              type="primary"
              @click="openEdit(row)"
            >
              编辑
            </el-button>
            <el-button
              v-if="auth.hasPerm('system:permission:delete')"
              link
              type="danger"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="580px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="父级节点">
          <el-select v-model="form.parentId" clearable placeholder="不选则为顶级节点" style="width: 100%">
            <el-option v-for="item in parentOptions" :key="item.id" :label="item.label" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="节点类型">
          <el-radio-group v-model="form.type" :disabled="editingNode !== null">
            <el-radio value="DIR">目录</el-radio>
            <el-radio value="MENU">菜单</el-radio>
            <el-radio value="BUTTON">按钮</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="编码" prop="code">
          <el-input v-model="form.code" :disabled="editingNode !== null" placeholder="如 system:user:create" />
        </el-form-item>
        <el-form-item label="名称" prop="name">
          <el-input v-model="form.name" placeholder="展示名称" />
        </el-form-item>
        <el-form-item v-if="form.type !== 'BUTTON'" label="路由地址" prop="path">
          <el-input v-model="form.path" placeholder="如 /system/users" />
        </el-form-item>
        <el-form-item v-if="form.type === 'MENU'" label="前端组件" prop="component">
          <el-input v-model="form.component" placeholder="相对 views 的路径，如 system/UserView" />
        </el-form-item>
        <el-form-item v-if="form.type !== 'BUTTON'" label="图标" prop="icon">
          <el-input v-model="form.icon" placeholder="Element Plus 图标名，如 UserFilled" />
        </el-form-item>
        <el-form-item label="排序" prop="sortNo">
          <el-input-number v-model="form.sortNo" :min="0" :max="9999" />
        </el-form-item>
        <el-form-item label="是否可见">
          <el-switch v-model="form.visible" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.toolbar-title {
  font-size: 16px;
  font-weight: 600;
}

.toolbar-actions {
  display: flex;
  gap: 8px;
}
</style>
