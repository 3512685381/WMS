<script setup>
import { ArrowRight, ChatDotRound, Connection, DataAnalysis, Grid, Warning } from '@element-plus/icons-vue'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { getAiHealth, listSessions } from '../../../api/ai'
import { getDashboardDetails } from '../../../api/wms'
import { usePermissionStore } from '../../../stores/permission'
import { useUserStore } from '../../../stores/user'
import { formatDateTime } from '../../../utils/format'

const permission = usePermissionStore()
const user = useUserStore()
const controller = new AbortController()
const health = ref('checking')
const recent = ref([])
const recentState = ref('loading')
const details = ref(null)
const summary = ref(null)
const summaryState = ref('loading')
const trendDays = ref(7)

const canDashboard = permission.pages.some((page) => page.perms === 'wms:dashboard:view')

onMounted(async () => {
  const signal = controller.signal
  await Promise.allSettled([
    getAiHealth(signal)
      .then((data) => { health.value = data.database === 'up' ? 'online' : 'offline' })
      .catch(() => { if (!signal.aborted) health.value = 'offline' }),
    ...(permission.agentPath ? [listSessions({ limit: 4, signal })
      .then((data) => { recent.value = data; recentState.value = 'ready' })
      .catch(() => { if (!signal.aborted) recentState.value = 'error' })] : []),
    ...(canDashboard ? [getDashboardDetails()
      .then((data) => {
        details.value = data
        summary.value = data.summary
        summaryState.value = 'ready'
      })
      .catch(() => { if (!signal.aborted) summaryState.value = 'error' })] : []),
  ])
})
onUnmounted(() => controller.abort())

const number = (value) => (value === null || value === undefined ? '—' : Number(value).toLocaleString('zh-CN', {
  maximumFractionDigits: 3,
}))

const trendWindow = computed(() => {
  const windows = { 7: details.value?.trend7, 30: details.value?.trend30 }
  return windows[trendDays.value] || null
})

const trendChart = computed(() => {
  const source = (trendWindow.value?.points || []).filter((point) => point.endingQuantity !== null)
  if (!source.length) return { points: [], line: '' }
  const values = source.map((point) => Number(point.endingQuantity))
  const min = Math.min(...values)
  const max = Math.max(...values)
  const range = max - min || 1
  const points = source.map((point, index) => ({
    ...point,
    x: source.length === 1 ? 50 : 4 + index * (92 / (source.length - 1)),
    y: 38 - ((Number(point.endingQuantity) - min) / range) * 30,
  }))
  return { points, line: points.map((point) => `${point.x},${point.y}`).join(' ') }
})

const warningMetrics = computed(() => [
  { key: 'lowStockCount', label: '低库存', color: 'amber' },
  { key: 'overstockCount', label: '超储', color: 'blue' },
  { key: 'expiringCount', label: '30 天内临期', color: 'green' },
  { key: 'expiredCount', label: '已过期', color: 'red' },
].map((item) => ({ ...item, value: details.value?.warnings?.[item.key] ?? 0 })))
</script>

