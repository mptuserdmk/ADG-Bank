package com.adgbank.webportal.controller;

import com.adgbank.common.dto.AccountDto;
import com.adgbank.common.dto.AuthResponse;
import com.adgbank.common.dto.PqcKeyResponse;
import com.adgbank.common.dto.PqcVerifyRequest;
import com.adgbank.common.dto.PqcVerifyResponse;
import com.adgbank.webportal.client.AccountClient;
import com.adgbank.webportal.client.PqcVaultClient;
import com.adgbank.webportal.client.TransactionClient;
import com.adgbank.webportal.config.AuthInterceptor;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Controller
public class SecurityAuditController {

    private static final Logger log = LoggerFactory.getLogger(SecurityAuditController.class);

    private final AccountClient accountClient;
    private final PqcVaultClient pqcVaultClient;
    private final TransactionClient transactionClient;

    public SecurityAuditController(AccountClient accountClient, PqcVaultClient pqcVaultClient,
                                   TransactionClient transactionClient) {
        this.accountClient = accountClient;
        this.pqcVaultClient = pqcVaultClient;
        this.transactionClient = transactionClient;
    }

    @GetMapping("/security")
    public String security(@SessionAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE) AuthResponse user, Model model) {
        List<AccountDto> accounts = accountClient.getAccountsByUserId(user.userId());
        List<PqcKeyResponse> keys = new ArrayList<>();
        for (AccountDto account : accounts) {
            try {
                // Account service registers keys in the vault under the account number.
                PqcKeyResponse key = pqcVaultClient.getKeyByAccountId(account.accountNumber());
                if (key != null) {
                    keys.add(key);
                }
            } catch (FeignException.NotFound exception) {
                // Accounts may have been created without a vault key.
            } catch (FeignException exception) {
                log.warn("Could not load vault key for account {}, status {}", account.id(), exception.status());
                model.addAttribute("warningMessage", "Some account keys are currently unavailable.");
            }
        }

        model.addAttribute("activePage", "security");
        model.addAttribute("accounts", accounts);
        model.addAttribute("keys", keys);
        model.addAttribute("transactions", TransferController.loadTransactions(transactionClient, accounts));
        return "security";
    }

    @PostMapping("/security/verify")
    public String verify(@RequestParam("keyId") UUID keyId,
                         @RequestParam("data") String data,
                         @RequestParam("signature") String signature, RedirectAttributes redirectAttributes) {
        PqcVerifyResponse result = null;
        if (data.isBlank() || signature.isBlank()) {
            result = new PqcVerifyResponse(false, "Enter both the signed data and the signature.", null);
        } else {
            try {
                result = pqcVaultClient.verify(new PqcVerifyRequest(keyId, data, signature));
            } catch (FeignException exception) {
                log.warn("Signature verification failed with status {}", exception.status());
            }
            if (result == null) {
                result = new PqcVerifyResponse(false, "The signature could not be verified.", null);
            }
        }
        redirectAttributes.addFlashAttribute("verifyResult", result);
        return "redirect:/security";
    }
}
