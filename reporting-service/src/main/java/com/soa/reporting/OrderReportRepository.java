package com.soa.reporting;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import java.util.Optional;

public interface OrderReportRepository extends JpaRepository<OrderReport, Integer> {
    Optional<OrderReport> findByOrderId(Integer orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OrderReport r where r.id = :id")
    Optional<OrderReport> lockById(Integer id);
}
