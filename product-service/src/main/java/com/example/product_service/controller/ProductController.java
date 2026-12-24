package com.example.product_service.controller;

import com.example.product_service.model.Product;
import com.example.product_service.repository.ProductRepository;
import com.fasterxml.jackson.annotation.JsonAlias;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/products")
public class ProductController {
    private static final BigDecimal MAX_PRICE = new BigDecimal("99999999.99");
    private final ProductRepository repo;

    public ProductController(ProductRepository repo) {
        this.repo = repo;
    }

    public record ProductInput(String name, String description, BigDecimal price,
                               @JsonAlias({"cost_price", "cost"}) BigDecimal costPrice, Integer quantity) {}

    @GetMapping
    public List<Product> getAll() {
        return repo.findAvailable();
    }

    @GetMapping("/{id}")
    public Product getById(@PathVariable Integer id) {
        return repo.findById(id).filter(p -> !p.isArchived()).orElseThrow(this::missing);
    }

    @PostMapping
    public ResponseEntity<Product> create(@RequestBody ProductInput input) {
        Product product = new Product();
        updateFields(product, input, true);
        return ResponseEntity.status(HttpStatus.CREATED).body(repo.save(product));
    }

    @PutMapping("/{id}")
    @Transactional
    public Product update(@PathVariable Integer id, @RequestBody ProductInput input) {
        Product product = activeForUpdate(id);
        updateFields(product, input, false);
        repo.flush();
        return product;
    }

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Integer id) {
        activeForUpdate(id).archive();
    }

    private Product activeForUpdate(Integer id) {
        return repo.lockById(id).filter(p -> !p.isArchived()).orElseThrow(this::missing);
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy sản phẩm");
    }

    private void updateFields(Product product, ProductInput input, boolean create) {
        if (input.name() == null || input.name().isBlank() || input.name().trim().length() > 255
                || !validPrice(input.price()) || (input.costPrice() != null && !validPrice(input.costPrice()))
                || (input.quantity() != null && input.quantity() < 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tên, giá hoặc tồn kho sản phẩm không hợp lệ");
        }
        product.setName(input.name().trim());
        product.setDescription(input.description());
        product.setPrice(input.price());
        if (create || input.costPrice() != null) {
            product.setCostPrice(input.costPrice());
        }
        if (input.quantity() != null) {
            product.setQuantity(input.quantity());
        }
    }

    private boolean validPrice(BigDecimal price) {
        return price != null && price.signum() >= 0 && price.compareTo(MAX_PRICE) <= 0
                && price.stripTrailingZeros().scale() <= 2;
    }
}
