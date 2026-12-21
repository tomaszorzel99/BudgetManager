package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.BalanceAtDateDTO;
import com.personalfinance.BudgetManager.Model.*;
import com.personalfinance.BudgetManager.Repositories.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static java.math.BigDecimal.ZERO;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HistoricalBalanceService {

    private final AccountRepository accountRepository;
    private final ReportTotalsRepository reports;
    private final LoanRepository loanRepository;

    private List<Account> accounts(Collection<Long> groups) {
        return groups.isEmpty() ? List.of() : accountRepository.findForHistoricalReport(groups);
    }

    String currencyFor(Collection<Long> groups, String requested) {
        return resolveCurrency(requested == null ? accounts(groups) : List.of(), requested);
    }

    private String resolveCurrency(List<Account> accounts, String requested) {
        if (requested != null) {
            String code = requested.trim().toUpperCase(Locale.ROOT);
            if (!code.matches("[A-Z]{3}")) throw new IllegalArgumentException("Invalid currency");
            return code;
        }
        List<String> codes = accounts.stream().map(a -> a.getCurrency().toUpperCase(Locale.ROOT))
                .distinct().toList();
        if (codes.size() > 1) throw new IllegalArgumentException("Select the report currency");
        return codes.isEmpty() ? null : codes.getFirst();
    }

    /** Bieżące sumy w zakładce Konta. Jedno zapytanie, osobno dla każdej waluty. */
    public Map<String, BalanceAtDateDTO> currentByCurrency(Collection<Long> groups) {
        Map<String, List<Ledger>> byCurrency = new TreeMap<>();
        for (Account a : accounts(groups)) {
            if (a.getDeletedAt() == null) {
                byCurrency.computeIfAbsent(a.getCurrency().toUpperCase(Locale.ROOT),
                        k -> new ArrayList<>()).add(new Ledger(a));
            }
        }
        LocalDate today = LocalDate.now();
        Map<String, BalanceAtDateDTO> result = new TreeMap<>();
        byCurrency.forEach((code, rows) -> result.put(code, snapshot(rows, code, today, today, false)));
        return result;
    }

    public record ReportBalances(BalanceAtDateDTO current, List<BalanceAtDateDTO> history) {
        public BalanceAtDateDTO selected() { return history.getLast(); }
    }

    public ReportBalances history(Collection<Long> groups, YearMonth month, int months, String requested) {
        LocalDate today = LocalDate.now();
        if (months < 1 || months > 36 || month.isAfter(YearMonth.from(today))) {
            throw new IllegalArgumentException("Invalid balance history range");
        }
        LocalDate end = month.equals(YearMonth.from(today)) ? today : month.atEndOfMonth();
        List<Account> all = accounts(groups);
        String currency = resolveCurrency(all, requested);
        Map<Long, Ledger> ledgers = new HashMap<>();
        for (Account a : all) {
            if (a.getCurrency().equalsIgnoreCase(currency)) ledgers.put(a.getId(), new Ledger(a));
        }

        // Do porównania pierwszego miesiąca potrzebny jest jeszcze jeden stan początkowy.
        LocalDate start = month.minusMonths(months).atEndOfMonth();
        loadOperations(ledgers, start);
        Collection<Ledger> rows = ledgers.values();
        BalanceAtDateDTO current = snapshot(rows, currency, today, today, end.equals(today));
        List<BalanceAtDateDTO> points = new ArrayList<>();
        points.add(end.equals(today) ? current : snapshot(rows, currency, end, today, false));
        for (int i = 1; i <= months; i++) {
            points.add(snapshot(rows, currency, month.minusMonths(i).atEndOfMonth(), today, false));
        }
        List<BalanceAtDateDTO> result = new ArrayList<>(months);
        for (int i = months - 1; i >= 0; i--) {
            result.add(points.get(i).comparedWith(points.get(i + 1), points.getFirst()));
        }
        return new ReportBalances(current, List.copyOf(result));
    }

    private void loadOperations(Map<Long, Ledger> rows, LocalDate start) {
        if (rows.isEmpty()) return;
        List<Long> ids = List.copyOf(rows.keySet());
        var createdSince = start.plusDays(1).atStartOfDay();
        for (var t : reports.entries(ids, start, createdSince)) {
            Ledger row = rows.get(t.getAccountId());
            row.record(t.getBookingDate(), t.getKind().signed(t.getAmount()), start);
            if (t.getKind() == CategoryType.LIABILITY_OPENING &&
                    (row.opening == null || t.getBookingDate().isBefore(row.opening.getBookingDate()))) {
                row.opening = t;
            }
        }
        for (var t : reports.movements(ids, start, createdSince)) {
            Ledger from = rows.get(t.getSourceId());
            Ledger to = rows.get(t.getTargetId());
            if (from != null) from.record(t.getBookingDate(), t.getSent().negate(), start);
            if (to != null) to.record(t.getBookingDate(), t.getReceived(), start);
        }
        List<Long> loanIds = rows.values().stream().filter(r -> r.opening != null)
                .map(r -> r.account.getId()).toList();
        if (!loanIds.isEmpty()) {
            for (Loan loan : loanRepository.findByAccountIds(loanIds)) {
                rows.get(loan.getAccount().getId()).loan = loan;
            }
        }
    }

    private BalanceAtDateDTO snapshot(Collection<Ledger> rows, String currency, LocalDate date,
                                      LocalDate today, boolean includeDaily) {
        Map<AccountType, BigDecimal> totals = new EnumMap<>(AccountType.class);
        BigDecimal available = ZERO;
        List<BigDecimal> daily = includeDaily
                ? new ArrayList<>(Collections.nCopies(today.getDayOfMonth() + 1, ZERO)) : List.of();
        boolean live = date.equals(today);
        for (Ledger row : rows) {
            Account a = row.account;
            if (live && a.getDeletedAt() != null) continue;
            BigDecimal balance = live ? row.balance : row.rewind(date);
            totals.merge(a.getAccountType(), balance, BigDecimal::add);
            if (Boolean.TRUE.equals(a.getAvailableForSpending()) && !a.isLiability() && !a.isProperty()) {
                available = available.add(balance);
                // Pierwszy punkt to saldo przed początkiem miesiąca, ostatni to stan kont teraz.
                // Po tym kroku następny odczyt i tak dotyczy końca poprzedniego miesiąca.
                if (includeDaily) {
                    int last = daily.size() - 1;
                    daily.set(last, daily.get(last).add(balance));
                    for (int i = last - 1; i >= 0; i--) {
                        LocalDate day = today.minusDays(last - i);
                        daily.set(i, daily.get(i).add(row.rewind(day)));
                    }
                }
            }
        }
        return new BalanceAtDateDTO(date, currency, totals, available, null, null, null, daily);
    }

    // Jeden obiekt na konto i żądanie. Odwiedzamy daty wyłącznie od najnowszej do najstarszej.
    private static final class Ledger {
        private final Account account;
        private BigDecimal balance;
        private LocalDate firstKnown;
        private final NavigableMap<LocalDate, BigDecimal> changes = new TreeMap<>();
        private Loan loan;
        private ReportTotalsRepository.Entry opening;

        Ledger(Account account) {
            this.account = account;
            balance = Objects.requireNonNullElse(account.getBalance(), ZERO);
            firstKnown = account.getCreatedAt() == null ? null : account.getCreatedAt().toLocalDate();
        }

        void record(LocalDate date, BigDecimal amount, LocalDate start) {
            if (firstKnown == null || date.isBefore(firstKnown)) firstKnown = date;
            if (date.isAfter(start)) changes.merge(date, amount, BigDecimal::add);
        }

        BigDecimal rewind(LocalDate date) {
            // Tak samo jak w historii konta, saldo sprzed zapisanych wpisów nie znika.
            // Operacja z ostatniego dnia miesiąca pozostaje w saldzie tego miesiąca.
            while (!changes.isEmpty() && changes.lastKey().isAfter(date)) {
                balance = balance.subtract(changes.pollLastEntry().getValue());
            }
            if (loan != null && date.isBefore(opening.getBookingDate())) {
                return LoanCalculator.estimatedOutstanding(loan, opening.getBookingDate(),
                        opening.getAmount(), date).negate();
            }
            if (firstKnown != null && date.isBefore(firstKnown)) return ZERO;
            if (account.getDeletedAt() != null && !date.isBefore(account.getDeletedAt().toLocalDate())) return ZERO;
            return balance;
        }
    }
}
