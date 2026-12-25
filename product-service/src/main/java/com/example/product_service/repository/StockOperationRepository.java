package com.example.product_service.repository;

import com.example.product_service.model.StockOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StockOperationRepository extends JpaRepository<StockOperation, String> {
    // The primary key serializes apply and undo, even when the first request arrives late.
    @Modifying
    @Query(value = """
            INSERT INTO stock_operations (id, state) VALUES (:id, 'NEW')
            ON DUPLICATE KEY UPDATE state = stock_operations.state
            """, nativeQuery = true)
    void acquire(String id);
}
