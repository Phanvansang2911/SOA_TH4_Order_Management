package com.soa.order;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
public class OrderController {
    private final OrderService service;
    private final ReportingClient reporting;

    public OrderController(OrderService service, ReportingClient reporting) {
        this.service = service;
        this.reporting = reporting;
    }

    @GetMapping("/orders")
    public List<OrderService.OrderResponse> list() {
        return service.all();
    }

    @GetMapping("/orders/{id}")
    public OrderService.OrderResponse find(@PathVariable Integer id) {
        return service.find(id);
    }

    @PostMapping("/orders")
    @Operation(summary = "Tạo đơn, lưu chi tiết và trừ kho", description = "Dùng Idempotency-Key (UUID) để gửi lại an toàn.")
    @ApiResponse(responseCode = "201", description = "Đã tạo đơn")
    @ApiResponse(responseCode = "200", description = "Trả lại đơn đã tạo với cùng khóa")
    @ApiResponse(responseCode = "400", description = "Dữ liệu khách hàng hoặc sản phẩm không hợp lệ")
    @ApiResponse(responseCode = "409", description = "Thiếu tồn kho hoặc khóa đã dùng với dữ liệu khác")
    @ApiResponse(responseCode = "422", description = "Sản phẩm chưa có giá vốn")
    public ResponseEntity<OrderService.OrderResponse> create(@RequestBody OrderService.CreateInput body,
            @RequestHeader(value = "Idempotency-Key", required = false) UUID key,
            @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        OrderService.Checkout checkout;
        try {
            checkout = service.create(body, key, bearer);
        } catch (DataIntegrityViolationException failure) {
            if (key == null) {
                throw failure;
            }
            checkout = service.replay(body, key).orElseThrow(() -> failure);
        }
        return ResponseEntity.status(checkout.created() ? HttpStatus.CREATED : HttpStatus.OK).body(checkout.order());
    }

    @PutMapping("/orders/{id}")
    @Operation(summary = "Thanh toán, vận chuyển, hoàn thành hoặc hủy đơn",
            description = "Gửi lại completed để đồng bộ báo cáo nếu Reporting Service tạm thời gặp lỗi.")
    @ApiResponse(responseCode = "409", description = "Chuyển trạng thái không hợp lệ")
    @ApiResponse(responseCode = "422", description = "Thiếu dữ liệu giá vốn để tạo báo cáo")
    public OrderService.OrderResponse status(@PathVariable Integer id, @RequestBody OrderService.StatusInput body,
            @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        OrderService.StatusChange change = service.changeStatus(id, body, bearer);
        if (change.synchronizeReport()) {
            // The report reads this order over REST, so the status must already be committed.
            reporting.sync(id, bearer);
        }
        return change.order();
    }

    @DeleteMapping("/orders/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Integer id, @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        service.delete(id, bearer);
    }

    @GetMapping("/order_items")
    public List<OrderService.ItemResponse> items() {
        return service.allItems();
    }

    @GetMapping("/order_items/{id}")
    public OrderService.ItemResponse item(@PathVariable Integer id) {
        return service.findItem(id);
    }

    @PostMapping("/order_items")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderService.ItemResponse add(@RequestBody OrderService.AddItemInput body,
            @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        return service.add(body, bearer);
    }

    @PutMapping("/order_items/{id}")
    public OrderService.ItemResponse update(@PathVariable Integer id, @RequestBody OrderService.ItemInput body,
            @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        return service.updateItem(id, body, bearer);
    }

    @DeleteMapping("/order_items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteItem(@PathVariable Integer id, @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        service.deleteItem(id, bearer);
    }
}
