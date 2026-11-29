<script setup>
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { createMenu, deleteMenu, listMenuTree, updateMenu } from '../../../api/system'
import { useCan } from '../../../utils/auth'

const can = useCan()
const tree = ref([])
const loading = ref(false)
const error = ref('')

const dialogVisible = ref(false)
const editing = ref(null)
const submitting = ref(false)
const formRef = ref(null)
const blank = {
  parentId: null,
  menuName: '',
  path: '',
  component: '',
  icon: '',
  menuType: 'C',
  perms: '',
  sortOrder: 0,
}
const form = reactive({ ...blank })
const rules = {
  menuName: [{ required: true, message: '请输入菜单名称', trigger: 'blur' }],
  menuType: [{ required: true, message: '请选择菜单类型', trigger: 'change' }],
}

const parentOptions = computed(() => {
  const options = [{ id: null, label: '（根节点）' }]
  const walk = (nodes, depth) => {
    for (const node of nodes || []) {
      if (node.menuType !== 'F' && node.id !== editing.value?.id) {
        options.push({ id: node.id, label: `${'　'.repeat(depth)}${node.menuName}` })
      }
      walk(node.children, depth + 1)
    }
  }
  walk(tree.value, 0)
  return options
})

watch(() => form.menuType, (type) => {
  if (type === 'F') {
    form.path = ''
    form.component = ''
  } else if (type === 'M') {
    form.component = ''
  }
})

onMounted(load)

async function load() {
  loading.value = true
  error.value = ''
  try {
    tree.value = await listMenuTree()
  } catch (failure) {
    error.value = failure.message
    tree.value = []
  } finally {
    loading.value = false
  }
}

function openCreate(parent) {
  editing.value = null
  Object.assign(form, { ...blank, parentId: parent?.id ?? null, menuType: parent ? 'F' : 'M' })
  dialogVisible.value = true
}

function openEdit(row) {
  editing.value = row
  Object.assign(form, {
    parentId: row.parentId ?? null,
    menuName: row.menuName,
    path: row.path || '',
    component: row.component || '',
    icon: row.icon || '',
    menuType: row.menuType,
    perms: row.perms || '',
    sortOrder: row.sortOrder ?? 0,
  })
  dialogVisible.value = true
}

async function submit() {
  if (!(await formRef.value?.validate().catch(() => false))) return
  if (form.menuType === 'M' && !form.path.trim()) {
    ElMessage.error('目录必须填写路由地址')
    return
  }
  if (form.menuType === 'C' && (!form.path.trim() || !form.component.trim())) {
    ElMessage.error('菜单必须填写路由地址和组件路径')
    return
  }
  if (form.menuType === 'F' && !form.perms.trim()) {
    ElMessage.error('按钮必须填写权限标识')
    return
  }
  submitting.value = true
  try {
    const body = {
      parentId: form.parentId,
      menuName: form.menuName,
      path: form.menuType === 'F' ? null : form.path || null,
      component: form.menuType === 'F' ? null : form.component || null,
      icon: form.icon || null,
      menuType: form.menuType,
      perms: form.perms || null,
      sortOrder: Number(form.sortOrder) || 0,
    }
    if (editing.value) await updateMenu(editing.value.id, body)
    else await createMenu(body)
    ElMessage.success(editing.value ? '菜单已更新' : '菜单已创建')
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
    `确认删除「${row.menuName}」？存在子菜单或角色授权时不允许删除。`,
    '删除菜单',
    { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
  ).catch(() => false)
  if (!confirmed) return
  try {
    await deleteMenu(row.id)
    ElMessage.success('菜单已删除')
    await load()
  } catch (failure) {
    ElMessage.error(failure.message)
  }
}
</script>

<template>
  <section class="page">
    <div class="page-heading">
      <h1>菜单管理</h1>
      <p>目录、菜单和按钮组成权限树；按钮只记录权限标识，不生成前端路由。</p>
    </div>

    <div class="surface wms-toolbar">
      <el-button type="primary" @click="load">刷新</el-button>
      <span class="wms-toolbar-spacer"></span>
      <el-button v-if="can('sys:menu:add')" type="primary" @click="openCreate(null)">新增目录</el-button>
    </div>

    <p v-if="error" class="wms-inline-error" role="alert">{{ error }}</p>

    <div class="surface wms-card">
      <el-table
        v-loading="loading"
        :data="tree"
        row-key="id"
        default-expand-all
        :tree-props="{ children: 'children' }"
      >
        <el-table-column prop="menuName" label="名称" min-width="220" />
        <el-table-column label="类型" width="90">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ { M: '目录', C: '菜单', F: '按钮' }[row.menuType] }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="path" label="路由" min-width="180">
          <template #default="{ row }">{{ row.path || '—' }}</template>
        </el-table-column>
        <el-table-column prop="component" label="组件" min-width="190">
          <template #default="{ row }">{{ row.component || '—' }}</template>
        </el-table-column>
        <el-table-column prop="perms" label="权限标识" min-width="170">
          <template #default="{ row }">{{ row.perms || '—' }}</template>
        </el-table-column>
        <el-table-column prop="sortOrder" label="排序" width="80" align="right" />
        <el-table-column label="操作" width="230" align="right">
          <template #default="{ row }">
            <el-button v-if="can('sys:menu:add')" link type="primary" @click="openCreate(row)">新增下级</el-button>
            <el-button v-if="can('sys:menu:edit')" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button v-if="can('sys:menu:remove')" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty><div class="wms-empty">还没有菜单。</div></template>
      </el-table>
    </div>

    <el-dialog v-model="dialogVisible" :title="editing ? `编辑菜单 ${editing.menuName}` : '新增菜单'" width="680px">
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="wms-form-grid">
          <el-form-item label="上级节点">
            <el-select v-model="form.parentId" clearable>
              <el-option v-for="item in parentOptions" :key="String(item.id)" :label="item.label" :value="item.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="名称" prop="menuName">
            <el-input v-model="form.menuName" maxlength="64" />
          </el-form-item>
          <el-form-item label="类型" prop="menuType">
            <el-select v-model="form.menuType">
              <el-option label="目录" value="M" />
              <el-option label="菜单" value="C" />
              <el-option label="按钮" value="F" />
            </el-select>
          </el-form-item>
          <el-form-item label="排序">
            <el-input v-model="form.sortOrder" />
          </el-form-item>
          <el-form-item v-if="form.menuType !== 'F'" label="路由地址">
            <el-input v-model="form.path" maxlength="160" placeholder="/admin/example" />
          </el-form-item>
          <el-form-item v-if="form.menuType === 'C'" label="组件路径">
            <el-input v-model="form.component" maxlength="160" placeholder="admin/example/Index" />
          </el-form-item>
          <el-form-item v-if="form.menuType !== 'F'" label="图标">
            <el-input v-model="form.icon" maxlength="64" placeholder="Element Plus 图标名称" />
          </el-form-item>
          <el-form-item v-if="form.menuType === 'F'" label="权限标识">
            <el-input v-model="form.perms" maxlength="96" placeholder="module:resource:action" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>
