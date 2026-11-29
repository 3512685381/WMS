package com.yinhui.springboot.wms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yinhui.springboot.common.exception.ApiException;
import com.yinhui.springboot.wms.dto.OrderRequests;
import com.yinhui.springboot.wms.dto.OrderStatus;
import com.yinhui.springboot.wms.dto.OrderViews;
import com.yinhui.springboot.wms.service.AdjustOrderService;
import com.yinhui.springboot.wms.service.StocktakeOrderService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ManualAdjustTest {

    @Autowired
    private AdjustOrderService adjustService;
    @Autowired
    private StocktakeOrderService stocktakeService;

    @Test
    void manualAdjustSupportsDraftEditSubmitAndDelete() {
        OrderViews.CreatedOrder created = adjustService.create(adjust("1.000", "初稿"), 2L);
        adjustService.update(created.id(), adjust("2.000", "修改后的数量"), 2L);

        assertThat(adjustService.detail(created.id()).items().getFirst().getAdjustQty())
                .isEqualByComparingTo("2.000");
        adjustService.submit(created.id(), 2L);
        assertThat(adjustService.detail(created.id()).order().getStatus())
                .isEqualTo(OrderStatus.SUBMITTED.code());

        OrderViews.CreatedOrder removable = adjustService.create(adjust("1.000", "待删除"), 2L);
        adjustService.delete(removable.id());
        assertThatThrownBy(() -> adjustService.detail(removable.id()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("调整单不存在");
    }

    @Test
    void stocktakeGeneratedAdjustStaysReadOnlyAfterRejection() {
        OrderViews.CreatedOrder stocktake = stocktakeService.create(
                new OrderRequests.Stocktake(1L, 12L, "生成调整单保护测试"), 2L);
        OrderViews.StocktakeDetail detail = stocktakeService.detail(stocktake.id());
        List<OrderRequests.StocktakeCountItem> counts = detail.items().stream()
                .map(item -> new OrderRequests.StocktakeCountItem(item.getId(),
                        item.getBookQty().add(item.getId().equals(detail.items().getFirst().getId())
                                ? BigDecimal.ONE : BigDecimal.ZERO)))
                .toList();
        stocktakeService.count(stocktake.id(), new OrderRequests.StocktakeCount(counts));
        long adjustId = stocktakeService.complete(stocktake.id(), 1L);
        adjustService.reject(adjustId, "请重新盘点", 1L);

        assertThatThrownBy(() -> adjustService.update(adjustId, adjust("1.000", "越权修改"), 1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("盘点生成的调整单不能修改");
        assertThatThrownBy(() -> adjustService.delete(adjustId))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("盘点生成的调整单不能删除");
        assertThatThrownBy(() -> adjustService.submit(adjustId, 1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("盘点生成的调整单");
    }

    private static OrderRequests.Adjust adjust(String quantity, String reason) {
        return new OrderRequests.Adjust(1L, null, reason,
                List.of(new OrderRequests.AdjustItem(1L, 102L, "B001", "GAIN",
                        new BigDecimal(quantity), reason)));
    }
}
