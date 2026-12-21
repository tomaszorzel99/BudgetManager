package com.personalfinance.BudgetManager.DTO;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record ReconcileAccountRequest(
        @NotNull @Digits(integer = 36, fraction = 2) BigDecimal expectedBalance,
        @NotNull @Digits(integer = 36, fraction = 2) BigDecimal targetBalance,
        boolean asExpense,
        Long categoryId,
        Long subcategoryId) {
}
