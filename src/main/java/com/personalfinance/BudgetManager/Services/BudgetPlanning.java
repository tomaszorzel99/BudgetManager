package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.BudgetDTO;
import com.personalfinance.BudgetManager.DTO.PlanningDTO.BudgetSummary;
import com.personalfinance.BudgetManager.DTO.PlanningDTO.Suggestion;
import com.personalfinance.BudgetManager.Repositories.FinancialAnalyticsRepository.CategoryMonth;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.percent;
import static java.math.BigDecimal.ZERO;

final class BudgetPlanning {
    private BudgetPlanning() {}

    static String status(BigDecimal spent, BigDecimal limit) {
        if (spent.compareTo(limit) > 0) return "EXCEEDED";
        if (limit.signum() > 0 && spent.movePointRight(2).compareTo(limit.multiply(BudgetService.WARNING_THRESHOLD)) >= 0)
            return "WARNING";
        return "OK";
    }

    private static BigDecimal daily(BigDecimal amount, int days) {
        return amount.max(ZERO).divide(BigDecimal.valueOf(days), 2, RoundingMode.DOWN);
    }

    static BudgetSummary summary(List<BudgetDTO> budgets, String currency, YearMonth month,
                                 LocalDate today, Map<Long, BigDecimal> throughToday) {
        int days = month.lengthOfMonth();
        int comparison = month.compareTo(YearMonth.from(today));
        boolean current = comparison == 0;
        String period = current ? "CURRENT" : comparison < 0 ? "PAST" : "FUTURE";
        int elapsed = current ? today.getDayOfMonth() : comparison < 0 ? days : 0;
        int left = days - elapsed + 1;
        Map<Long, BigDecimal> byId = new HashMap<>();
        BigDecimal limit = ZERO, spent = ZERO, booked = ZERO;
        for (BudgetDTO b : budgets) {
            if (current) byId.put(b.id(), daily(b.remaining(), left));
            if (!currency.equalsIgnoreCase(b.currency())) continue;
            limit = limit.add(b.amount());
            spent = spent.add(b.spent());
            booked = booked.add(throughToday.getOrDefault(b.categoryId(), ZERO));
        }
        BigDecimal remaining = limit.subtract(spent);
        BigDecimal progress = current ? percent(BigDecimal.valueOf(elapsed), BigDecimal.valueOf(days)) : null;
        BigDecimal projected = null;
        String pace = null;
        if (current && limit.signum() > 0) {
            // Tempo i prognoza bazują na wpisach do dziś. Uwzględniamy także znane minimum za cały miesiąc.
            int direction = booked.multiply(BigDecimal.valueOf(days)).compareTo(limit.multiply(BigDecimal.valueOf(elapsed)));
            pace = direction < 0 ? "SLOWER" : direction > 0 ? "FASTER" : "ON_TRACK";
            projected = booked.multiply(BigDecimal.valueOf(days))
                    .divide(BigDecimal.valueOf(elapsed), 2, RoundingMode.HALF_UP).max(spent);
        }
        return new BudgetSummary(currency, month.getMonthValue(), month.getYear(), period, days, elapsed,
                budgets, limit, spent, remaining, percent(spent, limit), status(spent, limit), progress, pace,
                current && limit.signum() > 0 ? daily(remaining, left) : null, byId, projected);
    }

    static List<Suggestion> suggestions(List<CategoryMonth> rows, YearMonth selected, Set<Long> budgeted) {
        Map<Long, List<BigDecimal>> values = new LinkedHashMap<>();
        Map<Long, CategoryMonth> labels = new HashMap<>();
        YearMonth first = selected.minusMonths(3);
        for (CategoryMonth row : rows) {
            int index = FinancialStatistics.index(first, row.getYearNumber(), row.getMonthNumber());
            List<BigDecimal> series = values.computeIfAbsent(row.getCategoryId(), id -> FinancialStatistics.zeros(4));
            series.set(index, series.get(index).add(row.getAmount()));
            labels.put(row.getCategoryId(), row);
        }
        List<Suggestion> result = new ArrayList<>();
        values.forEach((id, series) -> {
            CategoryMonth info = labels.get(id);
            BigDecimal sum = series.get(0).add(series.get(1)).add(series.get(2));
            BigDecimal maximum = series.get(0).max(series.get(1)).max(series.get(2));
            // Zaokrąglamy w górę do dziesiątek dopiero po podzieleniu sumy trzech miesięcy.
            BigDecimal limit = sum.divide(BigDecimal.valueOf(30), 0, RoundingMode.CEILING)
                    .multiply(BigDecimal.TEN).max(BigDecimal.TEN);
            result.add(new Suggestion(id, info.getCategoryName(), info.getCategoryColor(),
                    series.get(3), FinancialStatistics.average(sum, 3), maximum, limit, budgeted.contains(id)));
        });
        result.sort(Comparator.comparing(Suggestion::average).reversed()
                .thenComparing(Suggestion::spent, Comparator.reverseOrder()).thenComparing(Suggestion::categoryId));
        return result;
    }
}
