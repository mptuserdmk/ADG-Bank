package com.adgbank.webportal.controller;

import com.adgbank.common.dto.AccountDto;
import com.adgbank.common.dto.AuthResponse;
import com.adgbank.common.dto.CreateTransactionRequest;
import com.adgbank.common.dto.TransactionDto;
import com.adgbank.webportal.client.AccountClient;
import com.adgbank.webportal.client.TransactionClient;
import com.adgbank.webportal.config.AuthInterceptor;
import feign.FeignException;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Controller
public class TransferController {

    private static final Logger log = LoggerFactory.getLogger(TransferController.class);

    private final AccountClient accountClient;
    private final TransactionClient transactionClient;

    public TransferController(AccountClient accountClient, TransactionClient transactionClient) {
        this.accountClient = accountClient;
        this.transactionClient = transactionClient;
    }

    @GetMapping("/transfers")
    public String transfers(@SessionAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE) AuthResponse user, Model model) {
        List<AccountDto> accounts = accountClient.getAccountsByUserId(user.userId());
        model.addAttribute("activePage", "transfers");
        model.addAttribute("accounts", accounts);
        model.addAttribute("allAccounts", accountClient.getAllAccounts());
        model.addAttribute("transactions", loadTransactions(transactionClient, accounts));
        return "transfers";
    }

    @PostMapping("/transfers")
    public String transfer(@SessionAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE) AuthResponse user,
                           @Valid @ModelAttribute("transfer") CreateTransactionRequest request,
                           BindingResult bindingResult, RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors() || request.sourceAccountId().equals(request.targetAccountId())) {
            redirectAttributes.addFlashAttribute("errorMessage", "Choose different accounts and enter a valid amount.");
            return "redirect:/transfers";
        }

        try {
            boolean ownsSource = accountClient.getAccountsByUserId(user.userId()).stream()
                    .anyMatch(account -> request.sourceAccountId().equals(account.id()));
            if (ownsSource) {
                submitTransaction(transactionClient, request, "Transfer", redirectAttributes);
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Choose one of your accounts as the source.");
            }
        } catch (FeignException exception) {
            log.warn("Could not load transfer source accounts, status {}", exception.status());
            redirectAttributes.addFlashAttribute("errorMessage", "Could not load your accounts.");
        }
        return "redirect:/transfers";
    }

    static List<TransactionDto> loadTransactions(TransactionClient transactionClient, List<AccountDto> accounts) {
        Map<Long, TransactionDto> transactions = new HashMap<>();
        for (AccountDto account : accounts) {
            try {
                for (TransactionDto transaction : transactionClient.getTransactionsByAccountId(account.id())) {
                    transactions.putIfAbsent(transaction.id(), transaction);
                }
            } catch (FeignException exception) {
                log.warn("Could not load transactions for account {}, status {}", account.id(), exception.status());
            }
        }
        return transactions.values().stream()
                .sorted(Comparator.comparing(TransactionDto::createdAt).reversed()
                        .thenComparing(TransactionDto::id, Comparator.reverseOrder()))
                .toList();
    }

    static void submitTransaction(TransactionClient transactionClient, CreateTransactionRequest request,
                                  String operation, RedirectAttributes redirectAttributes) {
        try {
            ResponseEntity<TransactionDto> response =
                    transactionClient.createTransaction(UUID.randomUUID().toString(), request);
            TransactionDto transaction = response == null ? null : response.getBody();
            if (transaction != null && response.getStatusCode().is2xxSuccessful()) {
                if ("PENDING_FALLBACK".equals(transaction.status())) {
                    redirectAttributes.addFlashAttribute("warningMessage", operation + " is pending.");
                    return;
                }
                if ("SUCCESS".equals(transaction.status())) {
                    redirectAttributes.addFlashAttribute("successMessage", operation + " completed.");
                    return;
                }
            }
        } catch (FeignException exception) {
            log.warn("{} submission returned status {}", operation, exception.status());
        }
        redirectAttributes.addFlashAttribute("errorMessage", operation + " could not be confirmed.");
    }
}
