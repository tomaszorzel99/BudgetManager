package com.personalfinance.BudgetManager.Repositories;

import com.personalfinance.BudgetManager.Model.Account;
import com.personalfinance.BudgetManager.Model.CategoryType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Odczyty raportowe z istniejących tabel. Waluta dotyczy zawsze właściwej strony przelewu. */
public interface ReportTotalsRepository extends Repository<Account, Long> {

    // Dla kont założonych po początku wykresu uwzględniamy także wcześniejsze,
    // wprowadzone wstecz operacje. Dla starszych kont wystarczą nowsze wpisy.
    interface Entry {
        Long getAccountId();
        LocalDate getBookingDate();
        CategoryType getKind();
        BigDecimal getAmount();
    }

    @Query("""
            select a.id as accountId, t.transactionDate as bookingDate, t.type as kind, t.amount as amount
            from Transaction t join t.account a
            where a.id in :ids and (t.transactionDate > :start or a.createdAt >= :createdSince)
            """)
    List<Entry> entries(@Param("ids") List<Long> ids, @Param("start") LocalDate start,
                        @Param("createdSince") LocalDateTime createdSince);

    interface Movement {
        Long getSourceId();
        Long getTargetId();
        LocalDate getBookingDate();
        BigDecimal getSent();
        BigDecimal getReceived();
    }

    @Query("""
            select f.id as sourceId, a.id as targetId, t.transferDate as bookingDate,
                   t.amount as sent, t.receivedAmount as received
            from Transfer t join t.fromAccount f join t.toAccount a
            where (f.id in :ids and (t.transferDate > :start or f.createdAt >= :createdSince))
               or (a.id in :ids and (t.transferDate > :start or a.createdAt >= :createdSince))
            """)
    List<Movement> movements(@Param("ids") List<Long> ids, @Param("start") LocalDate start,
                             @Param("createdSince") LocalDateTime createdSince);

    interface Flows {
        BigDecimal getIncome();
        BigDecimal getExpenses();
        BigDecimal getCosts();
        LocalDate getFirstDate();
    }

    @Query("""
            select coalesce(sum(case when t.type = com.personalfinance.BudgetManager.Model.CategoryType.INCOME
                                      then t.amount else 0 end), 0) as income,
                   coalesce(sum(case when t.type = com.personalfinance.BudgetManager.Model.CategoryType.EXPENSE
                                      then t.amount else 0 end), 0) as expenses,
                   coalesce(sum(case when t.type = com.personalfinance.BudgetManager.Model.CategoryType.EXPENSE
                                      and c.systemKey = 'LOAN_COSTS' then t.amount else 0 end), 0) as costs,
                   min(t.transactionDate) as firstDate
            from Transaction t join t.account a join t.category c
            where a.group.id in :ids and upper(a.currency) = :currency
              and t.transactionDate between :start and :finish
              and t.type in (com.personalfinance.BudgetManager.Model.CategoryType.INCOME,
                             com.personalfinance.BudgetManager.Model.CategoryType.EXPENSE)
            """)
    Flows flows(@Param("ids") List<Long> ids, @Param("currency") String currency,
                @Param("start") LocalDate start, @Param("finish") LocalDate finish);

    interface Savings {
        BigDecimal getSavings();
        BigDecimal getInvestments();
    }

    @Query("""
            select coalesce(sum(case when a.accountType = com.personalfinance.BudgetManager.Model.AccountType.SAVINGS
                                      then t.receivedAmount else 0 end), 0) as savings,
                   coalesce(sum(case when a.accountType = com.personalfinance.BudgetManager.Model.AccountType.INVESTMENT
                                      then t.receivedAmount else 0 end), 0) as investments
            from Transfer t join t.toAccount a
            where a.group.id in :ids and upper(a.currency) = :currency and t.transferDate between :start and :finish
            """)
    Savings incoming(@Param("ids") List<Long> ids, @Param("currency") String currency,
                     @Param("start") LocalDate start, @Param("finish") LocalDate finish);

    @Query("""
            select coalesce(sum(case when a.accountType = com.personalfinance.BudgetManager.Model.AccountType.SAVINGS
                                      then t.amount else 0 end), 0) as savings,
                   coalesce(sum(case when a.accountType = com.personalfinance.BudgetManager.Model.AccountType.INVESTMENT
                                      then t.amount else 0 end), 0) as investments
            from Transfer t join t.fromAccount a
            where a.group.id in :ids and upper(a.currency) = :currency and t.transferDate between :start and :finish
            """)
    Savings outgoing(@Param("ids") List<Long> ids, @Param("currency") String currency,
                     @Param("start") LocalDate start, @Param("finish") LocalDate finish);

    interface Payments {
        BigDecimal getPrincipal();
        BigDecimal getOverpayments();
        BigDecimal getDisbursements();
        BigDecimal getSubsidy();
    }

    @Query("""
            select coalesce(sum(case when p.kind = com.personalfinance.BudgetManager.Model.LoanPaymentKind.INSTALLMENT
                                      then p.principalAmount else 0 end), 0) as principal,
                   coalesce(sum(case when p.kind = com.personalfinance.BudgetManager.Model.LoanPaymentKind.OVERPAYMENT
                                      then p.principalAmount else 0 end), 0) as overpayments,
                   coalesce(sum(case when p.kind = com.personalfinance.BudgetManager.Model.LoanPaymentKind.DISBURSEMENT
                                      then p.principalAmount else 0 end), 0) as disbursements,
                   coalesce(sum(p.subsidyAmount), 0) as subsidy
            from LoanPayment p join p.loan.account a
            where a.group.id in :ids and upper(a.currency) = :currency and p.paymentDate between :start and :finish
            """)
    Payments payments(@Param("ids") List<Long> ids, @Param("currency") String currency,
                      @Param("start") LocalDate start, @Param("finish") LocalDate finish);
}
