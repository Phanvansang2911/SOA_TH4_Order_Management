package com.soa.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class ProductClient {
    private static final Logger LOG = LoggerFactory.getLogger(ProductClient.class);
    private final RestTemplate http;
    private final String url;

    public ProductClient(RestTemplate http, @Value("${product.service.url}") String url) {
        this.http = http;
        this.url = url;
    }

    public record StockLine(Integer productId, Integer change, String name, BigDecimal price,
                            BigDecimal costPrice, Integer quantity) {}

    public Map<Integer, StockLine> adjust(Map<Integer, Integer> changes, String bearer) {
        return adjust(changes, bearer, false);
    }

    public Map<Integer, StockLine> adjust(Map<Integer, Integer> changes, String bearer, boolean allowMissingCost) {
        if (changes.isEmpty()) {
            return Map.of();
        }

        UUID key = UUID.randomUUID();
        String target = url + "/products/stock-operations/" + key;
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer);
        boolean[] compensate = {true};
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK && compensate[0]) {
                    try {
                        http.exchange(target, HttpMethod.DELETE, new HttpEntity<>(headers), Void.class);
                    } catch (RestClientException failure) {
                        LOG.error("Không hoàn tác được biến động kho {}. Cần đối soát và gọi lại DELETE.", key, failure);
                    }
                } else if (status == STATUS_UNKNOWN && compensate[0]) {
                    LOG.error("Kết quả ghi đơn chưa xác định cho biến động kho {}. Cần đối soát.", key);
                }
            }
        });

        try {
            List<StockLine> lines = http.exchange(target, HttpMethod.PUT,
                    new HttpEntity<>(Map.of("changes", changes, "allowMissingCost", allowMissingCost), headers),
                    new ParameterizedTypeReference<List<StockLine>>() {}).getBody();
            if (lines == null || lines.size() != changes.size() || lines.stream().anyMatch(line ->
                    line == null || !changes.containsKey(line.productId())
                    || !changes.get(line.productId()).equals(line.change()) || line.name() == null
                    || line.price() == null || line.quantity() == null
                    || line.change() < 0 && !allowMissingCost && line.costPrice() == null)) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Product Service trả dữ liệu tồn kho không hợp lệ");
            }
            var byId = lines.stream().collect(Collectors.toMap(StockLine::productId, Function.identity(), (a, b) -> a));
            if (!byId.keySet().equals(changes.keySet())) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Product Service trả thiếu dòng tồn kho");
            }
            return byId;
        } catch (HttpClientErrorException failure) {
            compensate[0] = false;
            int status = failure.getStatusCode().value();
            throw switch (status) {
                case 400, 404 -> new ApiException(HttpStatus.BAD_REQUEST, "Sản phẩm hoặc yêu cầu tồn kho không hợp lệ");
                case 401 -> new ApiException(HttpStatus.UNAUTHORIZED, "Token bị Product Service từ chối");
                case 409 -> new ApiException(HttpStatus.CONFLICT, "Không đủ tồn kho hoặc thao tác tồn kho xung đột");
                case 422 -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Sản phẩm chưa có giá vốn hợp lệ");
                default -> new ApiException(HttpStatus.BAD_GATEWAY, "Product Service từ chối điều chỉnh tồn kho");
            };
        } catch (RestClientException failure) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Product Service không khả dụng");
        }
    }
}
