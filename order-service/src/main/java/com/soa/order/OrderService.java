package com.soa.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class OrderService {
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final BigDecimal MAX_TOTAL = new BigDecimal("9999999999999999.99");
    private static final Map<String, Set<String>> TRANSITIONS = Map.of(
            "pending", Set.of("paid", "cancelled"),
            "paid", Set.of("shipping", "cancelled"),
            "shipping", Set.of("completed"),
            "completed", Set.of(),
            "cancelled", Set.of());

    private final OrderRepository orders;
    private final ItemRepository items;
    private final ProductClient products;

    public OrderService(OrderRepository orders, ItemRepository items, ProductClient products) {
        this.orders = orders;
        this.items = items;
        this.products = products;
    }

    @JsonIgnoreProperties({"unit_price", "unitPrice", "unit_cost", "unitCost"})
    public record ItemInput(@JsonAlias("product_id") Integer productId, Integer quantity) {}
    public record CreateInput(@JsonAlias("customer_name") String customerName,
                              @JsonAlias("customer_email") String customerEmail, List<ItemInput> items) {}
    public record StatusInput(String status) {}
    public record AddItemInput(@JsonAlias("order_id") Integer orderId,
                               @JsonAlias("product_id") Integer productId, Integer quantity) {}
    public record ItemResponse(Integer id, Integer orderId, Integer productId, String productName,
                               Integer quantity, BigDecimal unitPrice, BigDecimal totalPrice,
                               BigDecimal unitCost, Integer stockAfter) {}
    public record OrderResponse(Integer id, String customerName, String customerEmail, BigDecimal totalAmount,
                                String status, LocalDateTime createdAt, LocalDateTime updatedAt, List<ItemResponse> items) {}
    public record StatusChange(OrderResponse order, boolean synchronizeReport) {}
    public record Checkout(OrderResponse order, boolean created) {}

    @Transactional(readOnly = true)
    public List<OrderResponse> all() {
        return orders.findAll().stream().map(this::response).toList();
    }

    @Transactional(readOnly = true)
    public OrderResponse find(Integer id) {
        return response(orders.findById(id).orElseThrow(this::missingOrder));
    }

    public Checkout create(CreateInput input, UUID key, String bearer) {
        Map<Integer, Integer> counts = validate(input);
        if (key != null) {
            var existing = orders.findByCheckoutKey(key.toString());
            if (existing.isPresent()) {
                return replay(existing.get(), input, counts);
            }
        }

        OrderEntity order = new OrderEntity();
        order.checkoutKey = key == null ? null : key.toString();
        order.checkoutItems = key == null ? null : new TreeMap<>(counts).toString();
        order.customerName = input.customerName().trim();
        order.customerEmail = input.customerEmail().trim();
        orders.saveAndFlush(order);

        Map<Integer, Integer> changes = new TreeMap<>();
        counts.forEach((id, quantity) -> changes.put(id, -quantity));
        var snapshots = products.adjust(changes, bearer, key == null);
        List<OrderItem> prepared = new ArrayList<>();
        counts.forEach((id, quantity) -> {
            OrderItem item = new OrderItem();
            item.orderId = order.id;
            apply(item, snapshots.get(id), quantity);
            prepared.add(item);
        });
        order.totalAmount = total(prepared);
        items.saveAll(prepared);
        orders.flush();
        return new Checkout(response(order), true);
    }

    @Transactional(readOnly = true)
    public Optional<Checkout> replay(CreateInput input, UUID key) {
        return orders.findByCheckoutKey(key.toString()).map(order -> replay(order, input, validate(input)));
    }

    private Checkout replay(OrderEntity order, CreateInput input, Map<Integer, Integer> counts) {
        if (!order.customerName.equals(input.customerName().trim()) || !order.customerEmail.equals(input.customerEmail().trim())
                || !order.checkoutItems.equals(new TreeMap<>(counts).toString())) {
            throw conflict("Idempotency-Key đã được dùng cho dữ liệu khác");
        }
        return new Checkout(response(order), false);
    }

    public StatusChange changeStatus(Integer id, StatusInput body, String bearer) {
        String next = body == null ? null : body.status();
        if (next == null || !TRANSITIONS.containsKey(next)) {
            throw bad("Trạng thái đơn hàng không hợp lệ");
        }
        OrderEntity order = lock(id);
        if (next.equals(order.status)) {
            return statusResult(response(order), Boolean.TRUE.equals(order.legacyCompletion));
        }
        boolean shortcut = order.checkoutKey == null && "pending".equals(order.status) && "completed".equals(next);
        if (!shortcut && !TRANSITIONS.getOrDefault(order.status, Set.of()).contains(next)) {
            throw conflict("Không thể chuyển từ " + order.status + " sang " + next);
        }

        if ("cancelled".equals(next)) {
            restore(order.id, bearer);
        } else if (shortcut) {
            reserveLegacyItems(id, bearer);
            order.legacyCompletion = true;
        } else {
            var lines = items.findByOrderId(id);
            if (lines.isEmpty() || lines.stream().anyMatch(line -> !reserved(line))) {
                throw conflict("Đơn phải có mặt hàng đã trừ kho. Hãy cập nhật chi tiết đơn cũ trước khi thanh toán.");
            }
        }
        order.status = next;
        return statusResult(responseAfterFlush(order), shortcut);
    }

    private StatusChange statusResult(OrderResponse order, boolean shortcut) {
        return new StatusChange(order, !shortcut && "completed".equals(order.status()) && !order.items().isEmpty()
                && order.items().stream().allMatch(line -> line.unitCost() != null));
    }

    private void reserveLegacyItems(Integer orderId, String bearer) {
        var remaining = items.findByOrderId(orderId).stream().filter(line -> !reserved(line)).toList();
        var changes = remaining.stream()
                .collect(Collectors.toMap(line -> line.productId, line -> -line.quantity, Math::addExact));
        var stock = products.adjust(changes, bearer, true);
        for (OrderItem item : remaining) {
            item.stockReserved = true;
            item.stockAfter = stock.get(item.productId).quantity();
        }
    }

    public void delete(Integer id, String bearer) {
        OrderEntity order = lock(id);
        // Keep keyed orders available to callers retrying a previous checkout.
        if (order.checkoutKey != null) {
            throw conflict("Đơn có mã chống tạo trùng có thể hủy và giữ lịch sử");
        }
        if ("pending".equals(order.status) || "paid".equals(order.status)) {
            restore(id, bearer);
        }
        items.deleteByOrderId(id);
        orders.delete(order);
    }

    @Transactional(readOnly = true)
    public List<ItemResponse> allItems() {
        return items.findAll().stream().map(this::itemResponse).toList();
    }

    @Transactional(readOnly = true)
    public ItemResponse findItem(Integer id) {
        return itemResponse(item(id));
    }

    public ItemResponse add(AddItemInput input, String bearer) {
        if (input == null || input.orderId() == null) {
            throw bad("orderId là bắt buộc");
        }
        validateItem(input.productId(), input.quantity());
        OrderEntity order = lock(input.orderId());
        pending(order);
        ensureDistinct(order, input.productId(), null);
        var snapshot = products.adjust(Map.of(input.productId(), -input.quantity()), bearer,
                order.checkoutKey == null).get(input.productId());
        OrderItem item = new OrderItem();
        item.orderId = order.id;
        apply(item, snapshot, input.quantity());
        items.save(item);
        recalculate(order);
        return itemResponse(item);
    }

    public ItemResponse updateItem(Integer id, ItemInput input, String bearer) {
        if (input == null) {
            throw bad("Thiếu mặt hàng");
        }
        validateItem(input.productId(), input.quantity());
        OrderEntity order = lock(itemOrderId(id));
        pending(order);
        OrderItem old = item(id);
        ensureDistinct(order, input.productId(), id);

        Map<Integer, Integer> changes = new TreeMap<>();
        if (reserved(old)) {
            changes.put(old.productId, old.quantity);
        }
        changes.merge(input.productId(), -input.quantity(), Integer::sum);
        changes.values().removeIf(quantity -> quantity == 0);
        var snapshots = products.adjust(changes, bearer, order.checkoutKey == null);
        if (reserved(old) && old.productId.equals(input.productId())) {
            old.quantity = input.quantity();
            old.totalPrice = lineTotal(old);
            if (snapshots.containsKey(old.productId)) {
                old.stockAfter = snapshots.get(old.productId).quantity();
            }
        } else {
            apply(old, snapshots.get(input.productId()), input.quantity());
        }
        recalculate(order);
        return itemResponse(old);
    }

    public void deleteItem(Integer id, String bearer) {
        OrderEntity order = lock(itemOrderId(id));
        pending(order);
        OrderItem item = item(id);
        if (reserved(item)) {
            products.adjust(Map.of(item.productId, item.quantity), bearer);
        }
        items.delete(item);
        recalculate(order);
    }

    private void restore(Integer orderId, String bearer) {
        var changes = items.findByOrderId(orderId).stream().filter(this::reserved)
                .collect(Collectors.toMap(i -> i.productId, i -> i.quantity, Math::addExact));
        products.adjust(changes, bearer);
    }

    private Map<Integer, Integer> validate(CreateInput input) {
        if (input == null || input.customerName() == null || input.customerName().isBlank()
                || input.customerName().trim().length() > 255 || input.customerEmail() == null
                || input.customerEmail().trim().length() > 255 || !EMAIL.matcher(input.customerEmail().trim()).matches()
                || input.items() == null || input.items().isEmpty()) {
            throw bad("Thông tin khách hàng và danh sách sản phẩm là bắt buộc");
        }
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        for (ItemInput item : input.items()) {
            if (item == null) {
                throw bad("Mặt hàng không hợp lệ");
            }
            validateItem(item.productId(), item.quantity());
            try {
                counts.merge(item.productId(), item.quantity(), Math::addExact);
            } catch (ArithmeticException failure) {
                throw bad("Số lượng quá lớn");
            }
        }
        return counts;
    }

    private void validateItem(Integer id, Integer quantity) {
        if (id == null || id <= 0 || quantity == null || quantity <= 0) {
            throw bad("productId và quantity phải lớn hơn 0");
        }
    }

    private void apply(OrderItem item, ProductClient.StockLine product, int quantity) {
        item.productId = product.productId();
        item.productName = product.name();
        item.quantity = quantity;
        item.unitPrice = product.price();
        item.unitCost = product.costPrice();
        item.stockAfter = product.quantity();
        item.stockReserved = true;
        item.totalPrice = lineTotal(item);
    }

    private BigDecimal lineTotal(OrderItem item) {
        BigDecimal amount = item.unitPrice.multiply(BigDecimal.valueOf(item.quantity));
        if (amount.compareTo(MAX_TOTAL) > 0 || item.unitCost != null
                && item.unitCost.multiply(BigDecimal.valueOf(item.quantity)).compareTo(MAX_TOTAL) > 0) {
            throw bad("Thành tiền hoặc giá vốn vượt giới hạn");
        }
        return amount;
    }

    private BigDecimal total(List<OrderItem> lines) {
        BigDecimal amount = lines.stream().map(item -> item.totalPrice).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cost = lines.stream().filter(item -> item.unitCost != null)
                .map(item -> item.unitCost.multiply(BigDecimal.valueOf(item.quantity)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.compareTo(MAX_TOTAL) > 0 || cost.compareTo(MAX_TOTAL) > 0) {
            throw bad("Tổng tiền hoặc giá vốn vượt giới hạn");
        }
        return amount;
    }

    private void recalculate(OrderEntity order) {
        items.flush();
        order.totalAmount = total(items.findByOrderId(order.id));
        orders.flush();
    }

    private boolean reserved(OrderItem item) {
        return Boolean.TRUE.equals(item.stockReserved);
    }

    private void ensureDistinct(OrderEntity order, Integer productId, Integer itemId) {
        if (order.checkoutKey != null && items.findByOrderId(order.id).stream().anyMatch(item ->
                item.productId.equals(productId) && !item.id.equals(itemId))) {
            throw conflict("Sản phẩm đã có trong đơn. Hãy sửa số lượng của dòng hiện tại.");
        }
    }

    private OrderEntity lock(Integer id) {
        return orders.lockById(id).orElseThrow(this::missingOrder);
    }

    private OrderItem item(Integer id) {
        return items.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy mặt hàng"));
    }

    private Integer itemOrderId(Integer id) {
        return items.findParentId(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy mặt hàng"));
    }

    private void pending(OrderEntity order) {
        if (!"pending".equals(order.status)) {
            throw conflict("Chỉ sửa được đơn hàng đang chờ thanh toán");
        }
    }

    private ItemResponse itemResponse(OrderItem item) {
        return new ItemResponse(item.id, item.orderId, item.productId, item.productName, item.quantity,
                item.unitPrice, item.totalPrice, item.unitCost, item.stockAfter);
    }

    private OrderResponse response(OrderEntity order) {
        return new OrderResponse(order.id, order.customerName, order.customerEmail, order.totalAmount,
                order.status, order.createdAt, order.updatedAt,
                items.findByOrderId(order.id).stream().map(this::itemResponse).toList());
    }

    private OrderResponse responseAfterFlush(OrderEntity order) {
        orders.flush();
        return response(order);
    }

    private ApiException missingOrder() {
        return new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng");
    }

    private ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    private ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, message);
    }
}
