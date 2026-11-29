<script setup>
import { ElMessage, ElMessageBox } from 'element-plus'
import { nextTick, onMounted, reactive, ref } from 'vue'
import {
  assignRoleMenus,
  createRole,
  deleteRole,
  getRoleMenus,
  listMenuTree,
  listRoles,
  updateRole,
} from '../../../api/system'
import { useCan } from '../../../utils/auth'
import { formatDateTime } from '../../../utils/format'

const can = useCan()
const roles = ref([])
const menus = ref([])
const loading = ref(false)
const error = ref('')

const dialogVisible = ref(false)
const editing = ref(null)
const submitting = ref(false)
const formRef = ref(null)
const form = reactive({ roleCode: '', roleName: '', status: 1 })
const rules = {
  roleCode: [
    { required: true, message: '请输入角色编码', trigger: 'blur' },
    { pattern: /^[A-Z][A-Z0-9_]{1,31}$/, message: '编码需为 2-32 位大写字母、数字或下划线' },
  ],
  roleName: [{ required: true, message: '请输入角色名称', trigger: 'blur' }],
}

const menuDialogVisible = ref(false)
const menuTarget = ref(null)
const menuTreeRef = ref(null)
const checkedMenuIds = ref([])

onMounted(load)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [roleData, menuData] = await Promise.all([listRoles(), listMenuTree()])
    roles.value = roleData
    menus.value = menuData
  } catch (failure) {
    error.value = failure.message
    roles.value = []
    menus.value = []
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  Object.assign(form, { roleCode: '', roleName: '', status: 1 })
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = row
  Object.assign(form, { roleCode: row.roleCode, roleName: row.roleName, status: row.status })
  dialogVisible.value = true
}

async function submit() {
  if (!(await formRef.value?.validate().catch(() => false))) return
  submitting.value = true
  try {
    const body = { ...form, roleCode: form.roleCode.toUpperCase() }
    if (editing.value) await updateRole(editing.value.id, body)
    else await createRole(body)
    ElMessage.success(editing.value ? '角色已更新' : '角色已创建')
    dialogVisible.value = false
    await load()
  } catch (failure) {
    ElMessage.error(failure.message)
  } finally {
    submitting.value = false
  }
}

async function remove(row) {
  const confirmed = await ElMessageBox.confirm(
    `确认删除角色「${row.roleName}」？已分配给用户或已授权菜单时不允许删除。`,
    '删除角色',
    { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
  ).catch(() => false)
  if (!confirmed) return
  try {
    await deleteRole(row.id)
    ElMessage.success('角色已删除')
    await load()
  } catch (failure) {
    ElMessage.error(failure.message)
  }
}

async function openMenus(row) {
  menuTarget.value = row
  menuDialogVisible.value = true
  try {
    checkedMenuIds.value = await getRoleMenus(row.id)
    await nextTick()
    menuTreeRef.value?.setCheckedKeys(checkedMenuIds.value)
  } catch (failure) {
    checkedMenuIds.value = []
    await nextTick()
    menuTreeRef.value?.setCheckedKeys([])
    ElMessage.error(failure.message)
  }
}

async function saveMenus() {
  submitting.value = true
  try {
    const ids = menuTreeRef.value.getCheckedKeys(false)
    await assignRoleMenus(menuTarget.value.id, ids)
    ElMessage.success('菜单授权已更新')
    menuDialogVisible.value = false
  } catch (failure) {
    ElMessage.error(failure.message)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section class="page">
    <div class="page-heading">
      <h1>角色管理</h1>
      <p>角色编码保持稳定；已分配用户的角色不能删除，菜单授权精确到目录、菜单和按钮。</p>
    </div>

    <div class="surface wms-toolbar">
      <el-button type="primary" @click="load">刷新</el-button>
      <span class="wms-toolbar-spacer"></span>
      <el-button v-if="can('sys:role:add')" type="primary" @click="openCreate">新增角色</el-button>
    </div>

    <p v-if="error" class="wms-inline-error" role="alert">{{ error }}</p>

    <div class="surface wms-card">
      <el-table v-loading="loading" :data="roles" row-key="id">
        <el-table-column prop="roleCode" label="角色编码" width="160" />
        <el-table-column prop="roleName" label="角色名称" min-width="180" />
        <el-table-column prop="userCount" label="用户数" width="100" align="right">
          <template #default="{ row }"><span class="wms-num">{{ row.userCount }}</span></template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" width="165">
          <template #default="{ row }">{{ formatDateTime(row.updatedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="230" align="right">
          <template #default="{ row }">
            <el-button v-if="can('sys:role:edit')" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button v-if="can('sys:role:menus')" link type="primary" @click="openMenus(row)">分配菜单</el-button>
            <el-button v-if="can('sys:role:remove')" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty><div class="wms-empty">还没有角色。</div></template>
      </el-table>
    </div>

    <el-dialog v-model="dialogVisible" :title="editing ? `编辑角色 ${editing.roleCode}` : '新增角色'" width="520px">
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item label="角色编码" prop="roleCode">
          <el-input
            v-model="form.roleCode"
            :disabled="editing?.roleCode === 'ADMIN'"
            maxlength="32"
            placeholder="如 WAREHOUSE_ADMIN"
          />
        </el-form-item>
        <el-form-item label="角色名称" prop="roleName">
          <el-input v-model="form.roleName" maxlength="64" />
        </el-form-item>
        <el-form-item label="角色状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="menuDialogVisible" :title="menuTarget ? `分配菜单 · ${menuTarget.roleName}` : '分配菜单'" width="620px">
      <el-tree
        ref="menuTreeRef"
        :data="menus"
        node-key="id"
        show-checkbox
        check-strictly
        default-expand-all
        :default-checked-keys="checkedMenuIds"
        :props="{ label: 'menuName', children: 'children' }"
      />
      <template #footer>
        <el-button @click="menuDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="saveMenus">保存授权</el-button>
      </template>
    </el-dialog>
  </section>
</template>
