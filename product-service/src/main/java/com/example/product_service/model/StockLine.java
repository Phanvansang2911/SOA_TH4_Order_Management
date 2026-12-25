package com.example.product_service.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;

@Embeddable
public record StockLine(Integer productId, @Column(name = "stock_delta") Integer change, String name,
                        @Column(precision = 10, scale = 2) BigDecimal price,
                        @Column(precision = 10, scale = 2) BigDecimal costPrice,
                        Integer quantity) {}
