<script setup>
import { Download, Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  BIZ_TYPES,
  exportInventory,
  getInventorySummary,
  listInventory,
  listInventoryLogs,
} from '../../../api/wms'
import { loadWarehouseOptions } from '../../../api/options'
import ProductSelect from '../../../components/ProductSelect.vue'
import { usePagedList } from '../../../composables/usePagedList'
import { useCan } from '../../../utils/auth'
import { formatDateTime } from '../../../utils/format'

const can = useCan()
const warehouses = ref([])
const summary = ref(null)
const summaryLoading = ref(false)
const summaryError = ref('')
const summaryRequest = new AbortController()
const exporting = ref(false)
const { filters, rows, total, page, size, loading, error, load, search, reset, changeSize } = usePagedList(
  (params) => {
    void loadSummary()
    return listInventory(params)
  },
  { warehouseId: null, locationId: null, productId: null, batchNo: '', keyword: '', onlyAvailable: false },
)

const logDrawer = ref(false)
const logFilters = ref({ bizType: '', orderNo: '', dateFrom: null, dateTo: null })
const logs = ref([])
const logTotal = ref(0)
const logPage = ref(1)
const logLoading = ref(false)
const logError = ref('')
const logTarget = ref(null)

const number = (value, decimals = 3) => value === null || value === undefined ? '—' : Number(value).toLocaleString('zh-CN', {
  maximumFractionDigits: decimals,
})

async function loadSummary() {
  if (summaryLoading.value || summaryRequest.signal.aborted) return
  summaryLoading.value = true
  summaryError.value = ''
  try {
    const data = await getInventorySummary(summaryRequest.signal)
    if (!summaryRequest.signal.aborted) summary.value = data
  } catch (failure) {
    if (!summaryRequest.signal.aborted) {
      summary.value = null
      summaryError.value = failure.message
    }
  } finally {
    if (!summaryRequest.signal.aborted) summaryLoading.value = false
  }
}

onBeforeUnmount(() => summaryRequest.abort())

onMounted(async () => {
  try {
    warehouses.value = await loadWarehouseOptions()
  } catch (failure) {
    error.value = failure.message
  }
  await load()
})

async function loadLogs(target) {
  const next = target || logPage.value
  logLoading.value = true
  logError.value = ''
  try {
    const data = await listInventoryLogs({
      ...logFilters.value,
      productId: logTarget.value?.productId,
      warehouseId: logTarget.value?.warehouseId,
      page: next,
      size: 20,
    })
    logs.value = data.records || []
    logTotal.value = Number(data.total || 0)
    logPage.value = Number(data.page || next)
  } catch (failure) {
    logError.value = failure.message
    logs.value = []
  } finally {
    logLoading.value = false
  }
}

function openLogs(row) {
  logTarget.value = row
  logFilters.value = { bizType: '', orderNo: '', dateFrom: null, dateTo: null }
  logPage.value = 1
  logDrawer.value = true
  loadLogs(1)
}

watch(logDrawer, (open) => {
  if (!open) logTarget.value = null
})

async function exportCsv() {
  exporting.value = true
  try {
    const blob = await exportInventory({ ...filters })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `wms-inventory-${new Date().toISOString().slice(0, 10)}.csv`
    document.body.appendChild(link)
    link.click()
    link.remove()
    URL.revokeObjectURL(url)
    ElMessage.success('库存 CSV 已导出')
  } catch (failure) {
    ElMessage.error(failure.message)
  } finally {
    exporting.value = false
  }
}
</script>

