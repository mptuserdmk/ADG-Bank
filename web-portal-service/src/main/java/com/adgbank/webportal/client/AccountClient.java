package com.adgbank.webportal.client;

import com.adgbank.common.dto.AccountDto;
import com.adgbank.common.dto.CreateAccountRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@FeignClient(name = "account-service")
public interface AccountClient {

    @GetMapping("/api/accounts")
    List<AccountDto> getAllAccounts();

    @GetMapping("/api/accounts/user/{userId}")
    List<AccountDto> getAccountsByUserId(@PathVariable("userId") Long userId);

    @PostMapping("/api/accounts")
    AccountDto createAccount(@RequestBody CreateAccountRequest request);
}
