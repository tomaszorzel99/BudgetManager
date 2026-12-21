package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.PlanningDTO.Goals;
import com.personalfinance.BudgetManager.DTO.SavingsGoalDTO;
import com.personalfinance.BudgetManager.Model.Account;
import com.personalfinance.BudgetManager.Model.SavingsGoal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.percent;
import static java.math.BigDecimal.ZERO;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;

final class GoalPlanning {
    private GoalPlanning() {}

    // Obliczenia dotyczą wyłącznie celów bieżącego użytkownika. Nie zapisujemy wyliczonych udziałów w bazie.
    static List<SavingsGoalDTO> calculate(List<SavingsGoal> goals, Collection<Long> groups, LocalDate today) {
        Map<Long, List<SavingsGoal>> byAccount = goals.stream()
                .filter(g -> available(g, groups)).collect(groupingBy(g -> g.getAccount().getId()));
        Map<Long, BigDecimal> shares = new HashMap<>();
        for (List<SavingsGoal> linked : byAccount.values()) {
            BigDecimal balance = linked.getFirst().getAccount().getBalance();
            shares.putAll(allocate(linked, balance));
        }
        List<SavingsGoalDTO> result = new ArrayList<>();
        for (SavingsGoal goal : goals) {
            Account a = goal.getAccount();
            boolean accessible = shares.containsKey(goal.getId());
            BigDecimal current = a == null ? goal.getSavedAmount().max(ZERO) : shares.getOrDefault(goal.getId(), ZERO);
            int count = accessible ? byAccount.get(a.getId()).size() : 0;
            result.add(toDTO(goal, current, count, today));
        }
        return result;
    }

    private static boolean available(SavingsGoal goal, Collection<Long> groups) {
        Account a = goal.getAccount();
        return a != null && a.getDeletedAt() == null && !a.isProperty() && !a.isLiability()
                && groups.contains(a.getGroup().getId()) && goal.getCurrency().equalsIgnoreCase(a.getCurrency());
    }

    private record Remainder(Long id, BigDecimal value) {}

    /** Metoda największych reszt. Przy identycznej reszcie pierwszeństwo ma niższe ID celu. */
    static Map<Long, BigDecimal> allocate(List<SavingsGoal> goals, BigDecimal balance) {
        BigDecimal total = goals.stream().map(SavingsGoal::getTargetAmount).reduce(ZERO, BigDecimal::add);
        BigDecimal pool = balance.max(ZERO).min(total).setScale(2, RoundingMode.UNNECESSARY);
        Map<Long, BigDecimal> result = new HashMap<>();
        List<Remainder> remainders = new ArrayList<>();
        BigDecimal left = pool;
        for (SavingsGoal goal : goals) {
            BigDecimal weighted = pool.multiply(goal.getTargetAmount());
            BigDecimal amount = total.signum() == 0 ? ZERO : weighted.divide(total, 2, RoundingMode.DOWN);
            result.put(goal.getId(), amount);
            left = left.subtract(amount);
            remainders.add(new Remainder(goal.getId(), weighted.subtract(amount.multiply(total))));
        }
        remainders.sort(comparing(Remainder::value).reversed().thenComparing(Remainder::id));
        int cents = left.movePointRight(2).intValueExact();
        for (int i = 0; i < cents; i++) {
            result.merge(remainders.get(i).id(), new BigDecimal("0.01"), BigDecimal::add);
        }
        return result;
    }

    private static SavingsGoalDTO toDTO(SavingsGoal goal, BigDecimal current, int count, LocalDate today) {
        BigDecimal target = goal.getTargetAmount();
        BigDecimal remaining = target.subtract(current).max(ZERO);
        boolean completed = remaining.signum() == 0;
        BigDecimal progress = completed ? new BigDecimal("100") : percent(current, target);
        Integer months = null;
        BigDecimal monthly = null;
        LocalDate date = goal.getTargetDate();
        if (date != null) {
            months = (int) Math.max(0, ChronoUnit.MONTHS.between(today.withDayOfMonth(1), date.withDayOfMonth(1)));
            if (!completed) monthly = remaining.divide(BigDecimal.valueOf(Math.max(1, months)), 2, RoundingMode.UP);
        }
        Account account = goal.getAccount();
        return new SavingsGoalDTO(goal.getId(), goal.getName(), target, goal.getSavedAmount(), current, remaining,
                progress, goal.getCurrency(), date, months, monthly,
                count == 0 ? null : account.getId(), count == 0 ? null : account.getName(),
                goal.getColor(), completed, goal.getCreatedAt(), account != null, count,
                !completed && date != null && date.isBefore(today));
    }

    static Goals summary(List<SavingsGoalDTO> all, String currency) {
        List<SavingsGoalDTO> goals = all.stream().filter(g -> currency.equalsIgnoreCase(g.currency()))
                .sorted(comparing(SavingsGoalDTO::completed)
                        .thenComparing(SavingsGoalDTO::targetDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(SavingsGoalDTO::id)).toList();
        List<String> currencies = all.stream().map(SavingsGoalDTO::currency).distinct().sorted().toList();
        BigDecimal saved = ZERO, target = ZERO, monthly = ZERO;
        long completed = 0;
        Set<Long> shared = new HashSet<>();
        for (SavingsGoalDTO goal : goals) {
            target = target.add(goal.targetAmount());
            saved = saved.add(goal.currentAmount().min(goal.targetAmount()));
            if (goal.monthlyNeeded() != null) monthly = monthly.add(goal.monthlyNeeded());
            if (goal.completed()) completed++;
            if (goal.goalsOnAccount() > 1) shared.add(goal.accountId());
        }
        return new Goals(currency, goals, currencies, saved, target, target.subtract(saved), percent(saved, target),
                monthly, completed, shared.size());
    }
}
