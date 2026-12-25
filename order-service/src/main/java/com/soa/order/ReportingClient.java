package com.soa.order;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import java.util.Map;

@Component
class ReportingClient {
    private final RestTemplate http;
    private final String url;

    ReportingClient(RestTemplate http, @Value("${reporting.service.url}") String url) {
        this.http = http;
        this.url = url;
    }

    void sync(Integer orderId, String bearer) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer);
        try {
            http.postForEntity(url + "/reports/orders", new HttpEntity<>(Map.of("orderId", orderId), headers), Void.class);
        } catch (HttpClientErrorException failure) {
            HttpStatus status = switch (failure.getStatusCode().value()) {
                case 401 -> HttpStatus.UNAUTHORIZED;
                case 409 -> HttpStatus.CONFLICT;
                case 422 -> HttpStatus.UNPROCESSABLE_ENTITY;
                default -> HttpStatus.BAD_GATEWAY;
            };
            throw new ApiException(status, "Đơn #" + orderId
                    + " đã hoàn thành. Báo cáo chưa đồng bộ (HTTP " + failure.getStatusCode().value() + ").");
        } catch (RestClientException failure) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Đơn #" + orderId
                    + " đã hoàn thành. Hãy gọi lại trạng thái completed để đồng bộ báo cáo.");
        }
    }
}
