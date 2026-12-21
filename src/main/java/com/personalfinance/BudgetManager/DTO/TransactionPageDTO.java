package com.personalfinance.BudgetManager.DTO;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record TransactionPageDTO(List<TransactionDTO> content,
                                 int page,
                                 int size,
                                 long totalElements,
                                 int totalPages,
                                 List<CurrencyTotalsDTO> totals,
                                 Map<LocalDate, Map<String, BigDecimal>> dailyTotals) {
}