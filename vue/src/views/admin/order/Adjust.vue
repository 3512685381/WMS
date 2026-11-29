<script setup>
import { ElMessage } from 'element-plus'
import { computed, onMounted, reactive, ref } from 'vue'
import { createOrder, getOrder, updateOrder } from '../../../api/wms'
import { loadWarehouseOptions } from '../../../api/options'
import LocationSelect from '../../../components/LocationSelect.vue'
import ProductSelect from '../../../components/ProductSelect.vue'
import { STATUS_TAGS, useOrderPage } from '../../../composables/useOrderPage'
import { useCan } from '../../../utils/auth'
import { formatDateTime } from '../../../utils/format'

const can = useCan()
const {
  filters, rows, total, page: currentPage, size, loading, error, load, search, reset, changeSize,
  detail, detailVisible, detailLoading, detailError,
  openDetail, submit, approve, reject, remove,
} = useOrderPage('adjust')

const warehouses = ref([])
const dialogVisible = ref(false)
const editing = ref(null)
const submitting = ref(false)
const formError = ref('')
const form = reactive({ warehouseId: null, remark: '', items: [] })

const gainQuantity = computed(() => form.items
  .filter((item) => item.adjustType === 'GAIN')
  .reduce((sum, item) => sum + (Number(item.adjustQty) || 0), 0))
const lossQuantity = computed(() => form.items
  .filter((item) => item.adjustType === 'LOSS')
  .reduce((sum, item) => sum + (Number(item.adjustQty) || 0), 0))

onMounted(async () => {
  try {
    warehouses.value = await loadWarehouseOptions()
  } catch (failure) {
    error.value = failure.message
  }
  await load()
})

function blankItem() {
  return {
    productId: null,
    locationId: null,
    batchNo: '',
    adjustType: 'GAIN',
    adjustQty: null,
    reason: '',
    productLabel: '',
    locationLabel: '',
  }
}

function openCreate() {
  editing.value = null
  formError.value = ''
  Object.assign(form, {
    warehouseId: warehouses.value[0]?.id ?? null,
    remark: '',
    items: [blankItem()],
  })
  dialogVisible.value = true
}

async function openEdit(row) {
  formError.value = ''
  try {
    const data = await getOrder('adjust', row.id)
    editing.value = row
    Object.assign(form, {
      warehouseId: data.order.warehouseId,
      remark: data.order.remark || '',
      items: data.items.map((item) => ({
        productId: item.productId,
        locationId: item.locationId,
        batchNo: item.batchNo || '',
        adjustType: item.adjustType,
        adjustQty: Number(item.adjustQty),
        reason: item.reason || '',
        productLabel: `${item.skuCode} · ${item.productName}`,
        locationLabel: item.locationCode,
      })),
    })
    dialogVisible.value = true
  } catch (failure) {
    ElMessage.error(failure.message)
  }
}

function addItem() {
  if (form.items.length >= 50) {
    ElMessage.warning('单张单据最多 50 行商品')
    return
  }
  form.items.push(blankItem())
}

function removeItem(index) {
  if (form.items.length === 1) {
    ElMessage.warning('至少保留一行商品')
    return
  }
  form.items.splice(index, 1)
}

function onProductSelect(index, option) {
  const item = form.items[index]
  item.productLabel = option?.label || ''
  if (option?.batchManaged === 0) item.batchNo = 'NO_BATCH'
  if (option?.batchManaged === 1 && item.batchNo === 'NO_BATCH') item.batchNo = ''
}

function onLocationSelect(index, option) {
  form.items[index].locationLabel = option?.label || ''
}

function validate() {
  if (!form.warehouseId) return '请选择仓库'
  if (!form.items.length) return '请至少录入一行商品'
  for (const [index, item] of form.items.entries()) {
    const row = `第 ${index + 1} 行商品：`
    if (!item.productId) return row + '请选择商品'
    if (!item.locationId) return row + '请选择库位'
    if (!['GAIN', 'LOSS'].includes(item.adjustType)) return row + '请选择盘盈或盘亏'
    if (!item.adjustQty || Number(item.adjustQty) <= 0) return row + '调整数量必须大于 0'
  }
  return ''
}

