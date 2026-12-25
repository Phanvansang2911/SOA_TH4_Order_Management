package com.example.product_service.service;

import com.example.product_service.model.Product;
import com.example.product_service.model.StockLine;
import com.example.product_service.model.StockOperation;
import com.example.product_service.repository.ProductRepository;
import com.example.product_service.repository.StockOperationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class StockService {
    private final ProductRepository products;
    private final StockOperationRepository operations;

    public StockService(ProductRepository products, StockOperationRepository operations) {
        this.products = products;
        this.operations = operations;
    }

    @Transactional
    public List<StockLine> apply(UUID key, Map<Integer, Integer> changes) {
        return apply(key, changes, false);
    }

    @Transactional
    public List<StockLine> apply(UUID key, Map<Integer, Integer> changes, boolean allowMissingCost) {
        if (changes == null || changes.isEmpty() || changes.entrySet().stream().anyMatch(e ->
                e.getKey() == null || e.getKey() <= 0 || e.getValue() == null
                        || e.getValue() == 0 || e.getValue() == Integer.MIN_VALUE)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thay đổi tồn kho không hợp lệ");
        }

        StockOperation operation = acquire(key);
        if ("REVERSED".equals(operation.state)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Thao tác tồn kho đã được hoàn tác");
        }
        if ("APPLIED".equals(operation.state)) {
            var original = operation.lines.stream().collect(Collectors.toMap(StockLine::productId, StockLine::change));
            if (!original.equals(changes)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Mã thao tác đã được dùng với số lượng khác");
            }
            if (!allowMissingCost) {
                operation.lines.stream().filter(line -> line.change() < 0)
                        .forEach(line -> requireCost(line.productId(), line.costPrice()));
            }
            return List.copyOf(operation.lines);
        }

        new TreeMap<>(changes).forEach((id, change) -> {
            Product product = adjust(id, change, false);
            if (change < 0 && !allowMissingCost) {
                requireCost(id, product.getCostPrice());
            }
            operation.lines.add(new StockLine(id, change, product.getName(),
                    product.getPrice(), product.getCostPrice(), product.getQuantity()));
        });
        operation.state = "APPLIED";
        return List.copyOf(operation.lines);
    }

    @Transactional
    public void undo(UUID key) {
        StockOperation operation = acquire(key);
        if ("APPLIED".equals(operation.state)) {
            Map<Integer, Integer> changes = new TreeMap<>();
            operation.lines.forEach(line -> changes.put(line.productId(), -line.change()));
            changes.forEach((id, change) -> adjust(id, change, true));
        }
        operation.state = "REVERSED";
    }

    private StockOperation acquire(UUID key) {
        String id = key.toString();
        operations.acquire(id);
        return operations.findById(id).orElseThrow();
    }

    private void requireCost(int id, java.math.BigDecimal cost) {
        if (cost == null || cost.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Sản phẩm " + id + " chưa có giá vốn hợp lệ");
        }
    }

    private Product adjust(int id, int change, boolean undo) {
        Product product = products.lockById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy sản phẩm " + id));
        if (change < 0 && !undo) {
            if (product.isArchived()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy sản phẩm " + id);
            }
        }
        long updated = (long) (product.getQuantity() == null ? 0 : product.getQuantity()) + change;
        if (updated < 0 || updated > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tồn kho không hợp lệ cho sản phẩm " + id);
        }
        product.setQuantity((int) updated);
        return product;
    }
}
