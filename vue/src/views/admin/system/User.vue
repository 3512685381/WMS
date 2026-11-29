<script setup>
import { ElMessage, ElMessageBox } from 'element-plus'
import { onMounted, reactive, ref } from 'vue'
import {
  assignUserRoles,
  createUser,
  deleteUser,
  listRoles,
  listUsers,
  resetUserPassword,
  updateUser,
} from '../../../api/system'
import { usePagedList } from '../../../composables/usePagedList'
import { useCan } from '../../../utils/auth'
import { formatDateTime } from '../../../utils/format'

const can = useCan()
const roles = ref([])
const { filters, rows, total, page, size, loading, error, load, search, reset, changeSize } = usePagedList(
  listUsers,
  { keyword: '', status: null },
)

const dialogVisible = ref(false)
const editing = ref(null)
const submitting = ref(false)
const formRef = ref(null)
const form = reactive({ username: '', password: '', nickname: '', phone: '', status: 1 })
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入初始密码', trigger: 'blur' }],
  nickname: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
}

const roleDialogVisible = ref(false)
const roleTarget = ref(null)
const roleForm = reactive({ roleIds: [] })

const passwordDialogVisible = ref(false)
const passwordTarget = ref(null)
const passwordForm = reactive({ password: '', confirm: '' })

onMounted(async () => {
  try {
    roles.value = await listRoles()
  } catch (failure) {
    error.value = failure.message
  }
  await load()
})

function openCreate() {
  editing.value = null
  Object.assign(form, { username: '', password: '', nickname: '', phone: '', status: 1 })
  roleForm.roleIds = []
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = row
  Object.assign(form, {
    username: row.username,
    password: '',
    nickname: row.nickname,
    phone: row.phone || '',
    status: row.status,
  })
  dialogVisible.value = true
}

