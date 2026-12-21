package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.Exception.AccountException;
import com.personalfinance.BudgetManager.Exception.InsufficientFundsException;
import com.personalfinance.BudgetManager.Model.Account;
import com.personalfinance.BudgetManager.Model.Transfer;
import com.personalfinance.BudgetManager.Repositories.AccountRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;


@Service
@Slf4j
public class AccountBalanceService {

    private final AccountRepository accountRepository;

    public AccountBalanceService(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @Transactional
    public void transfer(Long fromAccountId, Long toAccountId,
                         BigDecimal sourceAmount, BigDecimal receivedAmount) {
        validateAmounts(fromAccountId, toAccountId, sourceAmount, receivedAmount);
        Map<Long, BigDecimal> changes = new HashMap<>();
        add(changes, fromAccountId, sourceAmount.negate());
        add(changes, toAccountId, receivedAmount);
        applyChanges(changes, fromAccountId, toAccountId);
        log.info("Transferred {} from account {} and {} to account {}",
                sourceAmount, fromAccountId, receivedAmount, toAccountId);
    }

    public void replaceTransfer(Transfer original, Long newFromId, Long newToId,
                                BigDecimal newSourceAmount, BigDecimal newReceivedAmount) {
        validateAmounts(newFromId, newToId, newSourceAmount, newReceivedAmount);
        Map<Long, BigDecimal> changes = new HashMap<>();
        add(changes, original.getFromAccount().getId(), original.getAmount());
        add(changes, original.getToAccount().getId(), original.getReceivedAmount().negate());
        add(changes, newFromId, newSourceAmount.negate());
        add(changes, newToId, newReceivedAmount);
        applyChanges(changes, newFromId, newToId);
    }

    private void validateAmounts(Long fromId, Long toId, BigDecimal source, BigDecimal received) {
        if (fromId == null || toId == null || fromId.equals(toId)
                || source == null || source.signum() <= 0
                || received == null || received.signum() <= 0) {
            throw new IllegalArgumentException("Transfer requires distinct accounts and positive amounts");
        }
    }

    private void add(Map<Long, BigDecimal> changes, Long id, BigDecimal amount) {
        changes.merge(id, amount, BigDecimal::add);
    }

    private void applyChanges(Map<Long, BigDecimal> changes, Long newFromId, Long newToId) {
        Map<Long, Account> accounts = lockAll(changes);
        Account from = accounts.get(newFromId);
        Account to = accounts.get(newToId);
        if (from.getDeletedAt() != null || to.getDeletedAt() != null) {
            throw new IllegalArgumentException("Cannot transfer to or from an archived account");
        }
        checkAndApply(changes, accounts);
    }

    @Transactional
    public Map<Long, Account> applyDeltas(Map<Long, BigDecimal> changes) {
        Map<Long, BigDecimal> nonZero = new HashMap<>();
        changes.forEach((id, delta) -> {
            if (delta.signum() != 0) nonZero.put(id, delta);
        });
        Map<Long, Account> accounts = lockAll(nonZero);
        checkAndApply(nonZero, accounts);
        return accounts;
    }

    private Map<Long, Account> lockAll(Map<Long, BigDecimal> changes) {
        Map<Long, Account> accounts = new HashMap<>();
        // Lock in a stable order, including every account touched by an edit.
        for (Long id : new TreeSet<>(changes.keySet())) {
            accounts.put(id, accountRepository.findByIdWithLock(id)
                    .orElseThrow(() -> new AccountException(id)));
        }
        return accounts;
    }

    private void checkAndApply(Map<Long, BigDecimal> changes, Map<Long, Account> accounts) {
        for (Map.Entry<Long, BigDecimal> entry : changes.entrySet()) {
            Account account = accounts.get(entry.getKey());
            BigDecimal delta = entry.getValue();
            if (account.getDeletedAt() != null && delta.signum() != 0) {
                throw new IllegalArgumentException("Cannot change an archived account balance");
            }
            checkBalanceAfter(account, delta);
        }
        for (Map.Entry<Long, BigDecimal> entry : changes.entrySet()) {
            Account account = accounts.get(entry.getKey());
            account.setBalance(account.getBalance().add(entry.getValue()));
            accountRepository.save(account);
        }
    }

    static void checkBalanceAfter(Account account, BigDecimal delta) {
        BigDecimal after = account.getBalance().add(delta);
        if (account.isLiability()) {
            if (delta.signum() > 0 && after.signum() > 0) {
                throw new IllegalArgumentException("Amount exceeds the remaining debt on " + account.getName()
                        + " (" + account.getBalance().negate() + ")");
            }
        } else if (delta.signum() < 0 && after.signum() < 0) {
            throw new InsufficientFundsException(account.getName());
        }
    }

}