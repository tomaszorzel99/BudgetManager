package com.personalfinance.BudgetManager.DTO;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Kolejne strony zawierają wyłącznie operacje. Podsumowanie dotyczy całego wybranego okresu. */
public record AccountHistoryPageDTO(Long accountId, String accountName, String currency, String period,
                                    String revision, int page, int size, boolean hasNext,
                                    Summary summary, List<AccountHistoryEntryDTO> entries) {

    public record Summary(LocalDate fromDate, LocalDate today, LocalDate endDate, long count,
                          BigDecimal openingBalance, BigDecimal currentBalance,
                          BigDecimal inflow, BigDecimal outflow, BigDecimal change,
                          boolean monthly, List<Point> points) {}

    public record Point(LocalDate date, BigDecimal balance) {}
}
