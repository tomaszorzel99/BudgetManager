package com.personalfinance.BudgetManager.Repositories;

import com.personalfinance.BudgetManager.Model.CategoryType;
import com.personalfinance.BudgetManager.Model.Transaction;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Dane do wykresów. Zakres zawsze wynika z konta transakcji, również po archiwizacji konta. */
public interface FinancialAnalyticsRepository extends Repository<Transaction, Long> {

    String SCOPE = """
            where a.group.id in :ids and upper(a.currency) = :currency
              and t.transactionDate between :start and :finish
            """;
    String FLOWS = SCOPE + """
              and t.type in (com.personalfinance.BudgetManager.Model.CategoryType.INCOME,
                             com.personalfinance.BudgetManager.Model.CategoryType.EXPENSE)
            """;

    interface MonthTotal {
        Integer getYearNumber();
        Integer getMonthNumber();
        CategoryType getKind();
        BigDecimal getAmount();
    }

    @Query("""
            select year(t.transactionDate) as yearNumber, month(t.transactionDate) as monthNumber,
                   t.type as kind, sum(t.amount) as amount
            from Transaction t join t.account a
            """ + FLOWS + """
            group by year(t.transactionDate), month(t.transactionDate), t.type
            """)
    List<MonthTotal> months(@Param("ids") List<Long> ids, @Param("currency") String currency,
                            @Param("start") LocalDate start, @Param("finish") LocalDate finish);

    interface CategoryInfo {
        Long getCategoryId();
        String getCategoryName();
        String getCategoryColor();
        String getGroupName();
    }

    interface CategoryTotal extends CategoryInfo {
        CategoryType getKind();
        Long getSubcategoryId();
        String getSubcategoryName();
        BigDecimal getAmount();
        long getEntries();
    }

    String CATEGORY = """
            c.id as categoryId, c.name as categoryName, c.color as categoryColor, g.name as groupName,
            """;
    String CATEGORY_FROM = """
            from Transaction t join t.account a join t.category c left join c.group g
            """;
    String CATEGORY_GROUP = " group by c.id, c.name, c.color, g.name ";

    @Query("select " + CATEGORY + """
                   t.type as kind, s.id as subcategoryId, s.name as subcategoryName,
                   sum(t.amount) as amount, count(t.id) as entries
            """ + CATEGORY_FROM + " left join t.subcategory s " + FLOWS + CATEGORY_GROUP + ", t.type, s.id, s.name")
    List<CategoryTotal> categories(@Param("ids") List<Long> ids, @Param("currency") String currency,
                                   @Param("start") LocalDate start, @Param("finish") LocalDate finish);

    interface CategoryMonth extends CategoryInfo {
        Integer getYearNumber();
        Integer getMonthNumber();
        BigDecimal getAmount();
    }

    @Query("select " + CATEGORY + """
                   year(t.transactionDate) as yearNumber, month(t.transactionDate) as monthNumber,
                   sum(t.amount) as amount
            """ + CATEGORY_FROM + SCOPE + " and t.type = :kind " + CATEGORY_GROUP
            + ", year(t.transactionDate), month(t.transactionDate)")
    List<CategoryMonth> comparison(@Param("ids") List<Long> ids, @Param("currency") String currency,
                                   @Param("start") LocalDate start, @Param("finish") LocalDate finish,
                                   @Param("kind") CategoryType kind);

    interface ExpenseTotal extends CategoryInfo {
        Long getSubcategoryId();
        String getSubcategoryName();
        String getDescription();
        BigDecimal getAmount();
        long getEntries();
        LocalDate getLastDate();
    }

    String EXPENSES = """
                   s.id as subcategoryId, s.name as subcategoryName,
                   sum(t.amount) as amount, count(t.id) as entries, max(t.transactionDate) as lastDate
            """ + CATEGORY_FROM + " left join t.subcategory s " + SCOPE
            + " and t.type = com.personalfinance.BudgetManager.Model.CategoryType.EXPENSE "
            + CATEGORY_GROUP + ", s.id, s.name";

    @Query("select " + CATEGORY + " t.description as description, " + EXPENSES + ", t.description")
    List<ExpenseTotal> byDescription(@Param("ids") List<Long> ids, @Param("currency") String currency,
                                     @Param("start") LocalDate start, @Param("finish") LocalDate finish);

    @Query("select " + CATEGORY + " null as description, " + EXPENSES)
    List<ExpenseTotal> bySubcategory(@Param("ids") List<Long> ids, @Param("currency") String currency,
                                     @Param("start") LocalDate start, @Param("finish") LocalDate finish);

    @Query("""
            select t from Transaction t join fetch t.account a join fetch t.category
                left join fetch t.subcategory join fetch t.user
            where a.group.id in :ids and upper(a.currency) = :currency and t.transactionDate <= :finish
            order by t.transactionDate desc, t.id desc
            """)
    List<Transaction> recent(@Param("ids") List<Long> ids, @Param("currency") String currency,
                             @Param("finish") LocalDate finish, Pageable page);

    @Query("""
            select a.id from Account a
            where a.group.id in :ids and upper(a.currency) = :currency and a.deletedAt is null
            order by a.balance desc, a.id
            """)
    List<Long> leadingAccounts(@Param("ids") List<Long> ids, @Param("currency") String currency, Pageable page);
}
