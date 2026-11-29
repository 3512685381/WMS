package com.yinhui.springboot.wms;

import static org.assertj.core.api.Assertions.assertThat;

import com.yinhui.springboot.wms.dto.DashboardViews;
import com.yinhui.springboot.wms.service.InventoryQueryService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DashboardInventoryExportTest {

    @Autowired
    private InventoryQueryService inventoryService;

    @Test
    void dashboardDetailsProvideTrendSharesAndWarningSummary() {
        DashboardViews.Details details = inventoryService.dashboardDetails();

        assertThat(details.trend7().points()).hasSize(7);
        assertThat(details.trend30().points()).hasSize(30);
        assertThat(details.trend7().points().getLast().endingQuantity())
                .isEqualByComparingTo(details.summary().getTotalQuantity());
        assertThat(details.warehouseShares()).isNotEmpty();
        assertThat(details.warehouseShares().stream()
                .map(DashboardViews.WarehouseShare::percentage)
                .reduce(BigDecimal.ZERO, BigDecimal::add))
                .isBetween(new BigDecimal("99.50"), new BigDecimal("100.50"));
        assertThat(details.warnings().total()).isNotNegative();
    }

    @Test
    void inventoryExportUsesUtf8BomAndListColumns() {
        InventoryQueryService.InventoryExport export = inventoryService.exportInventory(
                1L, null, 1L, null, null, false);

        String csv = new String(export.content(), StandardCharsets.UTF_8);
        assertThat(export.filename()).startsWith("wms-inventory-").endsWith(".csv");
        assertThat(csv).startsWith("\uFEFF")
                .contains("仓库,库位,SKU,商品,单位,批次")
                .contains("在库数量,冻结数量,可用数量");
    }
}
