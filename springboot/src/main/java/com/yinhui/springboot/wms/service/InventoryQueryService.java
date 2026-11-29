package com.yinhui.springboot.wms.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yinhui.springboot.common.exception.ApiException;
import com.yinhui.springboot.wms.dto.DashboardViews;
import com.yinhui.springboot.wms.dto.MasterViews;
import com.yinhui.springboot.wms.dto.PageResult;
import com.yinhui.springboot.wms.mapper.WmsQueryMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 实时库存、库存流水、预警和看板。口径与 FastAPI 工具保持一致：
 * 可用量 = 在库量 - 冻结量（数据库生成列）；低库存按“仓库 × 商品”汇总后与安全库存比较。
 */
@Service
public class InventoryQueryService {

    private static final int EXPORT_LIMIT = 50_000;
    private static final DateTimeFormatter EXPORT_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final WmsQueryMapper queryMapper;

    public InventoryQueryService(WmsQueryMapper queryMapper) {
        this.queryMapper = queryMapper;
    }

    public PageResult<MasterViews.InventoryRow> inventory(Long warehouseId, Long locationId, Long productId,
            String batchNo, String keyword, boolean onlyAvailable, long page, long size) {
        return PageResult.of(queryMapper.selectInventory(new Page<>(page, size, true), warehouseId, locationId,
                productId, trim(batchNo), trim(keyword), onlyAvailable));
    }

    @Transactional(readOnly = true)
    public InventoryExport exportInventory(Long warehouseId, Long locationId, Long productId,
            String batchNo, String keyword, boolean onlyAvailable) {
        PageResult<MasterViews.InventoryRow> result = PageResult.of(queryMapper.selectInventory(
                new Page<>(1, EXPORT_LIMIT, true), warehouseId, locationId, productId, trim(batchNo),
                trim(keyword), onlyAvailable));
        if (result.total() > EXPORT_LIMIT) {
            throw new ApiException(HttpStatus.CONFLICT, "导出结果超过 50000 行，请增加筛选条件后重试");
        }
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("仓库,库位,SKU,商品,单位,批次,生产日期,失效日期,在库数量,冻结数量,可用数量,版本,更新时间\n");
        for (MasterViews.InventoryRow row : result.records()) {
            appendCsvRow(csv, row.getWarehouseName(), row.getLocationCode(), row.getSkuCode(), row.getProductName(),
                    row.getUnit(), row.getBatchNo(), row.getProductionDate(), row.getExpireDate(),
                    row.getQuantity(), row.getFrozenQuantity(), row.getAvailableQuantity(), row.getVersion(),
                    row.getUpdatedAt());
        }
        String filename = "wms-inventory-" + LocalDateTime.now(BUSINESS_ZONE)
                .format(EXPORT_TIME) + ".csv";
        return new InventoryExport(filename, csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Transactional(readOnly = true)
    public MasterViews.InventorySummary inventorySummary() {
        MasterViews.InventorySummary summary = queryMapper.selectInventorySummary();
        summary.setQuantities(queryMapper.selectInventoryUnitTotals());
        return summary;
    }

    public MasterViews.InventoryRow inventoryItem(long id) {
        MasterViews.InventoryRow row = queryMapper.selectInventoryItem(id);
        if (row == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "库存记录不存在");
        }
        return row;
    }

    public PageResult<MasterViews.InventoryLogRow> logs(Long warehouseId, Long productId, String bizType,
            String orderNo, LocalDate dateFrom, LocalDate dateTo, long page, long size) {
        return PageResult.of(queryMapper.selectInventoryLogs(new Page<>(page, size, true), warehouseId, productId,
                trim(bizType), trim(orderNo), start(dateFrom), endExclusive(dateTo)));
    }

    public PageResult<MasterViews.LowStockRow> lowStock(Long warehouseId, String keyword, boolean includeMissing,
            long page, long size) {
        return PageResult.of(queryMapper.selectLowStock(new Page<>(page, size, true), warehouseId,
                trim(keyword), includeMissing));
    }

    public PageResult<MasterViews.OverstockRow> overstock(Long warehouseId, String keyword, long page, long size) {
        return PageResult.of(queryMapper.selectOverstock(new Page<>(page, size, true), warehouseId, trim(keyword)));
    }

    public PageResult<MasterViews.ExpiringRow> expiring(Long warehouseId, int days, String scope,
            long page, long size) {
        String normalized = StringUtils.hasText(scope) ? scope.strip().toUpperCase(Locale.ROOT) : "EXPIRING";
        if (!normalized.equals("EXPIRING") && !normalized.equals("EXPIRED") && !normalized.equals("ALL")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "临期范围只能为 EXPIRING、EXPIRED 或 ALL");
        }
        int window = Math.max(1, Math.min(days, 365));
        LocalDate today = OrderNumberService.today();
        LocalDate until = today.plusDays(window);
        PageResult<MasterViews.ExpiringRow> result = PageResult.of(queryMapper.selectExpiring(
                new Page<>(page, size, true), warehouseId, normalized, today, until));
        for (MasterViews.ExpiringRow row : result.records()) {
            row.setDaysLeft(ChronoUnit.DAYS.between(today, row.getExpireDate()));
        }
        return result;
    }

