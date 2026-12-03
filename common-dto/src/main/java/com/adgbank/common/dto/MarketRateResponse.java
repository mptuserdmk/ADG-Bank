package com.adgbank.common.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.math.BigDecimal;
import java.time.Instant;

public record MarketRateResponse(
        @JsonAlias("from") String fromCurrency,
        @JsonAlias("to") String toCurrency,
        BigDecimal rate,
        Instant timestamp
) {}

