package com.soa.reporting;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

import java.math.BigDecimal;
import java.util.List;

@Component
public class UpstreamClient {
    private final RestTemplate http;
    private final String ordersUrl;

    public UpstreamClient(RestTemplate http, @Value("${order.service.url}") String ordersUrl) {
        this.http = http;
        this.ordersUrl = ordersUrl;
    }

    public record Item(Integer productId, String productName, Integer quantity, BigDecimal unitPrice,
                       BigDecimal unitCost, Integer stockAfter) {}
    public record Order(Integer id, BigDecimal totalAmount, String status, List<Item> items) {}

    public Order order(Integer id, String bearer) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer);
        try {
            Order result = http.exchange(ordersUrl + "/orders/" + id, HttpMethod.GET,
                    new HttpEntity<>(headers), Order.class).getBody();
            if (result == null || !id.equals(result.id())) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Order Service trả dữ liệu không hợp lệ");
            }
            return result;
        } catch (HttpClientErrorException.NotFound failure) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng");
        } catch (HttpClientErrorException.Unauthorized failure) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Token bị Order Service từ chối");
        } catch (HttpClientErrorException failure) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Order Service từ chối yêu cầu");
        } catch (RestClientException failure) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Order Service không khả dụng");
        }
    }
}
