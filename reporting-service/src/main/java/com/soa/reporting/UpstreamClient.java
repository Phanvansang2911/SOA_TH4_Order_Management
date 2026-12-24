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
    private final String productsUrl;

    public UpstreamClient(RestTemplate http, @Value("${order.service.url}") String ordersUrl,
                          @Value("${product.service.url}") String productsUrl) {
        this.http = http;
        this.ordersUrl = ordersUrl;
        this.productsUrl = productsUrl;
    }

    public record Item(Integer productId, String productName, Integer quantity, BigDecimal unitPrice,
                       BigDecimal unitCost, Integer stockAfter) {}
    public record Order(Integer id, BigDecimal totalAmount, String status, List<Item> items) {}

    public record Product(Integer id, BigDecimal costPrice, Integer quantity) {}

    public Order order(Integer id, String bearer) {
        Order order = get(ordersUrl + "/orders/" + id, bearer, Order.class, "Order Service");
        if (!id.equals(order.id())) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Order Service trả sai mã đơn hàng");
        }
        return order;
    }

    public Product product(Integer id, String bearer) {
        Product product = get(productsUrl + "/products/" + id, bearer, Product.class, "Product Service");
        if (!id.equals(product.id())) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Product Service trả sai mã sản phẩm");
        }
        return product;
    }

    private <T> T get(String url, String bearer, Class<T> type, String service) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer);
        try {
            T result = http.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), type).getBody();
            if (result == null) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, service + " trả dữ liệu không hợp lệ");
            }
            return result;
        } catch (HttpClientErrorException.NotFound failure) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy dữ liệu tại " + service);
        } catch (HttpClientErrorException.Unauthorized failure) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Token bị " + service + " từ chối");
        } catch (HttpClientErrorException failure) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, service + " từ chối yêu cầu");
        } catch (RestClientException failure) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, service + " không khả dụng");
        }
    }
}
