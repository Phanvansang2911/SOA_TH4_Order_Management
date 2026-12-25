package com.soa.reporting;

import com.fasterxml.jackson.annotation.JsonAlias;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;

@Service
public class ReportService {
    private final OrderReportRepository orders;
    private final ProductReportRepository products;
    private final UpstreamClient upstream;
    private final TransactionTemplate transactions;

    public ReportService(OrderReportRepository orders, ProductReportRepository products,
                         UpstreamClient upstream, PlatformTransactionManager manager) {
        this.orders = orders;
        this.products = products;
        this.upstream = upstream;
        this.transactions = new TransactionTemplate(manager);
    }

    public record CreateOrderInput(@JsonAlias("order_id") Integer orderId) {}
    public record CreateProductInput(@JsonAlias("order_id") Integer orderId,
                                     @JsonAlias("product_id") Integer productId) {}
    public record OrderView(Integer id, Integer orderId, BigDecimal totalRevenue, BigDecimal totalCost,
                            BigDecimal totalProfit, boolean historicalPrices, List<ProductView> products) {}
    public record ProductView(Integer id, Integer orderReportId, Integer productId, Integer totalSold,
                              BigDecimal revenue, BigDecimal cost, BigDecimal profit,
                              Integer stockQuantity, String productName, boolean historicalPrices) {}
    public record ProductSummary(Integer productId, String productName, long totalSold, BigDecimal revenue,
                                 BigDecimal cost, BigDecimal profit) {}
    private record PreparedReport(List<ProductReport> lines, boolean historicalPrices) {}
    public record ReportResult<T>(T body, boolean created) {}

    @Transactional(readOnly = true)
    public List<OrderView> listOrders() {
        return orders.findAll().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public OrderView getOrder(Integer id) {
        return view(order(id));
    }

    @Transactional(readOnly = true)
    public List<ProductView> listProducts() {
        var historicalOrders = orders.findAll().stream().filter(order -> Boolean.TRUE.equals(order.historicalPrices))
                .map(order -> order.id).collect(java.util.stream.Collectors.toSet());
        return products.findAll().stream().map(line -> view(line, historicalOrders.contains(line.orderReportId))).toList();
    }

    @Transactional(readOnly = true)
    public ProductView getProduct(Integer id) {
        ProductReport line = product(id);
        return view(line, Boolean.TRUE.equals(order(line.orderReportId).historicalPrices));
    }

    @Transactional(readOnly = true)
    public List<ProductSummary> summarizeProducts() {
        Map<Integer, ProductSummary> totals = new HashMap<>();
        products.findVerifiedSnapshots().forEach(product -> totals.merge(product.productId,
                new ProductSummary(product.productId, product.productName, product.totalSold,
                        product.revenue, product.cost, product.profit),
                (previous, current) -> new ProductSummary(current.productId(),
                        current.productName() == null ? previous.productName() : current.productName(),
                        previous.totalSold() + current.totalSold(), previous.revenue().add(current.revenue()),
                        previous.cost().add(current.cost()), previous.profit().add(current.profit()))));
        return totals.values().stream().sorted(Comparator.comparingLong(ProductSummary::totalSold).reversed()
                .thenComparing(ProductSummary::productId)).toList();
    }

    public ReportResult<OrderView> createOrder(Integer orderId, String bearer) {
        return create(orderId, null, bearer);
    }

    public ReportResult<ProductView> createProduct(Integer orderId, Integer productId, String bearer) {
        if (productId == null || productId <= 0) {
            throw bad("productId là bắt buộc");
        }
        ReportResult<OrderView> report = create(orderId, productId, bearer);
        return new ReportResult<>(findProduct(report.body(), productId), report.created());
    }

    private ReportResult<OrderView> create(Integer orderId, Integer productId, String bearer) {
        if (orderId == null || orderId <= 0) {
            throw bad("orderId là bắt buộc");
        }
        Optional<OrderView> previous = existing(orderId);
        if (previous.isPresent()) {
            return new ReportResult<>(previous.get(), false);
        }

        UpstreamClient.Order source = upstream.order(orderId, bearer);
        PreparedReport prepared = prepare(source, bearer);
        List<ProductReport> lines = prepared.lines();
        if (productId != null && lines.stream().noneMatch(line -> line.productId.equals(productId))) {
            throw missingProduct();
        }
        BigDecimal revenue = lines.stream().map(line -> line.revenue).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cost = lines.stream().map(line -> line.cost).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (source.totalAmount() == null || source.totalAmount().compareTo(revenue) != 0) {
            throw new ApiException(HttpStatus.CONFLICT, "Doanh thu mặt hàng không khớp tổng đơn hàng");
        }

        try {
            return transactions.execute(status -> {
                OrderReport report = new OrderReport();
                report.orderId = orderId;
                report.historicalPrices = prepared.historicalPrices();
                report.totalRevenue = revenue;
                report.totalCost = cost;
                report.totalProfit = revenue.subtract(cost);
                orders.saveAndFlush(report);
                lines.forEach(line -> line.orderReportId = report.id);
                products.saveAllAndFlush(lines);
                return new ReportResult<>(view(report), true);
            });
        } catch (DataIntegrityViolationException failure) {
            // The unique order key arbitrates concurrent requests. Read after the failed transaction rolls back.
            return new ReportResult<>(existing(orderId).orElseThrow(() -> failure), false);
        }
    }

    private PreparedReport prepare(UpstreamClient.Order order, String bearer) {
        if (!"completed".equals(order.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "Chỉ báo cáo đơn hàng completed");
        }
        if (order.items() == null || order.items().isEmpty()) {
            throw bad("Đơn hàng không có sản phẩm");
        }
        Map<Integer, ProductReport> result = new LinkedHashMap<>();
        Map<Integer, UpstreamClient.Product> catalog = new HashMap<>();
        for (UpstreamClient.Item item : order.items()) {
            if (item == null || item.productId() == null || item.quantity() == null || item.quantity() <= 0
                    || item.unitPrice() == null || item.unitPrice().signum() < 0) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Chi tiết đơn hàng không hợp lệ");
            }
            BigDecimal unitCost = item.unitCost();
            Integer stockQuantity = item.stockAfter();
            if (unitCost == null) {
                var product = catalog.computeIfAbsent(item.productId(), id -> upstream.product(id, bearer));
                unitCost = product == null ? null : product.costPrice();
                stockQuantity = product == null ? null : product.quantity();
            }
            if (unitCost == null || unitCost.signum() < 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Đơn #" + order.id() + " thiếu giá vốn của sản phẩm " + item.productId());
            }
            ProductReport line = result.computeIfAbsent(item.productId(), id -> {
                ProductReport product = new ProductReport();
                product.productId = id;
                product.productName = item.productName();
                product.totalSold = 0;
                product.revenue = BigDecimal.ZERO;
                product.cost = BigDecimal.ZERO;
                return product;
            });
            BigDecimal quantity = BigDecimal.valueOf(item.quantity());
            line.totalSold = Math.addExact(line.totalSold, item.quantity());
            line.revenue = line.revenue.add(item.unitPrice().multiply(quantity));
            line.cost = line.cost.add(unitCost.multiply(quantity));
            line.profit = line.revenue.subtract(line.cost);
            line.stockQuantity = stockQuantity;
        }
        return new PreparedReport(List.copyOf(result.values()), catalog.isEmpty());
    }

