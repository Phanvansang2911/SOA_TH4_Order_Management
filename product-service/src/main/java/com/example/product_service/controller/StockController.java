package com.example.product_service.controller;

import com.example.product_service.model.StockLine;
import com.example.product_service.service.StockService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/products/stock-operations")
public class StockController {
    private final StockService stock;

    public StockController(StockService stock) {
        this.stock = stock;
    }

    public record Changes(Map<Integer, Integer> changes, boolean allowMissingCost) {}

    @PutMapping("/{key}")
    @Operation(summary = "Điều chỉnh tồn kho nguyên tử theo UUID")
    @ApiResponse(responseCode = "200", description = "Giá và tồn kho tại thời điểm điều chỉnh")
    @ApiResponse(responseCode = "404", description = "Sản phẩm không tồn tại")
    @ApiResponse(responseCode = "409", description = "Thiếu tồn kho hoặc dữ liệu xung đột")
    @ApiResponse(responseCode = "422", description = "Chưa có giá vốn")
    public List<StockLine> apply(@PathVariable UUID key, @RequestBody Changes body) {
        return stock.apply(key, body.changes(), body.allowMissingCost());
    }

    @DeleteMapping("/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Hoàn tác thao tác tồn kho theo UUID")
    @ApiResponse(responseCode = "409", description = "Biến động tồn kho cản trở hoàn tác")
    public void undo(@PathVariable UUID key) {
        stock.undo(key);
    }
}
