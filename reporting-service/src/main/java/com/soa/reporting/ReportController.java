package com.soa.reporting;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/reports")
public class ReportController {
    private final ReportService service;

    public ReportController(ReportService service) {
        this.service = service;
    }

    @GetMapping("/orders")
    public List<ReportService.OrderView> orders() {
        return service.listOrders();
    }

    @GetMapping("/orders/{id}")
    public ReportService.OrderView order(@PathVariable Integer id) {
        return service.getOrder(id);
    }

    @PostMapping("/orders")
    @Operation(summary = "Ghi báo cáo đơn và các sản phẩm", description = "Báo cáo dùng giá vốn danh mục cho đơn TH5 được đánh dấu historicalPrices=false.")
    @ApiResponse(responseCode = "201", description = "Đã tạo báo cáo")
    @ApiResponse(responseCode = "200", description = "Trả lại báo cáo đã có")
    @ApiResponse(responseCode = "409", description = "Đơn chưa hoàn thành hoặc tổng tiền xung đột")
    @ApiResponse(responseCode = "422", description = "Thiếu giá vốn lịch sử và giá vốn danh mục")
    public ResponseEntity<ReportService.OrderView> createOrder(@RequestBody ReportService.CreateOrderInput input,
            @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        return response(service.createOrder(input.orderId(), bearer));
    }

    @DeleteMapping("/orders/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOrder(@PathVariable Integer id) {
        service.deleteOrder(id);
    }

    @GetMapping("/products")
    public List<ReportService.ProductView> products() {
        return service.listProducts();
    }

    @GetMapping("/products/{id}")
    public ReportService.ProductView product(@PathVariable Integer id) {
        return service.getProduct(id);
    }

    @GetMapping("/products/summary")
    @Operation(summary = "Tổng số lượng, doanh thu và giá vốn theo sản phẩm qua nhiều đơn hàng")
    public List<ReportService.ProductSummary> summary() {
        return service.summarizeProducts();
    }

    @PostMapping("/products")
    @Operation(summary = "Tạo hoặc lấy báo cáo sản phẩm của một đơn")
    @ApiResponse(responseCode = "200", description = "Trả dòng báo cáo đã có")
    @ApiResponse(responseCode = "201", description = "Đã tạo báo cáo đơn kèm các sản phẩm")
    @ApiResponse(responseCode = "404", description = "Sản phẩm không có trong đơn")
    @ApiResponse(responseCode = "409", description = "Đơn chưa hoàn thành")
    @ApiResponse(responseCode = "422", description = "Thiếu giá vốn lịch sử và giá vốn danh mục")
    public ResponseEntity<ReportService.ProductView> createProduct(@RequestBody ReportService.CreateProductInput input,
            @Parameter(hidden = true) @RequestHeader("Authorization") String bearer) {
        return response(service.createProduct(input.orderId(), input.productId(), bearer));
    }

    @DeleteMapping("/products/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProduct(@PathVariable Integer id) {
        service.deleteProduct(id);
    }

    private <T> ResponseEntity<T> response(ReportService.ReportResult<T> result) {
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.body());
    }
}
