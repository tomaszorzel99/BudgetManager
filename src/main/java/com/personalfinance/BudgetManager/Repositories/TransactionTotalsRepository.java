package com.personalfinance.BudgetManager.Repositories;

import com.personalfinance.BudgetManager.DTO.CurrencyTotalsDTO;
import com.personalfinance.BudgetManager.Model.Transaction;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface TransactionTotalsRepository {

    List<CurrencyTotalsDTO> totalsByCurrency(Specification<Transaction> spec);

    Map<LocalDate, Map<String, BigDecimal>> dailyTotals(Specification<Transaction> spec, List<LocalDate> dates);
}