package com.personalfinance.BudgetManager.DTO;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class PlanningDTO {
    private PlanningDTO() {}

    // Listy limitów zawierają też pozostałe waluty. Każda suma dotyczy tylko wybranego kodu.
    public record BudgetSummary(String currency, int month, int year, String period, int days, int elapsed,
                                List<BudgetDTO> budgets, BigDecimal limit, BigDecimal spent, BigDecimal remaining,
                                BigDecimal percent, String status, BigDecimal monthProgress, String pace,
                                BigDecimal daily, Map<Long, BigDecimal> dailyById, BigDecimal projectedSpent) {}

    public record Suggestion(Long categoryId, String name, String color, BigDecimal spent,
                             BigDecimal average, BigDecimal maximum, BigDecimal suggested, boolean budgeted) {}

    public record Suggestions(String currency, int month, int year, List<Suggestion> categories) {}

    public record Goals(String currency, List<SavingsGoalDTO> goals, List<String> currencies,
                        BigDecimal saved, BigDecimal target, BigDecimal remaining, BigDecimal percent,
                        BigDecimal monthlyNeeded, long completed, int sharedAccounts) {}

    public record Recurring(String currency, LocalDate today, List<RecurringTransactionDTO> payments,
                            List<RecurringTransactionDTO> overdue, List<UpcomingPaymentDTO> calendar,
                            List<UpcomingPaymentDTO> next30, UpcomingPaymentDTO nextExpense,
                            BigDecimal monthlyIncome, BigDecimal monthlyExpenses, BigDecimal monthlyBalance,
                            BigDecimal expenseShare, long incomeCount, long expenseCount,
                            BigDecimal expenses30, BigDecimal income30) {}

    public record Reminders(String currency, long overdueCount, List<UpcomingPaymentDTO> upcoming) {}
}
