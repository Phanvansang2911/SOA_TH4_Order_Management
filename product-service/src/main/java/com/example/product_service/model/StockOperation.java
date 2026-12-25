package com.example.product_service.model;

import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "stock_operations")
public class StockOperation {
    @Id
    @Column(length = 36)
    public String id;

    @Column(nullable = false, length = 12)
    public String state;

    @ElementCollection
    @CollectionTable(name = "stock_operation_lines", joinColumns = @JoinColumn(name = "operation_id"))
    public List<StockLine> lines = new ArrayList<>();
}
