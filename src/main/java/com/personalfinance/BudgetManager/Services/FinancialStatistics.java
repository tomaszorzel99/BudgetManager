package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.*;
import com.personalfinance.BudgetManager.Repositories.FinancialAnalyticsRepository.MonthTotal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.percent;
import static com.personalfinance.BudgetManager.Model.CategoryType.INCOME;
import static java.math.BigDecimal.ZERO;
import static java.time.temporal.ChronoUnit.MONTHS;

final class FinancialStatistics {
    private FinancialStatistics() {}

    static BigDecimal change(BigDecimal current, BigDecimal previous) {
        return percent(current.subtract(previous), previous.abs());
    }

    static BigDecimal average(BigDecimal sum, long count) {
        return sum.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    static List<Month> series(YearMonth first, int length, List<MonthTotal> records) {
        List<BigDecimal> income = zeros(length), expenses = zeros(length);
        for (MonthTotal row : records) {
            int index = index(first, row.getYearNumber(), row.getMonthNumber());
            List<BigDecimal> values = row.getKind() == INCOME ? income : expenses;
            values.set(index, values.get(index).add(row.getAmount()));
        }
        List<Month> result = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            YearMonth month = first.plusMonths(i);
            BigDecimal balance = income.get(i).subtract(expenses.get(i));
            result.add(new Month(month.getYear(), month.getMonthValue(), income.get(i), expenses.get(i),
                    balance, percent(balance, income.get(i))));
        }
        return result;
    }

    static int index(YearMonth first, int year, int month) {
        return Math.toIntExact(MONTHS.between(first, YearMonth.of(year, month)));
    }

    static List<BigDecimal> zeros(int size) {
        return new ArrayList<>(java.util.Collections.nCopies(size, ZERO));
    }

    /** Średnie obejmują cały zakres. Najlepszy i najsłabszy miesiąc wymagają przynajmniej jednej operacji. */
    static Trends trends(String currency, List<Month> series) {
        BigDecimal income = ZERO, expenses = ZERO;
        Month best = null, worst = null;
        for (Month m : series) {
            income = income.add(m.income());
            expenses = expenses.add(m.expenses());
            if (m.income().signum() == 0 && m.expenses().signum() == 0) continue;
            if (best == null || m.balance().compareTo(best.balance()) > 0) best = m;
            if (worst == null || m.balance().compareTo(worst.balance()) < 0) worst = m;
        }
        BigDecimal balance = income.subtract(expenses);
        int n = series.size();
        return new Trends(currency, series, average(income, n), average(expenses, n),
                average(balance, n), percent(balance, income), best, worst);
    }

    static Row row(Long id, String name, String color, List<BigDecimal> amounts) {
        List<Cell> cells = new ArrayList<>();
        BigDecimal sum = ZERO, previous = null;
        for (BigDecimal amount : amounts) {
            sum = sum.add(amount);
            cells.add(new Cell(amount, previous == null ? null : change(amount, previous),
                    previous != null && previous.signum() == 0 && amount.signum() != 0));
            previous = amount;
        }
        return new Row(id, name, color, cells, average(sum, amounts.size()), sum);
    }
}
