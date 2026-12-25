package com.example.product_service;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class ApiConfiguration implements WebMvcConfigurer {
    @Value("${frontend.origins}")
    private String[] origins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**").allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "Idempotency-Key");
    }

    @Bean
    OpenAPI api() {
        return new OpenAPI().info(new Info().title("SOA TH6 · product-service").version("6"))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer")));
    }

    @Bean
    OpenApiCustomizer commonResponses() {
        return openApi -> openApi.getPaths().forEach((path, entry) -> entry.readOperations().forEach(operation -> {
            if (operation.getResponses() != null) {
                operation.addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
                operation.getResponses().addApiResponse("401", new ApiResponse().description("Thiếu token, token sai hoặc hết hạn"));
                operation.getResponses().addApiResponse("503", new ApiResponse().description("Dịch vụ phụ thuộc tạm thời không khả dụng"));
            }
        }));
    }

    @Bean
    RestTemplate http() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(4000);
        return new RestTemplate(factory);
    }
}