    @Transactional
    public void deleteOrder(Integer id) {
        orders.lockById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy báo cáo đơn hàng"));
        products.deleteByOrderReportId(id);
        orders.deleteById(id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteProduct(Integer id) {
        Integer orderReportId = products.findParentId(id).orElseThrow(this::missingProduct);
        OrderReport report = orders.lockById(orderReportId).orElseThrow(this::missingProduct);
        // Recheck the line and the remaining rows after the preceding deletion has committed.
        ProductReport item = product(id);
        products.delete(item);
        if (products.findByOrderReportId(report.id).isEmpty()) {
            orders.delete(report);
        } else {
            report.totalRevenue = report.totalRevenue.subtract(item.revenue);
            report.totalCost = report.totalCost.subtract(item.cost);
            report.totalProfit = report.totalRevenue.subtract(report.totalCost);
        }
    }

    private Optional<OrderView> existing(Integer orderId) {
        return transactions.execute(status -> orders.findByOrderId(orderId).map(this::view));
    }

    private ProductView findProduct(OrderView report, Integer productId) {
        return report.products().stream().filter(product -> productId.equals(product.productId()))
                .findFirst().orElseThrow(this::missingProduct);
    }

    private OrderReport order(Integer id) {
        return orders.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy báo cáo đơn hàng"));
    }

    private ProductReport product(Integer id) {
        return products.findById(id).orElseThrow(this::missingProduct);
    }

    private OrderView view(OrderReport order) {
        boolean historicalPrices = Boolean.TRUE.equals(order.historicalPrices);
        return new OrderView(order.id, order.orderId, order.totalRevenue, order.totalCost, order.totalProfit,
                historicalPrices, products.findByOrderReportId(order.id).stream()
                        .map(line -> view(line, historicalPrices)).toList());
    }

    private ProductView view(ProductReport product, boolean historicalPrices) {
        return new ProductView(product.id, product.orderReportId, product.productId, product.totalSold,
                product.revenue, product.cost, product.profit, product.stockQuantity, product.productName, historicalPrices);
    }

    private ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    private ApiException missingProduct() {
        return new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy sản phẩm trong báo cáo");
    }
}
