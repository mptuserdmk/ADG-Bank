package com.adgbank.webportal.controller;

import com.adgbank.common.dto.AccountDto;
import com.adgbank.common.dto.AuthResponse;
import com.adgbank.common.dto.CreateAccountRequest;
import com.adgbank.common.dto.CreateTransactionRequest;
import com.adgbank.common.dto.MarketConversionResponse;
import com.adgbank.webportal.client.AccountClient;
import com.adgbank.webportal.client.MarketRateClient;
import com.adgbank.webportal.client.TransactionClient;
import com.adgbank.webportal.config.AuthInterceptor;
import com.adgbank.webportal.config.GlobalModelAdvice;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

@Controller
public class ExchangeController {

    private static final Logger log = LoggerFactory.getLogger(ExchangeController.class);
    private static final String RATE_PREVIEW = "fragments/rate-preview :: preview";
    private static final BigDecimal MIN_TRANSFER_AMOUNT = new BigDecimal("0.00000001");

    private final AccountClient accountClient;
    private final MarketRateClient marketRateClient;
    private final TransactionClient transactionClient;

    public ExchangeController(AccountClient accountClient, MarketRateClient marketRateClient,
                              TransactionClient transactionClient) {
        this.accountClient = accountClient;
        this.marketRateClient = marketRateClient;
        this.transactionClient = transactionClient;
    }

    @GetMapping("/exchange")
    public String exchange(@SessionAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE) AuthResponse user, Model model) {
        model.addAttribute("activePage", "exchange");
        model.addAttribute("accounts", accountClient.getAccountsByUserId(user.userId()));
        return "exchange";
    }

    @GetMapping("/exchange/rate-preview")
    public String ratePreview(@RequestParam(name = "from", defaultValue = "") String from,
                              @RequestParam(name = "to", defaultValue = "") String to,
                              @RequestParam(name = "amount", defaultValue = "") String amount, Model model) {
        String fromCurrency = from.trim().toUpperCase(Locale.ROOT);
        String toCurrency = to.trim().toUpperCase(Locale.ROOT);
        if (!GlobalModelAdvice.CURRENCIES.contains(fromCurrency) || !GlobalModelAdvice.CURRENCIES.contains(toCurrency)) {
            model.addAttribute("rateError", "Choose supported currencies.");
            return RATE_PREVIEW;
        }

        try {
            BigDecimal originalAmount = new BigDecimal(amount.trim());
            if (originalAmount.signum() < 0) {
                model.addAttribute("rateError", "Enter a non-negative amount.");
                return RATE_PREVIEW;
            }
            MarketConversionResponse conversion = marketRateClient.convert(fromCurrency, toCurrency, originalAmount);
            if (conversion != null && conversion.convertedAmount() != null) {
                model.addAttribute("conversion", conversion);
            } else {
                model.addAttribute("rateError", "The exchange rate is currently unavailable.");
            }
        } catch (NumberFormatException exception) {
            model.addAttribute("rateError", "Enter a valid amount.");
        } catch (FeignException exception) {
            log.warn("Could not preview exchange rate, status {}", exception.status());
            model.addAttribute("rateError", "The exchange rate is currently unavailable.");
        }
        return RATE_PREVIEW;
    }

    @PostMapping("/exchange")
    public String performExchange(@SessionAttribute(AuthInterceptor.SESSION_USER_ATTRIBUTE) AuthResponse user,
                                  @RequestParam("sourceAccountId") Long sourceAccountId,
                                  @RequestParam("targetCurrency") String targetCurrency,
                                  @RequestParam("amount") BigDecimal amount, RedirectAttributes redirectAttributes) {
        String currency = targetCurrency.trim().toUpperCase(Locale.ROOT);
        if (!GlobalModelAdvice.CURRENCIES.contains(currency) || amount.compareTo(MIN_TRANSFER_AMOUNT) < 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Choose a supported currency and enter a valid amount.");
            return "redirect:/exchange";
        }

        try {
            List<AccountDto> accounts = accountClient.getAccountsByUserId(user.userId());
            AccountDto source = accounts.stream()
                    .filter(account -> sourceAccountId.equals(account.id()))
                    .findFirst()
                    .orElse(null);
            if (source == null || currency.equalsIgnoreCase(source.currency())) {
                redirectAttributes.addFlashAttribute("errorMessage", "Choose one of your accounts and a different currency.");
                return "redirect:/exchange";
            }

            AccountDto target = accounts.stream()
                    .filter(account -> currency.equalsIgnoreCase(account.currency()))
                    .findFirst()
                    .orElseGet(() -> accountClient.createAccount(new CreateAccountRequest(user.userId(), currency, BigDecimal.ZERO)));
            if (target == null || target.id() == null) {
                redirectAttributes.addFlashAttribute("errorMessage", "Could not prepare the target account.");
                return "redirect:/exchange";
            }

            CreateTransactionRequest request = new CreateTransactionRequest(source.id(), target.id(), amount, "Currency exchange");
            TransferController.submitTransaction(transactionClient, request, "Exchange", redirectAttributes);
        } catch (FeignException exception) {
            log.warn("Could not prepare accounts for exchange, status {}", exception.status());
            redirectAttributes.addFlashAttribute("errorMessage", "Could not prepare the accounts for exchange.");
        }
        return "redirect:/exchange";
    }
}