    public MasterViews.DashboardSummary dashboard() {
        return queryMapper.selectDashboardSummary();
    }

    @Transactional(readOnly = true)
    public DashboardViews.Details dashboardDetails() {
        LocalDate today = OrderNumberService.today();
        LocalDate start = today.minusDays(29);
        MasterViews.DashboardSummary summary = queryMapper.selectDashboardSummary();
        LocalDate historyStart = queryMapper.selectInventoryHistoryStart();
        Map<LocalDate, BigDecimal> changes = new HashMap<>();
        for (DashboardViews.DailyChange change
                : queryMapper.selectInventoryDailyChanges(start.atStartOfDay(), today.plusDays(1).atStartOfDay())) {
            changes.put(change.date(), change.netChange());
        }

        DashboardViews.TrendWindow trend30 = trendWindow(30, today, historyStart, changes,
                summary.getTotalQuantity());
        DashboardViews.TrendWindow trend7 = trendWindow(7, today, historyStart, changes,
                summary.getTotalQuantity());
        List<DashboardViews.WarehouseShareRow> shareRows = queryMapper.selectWarehouseInventoryShares();
        BigDecimal totalValue = shareRows.stream()
                .map(DashboardViews.WarehouseShareRow::inventoryValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<DashboardViews.WarehouseShare> shares = shareRows.stream()
                .map(row -> new DashboardViews.WarehouseShare(row.warehouseId(), row.warehouseName(),
                        row.inventoryValue(), percentage(row.inventoryValue(), totalValue)))
                .toList();
        DashboardViews.WarningCounts counts = queryMapper.selectDashboardWarnings(today, today.plusDays(30));
        DashboardViews.WarningSummary warnings = new DashboardViews.WarningSummary(counts.lowStockCount(),
                counts.overstockCount(), counts.expiringCount(), counts.expiredCount());
        return new DashboardViews.Details(summary, trend7, trend30, shares, warnings);
    }

    private static LocalDateTime start(LocalDate date) {
        return date == null ? null : date.atStartOfDay();
    }

    private static LocalDateTime endExclusive(LocalDate date) {
        return date == null ? null : date.plusDays(1).atStartOfDay();
    }

    private static String trim(String value) {
        return StringUtils.hasText(value) ? value.strip() : null;
    }

    private static DashboardViews.TrendWindow trendWindow(int days, LocalDate today, LocalDate historyStart,
            Map<LocalDate, BigDecimal> changes, BigDecimal currentQuantity) {
        List<DashboardViews.InventoryTrendPoint> reversed = new ArrayList<>();
        BigDecimal quantityAfterDate = BigDecimal.ZERO;
        for (int offset = 0; offset < days; offset++) {
            LocalDate date = today.minusDays(offset);
            if (historyStart == null || date.isBefore(historyStart)) {
                reversed.add(new DashboardViews.InventoryTrendPoint(date, null, null));
                continue;
            }
            BigDecimal netChange = changes.getOrDefault(date, BigDecimal.ZERO);
            BigDecimal endingQuantity = currentQuantity == null
                    ? null : currentQuantity.subtract(quantityAfterDate);
            reversed.add(new DashboardViews.InventoryTrendPoint(date, endingQuantity, netChange));
            quantityAfterDate = quantityAfterDate.add(netChange);
        }
        Collections.reverse(reversed);
        return new DashboardViews.TrendWindow(days, historyStart, List.copyOf(reversed));
    }

    private static BigDecimal percentage(BigDecimal value, BigDecimal total) {
        if (total == null || total.signum() == 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        }
        return value.multiply(new BigDecimal("100")).divide(total, 2, RoundingMode.HALF_UP);
    }

    private static void appendCsvRow(StringBuilder target, Object... values) {
        for (int index = 0; index < values.length; index++) {
            if (index > 0) {
                target.append(',');
            }
            target.append(csvCell(values[index]));
        }
        target.append('\n');
    }

    private static String csvCell(Object value) {
        String text = value == null ? "" : value.toString();
        if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }

    public record InventoryExport(String filename, byte[] content) {
    }
}
