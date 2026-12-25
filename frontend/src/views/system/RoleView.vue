<script setup lang="ts">
import { nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { assignRolePermissions, createRole, deleteRole, listRoles, updateRole } from '@/api/role'
import { permissionTree } from '@/api/permission'
import { useAuthStore } from '@/stores/auth'
import type { CreateRolePayload, PermissionNode, RoleInfo, UpdateRolePayload } from '@/types'

interface PermissionTreeExpose {
  setCheckedKeys: (keys: number[]) => void
  getCheckedKeys: (leafOnly?: boolean) => number[]
  getHalfCheckedKeys: () => number[]
}

const auth = useAuthStore()
const loading = ref(false)
const roles = ref<RoleInfo[]>([])
const permissionOptions = ref<PermissionNode[]>([])

const dialogVisible = ref(false)
const dialogTitle = ref('新建角色')
const editingId = ref<number | null>(null)
const submitting = ref(false)
const formRef = ref<FormInstance>()
const form = reactive<CreateRolePayload>({ code: '', name: '', description: '' })

const rules: FormRules = {
  code: [
    { required: true, message: '请输入角色编码', trigger: 'blur' },
    {
      pattern: /^[A-Z][A-Z0-9_]{1,31}$/,
      message: '需大写字母开头，可含大写字母/数字/下划线',
      trigger: 'blur'
    }
  ],
  name: [{ required: true, message: '请输入角色名称', trigger: 'blur' }]
}

const assignVisible = ref(false)
const assignTarget = ref<RoleInfo | null>(null)
const treeRef = ref<PermissionTreeExpose>()
const treeProps = { label: 'name', children: 'children' }

onMounted(async () => {
  await Promise.all([loadRoles(), loadPermissions()])
})

async function loadRoles() {
  loading.value = true
  try {
    roles.value = await listRoles()
  } finally {
    loading.value = false
  }
}

async function loadPermissions() {
  permissionOptions.value = await permissionTree()
}

function openCreate() {
  editingId.value = null
  dialogTitle.value = '新建角色'
  Object.assign(form, { code: '', name: '', description: '' })
  dialogVisible.value = true
}

function openEdit(row: RoleInfo) {
  editingId.value = row.id
  dialogTitle.value = `编辑角色 · ${row.code}`
  Object.assign(form, { code: row.code, name: row.name, description: row.description ?? '' })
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
    if (editingId.value === null) {
      await createRole({ code: form.code, name: form.name, description: form.description })
      ElMessage.success('创建成功')
    } else {
      const payload: UpdateRolePayload = { name: form.name, description: form.description }
      await updateRole(editingId.value, payload)
      ElMessage.success('更新成功')
    }
    dialogVisible.value = false
    await loadRoles()
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    submitting.value = false
  }
}

async function handleDelete(row: RoleInfo) {
  try {
    await ElMessageBox.confirm(`确认删除角色「${row.name}」？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteRole(row.id)
    ElMessage.success('已删除')
    await loadRoles()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}

async function openAssign(row: RoleInfo) {
  if (row.code === 'ADMIN') {
    ElMessage.warning('ADMIN 角色默认拥有全部权限，不可修改')
    return
  }
  assignTarget.value = row
  assignVisible.value = true
  await nextTick()
  treeRef.value?.setCheckedKeys(leafIds(row.permissionIds, permissionOptions.value))
}

function leafIds(granted: number[], nodes: PermissionNode[]): number[] {
  const grantedSet = new Set(granted)
  const result: number[] = []
  const walk = (list: PermissionNode[]) => {
    for (const node of list) {
      if (node.children?.length) {
        walk(node.children)
      } else if (grantedSet.has(node.id)) {
        result.push(node.id)
      }
    }
  }
  walk(nodes)
  return result
}

async function submitAssign() {
  if (!assignTarget.value || !treeRef.value) {
    return
  }
  const ids = [...treeRef.value.getCheckedKeys(false), ...treeRef.value.getHalfCheckedKeys()]
  try {
    await assignRolePermissions(assignTarget.value.id, [...new Set(ids)])
    ElMessage.success('权限已保存')
    assignVisible.value = false
    await loadRoles()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}
</script>

<template>
  <div class="role-page">
    <el-card shadow="never">
      <div class="toolbar">
        <div class="toolbar-title">角色管理</div>
        <el-button v-if="auth.hasPerm('system:role:create')" type="primary" :icon="Plus" @click="openCreate">
          新建角色
        </el-button>
      </div>

      <el-table v-loading="loading" :data="roles" border stripe row-key="id">
        <el-table-column prop="name" label="角色名称" min-width="130" />
        <el-table-column prop="code" label="角色编码" min-width="140" />
        <el-table-column prop="description" label="描述" min-width="200" show-overflow-tooltip />
        <el-table-column label="类型" width="100">
          <template #default="{ row }">
            <el-tag :type="row.builtin ? 'warning' : 'success'" size="small">
              {{ row.builtin ? '内置' : '自定义' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="权限数" width="90">
          <template #default="{ row }">{{ row.permissionIds.length }}</template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button v-if="auth.hasPerm('system:role:update')" link type="primary" @click="openEdit(row)">
              编辑
            </el-button>
            <el-button
              v-if="auth.hasPerm('system:role:assign')"
              link
              type="primary"
              :disabled="row.code === 'ADMIN'"
              @click="openAssign(row)"
            >
              分配权限
            </el-button>
            <el-button
              v-if="auth.hasPerm('system:role:delete')"
              link
              type="danger"
              :disabled="row.builtin"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="角色编码" prop="code">
          <el-input v-model="form.code" :disabled="editingId !== null" placeholder="如 QA_LEAD" />
        </el-form-item>
        <el-form-item label="角色名称" prop="name">
          <el-input v-model="form.name" placeholder="如 测试组长" />
        </el-form-item>
        <el-form-item label="描述" prop="description">
          <el-input v-model="form.description" type="textarea" :rows="3" placeholder="角色职责说明" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="assignVisible" width="560px" destroy-on-close>
      <template #header>
        <span>分配权限 · {{ assignTarget?.name }}</span>
      </template>
      <el-tree
        ref="treeRef"
        :data="permissionOptions"
        :props="treeProps"
        node-key="id"
        show-checkbox
        default-expand-all
        class="permission-tree"
      />
      <template #footer>
        <el-button @click="assignVisible = false">取消</el-button>
        <el-button type="primary" @click="submitAssign">保存</el-button>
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

.permission-tree {
  max-height: 460px;
  overflow-y: auto;
  padding: 4px;
}
</style>
