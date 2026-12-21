package com.personalfinance.BudgetManager.DTO;

import com.personalfinance.BudgetManager.Model.AccountType;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class TransferDTO {

    public record Page(java.util.List<TransferDTO> content, int page, int size, boolean hasNext) {}

    public record Preview(String fromCurrency, String toCurrency, BigDecimal amount,
                          BigDecimal exchangeRate, BigDecimal receivedAmount) {
        public String getReceivedExact() { return receivedAmount.toPlainString(); }
    }

    // Przy edycji nie przepuszczamy kursu i kwot przez zmiennoprzecinkowy Number w przeglądarce.
    public String getAmountExact() { return amount == null ? null : amount.toPlainString(); }
    public String getReceivedExact() { return receivedAmount == null ? null : receivedAmount.toPlainString(); }
    public String getRateExact() {
        return exchangeRate == null ? null : exchangeRate.stripTrailingZeros().toPlainString();
    }

    private Long id;
    private BigDecimal amount;
    private String description;
    private LocalDate transferDate;

    private Long fromAccountId;
    private String fromAccountName;
    private AccountType fromAccountType;


    private Long toAccountId;
    private String toAccountName;
    private AccountType toAccountType;

    private BigDecimal receivedAmount;
    private BigDecimal exchangeRate;
    private String fromCurrency;
    private String toCurrency;
    private Long userId;

    private String userName;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
