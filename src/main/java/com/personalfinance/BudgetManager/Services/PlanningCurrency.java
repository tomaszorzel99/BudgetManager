package com.personalfinance.BudgetManager.Services;

import java.util.Locale;

final class PlanningCurrency {
    private PlanningCurrency() {}

    static String require(String requested) {
        String code = requested == null ? "" : requested.trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z]{3}")) throw new IllegalArgumentException("Nieprawidłowy kod waluty.");
        return code;
    }
}