<template>
  <section class="page dashboard">
    <div class="page-heading">
      <h1>仓储看板</h1>
      <p>查看库存规模、待审核单据与预警情况。</p>
    </div>

    <section class="workspace-hero">
      <div class="workspace-hero-content">
        <h2>你好，{{ user.displayName }}</h2>
        <p v-if="permission.agentPath">用自然语言建单：AI 助手生成的草稿仍需人工审核后才会记账。</p>
        <p v-else>从左侧菜单进入已授权的仓储模块。</p>
        <RouterLink v-if="permission.agentPath" :to="permission.agentPath" class="link-button hero-link">
          打开 AI 助手 <ArrowRight class="icon" aria-hidden="true" />
        </RouterLink>
      </div>
    </section>

    <div class="wms-metrics">
      <div class="surface wms-metric">
        <span>仓库 / 商品</span>
        <strong>{{ number(summary?.warehouseCount) }} <small>/ {{ number(summary?.productCount) }}</small></strong>
      </div>
      <div class="surface wms-metric">
        <span>库存总量</span>
        <strong>{{ number(summary?.totalQuantity) }}</strong>
      </div>
      <div class="surface wms-metric">
        <span>冻结数量</span>
        <strong>{{ number(summary?.totalFrozenQuantity) }}</strong>
      </div>
      <div class="surface wms-metric">
        <span>库存金额（元）</span>
        <strong>{{ number(summary?.inventoryValue) }}</strong>
      </div>
      <div class="surface wms-metric">
        <span>待审核入库</span>
        <strong>{{ number(summary?.pendingInbound) }}</strong>
      </div>
      <div class="surface wms-metric">
        <span>待审核出库</span>
        <strong>{{ number(summary?.pendingOutbound) }}</strong>
      </div>
    </div>

    <div class="dashboard-insights">
      <section class="surface dashboard-card trend-card" aria-labelledby="trend-heading">
        <div class="card-heading">
          <h2 id="trend-heading">库存趋势</h2>
          <el-segmented
            v-model="trendDays"
            :options="[
              { label: '近 7 天', value: 7 },
              { label: '近 30 天', value: 30 },
            ]"
          />
        </div>
        <p class="card-feedback">
          根据库存流水重建日末库存；数据起点为 {{ trendWindow?.historyAvailableFrom || '暂无流水' }}。
        </p>
        <div v-if="summaryState === 'loading'" class="chart-loading">正在加载趋势…</div>
        <div v-else-if="!trendChart.points.length" class="chart-loading">暂无可用的历史库存流水。</div>
        <svg
          v-else
          class="trend-chart"
          viewBox="0 0 100 44"
          preserveAspectRatio="none"
          role="img"
          aria-label="日末库存趋势"
        >
          <line x1="4" y1="38" x2="96" y2="38" class="chart-axis" />
          <polyline v-if="trendChart.points.length > 1" :points="trendChart.line" class="chart-line" />
          <circle
            v-for="point in trendChart.points"
            :key="point.date"
            :cx="point.x"
            :cy="point.y"
            r="1.4"
            class="chart-point"
          >
            <title>{{ point.date }}：{{ number(point.endingQuantity) }}</title>
          </circle>
        </svg>
        <div v-if="trendChart.points.length" class="chart-scale">
          <span>{{ trendChart.points.at(0)?.date }}</span>
          <strong>{{ number(trendChart.points.at(-1)?.endingQuantity) }}</strong>
          <span>{{ trendChart.points.at(-1)?.date }}</span>
        </div>
      </section>

      <section class="surface dashboard-card share-card" aria-labelledby="share-heading">
        <div class="card-heading">
          <h2 id="share-heading">各仓库存占比</h2>
          <span class="card-total">{{ number(summary?.inventoryValue, 2) }} 元</span>
        </div>
        <p class="card-feedback">按商品参考价估算库存价值，避免不同计量单位直接相加。</p>
        <div v-if="summaryState === 'loading'" class="chart-loading">正在加载仓库占比…</div>
        <div v-else-if="!details?.warehouseShares?.length" class="chart-loading">暂无启用仓库。</div>
        <div v-else class="share-list">
          <div v-for="(share, index) in details.warehouseShares" :key="share.warehouseId" class="share-row">
            <div class="share-label">
              <span>{{ share.warehouseName }}</span>
              <strong>{{ number(share.percentage, 2) }}%</strong>
            </div>
            <div class="share-track">
              <span
                :class="`share-fill share-color-${index % 4}`"
                :style="{ width: `${Math.max(Number(share.percentage), 0)}%` }"
              ></span>
            </div>
            <small>{{ number(share.inventoryValue, 2) }} 元</small>
          </div>
        </div>
      </section>
    </div>

    <div class="dashboard-detail">
      <section class="surface dashboard-card" aria-labelledby="alert-heading">
        <div class="card-heading">
          <h2 id="alert-heading">库存预警</h2>
          <RouterLink v-if="permission.pages.some((page) => page.perms === 'wms:alert:list')" to="/admin/alerts" class="text-link">
            查看全部 <ArrowRight class="icon" aria-hidden="true" />
          </RouterLink>
        </div>
        <p v-if="summaryState === 'loading'" class="card-feedback" role="status">正在加载看板数据…</p>
        <p v-else-if="summaryState === 'error'" class="card-feedback" role="alert">看板数据暂时无法加载。</p>
        <div v-else class="dashboard-metrics warning-grid" style="margin-top: 12px">
          <div v-for="metric in warningMetrics" :key="metric.key" class="metric surface">
            <span class="metric-icon" :class="`metric-${metric.color}`"><Warning class="icon" aria-hidden="true" /></span>
            <div><span>{{ metric.label }}</span><strong>{{ number(metric.value) }}</strong></div>
          </div>
          <div class="metric surface">
            <span class="metric-icon"><Grid class="icon" aria-hidden="true" /></span>
            <div><span>已授权页面</span><strong>{{ permission.pages.length }}</strong></div>
          </div>
        </div>
        <p class="card-feedback">
          低库存按安全库存比较，超储按库存上限比较；临期和过期批次按有可用量的库存统计。
        </p>
      </section>

      <section v-if="permission.agentPath" class="surface dashboard-card" aria-labelledby="recent-heading">
        <div class="card-heading">
          <h2 id="recent-heading">最近的 AI 会话</h2>
          <RouterLink :to="permission.agentPath" class="text-link">查看全部 <ArrowRight class="icon" aria-hidden="true" /></RouterLink>
        </div>
        <p v-if="recentState === 'loading'" class="card-feedback" role="status">正在加载会话…</p>
        <p v-else-if="recentState === 'error'" class="card-feedback" role="alert">会话暂时无法加载。</p>
        <p v-else-if="!recent.length" class="card-feedback">暂无会话。</p>
        <ul v-else class="recent-list">
          <li v-for="session in recent" :key="session.session_id">
            <RouterLink :to="{ path: permission.agentPath, query: { session: session.session_id } }">
              <span class="recent-icon"><ChatDotRound class="icon" aria-hidden="true" /></span>
              <span class="recent-text"><strong>{{ session.title }}</strong><time :datetime="session.updated_at">{{ formatDateTime(session.updated_at) }}</time></span>
              <ArrowRight class="icon recent-arrow" aria-hidden="true" />
            </RouterLink>
          </li>
        </ul>
      </section>

      <section v-else class="surface dashboard-card">
        <div class="card-heading"><h2>服务状态</h2></div>
        <p class="card-feedback">
          <span class="status-dot online" aria-hidden="true"></span>
          鉴权服务已连接
        </p>
        <p class="card-feedback">
          <span class="status-dot" :class="health" aria-hidden="true"></span>
          {{ { checking: 'AI 服务检查中', online: 'AI 服务数据库已连接', offline: 'AI 服务连接不可用' }[health] }}
        </p>
        <p class="card-feedback"><Connection class="icon" aria-hidden="true" /> Spring Boot 仓储接口已启用</p>
      </section>
    </div>
  </section>
