package com.soa.order;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:orders;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.jpa.hibernate.ddl-auto=create-drop"})
class OrderServiceTest {
    private static final String BEARER = "Bearer " + UUID.randomUUID();
    @Autowired OrderService orders;
    @MockitoBean ProductClient products;

    @Test
    void duplicateLinesMergeAndCheckoutKeyReplaysOriginalOrder() {
        var input = input(new OrderService.ItemInput(1, 2), new OrderService.ItemInput(1, 1));
        var key = UUID.randomUUID();
        when(products.adjust(Map.of(1, -3), BEARER, false)).thenReturn(Map.of(1, line(1, -3, 97)));
        var created = orders.create(input, key, BEARER);
        var repeated = orders.create(input, key, BEARER);
        assertThat(created.created()).isTrue();
        assertThat(repeated.created()).isFalse();
        assertThat(repeated.order().id()).isEqualTo(created.order().id());
        assertThat(created.order().items()).hasSize(1);
        assertThat(created.order().items().get(0).unitCost()).isEqualByComparingTo("100000");
        assertThat(created.order().totalAmount()).isEqualByComparingTo("450000");
        verify(products, times(1)).adjust(Map.of(1, -3), BEARER, false);
    }

    @Test
    void cancellationReleasesExactlyOnceAndCannotBeCompleted() {
        when(products.adjust(Map.of(1, -2), BEARER, true)).thenReturn(Map.of(1, line(1, -2, 98)));
        var order = orders.create(input(new OrderService.ItemInput(1, 2)), null, BEARER).order();
        var status = new OrderService.StatusInput("cancelled");
        assertThat(orders.changeStatus(order.id(), status, BEARER).order().status()).isEqualTo("cancelled");
        orders.changeStatus(order.id(), status, BEARER);
        verify(products, times(1)).adjust(Map.of(1, 2), BEARER);
        assertThatThrownBy(() -> orders.changeStatus(order.id(), new OrderService.StatusInput("completed"), BEARER))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status.value()).isEqualTo(409));
    }

    @Test
    void invalidQuantitiesFailBeforeWritingToStock() {
        assertThatThrownBy(() -> orders.create(input(new OrderService.ItemInput(1, 0)), null, BEARER))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status.value()).isEqualTo(400));
        verifyNoInteractions(products);
    }

    private ProductClient.StockLine line(int id, int change, int stock) {
        return new ProductClient.StockLine(id, change, "Kiểm thử", new BigDecimal("150000"),
                new BigDecimal("100000"), stock);
    }

    private OrderService.CreateInput input(OrderService.ItemInput... items) {
        return new OrderService.CreateInput("Nguyen Van A", "customer@example.com", List.of(items));
    }
}
