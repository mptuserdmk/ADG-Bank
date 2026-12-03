package com.adgbank.webportal.config;

import com.adgbank.common.dto.AuthResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.List;

@ControllerAdvice
public class GlobalModelAdvice {

    public static final List<String> CURRENCIES = List.of("EUR", "USD", "RUB", "BTC", "USDT");

    private final String mobileUrl;

    public GlobalModelAdvice(@Value("${adg.mobile-url:/m/}") String mobileUrl) {
        this.mobileUrl = mobileUrl;
    }

    @ModelAttribute("currentUser")
    public AuthResponse currentUser(HttpServletRequest request) {
        return AuthInterceptor.currentUser(request);
    }

    @ModelAttribute("mobileUrl")
    public String mobileUrl() {
        return mobileUrl;
    }

    @ModelAttribute("currencies")
    public List<String> currencies() {
        return CURRENCIES;
    }
}
