package com.adgbank.webportal.client;

import com.adgbank.common.dto.CreateTransactionRequest;
import com.adgbank.common.dto.TransactionDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.List;

@FeignClient(name = "transaction-service")
public interface TransactionClient {

    @GetMapping("/api/transactions/account/{accountId}")
    List<TransactionDto> getTransactionsByAccountId(@PathVariable("accountId") Long accountId);

    @PostMapping("/api/transactions")
    ResponseEntity<TransactionDto> createTransaction(
            @RequestHeader("X-Idempotency-Key") String key,
            @RequestBody CreateTransactionRequest request
    );
}
