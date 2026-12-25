package com.example.product_service;

import com.example.product_service.model.Product;
import com.example.product_service.repository.ProductRepository;
import com.example.product_service.service.StockService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:stock;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.jpa.hibernate.ddl-auto=create-drop"})
class ProductServiceApplicationTests {
    @Autowired StockService stock;
    @Autowired ProductRepository products;

    @Test
    void contextLoads() {}

    @Test
    void replayAndUndoChangeStockOnlyOnce() {
        int id = create(100);
        UUID key = UUID.randomUUID();
        var applied = stock.apply(key, Map.of(id, -3));
        assertThat(stock.apply(key, Map.of(id, -3))).isEqualTo(applied);
        assertThat(quantity(id)).isEqualTo(97);
        assertThat(applied.get(0).costPrice()).isEqualByComparingTo("100000");
        stock.undo(key);
        stock.undo(key);
        assertThat(quantity(id)).isEqualTo(100);
    }

    @Test
    void rejectedLineRollsBackEntireBatch() {
        int first = create(10);
        int second = create(1);
        assertThatThrownBy(() -> stock.apply(UUID.randomUUID(), Map.of(first, -2, second, -2)))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThat(quantity(first)).isEqualTo(10);
        assertThat(quantity(second)).isEqualTo(1);
    }

    @Test
    void concurrentRequestsCannotOversell() throws Exception {
        int id = create(3);
        Callable<Integer> reserve = () -> {
            try {
                stock.apply(UUID.randomUUID(), Map.of(id, -2));
                return 200;
            } catch (ResponseStatusException failure) {
                return failure.getStatusCode().value();
            }
        };
        var executor = Executors.newFixedThreadPool(2);
        try {
            var results = executor.invokeAll(List.of(reserve, reserve));
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 409);
            assertThat(quantity(id)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rollbackBeforeDelayedApplyPreventsLaterDeduction() {
        int id = create(4);
        UUID key = UUID.randomUUID();
        stock.undo(key);
        assertThatThrownBy(() -> stock.apply(key, Map.of(id, -2))).isInstanceOf(ResponseStatusException.class);
        assertThat(quantity(id)).isEqualTo(4);
    }

    private int quantity(int id) {
        return products.findById(id).orElseThrow().getQuantity();
    }

    private int create(int quantity) {
        Product product = new Product();
        product.setName("Sản phẩm kiểm thử");
        product.setQuantity(quantity);
        product.setPrice(new BigDecimal("150000"));
        product.setCostPrice(new BigDecimal("100000"));
        return products.save(product).getId();
    }
}
