package com.soa.reporting;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface ProductReportRepository extends JpaRepository<ProductReport, Integer> {
    List<ProductReport> findByOrderReportId(Integer orderReportId);

    @Query("select p.orderReportId from ProductReport p where p.id = :id")
    Optional<Integer> findParentId(Integer id);

    @Query("""
            select p from ProductReport p, OrderReport o
            where p.orderReportId = o.id and o.historicalPrices = true
            order by p.id
            """)
    List<ProductReport> findVerifiedSnapshots();
    void deleteByOrderReportId(Integer orderReportId);
}
