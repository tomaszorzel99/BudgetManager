package com.personalfinance.BudgetManager.DTO;

import com.personalfinance.BudgetManager.Model.CategoryType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/** Jedna waluta na odpowiedź. Brak podstawy do obliczenia procentu oznacza null. */
public final class FinancialAnalyticsDTO {
    private FinancialAnalyticsDTO() {}

    public static BigDecimal percent(BigDecimal amount, BigDecimal base) {
        if (base.signum() == 0) return null;
        return amount.movePointRight(2).divide(base, 4, RoundingMode.HALF_UP);
    }

    public record Filter(int month, int year, String currency, Long groupId) {}

    public record Month(int year, int month, BigDecimal income, BigDecimal expenses, BigDecimal balance,
                        BigDecimal savingsRate) {}

    public record Trends(String currency, List<Month> months, BigDecimal averageIncome,
                         BigDecimal averageExpenses, BigDecimal averageBalance, BigDecimal savingsRate,
                         Month best, Month worst) {}

    public record Subcategory(Long id, String name, BigDecimal amount, BigDecimal share) {}

    public record Category(Long id, String name, String color, BigDecimal amount, BigDecimal share,
                           List<Subcategory> subcategories) {}

    public record Breakdown(BigDecimal total, long count, List<Category> categories) {}

    public record Categories(String currency, Breakdown income, Breakdown expenses) {}

    public record FlowNode(String name, String color, BigDecimal amount, BigDecimal share, String kind) {}

    public record Cashflow(String currency, BigDecimal income, BigDecimal expenses, BigDecimal balance,
                           BigDecimal savingsRate, BigDecimal total, List<FlowNode> left, List<FlowNode> right) {}

    public record Cell(BigDecimal amount, BigDecimal changePercent, boolean newActivity) {}

    public record Row(Long id, String name, String color, List<Cell> cells, BigDecimal average, BigDecimal sum) {}

    public record Comparison(String currency, CategoryType type, List<LocalDate> months, List<Row> rows,
                             Row totals) {}

    public record Expense(String name, Long categoryId, String category, String color, long count,
                          BigDecimal amount, BigDecimal average, BigDecimal share, LocalDate lastDate) {}

    public record Ranking(String currency, BigDecimal total, List<Expense> rows) {}

    public record Dashboard(String currency, List<Month> months, BigDecimal incomeChange,
                            BigDecimal expenseChange, Breakdown expenses, List<TransactionDTO> recent,
                            List<Long> accountIds) {}

    public record DashboardBudget(String currency, List<BudgetDTO> budgets, BigDecimal limit,
                                  BigDecimal spent, BigDecimal difference, BigDecimal percent,
                                  String status, BigDecimal monthProgress) {}
}
