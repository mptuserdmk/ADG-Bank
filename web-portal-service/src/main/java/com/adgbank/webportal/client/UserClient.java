package com.adgbank.webportal.client;

import com.adgbank.common.dto.AuthResponse;
import com.adgbank.common.dto.LoginRequest;
import com.adgbank.common.dto.RegisterRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "user-service")
public interface UserClient {

    @PostMapping("/api/users/login")
    AuthResponse login(@RequestBody LoginRequest request);

    @PostMapping("/api/users/register")
    AuthResponse register(@RequestBody RegisterRequest request);
}
