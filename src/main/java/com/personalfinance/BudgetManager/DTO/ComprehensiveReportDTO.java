package com.personalfinance.BudgetManager.DTO;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Builder
public class ComprehensiveReportDTO {
    private int month;
    private int year;
    private MonthlyReportDTO monthly;
    private CumulativeReportDTO cumulative;
    private BalanceAtDateDTO balance;
    private LocalDate firstFlowDate;
    // Kafelek miesięczny uwzględnia przelewy na oszczędności i inwestycje.
    private BigDecimal deposits;
    private BigDecimal withdrawals;
    public BigDecimal getNetDeposits() { return deposits.subtract(withdrawals); }
}
