package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.*;
import com.personalfinance.BudgetManager.Exception.UserException;
import com.personalfinance.BudgetManager.Model.User;
import com.personalfinance.BudgetManager.Repositories.ReportTotalsRepository;
import com.personalfinance.BudgetManager.Repositories.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportService {
    private final UserRepository userRepository;
    private final HistoricalBalanceService balances;
    private final ReportTotalsRepository totals;
    private static final LocalDate BEGINNING = LocalDate.of(1000, 1, 1);

    public Map<String, BalanceAtDateDTO> getCurrentBalances(String email, Long groupId) {
        return balances.currentByCurrency(groupIds(email, groupId));
    }

    public List<BalanceAtDateDTO> getBalanceHistory(String email, int month, int year, int months,
                                                    Long groupId, String currency) {
        return balances.history(groupIds(email, groupId), checkedMonth(month, year), months, currency).history();
    }

    public MonthlyReportDTO getMonthlyReport(String email, int month, int year, Long groupId, String currency) {
        List<Long> groups = groupIds(email, groupId);
        YearMonth period = checkedMonth(month, year);
        String code = balances.currencyFor(groups, currency);
        return monthly(period, read(groups, code, period.atDay(1), period.atEndOfMonth()));
    }

    public CumulativeReportDTO getCumulativeReport(String email, int month, int year, Long groupId, String currency) {
        List<Long> groups = groupIds(email, groupId);
        YearMonth period = checkedMonth(month, year);
        var points = balances.history(groups, period, 1, currency);
        var selected = points.selected();
        return cumulative(period, points, read(groups, selected.currency(), BEGINNING, selected.balanceDate()));
    }

    public ComprehensiveReportDTO getComprehensiveReport(String email, int month, int year, Long groupId,
                                                         String currency) {
        List<Long> groups = groupIds(email, groupId);
        YearMonth period = checkedMonth(month, year);
        var points = balances.history(groups, period, 1, currency);
        var selected = points.selected();
        Totals one = read(groups, selected.currency(), period.atDay(1), period.atEndOfMonth());
        Totals all = read(groups, selected.currency(), BEGINNING, selected.balanceDate());
        return ComprehensiveReportDTO.builder()
                .month(month).year(year)
                .balance(selected)
                .firstFlowDate(all.flows().getFirstDate())
                .monthly(monthly(period, one))
                .cumulative(cumulative(period, points, all))
                .deposits(one.in().getSavings().add(one.in().getInvestments()))
                .withdrawals(one.out().getSavings().add(one.out().getInvestments()))
                .build();
    }

    private record Totals(ReportTotalsRepository.Flows flows, ReportTotalsRepository.Savings in,
                          ReportTotalsRepository.Savings out, ReportTotalsRepository.Payments payments) {}

    private Totals read(List<Long> groups, String currency, LocalDate from, LocalDate to) {
        return new Totals(totals.flows(groups, currency, from, to),
                totals.incoming(groups, currency, from, to), totals.outgoing(groups, currency, from, to),
                totals.payments(groups, currency, from, to));
    }

    private MonthlyReportDTO monthly(YearMonth period, Totals t) {
        var f = t.flows();
        var p = t.payments();
        BigDecimal netSavings = t.in().getSavings().subtract(t.out().getSavings());
        BigDecimal principal = p.getPrincipal().add(p.getOverpayments());
        return MonthlyReportDTO.builder()
                .month(period.getMonthValue()).year(period.getYear())
                .income(f.getIncome()).expenses(f.getExpenses())
                .transfersToSavings(t.in().getSavings()).transfersFromSavings(t.out().getSavings())
                .netSavingsThisMonth(netSavings)
                .monthlyBalance(f.getIncome().subtract(f.getExpenses()))
                .loanPrincipalRepaid(p.getPrincipal()).loanOverpayments(p.getOverpayments())
                .loanDisbursements(p.getDisbursements()).loanCosts(f.getCosts()).loanSubsidy(p.getSubsidy())
                .totalOutflow(f.getExpenses().add(principal))
                .wealthBuilt(netSavings.add(principal).subtract(p.getDisbursements()))
                .build();
    }

    private CumulativeReportDTO cumulative(YearMonth period, HistoricalBalanceService.ReportBalances points, Totals t) {
        var h = points.selected();
        var current = points.current();
        var f = t.flows();
        var p = t.payments();
        return CumulativeReportDTO.builder()
                .month(period.getMonthValue()).year(period.getYear())
                .totalIncome(f.getIncome()).totalExpense(f.getExpenses())
                .totalTransfersToSavings(t.in().getSavings()).totalTransfersFromSavings(t.out().getSavings())
                .netTransfersToSavings(t.in().getSavings().subtract(t.out().getSavings()))
                .theoreticalNetIncome(f.getIncome().subtract(f.getExpenses()))
                .currentAvailableBalance(current.availableBalance())
                .currentSavingsBalance(current.savingsBalance())
                .currentInvestmentBalance(current.investmentBalance())
                .currentTotalBalance(current.totalBalance())
                .currentAssets(current.totalAssets())
                .currentLiabilities(current.liabilitiesBalance().negate())
                .currentNetWorth(current.totalBalance())
                .currentPropertyValue(current.propertyBalance())
                .currentLiquidNetWorth(current.liquidBalance())
                .balanceDate(h.balanceDate()).balanceCurrency(h.currency())
                .totalBalanceAtDate(h.totalBalance())
                .savingsBalanceAtDate(h.savingsBalance())
                .investmentBalanceAtDate(h.investmentBalance())
                .liabilitiesAtDate(h.liabilitiesBalance().negate())
                .propertyAtDate(h.propertyBalance())
                .totalLoanPrincipalRepaid(p.getPrincipal().add(p.getOverpayments()))
                .totalLoanOverpayments(p.getOverpayments())
                .totalLoanCosts(f.getCosts()).totalLoanSubsidy(p.getSubsidy())
                .build();
    }

    List<Long> groupIds(String email, Long groupId) {
        User user = userRepository.findByEmail(email).orElseThrow(() -> new UserException(email));
        if (groupId == null) return CategoryService.groupIds(user);
        if (user.getUserGroups().stream().noneMatch(g -> g.getId().equals(groupId))) {
            throw new AccessDeniedException("No access to this group");
        }
        return List.of(groupId);
    }

    YearMonth checkedMonth(int month, int year) {
        if (month < 1 || month > 12 || year < 1 || year > 9999) {
            throw new IllegalArgumentException("Invalid month or year");
        }
        YearMonth period = YearMonth.of(year, month);
        if (period.isAfter(YearMonth.now())) {
            throw new IllegalArgumentException("Future months are not available in reports");
        }
        return period;
    }
}
