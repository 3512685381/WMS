package com.yinhui.springboot.wms.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 看板趋势、仓库占比和预警汇总。趋势按库存流水重建日末库存，历史起点之前不填充数值。
 */
public final class DashboardViews {

    private DashboardViews() {
    }

    public record InventoryTrendPoint(LocalDate date, BigDecimal endingQuantity, BigDecimal netChange) {
    }

    public record TrendWindow(int days, LocalDate historyAvailableFrom, List<InventoryTrendPoint> points) {
    }

    public record WarehouseShare(
            Long warehouseId,
            String warehouseName,
            BigDecimal inventoryValue,
            BigDecimal percentage) {
    }

    public record WarningSummary(
            long lowStockCount,
            long overstockCount,
            long expiringCount,
            long expiredCount) {

        public long total() {
            return lowStockCount + overstockCount + expiringCount + expiredCount;
        }
    }

    public record Details(
            MasterViews.DashboardSummary summary,
            TrendWindow trend7,
            TrendWindow trend30,
            List<WarehouseShare> warehouseShares,
            WarningSummary warnings) {
    }

    public record DailyChange(LocalDate date, BigDecimal netChange) {
    }

    public record WarehouseShareRow(
            Long warehouseId,
            String warehouseName,
            BigDecimal inventoryValue) {
    }

    public record WarningCounts(
            long lowStockCount,
            long overstockCount,
            long expiringCount,
            long expiredCount) {
    }
}
