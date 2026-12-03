package com.adgbank.webportal.controller;

import com.adgbank.common.dto.AccountDto;
import com.adgbank.common.dto.AuthResponse;
import com.adgbank.common.dto.CreateAccountRequest;
import com.adgbank.common.dto.MarketConversionResponse;
import com.adgbank.common.dto.TransactionDto;
import com.adgbank.webportal.client.AccountClient;
import com.adgbank.webportal.client.MarketRateClient;
import com.adgbank.webportal.client.TransactionClient;
import com.adgbank.webportal.config.AuthInterceptor;
import com.adgbank.webportal.config.GlobalModelAdvice;
import feign.FeignException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.List;

@Controller
public class DashboardController {

    private static final String BASE_CURRENCY = "EUR";
    private static final int RECENT_TRANSACTION_LIMIT = 10;

    private final AccountClient accountClient;
    private final TransactionClient transactionClient;
    private final MarketRateClient marketRateClient;

    public DashboardController(AccountClient accountClient, TransactionClient transactionClient,
                               MarketRateClient marketRateClient) {
        this.accountClient = accountClient;
        this.transactionClient = transactionClient;
        this.marketRateClient = marketRateClient;
    }

    @GetMapping({"/", "/dashboard"})
    public String dashboard(@SessionAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE) AuthResponse user, Model model) {
        List<AccountDto> accounts = accountClient.getAccountsByUserId(user.userId());
        List<TransactionDto> recentTransactions = TransferController.loadTransactions(transactionClient, accounts)
                .stream()
                .limit(RECENT_TRANSACTION_LIMIT)
                .toList();

        model.addAttribute("activePage", "dashboard");
        model.addAttribute("accounts", accounts);
        model.addAttribute("recentTransactions", recentTransactions);
        model.addAttribute("totalBalanceEur", totalBalanceEur(accounts, model));
        return "dashboard";
    }

    @PostMapping("/accounts/create")
    public String createAccount(@SessionAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE) AuthResponse user,
                                @RequestParam("currency") String currency,
                                @RequestParam(name = "initialDeposit", defaultValue = "0") BigDecimal initialDeposit,
                                RedirectAttributes flash) {
        if (!GlobalModelAdvice.CURRENCIES.contains(currency) || initialDeposit.signum() < 0) {
            flash.addFlashAttribute("errorMessage", "Choose a supported currency and a non-negative initial deposit.");
            return "redirect:/dashboard";
        }
        try {
            accountClient.createAccount(new CreateAccountRequest(user.userId(), currency, initialDeposit));
            flash.addFlashAttribute("successMessage", "Account opened.");
        } catch (FeignException exception) {
            flash.addFlashAttribute("errorMessage", "The account could not be opened.");
        }
        return "redirect:/dashboard";
    }

    private BigDecimal totalBalanceEur(List<AccountDto> accounts, Model model) {
        BigDecimal total = BigDecimal.ZERO;
        boolean incomplete = false;
        for (AccountDto account : accounts) {
            BigDecimal balance = account.balance();
            if (BASE_CURRENCY.equals(account.currency())) {
                total = total.add(balance);
            } else if (balance.signum() != 0) {
                try {
                    MarketConversionResponse conversion = marketRateClient.convert(account.currency(), BASE_CURRENCY, balance);
                    if (conversion != null && conversion.convertedAmount() != null) {
                        total = total.add(conversion.convertedAmount());
                    } else {
                        incomplete = true;
                    }
                } catch (FeignException exception) {
                    incomplete = true;
                }
            }
        }
        if (incomplete) {
            model.addAttribute("warningMessage", "The EUR total is partial because some exchange rates are unavailable.");
        }
        return total;
    }
}
