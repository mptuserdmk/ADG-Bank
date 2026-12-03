package com.adgbank.webportal.client;

import com.adgbank.common.dto.PqcKeyResponse;
import com.adgbank.common.dto.PqcVerifyRequest;
import com.adgbank.common.dto.PqcVerifyResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "pqc-vault-service")
public interface PqcVaultClient {

    @GetMapping("/api/v1/vault/keys/account/{accountId}")
    PqcKeyResponse getKeyByAccountId(@PathVariable("accountId") String accountId);

    @PostMapping("/api/v1/vault/verify")
    PqcVerifyResponse verify(@RequestBody PqcVerifyRequest request);
}
