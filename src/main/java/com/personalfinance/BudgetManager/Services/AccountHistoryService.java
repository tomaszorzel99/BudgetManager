package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.AccountHistoryDTO;
import com.personalfinance.BudgetManager.DTO.AccountHistoryPageDTO;
import com.personalfinance.BudgetManager.DTO.AccountHistoryPageDTO.Point;
import com.personalfinance.BudgetManager.DTO.AccountHistoryPageDTO.Summary;
import com.personalfinance.BudgetManager.Exception.AccountException;
import com.personalfinance.BudgetManager.Model.Account;
import com.personalfinance.BudgetManager.Repositories.AccountHistoryRepository;
import com.personalfinance.BudgetManager.Repositories.AccountHistoryRepository.Day;
import com.personalfinance.BudgetManager.Repositories.AccountHistoryRepository.Row;
import com.personalfinance.BudgetManager.Repositories.AccountRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static java.math.BigDecimal.ZERO;

@Service
@Transactional(readOnly = true)
public class AccountHistoryService {

    private final AccountRepository accounts;
    private final AccountHistoryRepository history;

    public AccountHistoryService(AccountRepository accounts, AccountHistoryRepository history) {
        this.accounts = accounts;
        this.history = history;
    }

    private Account visible(Long accountId, Long userId) {
        Account account = accounts.findById(accountId).orElseThrow(() -> new AccountException(accountId));
        if (account.getGroup().getUsers().stream().noneMatch(u -> u.getId().equals(userId))) {
            throw new AccessDeniedException("No access to this account");
        }
        return account;
    }

    /** Dotychczasowy kontrakt dla klientów korzystających z pełnej historii, od najstarszej operacji. */
    public AccountHistoryDTO getHistory(Long accountId, Long userId) {
        Account account = visible(accountId, userId);
        BigDecimal current = account.getBalance();
        var rows = history.page(accountId, null, current, 0, Integer.MAX_VALUE);
        var entries = rows.reversed().stream().map(Row::entry).toList();
        BigDecimal opening = entries.isEmpty() ? current
                : entries.getFirst().balance().subtract(entries.getFirst().amount());
        return new AccountHistoryDTO(accountId, account.getName(), account.getCurrency(), current, opening, entries);
    }

    public AccountHistoryPageDTO page(Long accountId, Long userId, String period, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("Page must be >= 0 and size 1-100");
        LocalDate today = LocalDate.now();
        LocalDate start = startDate(period, today);
        Account account = visible(accountId, userId);
        BigDecimal current = account.getBalance();
        var rows = history.page(accountId, start, current, (long) page * size, size);
        long total = rows.isEmpty() ? 0 : rows.getFirst().count();
        String revision = today + "/" + account.getVersion() + "/" + total + "/"
                + (rows.isEmpty() ? "" : rows.getFirst().lastUpdate());
        Summary summary = page == 0 ? summarize(history.days(accountId, start), start, today, current) : null;
        return new AccountHistoryPageDTO(accountId, account.getName(), account.getCurrency(), period,
                revision, page, size, (long) page * size + rows.size() < total, summary,
                rows.stream().map(Row::entry).toList());
    }

    static LocalDate startDate(String period, LocalDate today) {
        return switch (period) {
            case "3m" -> today.minusMonths(3);
            case "12m" -> today.minusMonths(12);
            case "all" -> null;
            default -> throw new IllegalArgumentException("Wybierz 3 miesiące, 12 miesięcy lub całą historię.");
        };
    }

    static Summary summarize(List<Day> days, LocalDate start, LocalDate today, BigDecimal current) {
        BigDecimal inflow = ZERO, outflow = ZERO;
        long count = 0;
        for (Day day : days) {
            inflow = inflow.add(day.inflow());
            outflow = outflow.add(day.outflow());
            count += day.count();
        }
        BigDecimal change = inflow.subtract(outflow);
        BigDecimal opening = current.subtract(change);
        // Saldo konta uwzględnia również wpisy już zaksięgowane z przyszłą datą.
        LocalDate end = !days.isEmpty() && days.getLast().date().isAfter(today) ? days.getLast().date() : today;
        LocalDate from = start != null ? start : days.isEmpty() ? today : days.getFirst().date();
        boolean monthly = from.isBefore(end.minusYears(2));
        List<Point> points = new ArrayList<>();
        points.add(new Point(from.minusDays(1), opening));
        BigDecimal balance = opening;
        for (Day day : days) {
            balance = balance.add(day.inflow()).subtract(day.outflow());
            LocalDate date = day.date();
            if (monthly && date.isBefore(end)) {
                date = YearMonth.from(date).atEndOfMonth();
                if (date.isAfter(end)) date = end;
            }
            if (points.getLast().date().equals(date)) points.removeLast();
            points.add(new Point(date, balance));
        }
        if (points.getLast().date().isBefore(end)) points.add(new Point(end, current));
        return new Summary(from, today, end, count, opening, current, inflow, outflow, change,
                monthly, List.copyOf(points));
    }
}
