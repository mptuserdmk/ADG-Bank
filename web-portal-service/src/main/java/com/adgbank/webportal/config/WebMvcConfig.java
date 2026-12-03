package com.adgbank.webportal.config;

import com.adgbank.common.dto.AuthResponse;
import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    public WebMvcConfig(AuthInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .excludePathPatterns("/login", "/register", "/css/**", "/js/**", "/actuator/**", "/error");
    }

    @Bean
    RequestInterceptor sessionAuthorization() {
        return outbound -> {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
                AuthResponse user = AuthInterceptor.currentUser(attributes.getRequest());
                if (user != null && user.token() != null && !user.token().isBlank()) {
                    outbound.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token());
                }
            }
        };
    }
}
