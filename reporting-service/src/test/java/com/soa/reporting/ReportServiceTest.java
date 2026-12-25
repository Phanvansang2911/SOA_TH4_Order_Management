package com.soa.reporting;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:reports;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.jpa.hibernate.ddl-auto=create-drop"})
class ReportServiceTest {
    private static final String BEARER = "Bearer " + UUID.randomUUID();
    @Autowired ReportService reports;
    @Autowired OrderReportRepository orders;
    @Autowired ProductReportRepository products;
    @MockitoBean UpstreamClient upstream;

    @Test
    void usesHistoricalCostsAndAggregatesProductAcrossOrders() {
        when(upstream.order(101, BEARER)).thenReturn(order(101, "completed", "100000"));
        when(upstream.order(102, BEARER)).thenReturn(order(102, "completed", "120000"));
        var first = reports.createOrder(101, BEARER);
        assertThat(first.body().totalProfit()).isEqualByComparingTo("100000");
        assertThat(reports.createOrder(101, BEARER).created()).isFalse();
        assertThat(reports.createProduct(101, 1, BEARER).body().id())
                .isEqualTo(first.body().products().get(0).id());
        reports.createOrder(102, BEARER);
        var summary = reports.summarizeProducts().get(0);
        assertThat(summary.totalSold()).isEqualTo(4);
        assertThat(summary.revenue()).isEqualByComparingTo("600000");
        assertThat(summary.cost()).isEqualByComparingTo("440000");
    }

    @Test
    void rejectsCancelledOrdersAndLegacyOrdersWithoutCosts() {
        when(upstream.order(201, BEARER)).thenReturn(order(201, "cancelled", "100000"));
        when(upstream.order(202, BEARER)).thenReturn(order(202, "completed", null));
        assertThatThrownBy(() -> reports.createOrder(201, BEARER)).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.status.value()).isEqualTo(409));
        assertThatThrownBy(() -> reports.createOrder(202, BEARER)).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.status.value()).isEqualTo(422));
        assertThat(reports.listOrders()).noneMatch(report -> report.orderId() == 201 || report.orderId() == 202);
    }

    @Test
    void legacyReportsRemainReadableButDoNotChangeVerifiedSalesTotals() {
        var legacy = new OrderReport();
        legacy.orderId = 301;
        legacy.totalRevenue = new BigDecimal("300000");
        legacy.totalCost = new BigDecimal("200000");
        legacy.totalProfit = new BigDecimal("100000");
        orders.saveAndFlush(legacy);
        var line = new ProductReport();
        line.orderReportId = legacy.id;
        line.productId = 999;
        line.totalSold = 2;
        line.revenue = legacy.totalRevenue;
        line.cost = legacy.totalCost;
        line.profit = legacy.totalProfit;
        products.saveAndFlush(line);

        assertThat(reports.getOrder(legacy.id).historicalPrices()).isFalse();
        assertThat(reports.summarizeProducts()).noneMatch(row -> row.productId() == 999);
        assertThat(reports.createOrder(301, BEARER).body().id()).isEqualTo(legacy.id);
        assertThat(reports.createProduct(301, 999, BEARER).body().id()).isEqualTo(line.id);
        assertThat(reports.getProduct(line.id).historicalPrices()).isFalse();
        verifyNoInteractions(upstream);
    }

    @Test
    void concurrentLineDeletionsRemoveTheEmptyOrderReport() throws Exception {
        var first = new UpstreamClient.Item(4011, "Bàn phím", 1,
                new BigDecimal("150000"), new BigDecimal("100000"), 9);
        var second = new UpstreamClient.Item(4012, "Chuột", 1,
                new BigDecimal("200000"), new BigDecimal("120000"), 9);
        when(upstream.order(401, BEARER)).thenReturn(new UpstreamClient.Order(
                401, new BigDecimal("350000"), "completed", List.of(first, second)));
        var report = reports.createOrder(401, BEARER).body();
        var executor = Executors.newFixedThreadPool(2);
        try {
            var left = executor.submit(() -> reports.deleteProduct(report.products().get(0).id()));
            var right = executor.submit(() -> reports.deleteProduct(report.products().get(1).id()));
            left.get(10, TimeUnit.SECONDS);
            right.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertThat(products.findByOrderReportId(report.id())).isEmpty();
        assertThat(orders.findById(report.id())).isEmpty();
    }

    private UpstreamClient.Order order(int id, String status, String cost) {
        var line = new UpstreamClient.Item(1, "Kiểm thử", 2, new BigDecimal("150000"),
                cost == null ? null : new BigDecimal(cost), 98);
        return new UpstreamClient.Order(id, new BigDecimal("300000"), status, List.of(line));
    }
}
