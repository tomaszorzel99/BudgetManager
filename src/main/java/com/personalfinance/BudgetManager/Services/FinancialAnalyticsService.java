package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.*;
import com.personalfinance.BudgetManager.Mapper.TransactionMapper;
import com.personalfinance.BudgetManager.Model.CategoryType;
import com.personalfinance.BudgetManager.Repositories.FinancialAnalyticsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import static com.personalfinance.BudgetManager.Model.CategoryType.*;
import static com.personalfinance.BudgetManager.Services.FinancialStatistics.change;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FinancialAnalyticsService {
    private final FinancialAnalyticsRepository repository;
    private final ReportService reports;
    private final HistoricalBalanceService balances;
    private final TransactionMapper mapper;
    private final BudgetService budgets;

    private record Scope(List<Long> groups, String currency, YearMonth month) {
        LocalDate finish() { return month.atEndOfMonth(); }
        YearMonth first(int count) { return month.minusMonths(count - 1L); }
    }

    private Scope scope(String email, Filter filter) {
        YearMonth month = reports.checkedMonth(filter.month(), filter.year());
        List<Long> groups = reports.groupIds(email, filter.groupId());
        return new Scope(groups, currency(filter.currency()), month);
    }

    private String currency(String code) {
        if (code == null) throw new IllegalArgumentException("Select the report currency");
        return balances.currencyFor(List.of(), code);
    }

    private List<Month> series(Scope scope, int length) {
        YearMonth first = scope.first(length);
        return FinancialStatistics.series(first, length, repository.months(scope.groups(), scope.currency(),
                first.atDay(1), scope.finish()));
    }

    public Trends trends(String email, Filter filter, int months) {
        if (months < 1 || months > 36) throw new IllegalArgumentException("Wybierz od 1 do 36 miesięcy.");
        Scope scope = scope(email, filter);
        return FinancialStatistics.trends(scope.currency(), series(scope, months));
    }

    public Categories categories(String email, Filter filter) {
        Scope scope = scope(email, filter);
        return categories(scope, scope.month().atDay(1));
    }

    private Categories categories(Scope scope, LocalDate start) {
        var items = repository.categories(scope.groups(), scope.currency(), start, scope.finish());
        return new Categories(scope.currency(), CategoryAnalytics.breakdown(items, INCOME),
                CategoryAnalytics.breakdown(items, EXPENSE));
    }

    public Cashflow cashflow(String email, Filter filter, String period) {
        Scope scope = scope(email, filter);
        LocalDate start = switch (period) {
            case "month" -> scope.month().atDay(1);
            case "ytd" -> scope.month().atDay(1).withDayOfYear(1);
            case "12m" -> scope.first(12).atDay(1);
            default -> throw new IllegalArgumentException("Nieznany okres przepływów.");
        };
        return CategoryAnalytics.cashflow(categories(scope, start));
    }

    public Comparison comparison(String email, Filter filter, int months, CategoryType type) {
        if (!Set.of(3, 6, 12).contains(months) || (type != EXPENSE && type != INCOME)) {
            throw new IllegalArgumentException("Wybierz przychody lub wydatki oraz 3, 6 albo 12 miesięcy.");
        }
        Scope scope = scope(email, filter);
        YearMonth first = scope.first(months);
        var data = repository.comparison(scope.groups(), scope.currency(), first.atDay(1), scope.finish(), type);
        return CategoryAnalytics.comparison(scope.currency(), type, first, months, data);
    }

    public Ranking topExpenses(String email, Filter filter, String period, String mode) {
        Scope scope = scope(email, filter);
        LocalDate start = switch (period) {
            case "month" -> scope.month().atDay(1);
            case "m3" -> scope.first(3).atDay(1);
            case "m12" -> scope.first(12).atDay(1);
            case "all" -> LocalDate.of(1000, 1, 1);
            default -> throw new IllegalArgumentException("Nieznany okres rankingu.");
        };
        var rows = switch (mode) {
            case "desc" -> repository.byDescription(scope.groups(), scope.currency(), start, scope.finish());
            case "sub" -> repository.bySubcategory(scope.groups(), scope.currency(), start, scope.finish());
            default -> throw new IllegalArgumentException("Nieznany tryb rankingu.");
        };
        return CategoryAnalytics.ranking(scope.currency(), mode.equals("desc"), rows);
    }

    public Dashboard dashboard(String email, Filter filter) {
        Scope scope = scope(email, filter);
        List<Month> months = series(scope, 12);
        Month current = months.getLast();
        Month previous = months.get(months.size() - 2);
        var expenses = CategoryAnalytics.breakdown(repository.categories(scope.groups(), scope.currency(),
                scope.month().atDay(1), scope.finish()), EXPENSE);
        var recent = repository.recent(scope.groups(), scope.currency(), scope.finish(), PageRequest.of(0, 5));
        return new Dashboard(scope.currency(), months, change(current.income(), previous.income()),
                change(current.expenses(), previous.expenses()), expenses, mapper.convertToListDTO(recent),
                repository.leadingAccounts(scope.groups(), scope.currency(), PageRequest.of(0, 6)));
    }

    // Budżety są osobiste. Ich dostępność jest niezależna od raportu transakcji grupy.
    public DashboardBudget dashboardBudget(Long userId, String requested) {
        var plan = budgets.summary(userId, null, null, requested);
        return new DashboardBudget(plan.currency(), plan.budgets(), plan.limit(), plan.spent(), plan.remaining().abs(),
                plan.percent(), plan.status(), plan.monthProgress());
    }
}