async function submit() {
  if (!(await formRef.value?.validate().catch(() => false))) return
  if (!editing.value && form.password.length < 8) {
    ElMessage.error('初始密码至少 8 个字符')
    return
  }
  submitting.value = true
  try {
    if (editing.value) {
      await updateUser(editing.value.id, {
        nickname: form.nickname,
        phone: form.phone || null,
        status: form.status,
      })
      ElMessage.success('用户资料已更新')
    } else {
      await createUser({
        username: form.username,
        password: form.password,
        nickname: form.nickname,
        phone: form.phone || null,
        status: form.status,
        roleIds: roleForm.roleIds,
      })
      ElMessage.success('用户已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (failure) {
    ElMessage.error(failure.message)
  } finally {
    submitting.value = false
  }
}

function openRoles(row) {
  roleTarget.value = row
  roleForm.roleIds = row.roles.map((role) => role.id)
  roleDialogVisible.value = true
}

async function saveRoles() {
  if (!roleForm.roleIds.length) {
    ElMessage.error('请至少分配一个角色')
    return
  }
  submitting.value = true
  try {
    await assignUserRoles(roleTarget.value.id, roleForm.roleIds)
    ElMessage.success('角色已分配')
    roleDialogVisible.value = false
    await load()
  } catch (failure) {
    ElMessage.error(failure.message)
  } finally {
    submitting.value = false
  }
}

function openPassword(row) {
  passwordTarget.value = row
  Object.assign(passwordForm, { password: '', confirm: '' })
  passwordDialogVisible.value = true
}

async function savePassword() {
  if (passwordForm.password.length < 8) {
    ElMessage.error('新密码至少 8 个字符')
    return
  }
  if (passwordForm.password !== passwordForm.confirm) {
    ElMessage.error('两次输入的密码不一致')
    return
  }
  submitting.value = true
  try {
    await resetUserPassword(passwordTarget.value.id, passwordForm.password)
    ElMessage.success('密码已重置')
    passwordDialogVisible.value = false
  } catch (failure) {
    ElMessage.error(failure.message)
  } finally {
    submitting.value = false
  }
}

async function remove(row) {
  const confirmed = await ElMessageBox.confirm(
    `确认删除用户「${row.nickname}」？历史业务记录会保留其创建人信息。`,
    '删除用户',
    { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
  ).catch(() => false)
  if (!confirmed) return
  try {
    await deleteUser(row.id)
    ElMessage.success('用户已删除')
    await load()
  } catch (failure) {
    ElMessage.error(failure.message)
  }
}
</script>

<template>
  <section class="page">
    <div class="page-heading">
      <h1>用户管理</h1>
      <p>账号必须分配启用角色；不能停用或删除当前账号，也不能移除最后一个启用的管理员。</p>
    </div>

    <div class="surface wms-toolbar">
      <el-input v-model="filters.keyword" placeholder="用户名 / 姓名 / 电话" clearable @keyup.enter="search" />
      <el-select v-model="filters.status" placeholder="状态" clearable>
        <el-option label="启用" :value="1" />
        <el-option label="停用" :value="0" />
      </el-select>
      <el-button type="primary" @click="search">查询</el-button>
      <el-button @click="reset">重置</el-button>
      <span class="wms-toolbar-spacer"></span>
      <el-button v-if="can('sys:user:add')" type="primary" @click="openCreate">新增用户</el-button>
    </div>

    <p v-if="error" class="wms-inline-error" role="alert">{{ error }}</p>

    <div class="surface wms-card">
      <el-table v-loading="loading" :data="rows" row-key="id">
        <el-table-column prop="username" label="用户名" width="150" />
        <el-table-column prop="nickname" label="姓名" width="140" />
        <el-table-column label="角色" min-width="210">
          <template #default="{ row }">
            <el-tag v-for="role in row.roles" :key="role.id" size="small" effect="plain" class="wms-role-tag">
              {{ role.roleName }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="phone" label="电话" width="140">
          <template #default="{ row }">{{ row.phone || '—' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="165">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="270" align="right" fixed="right">
          <template #default="{ row }">
            <el-button v-if="can('sys:user:edit')" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button v-if="can('sys:user:roles')" link type="primary" @click="openRoles(row)">分配角色</el-button>
            <el-button v-if="can('sys:user:password')" link type="warning" @click="openPassword(row)">重置密码</el-button>
            <el-button v-if="can('sys:user:remove')" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty><div class="wms-empty">没有符合条件的用户。</div></template>
      </el-table>
      <div class="wms-pager">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next"
          @current-change="load"
          @size-change="changeSize"
        />
      </div>
    </div>

    <el-dialog v-model="dialogVisible" :title="editing ? `编辑用户 ${editing.username}` : '新增用户'" width="620px">
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="wms-form-grid">
          <el-form-item label="用户名" prop="username">
            <el-input v-model="form.username" :disabled="Boolean(editing)" maxlength="64" />
          </el-form-item>
          <el-form-item v-if="!editing" label="初始密码" prop="password">
            <el-input v-model="form.password" type="password" show-password maxlength="72" />
          </el-form-item>
          <el-form-item label="姓名" prop="nickname">
            <el-input v-model="form.nickname" maxlength="64" />
          </el-form-item>
          <el-form-item label="电话">
            <el-input v-model="form.phone" maxlength="32" />
          </el-form-item>
          <el-form-item label="账号状态">
            <el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" />
          </el-form-item>
          <el-form-item v-if="!editing" label="初始角色" required>
            <el-select v-model="roleForm.roleIds" multiple placeholder="选择角色">
              <el-option v-for="role in roles" :key="role.id" :label="role.roleName" :value="role.id" />
            </el-select>
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="roleDialogVisible" :title="roleTarget ? `分配角色 · ${roleTarget.nickname}` : '分配角色'" width="520px">
      <el-select v-model="roleForm.roleIds" multiple placeholder="选择角色" style="width: 100%">
        <el-option v-for="role in roles" :key="role.id" :label="`${role.roleName} · ${role.roleCode}`" :value="role.id" />
      </el-select>
      <template #footer>
        <el-button @click="roleDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="saveRoles">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="passwordDialogVisible" :title="passwordTarget ? `重置密码 · ${passwordTarget.username}` : '重置密码'" width="480px">
      <el-form label-position="top">
        <el-form-item label="新密码">
          <el-input v-model="passwordForm.password" type="password" show-password maxlength="72" />
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input v-model="passwordForm.confirm" type="password" show-password maxlength="72" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="savePassword">重置</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.wms-role-tag {
  margin: 2px 4px 2px 0;
}
</style>
