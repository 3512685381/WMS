package com.yinhui.springboot.wms;

import static org.assertj.core.api.Assertions.assertThat;

import com.yinhui.springboot.wms.dto.MasterViews;
import com.yinhui.springboot.wms.service.InventoryQueryService;
import java.math.BigDecimal;
import java.util.UUID;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class InventorySummaryTest {

    @Autowired
    private InventoryQueryService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SqlSessionTemplate sqlSession;

    @Test
    void totalsCoverAllWarehousesAndKeepUnitsSeparate() {
        MasterViews.InventorySummary before = service.inventorySummary();
        MasterViews.InventoryUnitTotals beforeWeight = unit(before, "千克");
        MasterViews.InventoryUnitTotals beforePieces = unit(before, "件");

        long stocked = product("千克", "2", false);
        product("件", "5", false); // 商品档案存在，但尚未建库存记录。
        long zeroStock = product("件", "5", false);
        long deletedProduct = product("千克", "20", true);
        inventory(stocked, 1, 102, "FIRST", "10.5", "2", false);
        inventory(stocked, 2, 201, "SECOND", "4.25", "1", false);
        inventory(stocked, 1, 102, "DELETED", "100", "0", true);
        inventory(zeroStock, 1, 102, "ZERO", "0", "0", false);
        inventory(deletedProduct, 1, 102, "DELETED-PRODUCT", "100", "0", false);

        sqlSession.clearCache();
        MasterViews.InventorySummary after = service.inventorySummary();
        assertThat(after.getProductCount()).isEqualTo(before.getProductCount() + 3);
        assertThat(after.getStockedProductCount()).isEqualTo(before.getStockedProductCount() + 1);
        assertThat(after.getInventoryValue())
                .isEqualByComparingTo(before.getInventoryValue().add(new BigDecimal("29.5")));

        MasterViews.InventoryUnitTotals afterWeight = unit(after, "千克");
        assertThat(afterWeight.getQuantity())
                .isEqualByComparingTo(beforeWeight.getQuantity().add(new BigDecimal("14.75")));
        assertThat(afterWeight.getFrozenQuantity())
                .isEqualByComparingTo(beforeWeight.getFrozenQuantity().add(new BigDecimal("3")));
        assertThat(afterWeight.getAvailableQuantity())
                .isEqualByComparingTo(beforeWeight.getAvailableQuantity().add(new BigDecimal("11.75")));
        assertThat(unit(after, "件").getQuantity()).isEqualByComparingTo(beforePieces.getQuantity());
    }

    @Test
    void emptyInventoryStillCountsProductsAndReturnsZeroTotals() {
        Long products = service.inventorySummary().getProductCount();
        jdbc.update("UPDATE wms_inventory SET is_deleted = 1 WHERE is_deleted = 0");

        sqlSession.clearCache();
        MasterViews.InventorySummary summary = service.inventorySummary();
        assertThat(summary.getProductCount()).isEqualTo(products);
        assertThat(summary.getStockedProductCount()).isZero();
        assertThat(summary.getInventoryValue()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(summary.getQuantities()).isEmpty();

        jdbc.update("UPDATE wms_product SET is_deleted = 1 WHERE is_deleted = 0");
        sqlSession.clearCache();
        assertThat(service.inventorySummary().getProductCount()).isZero();
    }

    private long product(String unit, String price, boolean deleted) {
        jdbc.update("""
                INSERT INTO wms_product (sku_code, name, unit, reference_price, is_deleted)
                VALUES (?, '统计测试商品', ?, ?, ?)
                """, "SUMMARY-" + UUID.randomUUID(), unit, new BigDecimal(price), deleted ? 1 : 0);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void inventory(long productId, long warehouseId, long locationId, String batch,
            String quantity, String frozen, boolean deleted) {
        jdbc.update("""
                INSERT INTO wms_inventory
                    (warehouse_id, location_id, product_id, batch_no, quantity, frozen_quantity, is_deleted)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, warehouseId, locationId, productId, batch, new BigDecimal(quantity),
                new BigDecimal(frozen), deleted ? 1 : 0);
    }

    private static MasterViews.InventoryUnitTotals unit(MasterViews.InventorySummary summary, String unit) {
        return summary.getQuantities().stream().filter(row -> unit.equals(row.getUnit())).findFirst()
                .orElseGet(() -> {
                    var empty = new MasterViews.InventoryUnitTotals();
                    empty.setUnit(unit);
                    empty.setQuantity(BigDecimal.ZERO);
                    empty.setFrozenQuantity(BigDecimal.ZERO);
                    empty.setAvailableQuantity(BigDecimal.ZERO);
                    return empty;
                });
    }
}