</template>

<style scoped>
.dashboard-insights {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(320px, 0.65fr);
  gap: 16px;
  margin-bottom: 16px;
}

.trend-card,
.share-card {
  min-width: 0;
}

.trend-chart {
  display: block;
  width: 100%;
  height: 190px;
  margin-top: 12px;
  overflow: visible;
}

.chart-axis {
  stroke: var(--line);
  stroke-width: 1;
  vector-effect: non-scaling-stroke;
}

.chart-line {
  fill: none;
  stroke: #16856b;
  stroke-width: 2.5;
  vector-effect: non-scaling-stroke;
}

.chart-point {
  fill: #ffffff;
  stroke: #16856b;
  stroke-width: 1.5;
  vector-effect: non-scaling-stroke;
}

.chart-loading {
  display: grid;
  min-height: 190px;
  place-items: center;
  color: var(--hint);
  font-size: 13px;
}

.chart-scale,
.share-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.chart-scale {
  color: var(--hint);
  font-size: 12px;
}

.chart-scale strong {
  color: var(--text);
  font-size: 18px;
}

.card-total {
  color: var(--hint);
  font-size: 12px;
}

.share-list {
  display: grid;
  gap: 14px;
  margin-top: 18px;
}

.share-row {
  display: grid;
  gap: 6px;
}

.share-label {
  font-size: 13px;
}

.share-label strong {
  font-size: 13px;
}

.share-track {
  height: 8px;
  overflow: hidden;
  border-radius: 4px;
  background: var(--fill);
}

.share-fill {
  display: block;
  height: 100%;
  min-width: 2px;
  border-radius: inherit;
}

.share-color-0 {
  background: #16856b;
}

.share-color-1 {
  background: #3974c6;
}

.share-color-2 {
  background: #c58122;
}

.share-color-3 {
  background: #b44b4b;
}

.share-row small {
  color: var(--hint);
  font-size: 11px;
}

.warning-grid {
  grid-template-columns: repeat(5, minmax(0, 1fr));
}

.metric-green .icon {
  color: #16856b;
}

.metric-red .icon {
  color: #b44b4b;
}

@media (max-width: 1180px) {
  .dashboard-insights {
    grid-template-columns: 1fr;
  }

  .warning-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .warning-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
