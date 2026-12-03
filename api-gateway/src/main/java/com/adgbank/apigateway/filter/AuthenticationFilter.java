package com.adgbank.apigateway.filter;

import com.adgbank.apigateway.util.JwtUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthenticationFilter extends AbstractGatewayFilterFactory<AuthenticationFilter.Config> implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationFilter.class);
    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_NAME_HEADER = "X-User-Name";

    private final JwtUtil jwtUtil;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    private final List<String> openEndpoints = List.of(
            "/api/users/login",
            "/api/users/register",
            "/api/v1/rates/**",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/fallback/**",
            "/actuator/**"
    );

    public AuthenticationFilter(JwtUtil jwtUtil) {
        super(Config.class);
        this.jwtUtil = jwtUtil;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return chain.filter(stripIdentityHeaders(exchange));
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            ServerWebExchange sanitizedExchange = stripIdentityHeaders(exchange);
            ServerHttpRequest request = sanitizedExchange.getRequest();
            String path = request.getURI().getPath();

            if (isOpenEndpoint(path)) {
                return chain.filter(sanitizedExchange);
            }

            if (!request.getHeaders().containsKey(HttpHeaders.AUTHORIZATION)) {
                log.warn("Missing Authorization header for secured path: {}", path);
                return onError(sanitizedExchange, "Missing Authorization header", HttpStatus.UNAUTHORIZED);
            }

            String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                log.warn("Invalid Authorization header format for path: {}", path);
                return onError(sanitizedExchange, "Authorization header must start with Bearer ", HttpStatus.UNAUTHORIZED);
            }

            String token = authHeader.substring(7).trim();

            if (!jwtUtil.isTokenValid(token)) {
                log.warn("JWT token is invalid or expired for path: {}", path);
                return onError(sanitizedExchange, "Invalid or expired JWT token", HttpStatus.UNAUTHORIZED);
            }

            Long userId = jwtUtil.extractUserId(token);
            String username = jwtUtil.extractUsername(token);

            log.info("JWT validated successfully: userId={}, username={} -> forwarding to {}", userId, username, path);

            ServerHttpRequest authenticatedRequest = request.mutate().headers(headers -> {
                if (userId != null) {
                    headers.set(USER_ID_HEADER, userId.toString());
                }
                if (username != null) {
                    headers.set(USER_NAME_HEADER, username);
                }
            }).build();

            return chain.filter(sanitizedExchange.mutate().request(authenticatedRequest).build());
        };
    }

    private ServerWebExchange stripIdentityHeaders(ServerWebExchange exchange) {
        ServerHttpRequest request = exchange.getRequest();
        HttpHeaders headers = request.getHeaders();
        if (!headers.containsKey(USER_ID_HEADER) && !headers.containsKey(USER_NAME_HEADER)) {
            return exchange;
        }

        ServerHttpRequest sanitizedRequest = request.mutate().headers(requestHeaders -> {
            requestHeaders.remove(USER_ID_HEADER);
            requestHeaders.remove(USER_NAME_HEADER);
        }).build();
        return exchange.mutate().request(sanitizedRequest).build();
    }

    private boolean isOpenEndpoint(String path) {
        return openEndpoints.stream().anyMatch(pattern -> pathMatcher.match(pattern, path));
    }

    private Mono<Void> onError(ServerWebExchange exchange, String message, HttpStatus httpStatus) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(httpStatus);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        String json = String.format(
                "{\"status\":%d,\"error\":\"%s\",\"message\":\"%s\",\"path\":\"%s\"}",
                httpStatus.value(),
                httpStatus.getReasonPhrase(),
                message,
                exchange.getRequest().getURI().getPath()
        );

        DataBuffer buffer = response.bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    public static class Config {
    }
}

