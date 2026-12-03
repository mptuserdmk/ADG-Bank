package com.adgbank.common.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.math.BigDecimal;
import java.time.Instant;

public record MarketConversionResponse(
        @JsonAlias("from") String fromCurrency,
        @JsonAlias("to") String toCurrency,
        @JsonAlias("amount") BigDecimal originalAmount,
        BigDecimal rate,
        BigDecimal convertedAmount,
        Instant timestamp
) {}

