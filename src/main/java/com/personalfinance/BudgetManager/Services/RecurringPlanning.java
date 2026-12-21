package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.PlanningDTO.Recurring;
import com.personalfinance.BudgetManager.DTO.PlanningDTO.Reminders;
import com.personalfinance.BudgetManager.DTO.RecurringTransactionDTO;
import com.personalfinance.BudgetManager.DTO.UpcomingPaymentDTO;
import com.personalfinance.BudgetManager.Model.RecurrenceFrequency;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.percent;
import static com.personalfinance.BudgetManager.Model.CategoryType.*;
import static java.math.BigDecimal.ZERO;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.MONTHS;
import static java.time.temporal.TemporalAdjusters.*;

final class RecurringPlanning {
    private RecurringPlanning() {}

    private static final Comparator<UpcomingPaymentDTO> ORDER = Comparator.comparing(UpcomingPaymentDTO::date)
            .thenComparing(UpcomingPaymentDTO::recurringId);

    static BigDecimal monthly(BigDecimal amount, RecurrenceFrequency frequency) {
        int perYear = switch (frequency) {
            case WEEKLY -> 52;
            case BIWEEKLY -> 26;
            case MONTHLY -> 12;
            case QUARTERLY -> 4;
            case YEARLY -> 1;
        };
        return amount.multiply(BigDecimal.valueOf(perYear)).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
    }

    private static boolean withinEnd(RecurringTransactionDTO r, LocalDate date) {
        return r.endDate() == null || !date.isAfter(r.endDate());
    }

    private static UpcomingPaymentDTO event(RecurringTransactionDTO r, LocalDate date, LocalDate today) {
        String name = r.description() != null ? r.description()
                : r.subcategoryName() != null ? r.subcategoryName() : r.categoryName();
        return new UpcomingPaymentDTO(r.id(), date, r.type(), r.amount(), r.currency(), name, r.categoryName(),
                r.categoryColor(), r.accountName(), r.autoPost(), date.isBefore(today), date.equals(r.nextDate()));
    }

    // Przeskok do miesiąca lub tygodnia tuż przed zakresem. Kolejne terminy liczy ten sam
    // kalendarz co księgowanie, z zachowaniem np. 31. dnia po krótszym miesiącu.
    private static LocalDate firstDate(RecurringTransactionDTO r, LocalDate start) {
        LocalDate d = r.nextDate();
        if (!d.isBefore(start)) return d;
        int step = switch (r.frequency()) {
            case WEEKLY -> 7;
            case BIWEEKLY -> 14;
            case MONTHLY -> 1;
            case QUARTERLY -> 3;
            case YEARLY -> 12;
        };
        if (r.frequency() == RecurrenceFrequency.WEEKLY || r.frequency() == RecurrenceFrequency.BIWEEKLY) {
            d = d.plusDays(DAYS.between(d, start) / step * step);
        } else {
            long periods = MONTHS.between(YearMonth.from(d), YearMonth.from(start)) / step;
            if (periods > 1) d = d.plusMonths((periods - 1) * step);
        }
        while (d.isBefore(start)) d = r.frequency().next(d, r.startDate());
        return d;
    }

    static List<UpcomingPaymentDTO> events(List<RecurringTransactionDTO> rows, LocalDate start,
                                           LocalDate finish, LocalDate today) {
        if (finish.isBefore(start) || DAYS.between(start, finish) > 400) {
            throw new IllegalArgumentException("Invalid date range (max 400 days)");
        }
        List<UpcomingPaymentDTO> result = new ArrayList<>();
        for (var r : rows) {
            if (!r.active() || !withinEnd(r, start) || r.nextDate().isAfter(finish)) continue;
            LocalDate d = firstDate(r, start);
            while (!d.isAfter(finish) && withinEnd(r, d)) {
                result.add(event(r, d, today));
                if (d.equals(finish)) break;
                d = r.frequency().next(d, r.startDate());
            }
        }
        result.sort(ORDER);
        return result;
    }

    private static List<RecurringTransactionDTO> overdue(List<RecurringTransactionDTO> rows, LocalDate today) {
        return rows.stream().filter(r -> r.active() && r.nextDate().isBefore(today) && withinEnd(r, r.nextDate()))
                .sorted(Comparator.comparing(RecurringTransactionDTO::nextDate).thenComparing(RecurringTransactionDTO::id))
                .toList();
    }

    static Reminders reminders(String currency, List<RecurringTransactionDTO> rows, LocalDate today) {
        var late = overdue(rows, today);
        var list = new ArrayList<UpcomingPaymentDTO>();
        late.forEach(r -> list.add(event(r, r.nextDate(), today)));
        list.addAll(events(rows, today, today.plusDays(13), today));
        return new Reminders(currency, late.size(), list.stream().limit(5).toList());
    }

    static Recurring summary(String currency, List<RecurringTransactionDTO> rows, YearMonth month, LocalDate today) {
        LocalDate start = month.atDay(1).with(previousOrSame(DayOfWeek.MONDAY));
        LocalDate finish = month.atEndOfMonth().with(nextOrSame(DayOfWeek.SUNDAY));
        var calendar = events(rows, start, finish, today);
        var next = events(rows, today, today.plusDays(29), today);
        BigDecimal expenses = ZERO, income = ZERO, expenses30 = ZERO, income30 = ZERO;
        long expenseCount = 0, incomeCount = 0;
        for (var r : rows) {
            if (!r.active() || !withinEnd(r, today) || !withinEnd(r, r.nextDate())) continue;
            if (r.type() == EXPENSE) {
                expenses = expenses.add(r.monthlyEstimate());
                expenseCount++;
            } else if (r.type() == INCOME) {
                income = income.add(r.monthlyEstimate());
                incomeCount++;
            }
        }
        UpcomingPaymentDTO nextExpense = null;
        for (var event : next) {
            if (event.type() == EXPENSE) {
                expenses30 = expenses30.add(event.amount());
                if (nextExpense == null) nextExpense = event;
            } else if (event.type() == INCOME) {
                income30 = income30.add(event.amount());
            }
        }
        return new Recurring(currency, today, rows, overdue(rows, today), calendar, next, nextExpense,
                income, expenses, income.subtract(expenses), percent(expenses, income),
                incomeCount, expenseCount, expenses30, income30);
    }
}
