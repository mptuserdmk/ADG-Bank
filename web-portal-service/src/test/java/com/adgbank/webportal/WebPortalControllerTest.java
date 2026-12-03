package com.adgbank.webportal;

import com.adgbank.common.dto.AccountDto;
import com.adgbank.common.dto.AuthResponse;
import com.adgbank.common.dto.MarketConversionResponse;
import com.adgbank.common.dto.TransactionDto;
import com.adgbank.webportal.client.AccountClient;
import com.adgbank.webportal.client.MarketRateClient;
import com.adgbank.webportal.client.TransactionClient;
import com.adgbank.webportal.client.UserClient;
import com.adgbank.webportal.config.AuthInterceptor;
import com.adgbank.webportal.config.GlobalModelAdvice;
import com.adgbank.webportal.config.WebMvcConfig;
import com.adgbank.webportal.controller.AuthController;
import com.adgbank.webportal.controller.DashboardController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.comparesEqualTo;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(controllers = {AuthController.class, DashboardController.class}, properties = {
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false",
        "spring.thymeleaf.enabled=false",
        "spring.mvc.view.prefix=/templates/",
        "spring.mvc.view.suffix=.html",
        "adg.mobile-url=/mobile-test/"
})
@ContextConfiguration(classes = {
        AuthController.class, DashboardController.class, AuthInterceptor.class,
        WebMvcConfig.class, GlobalModelAdvice.class
})
class WebPortalControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private UserClient userClient;

    @MockBean
    private AccountClient accountClient;

    @MockBean
    private TransactionClient transactionClient;

    @MockBean
    private MarketRateClient marketRateClient;

    @Test
    void redirectsUnauthenticatedDashboardRequestToLogin() throws Exception {
        mockMvc.perform(get("/dashboard"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        verifyNoInteractions(accountClient, transactionClient, marketRateClient);
    }

    @Test
    void displaysLoginWithoutAnAuthenticatedSession() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/login"))
                .andExpect(forwardedUrl("/templates/auth/login.html"));
    }

    @Test
    void rendersDashboardWithSessionUserAndAccountData() throws Exception {
        AuthResponse user = new AuthResponse("test-token", 1L, "client", "client@example.test",
                "Test Client", "USER", 3_600_000L);
        Instant timestamp = Instant.parse("2026-01-01T00:00:00Z");
        BigDecimal usdBalance = new BigDecimal("100.00");
        BigDecimal eurBalance = new BigDecimal("90.00");
        AccountDto account = new AccountDto(10L, user.userId(), "40817810123456789012", usdBalance,
                "USD", "ACTIVE", timestamp);
        TransactionDto transaction = new TransactionDto(30L, "test-transfer", account.id(), 11L,
                BigDecimal.TEN, "USD", "SUCCESS", "Test transfer", timestamp);

        when(accountClient.getAccountsByUserId(user.userId())).thenReturn(List.of(account));
        when(transactionClient.getTransactionsByAccountId(account.id())).thenReturn(List.of(transaction));
        when(marketRateClient.convert("USD", "EUR", usdBalance)).thenReturn(new MarketConversionResponse(
                "USD", "EUR", usdBalance, new BigDecimal("0.90"), eurBalance, timestamp));

        mockMvc.perform(get("/dashboard").sessionAttr("adgUser", user))
                .andExpect(status().isOk())
                .andExpect(view().name("dashboard"))
                .andExpect(forwardedUrl("/templates/dashboard.html"))
                .andExpect(model().attribute("activePage", "dashboard"))
                .andExpect(model().attribute("currentUser", user))
                .andExpect(model().attribute("mobileUrl", "/mobile-test/"))
                .andExpect(model().attribute("currencies", List.of("EUR", "USD", "RUB", "BTC", "USDT")))
                .andExpect(model().attribute("accounts", List.of(account)))
                .andExpect(model().attribute("recentTransactions", List.of(transaction)))
                .andExpect(model().attribute("totalBalanceEur", comparesEqualTo(eurBalance)));
    }
}
