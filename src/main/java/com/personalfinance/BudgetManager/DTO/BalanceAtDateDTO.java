package com.personalfinance.BudgetManager.DTO;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.personalfinance.BudgetManager.Model.AccountType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.personalfinance.BudgetManager.Model.AccountType.*;
import static java.math.BigDecimal.ZERO;

/** Kwoty w jednej walucie. Saldo rachunku kredytowego ma znak ujemny. */
public record BalanceAtDateDTO(
        LocalDate balanceDate, String currency, Map<AccountType, BigDecimal> byType,
        BigDecimal availableBalance, BigDecimal monthlyChange, BigDecimal changeToEnd,
        BigDecimal liquidChangeToEnd, List<BigDecimal> dailyAvailable) {

    public BalanceAtDateDTO {
        byType = Map.copyOf(byType);
        dailyAvailable = List.copyOf(dailyAvailable);
    }

    public BigDecimal amount(AccountType type) {
        return byType.getOrDefault(type, ZERO);
    }

    @JsonProperty public BigDecimal currentFunds() { return amount(CHECKING).add(amount(CASH)); }
    @JsonProperty public BigDecimal savingsBalance() { return amount(SAVINGS); }
    @JsonProperty public BigDecimal investmentBalance() { return amount(INVESTMENT); }
    @JsonProperty public BigDecimal propertyBalance() { return amount(PROPERTY); }
    @JsonProperty public BigDecimal liabilitiesBalance() { return amount(LOAN); }

    @JsonProperty public BigDecimal liquidBalance() {
        return currentFunds().add(savingsBalance()).add(investmentBalance());
    }

    @JsonProperty public BigDecimal totalAssets() {
        return liquidBalance().add(propertyBalance());
    }

    @JsonProperty public BigDecimal totalBalance() {
        return totalAssets().add(liabilitiesBalance());
    }

    @JsonProperty
    public Map<AccountType, BigDecimal> liquidShares() {
        BigDecimal base = liquidBalance();
        if (base.signum() <= 0) return Map.of();
        var shares = new java.util.EnumMap<AccountType, BigDecimal>(AccountType.class);
        for (var type : List.of(CASH, CHECKING, SAVINGS, INVESTMENT)) {
            shares.put(type, FinancialAnalyticsDTO.percent(amount(type), base));
        }
        return shares;
    }

    @JsonProperty public BigDecimal availablePercent() {
        return liquidBalance().signum() > 0 ? FinancialAnalyticsDTO.percent(availableBalance, liquidBalance()) : null;
    }

    @JsonProperty public BigDecimal changePercentToEnd() {
        return changeToEnd == null ? null : FinancialAnalyticsDTO.percent(changeToEnd, totalBalance().abs());
    }

    /** Zmiana względem poprzedniego miesiąca oraz od tego punktu do końca wykresu. */
    public BalanceAtDateDTO comparedWith(BalanceAtDateDTO previous, BalanceAtDateDTO last) {
        return new BalanceAtDateDTO(balanceDate, currency, byType, availableBalance,
                totalBalance().subtract(previous.totalBalance()),
                last.totalBalance().subtract(totalBalance()),
                last.liquidBalance().subtract(liquidBalance()), dailyAvailable);
    }
}