<template>
  <section class="page">
    <div class="page-heading">
      <h1>实时库存</h1>
      <p>库存按「仓库 + 库位 + 商品 + 批次」记录；可用数量由数据库按「数量 − 冻结数量」自动计算。</p>
    </div>

    <section class="inventory-overview" aria-labelledby="inventory-overview-title" :aria-busy="summaryLoading">
      <div class="inventory-overview-heading">
        <div>
          <h2 id="inventory-overview-title">全部商品库存统计</h2>
          <p>覆盖全部仓库，不受下方筛选和分页影响；不同计量单位分别汇总。</p>
        </div>
        <el-button :icon="Refresh" :loading="summaryLoading" @click="loadSummary">刷新统计</el-button>
      </div>
      <p v-if="summaryError" class="wms-inline-error" role="alert">统计加载失败：{{ summaryError }}</p>
      <div v-loading="summaryLoading" class="wms-metrics inventory-metrics">
        <div class="surface wms-metric">
          <span>商品总数</span>
          <strong class="wms-num">{{ number(summary?.productCount, 0) }}<small>种</small></strong>
          <p>包含尚无库存的商品</p>
        </div>
        <div class="surface wms-metric">
          <span>有库存商品</span>
          <strong class="wms-num">{{ number(summary?.stockedProductCount, 0) }}<small>种</small></strong>
          <p>同一商品跨仓库只计一次</p>
        </div>
        <div v-for="metric in [
          { key: 'quantity', label: '在库数量', hint: '全部商品的账面库存' },
          { key: 'frozenQuantity', label: '冻结数量', hint: '已冻结、暂不可出库' },
          { key: 'availableQuantity', label: '可用数量', hint: '在库数量减去冻结数量' },
        ]" :key="metric.key" class="surface wms-metric">
          <span>{{ metric.label }}</span>
          <div v-if="summary?.quantities?.length" class="inventory-unit-totals">
            <strong v-for="item in summary.quantities" :key="item.unit" class="wms-num">
              {{ number(item[metric.key]) }}<small>{{ item.unit }}</small>
            </strong>
          </div>
          <strong v-else class="wms-num">{{ summary ? '0' : '—' }}</strong>
          <p>{{ metric.hint }}</p>
        </div>
        <div class="surface wms-metric">
          <span>库存参考金额</span>
          <strong class="wms-num">{{ number(summary?.inventoryValue, 2) }}<small>元</small></strong>
          <p>按商品参考价估算</p>
        </div>
      </div>
    </section>

    <div class="surface wms-toolbar">
      <el-select v-model="filters.warehouseId" placeholder="仓库" clearable>
        <el-option v-for="item in warehouses" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
      <ProductSelect v-model="filters.productId" placeholder="商品（可搜索）" />
      <el-input v-model="filters.batchNo" placeholder="批次号" clearable @keyup.enter="search" />
      <el-input v-model="filters.keyword" placeholder="库位 / SKU / 商品" clearable @keyup.enter="search" />
      <el-checkbox v-model="filters.onlyAvailable" label="只看有可用量" />
      <el-button type="primary" @click="search">查询</el-button>
      <el-button @click="reset">重置</el-button>
      <span class="wms-toolbar-spacer"></span>
      <el-button
        v-if="can('wms:inventory:export')"
        :icon="Download"
        :loading="exporting"
        @click="exportCsv"
      >导出库存</el-button>
    </div>

    <p v-if="error" class="wms-inline-error" role="alert">{{ error }}</p>

    <div class="surface wms-card">
      <el-table v-loading="loading" :data="rows" row-key="id">
        <el-table-column prop="warehouseName" label="仓库" width="120" />
        <el-table-column prop="locationCode" label="库位" width="120" />
        <el-table-column prop="skuCode" label="SKU" width="130" />
        <el-table-column prop="productName" label="商品" min-width="160" />
        <el-table-column prop="batchNo" label="批次" width="130" />
        <el-table-column label="效期" width="120">
          <template #default="{ row }">
            <span class="wms-num">{{ row.expireDate || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="100" align="right">
          <template #default="{ row }"><span class="wms-num">{{ row.quantity }}</span></template>
        </el-table-column>
        <el-table-column label="冻结" width="96" align="right">
          <template #default="{ row }"><span class="wms-num">{{ row.frozenQuantity }}</span></template>
        </el-table-column>
        <el-table-column label="可用" width="100" align="right">
          <template #default="{ row }">
            <strong class="wms-num">{{ row.availableQuantity }}</strong>
            <span class="wms-muted"> {{ row.unit }}</span>
          </template>
        </el-table-column>
        <el-table-column label="版本" width="80" align="right">
          <template #default="{ row }"><span class="wms-num">{{ row.version }}</span></template>
        </el-table-column>
        <el-table-column label="更新时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.updatedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100" align="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openLogs(row)">流水</el-button>
          </template>
        </el-table-column>
        <template #empty><div class="wms-empty">没有符合条件的库存。</div></template>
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

    <el-drawer v-model="logDrawer" size="62%" :title="logTarget ? `库存流水 · ${logTarget.skuCode} / ${logTarget.batchNo}` : '库存流水'">
      <div class="wms-toolbar" style="padding-top: 0">
        <el-select v-model="logFilters.bizType" placeholder="业务类型" clearable>
          <el-option v-for="(label, key) in BIZ_TYPES" :key="key" :label="label" :value="key" />
        </el-select>
        <el-input v-model="logFilters.orderNo" placeholder="单号" clearable @keyup.enter="loadLogs(1)" />
        <el-date-picker
          v-model="logFilters.dateFrom"
          type="date"
          placeholder="起始日期"
          value-format="YYYY-MM-DD"
          style="width: 150px"
        />
        <el-date-picker
          v-model="logFilters.dateTo"
          type="date"
          placeholder="截止日期"
          value-format="YYYY-MM-DD"
          style="width: 150px"
        />
        <el-button type="primary" @click="loadLogs(1)">查询</el-button>
      </div>

      <p v-if="logError" class="wms-inline-error" role="alert">{{ logError }}</p>

      <el-table v-loading="logLoading" :data="logs" row-key="id" size="small">
        <el-table-column label="时间" width="165">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="业务" width="88">
          <template #default="{ row }">{{ BIZ_TYPES[row.bizType] || row.bizType }}</template>
        </el-table-column>
        <el-table-column prop="orderNo" label="单号" width="140" />
        <el-table-column label="数量变化" width="150" align="right">
          <template #default="{ row }">
            <span class="wms-num">{{ row.beforeQty }} → {{ row.afterQty }}</span>
            <span class="wms-muted">（{{ Number(row.changeQty) > 0 ? '+' : '' }}{{ row.changeQty }}）</span>
          </template>
        </el-table-column>
        <el-table-column label="冻结变化" width="150" align="right">
          <template #default="{ row }">
            <span class="wms-num">{{ row.beforeFrozenQty }} → {{ row.afterFrozenQty }}</span>
            <span class="wms-muted">（{{ Number(row.changeFrozenQty) > 0 ? '+' : '' }}{{ row.changeFrozenQty }}）</span>
          </template>
        </el-table-column>
        <el-table-column prop="operatorName" label="操作人" width="110" />
        <template #empty><div class="wms-empty">暂无流水记录。</div></template>
      </el-table>

      <div class="wms-pager">
        <el-pagination
          v-model:current-page="logPage"
          :total="logTotal"
          :page-size="20"
          layout="total, prev, pager, next"
          @current-change="loadLogs"
        />
      </div>
    </el-drawer>
  </section>
</template>

<style scoped>
.inventory-overview-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}

.inventory-overview-heading h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 680;
}

.inventory-overview-heading p,
.inventory-metrics .wms-metric p {
  margin: 5px 0 0;
  color: var(--hint);
  font-size: 12px;
  line-height: 1.5;
}

.inventory-metrics .wms-metric {
  align-content: start;
  min-width: 0;
}

.inventory-metrics {
  grid-template-columns: repeat(6, minmax(0, 1fr));
}

.inventory-metrics .wms-metric > strong {
  overflow-wrap: anywhere;
}

.inventory-unit-totals {
  display: grid;
  gap: 5px;
}

.inventory-unit-totals strong {
  overflow-wrap: anywhere;
  font-size: 22px;
  font-weight: 700;
  line-height: 1.15;
}

@media (max-width: 1280px) {
  .inventory-metrics {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .inventory-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