async function save() {
  formError.value = validate()
  if (formError.value) return
  submitting.value = true
  try {
    const body = {
      warehouseId: form.warehouseId,
      stocktakeOrderId: null,
      remark: form.remark || null,
      items: form.items.map((item) => ({
        productId: item.productId,
        locationId: item.locationId,
        batchNo: item.batchNo ? item.batchNo.trim() : null,
        adjustType: item.adjustType,
        adjustQty: item.adjustQty,
        reason: item.reason?.trim() || null,
      })),
    }
    if (editing.value) await updateOrder('adjust', editing.value.id, body)
    else await createOrder('adjust', body)
    ElMessage.success(editing.value ? '调整单已更新' : '调整草稿已创建')
    dialogVisible.value = false
    await load()
  } catch (failure) {
    formError.value = failure.message
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section class="page">
    <div class="page-heading">
      <h1>库存调整单</h1>
      <p>可手工录入盘盈、盘亏草稿；盘点差异单自动生成并保持只读，审核通过后一次性更新库存。</p>
    </div>

    <div class="surface wms-toolbar">
      <el-select v-model="filters.status" placeholder="状态" clearable>
        <el-option v-for="(item, key) in STATUS_TAGS" :key="key" :label="item.label" :value="Number(key)" />
      </el-select>
      <el-select v-model="filters.warehouseId" placeholder="仓库" clearable>
        <el-option v-for="item in warehouses" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
      <el-input v-model="filters.keyword" placeholder="单号 / 备注" clearable @keyup.enter="search" />
      <el-date-picker v-model="filters.dateFrom" type="date" placeholder="起始日期" value-format="YYYY-MM-DD" style="width: 150px" />
      <el-date-picker v-model="filters.dateTo" type="date" placeholder="截止日期" value-format="YYYY-MM-DD" style="width: 150px" />
      <el-button type="primary" @click="search">查询</el-button>
      <el-button @click="reset">重置</el-button>
      <span class="wms-toolbar-spacer"></span>
      <el-button v-if="can('wms:adjust:add')" type="primary" @click="openCreate">新建调整单</el-button>
    </div>

    <p v-if="error" class="wms-inline-error" role="alert">{{ error }}</p>

    <div class="surface wms-card">
      <el-table v-loading="loading" :data="rows" row-key="id">
        <el-table-column prop="orderNo" label="单号" width="150" />
        <el-table-column prop="warehouseName" label="仓库" width="130" />
        <el-table-column prop="stocktakeOrderNo" label="来源" width="150">
          <template #default="{ row }">{{ row.stocktakeOrderNo || '手工录入' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <el-tag :type="STATUS_TAGS[row.status]?.type || 'info'" size="small">
              {{ row.statusText || STATUS_TAGS[row.status]?.label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="商品" min-width="200">
          <template #default="{ row }">
            <el-tooltip v-if="row.productSummary" :content="row.productSummary" placement="top">
              <span class="wms-product-summary">
                {{ row.productSummary }}
                <el-tag v-if="row.itemCount > 1" size="small" type="info" effect="plain" class="wms-item-count">{{ row.itemCount }} 行</el-tag>
              </span>
            </el-tooltip>
            <span v-else class="wms-muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="调整数量合计" width="130" align="right">
          <template #default="{ row }"><span class="wms-num">{{ row.totalQuantity }}</span></template>
        </el-table-column>
        <el-table-column label="创建时间" width="165">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="300" align="right" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button
              v-if="can('wms:adjust:edit') && !row.stocktakeOrderId && [0, 3].includes(row.status)"
              link
              type="primary"
              @click="openEdit(row)"
            >编辑</el-button>
            <el-button
              v-if="can('wms:adjust:submit') && !row.stocktakeOrderId && [0, 3].includes(row.status)"
              link
              type="primary"
              @click="submit(row)"
            >提交</el-button>
            <el-button v-if="can('wms:adjust:approve') && row.status === 1" link type="success" @click="approve(row)">审核</el-button>
            <el-button v-if="can('wms:adjust:reject') && row.status === 1" link type="warning" @click="reject(row)">驳回</el-button>
            <el-button
              v-if="can('wms:adjust:remove') && !row.stocktakeOrderId && [0, 3].includes(row.status)"
              link
              type="danger"
              @click="remove(row)"
            >删除</el-button>
          </template>
        </el-table-column>
        <template #empty><div class="wms-empty">还没有调整单。</div></template>
      </el-table>
      <div class="wms-pager">
        <el-pagination
          v-model:current-page="currentPage"
          v-model:page-size="size"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @current-change="load"
          @size-change="changeSize"
        />
      </div>
    </div>

    <el-dialog v-model="dialogVisible" :title="editing ? `编辑调整单 ${editing.orderNo}` : '新建库存调整单'" width="1120px" top="5vh">
      <p v-if="formError" class="wms-inline-error" role="alert">{{ formError }}</p>
      <el-form label-position="top">
        <div class="wms-form-grid">
          <el-form-item label="仓库" required>
            <el-select v-model="form.warehouseId">
              <el-option v-for="item in warehouses" :key="item.id" :label="`${item.code} · ${item.name}`" :value="item.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="备注">
            <el-input v-model="form.remark" maxlength="500" />
          </el-form-item>
        </div>

        <div class="wms-section">
          <div class="wms-section-title">
            <span>调整商品</span>
            <el-button size="small" @click="addItem">添加商品</el-button>
          </div>
          <p class="wms-hint">
            盘盈库存增加，盘亏库存减少；批次管理商品必须填写实际批次号，其他商品使用 NO_BATCH。
          </p>
          <div class="wms-item-row wms-adjust-head">
            <span>商品</span><span>库位</span><span>批次</span><span>类型</span><span>数量</span><span>原因</span><span></span>
          </div>
          <div v-for="(item, index) in form.items" :key="index" class="wms-item-row wms-adjust-row">
            <ProductSelect
              v-model="item.productId"
              :fallback-label="item.productLabel"
              @select="(option) => onProductSelect(index, option)"
            />
            <LocationSelect
              v-model="item.locationId"
              :warehouse-id="form.warehouseId"
              :fallback-label="item.locationLabel"
              @select="(option) => onLocationSelect(index, option)"
            />
            <el-input v-model="item.batchNo" placeholder="批次号" maxlength="64" />
            <el-select v-model="item.adjustType">
              <el-option label="盘盈" value="GAIN" />
              <el-option label="盘亏" value="LOSS" />
            </el-select>
            <el-input v-model="item.adjustQty" placeholder="调整数量" />
            <el-input v-model="item.reason" placeholder="原因" maxlength="500" />
            <div class="wms-item-actions">
              <el-button link type="danger" @click="removeItem(index)">移除</el-button>
            </div>
          </div>
        </div>

        <div class="wms-summary">
          <span>商品行数 <strong>{{ form.items.length }}</strong></span>
          <span>盘盈合计 <strong>{{ gainQuantity }}</strong></span>
          <span>盘亏合计 <strong>{{ lossQuantity }}</strong></span>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="save">保存草稿</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailVisible" size="58%" :title="detail ? `调整单 ${detail.order.orderNo}` : '调整单详情'">
      <p v-if="detailError" class="wms-inline-error" role="alert">{{ detailError }}</p>
      <div v-if="detail" v-loading="detailLoading">
        <div class="wms-detail">
          <div><span>状态</span><strong>{{ detail.order.statusText }}</strong></div>
          <div><span>仓库</span><strong>{{ detail.order.warehouseName }}</strong></div>
          <div><span>来源</span><strong>{{ detail.order.stocktakeOrderNo || '手工录入' }}</strong></div>
          <div><span>创建人</span><strong>{{ detail.order.creatorName }}</strong></div>
          <div><span>创建时间</span><strong>{{ formatDateTime(detail.order.createdAt) }}</strong></div>
          <div><span>审核人</span><strong>{{ detail.order.reviewerName || '—' }}</strong></div>
          <div><span>记账时间</span><strong>{{ formatDateTime(detail.order.postedAt) }}</strong></div>
          <div v-if="detail.order.rejectReason" class="wms-detail-wide">
            <span>驳回原因</span><strong class="wms-danger">{{ detail.order.rejectReason }}</strong>
          </div>
          <div v-if="detail.order.remark" class="wms-detail-wide">
            <span>备注</span><strong>{{ detail.order.remark }}</strong>
          </div>
        </div>
        <el-table :data="detail.items" size="small" row-key="id">
          <el-table-column prop="skuCode" label="SKU" width="130" />
          <el-table-column prop="productName" label="商品" min-width="150" />
          <el-table-column prop="locationCode" label="库位" width="110" />
          <el-table-column prop="batchNo" label="批次" width="120" />
          <el-table-column label="类型" width="90">
            <template #default="{ row }">
              <el-tag :type="row.adjustType === 'GAIN' ? 'success' : 'danger'" size="small">
                {{ row.adjustType === 'GAIN' ? '盘盈' : '盘亏' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="调整数量" width="110" align="right">
            <template #default="{ row }"><span class="wms-num">{{ row.adjustQty }}</span></template>
          </el-table-column>
          <el-table-column prop="reason" label="原因" min-width="140">
            <template #default="{ row }">{{ row.reason || '—' }}</template>
          </el-table-column>
        </el-table>
      </div>
      <div v-else-if="detailLoading" class="wms-empty">加载中…</div>
    </el-drawer>
  </section>
</template>

<style scoped>
.wms-adjust-head,
.wms-adjust-row {
  grid-template-columns: minmax(180px, 1.4fr) minmax(150px, 1fr) 130px 110px 110px minmax(160px, 1fr) 62px;
}

@media (max-width: 960px) {
  .wms-adjust-head {
    display: none;
  }

  .wms-adjust-row {
    grid-template-columns: 1fr;
    padding: 12px;
    border: 1px solid var(--line);
    border-radius: 6px;
  }
}
</style>
