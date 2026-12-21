package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.ReconcileAccountRequest;
import com.personalfinance.BudgetManager.Exception.ConflictException;
import com.personalfinance.BudgetManager.DTO.CreateAccountRequest;
import com.personalfinance.BudgetManager.DTO.UpdateAccountRequest;
import com.personalfinance.BudgetManager.DTO.PropertyValueRequest;
import com.personalfinance.BudgetManager.Exception.AccountException;
import com.personalfinance.BudgetManager.Exception.UserException;
import com.personalfinance.BudgetManager.Model.*;
import com.personalfinance.BudgetManager.Repositories.*;
import jakarta.transaction.Transactional;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final UserRepository userRepository;
    private final UserService userService;
    private final TransactionRepository transactionRepository;
    private final CategoryRepository categoryRepository;
    private final SubcategoryRepository subcategoryRepository;
    private final TransferRepository transferRepository;
    private final RecurringTransactionRepository recurringTransactionRepository;
    private final SavingsGoalRepository savingsGoalRepository;
    private final LoanRepository loanRepository;

    public AccountService(AccountRepository accountRepository, UserRepository userRepository, UserService userService, TransactionRepository transactionRepository, CategoryRepository categoryRepository, SubcategoryRepository subcategoryRepository, TransferRepository transferRepository, RecurringTransactionRepository recurringTransactionRepository, SavingsGoalRepository savingsGoalRepository, LoanRepository loanRepository) {
        this.accountRepository = accountRepository;
        this.userRepository = userRepository;
        this.userService = userService;
        this.transactionRepository = transactionRepository;
        this.categoryRepository = categoryRepository;
        this.subcategoryRepository = subcategoryRepository;
        this.transferRepository = transferRepository;
        this.recurringTransactionRepository = recurringTransactionRepository;
        this.savingsGoalRepository = savingsGoalRepository;
        this.loanRepository = loanRepository;
    }

    @Transactional
    public Account createAccount(CreateAccountRequest request, Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserException(userId));
        if (AccountType.isLiability(request.getAccountType())) {
            throw new IllegalArgumentException("Loan accounts are created via /api/loans");
        }

        UserGroup group = user.getUserGroups().stream()
                .filter(u -> u.getId().equals(request.getGroupId()))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException("User does not belong to the specified group"));

        Account account = new Account();
        account.setName(request.getName());
        account.setCurrency(request.getCurrency().toUpperCase(java.util.Locale.ROOT));
        account.setBalance(request.getInitialBalance());
        account.setGroup(group);
        account.setAccountType(request.getAccountType());
        // Mieszkania nie da się wydać: nieruchomość nigdy nie jest „dostępna do wydania”.
        account.setAvailableForSpending(request.isAvailableForSpending() && !AccountType.isProperty(request.getAccountType()));

        Account savedAccount = accountRepository.save(account);

        if (request.getInitialBalance() != null && request.getInitialBalance().compareTo(BigDecimal.ZERO) > 0) {
            LocalDate date = request.getInitialBalanceDate() != null ? request.getInitialBalanceDate() : LocalDate.now();
            createInitialTransaction(savedAccount, request.getInitialBalance(), date, user);
        }
        return savedAccount;
    }

    @Transactional
    public List<Account> getAccountsVisibleForUser(Long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> new UserException(userId));
        return accountRepository.findActiveByGroupIn(user.getUserGroups());
    }

    @Transactional
    public List<Account> getArchivedAccount(){
        User currentUser = userService.getCurrentUser();
        return accountRepository.findArchivedByGroupIn(currentUser.getUserGroups());
    }


    @Transactional
    public Account updateAccount(Long id, UpdateAccountRequest request) throws AccessDeniedException {

        User currentUser = userService.getCurrentUser();
        Account account = accountRepository.findByIdAndGroupUsersId(id,  currentUser.getId())
                .orElseThrow(() -> new AccessDeniedException("You are not owner of this account or account does not exist"));
        updateExistingAccountWithPatch(account, request);
        return accountRepository.save(account);
    }


    @Transactional
    public void deleteAccountById(Long id, Long userId) throws AccessDeniedException {
        Account account = getOwnedAccount(id, userId);
        requireGroupOwner(account, userId);

        boolean hasRealTransaction = transactionRepository.existsByAccountIdAndTypeNotIn(id,
                List.of(CategoryType.INITIAL_BALANCE, CategoryType.LIABILITY_OPENING));
        if (hasRealTransaction) {
            throw new IllegalStateException("Cannot delete account with transactions. Please archive the account instead.");
        }
        if (transferRepository.existsByFromAccountIdOrToAccountId(id, id)) {
            throw new IllegalStateException("Cannot delete account with transfers. Please archive the account instead.");
        }
        if (loanRepository.hasPayments(id)) {
            throw new IllegalStateException("Cannot delete account with loan payments. Please archive the account instead.");
        }
        recurringTransactionRepository.deleteAllForAccount(id);
        savingsGoalRepository.unlinkAccount(id);
        loanRepository.unlinkPaymentAccount(id);
        loanRepository.deleteByAccountId(id);
        transactionRepository.deleteByAccountId(id);
        accountRepository.delete(account);
    }


    @Transactional
    public void archiveAccount(Long id, Long userId) throws AccessDeniedException {
        Account account = getOwnedAccount(id, userId);
        requireGroupOwner(account, userId);

        if (account.getDeletedAt() != null) {
            throw new IllegalStateException("Account is already archived");
        }

        if (account.getBalance().compareTo(BigDecimal.ZERO) != 0){
            throw new IllegalStateException("Cannot delete account with non-zero balance. Current balance: " +
                    account.getBalance());
        }

        account.setAvailableForSpending(false);
        account.setDeletedAt(LocalDateTime.now());
    }

    @Transactional
    public Account unarchiveAccount(Long id, Long userId) {
        Account account = getOwnedAccount(id, userId);
        requireGroupOwner(account, userId);
        if (account.getDeletedAt() == null) {
            throw new IllegalStateException("Account is not archived");
        }
        account.setDeletedAt(null);
        return account;
    }


    public void updateExistingAccountWithPatch(Account existingAccount, UpdateAccountRequest request){
        if (request.getName() != null) existingAccount.setName(request.getName());
        if (request.getAccountType() != null && request.getAccountType() != existingAccount.getAccountType()) {
            if (AccountType.isLiability(request.getAccountType()) || existingAccount.isLiability()) {
                throw new IllegalArgumentException("Cannot change an account to or from a loan; create a loan in the Loans section");
            }
            if (AccountType.isProperty(request.getAccountType()) || existingAccount.isProperty()) {
                boolean hasCashFlow = transactionRepository.existsByAccountIdAndTypeNotIn(existingAccount.getId(),
                        List.of(CategoryType.INITIAL_BALANCE, CategoryType.LIABILITY_OPENING, CategoryType.ADJUSTMENT));
                if (hasCashFlow || transferRepository.existsByFromAccountIdOrToAccountId(existingAccount.getId(), existingAccount.getId())) {
                    throw new IllegalArgumentException("Only an account without income, expenses and transfers can be changed to or from a property");
                }
            }
            existingAccount.setAccountType(request.getAccountType());
            if (existingAccount.isProperty()) {
                existingAccount.setAvailableForSpending(false);
            }
        }
        if (request.getCurrency() != null
                && !request.getCurrency().equalsIgnoreCase(existingAccount.getCurrency())) {
            if (existingAccount.getBalance().signum() != 0
                    || transactionRepository.existsByAccountId(existingAccount.getId())
                    || transferRepository.existsByFromAccountIdOrToAccountId(existingAccount.getId(), existingAccount.getId())) {
                throw new IllegalArgumentException("Cannot change the currency of an account with a balance or history. Create another account and transfer funds with an exchange rate.");
            }
            existingAccount.setCurrency(request.getCurrency().toUpperCase(java.util.Locale.ROOT));
        }
        if (request.getBalance() != null) {
            throw new IllegalArgumentException("Balance cannot be edited directly; create an adjustment transaction");
        }
        if (Boolean.TRUE.equals(request.getAvailableForSpending()) && existingAccount.isLiability()) {
            throw new IllegalArgumentException("A loan account cannot be available for spending");
        }
        if (Boolean.TRUE.equals(request.getAvailableForSpending()) && existingAccount.isProperty()) {
            throw new IllegalArgumentException("A property cannot be available for spending");
        }
        if (request.getAvailableForSpending() !=null) {
            existingAccount.setAvailableForSpending(request.getAvailableForSpending());
        }
    }

    public record ReconciliationPreview(BigDecimal difference, boolean canBookExpense) {}

    @Transactional
    public ReconciliationPreview previewReconciliation(Long id, Long userId, ReconcileAccountRequest request) {
        Account account = accountRepository.findByIdAndGroupUsersId(id, userId)
                .orElseThrow(() -> new AccessDeniedException("No access to this account"));
        BigDecimal diff = reconciliationDifference(account, request);
        return new ReconciliationPreview(diff, diff.signum() < 0);
    }

    private BigDecimal reconciliationDifference(Account account, ReconcileAccountRequest request) {
        if (account.getDeletedAt() != null || account.isProperty() || account.isLiability()) {
            throw new IllegalArgumentException("Ta korekta dotyczy tylko aktywnych kont pieniężnych.");
        }
        BigDecimal current = account.getBalance();
        if (current.compareTo(request.expectedBalance()) != 0) {
            throw new ConflictException("Saldo konta zmieniło się. Odśwież konta i sprawdź kwotę ponownie.");
        }
        BigDecimal target = request.targetBalance().setScale(2, java.math.RoundingMode.UNNECESSARY);
        BigDecimal diff = target.subtract(current);
        if (diff.signum() == 0) throw new IllegalArgumentException("Saldo się nie zmienia.");
        if (diff.precision() > 38) throw new IllegalArgumentException("Różnica sald jest zbyt duża.");
        if (request.asExpense() && diff.signum() > 0) {
            throw new IllegalArgumentException("Wydatek musi zmniejszać saldo.");
        }
        return diff;
    }

    /** Saldo widoczne w formularzu jest warunkiem zapisu. Różnicę obliczamy pod blokadą. */
    @Transactional
    public void reconcile(Long id, Long userId, ReconcileAccountRequest request) {
        Account account = accountRepository.findByIdWithLock(id)
                .filter(a -> a.getGroup().getUsers().stream().anyMatch(u -> u.getId().equals(userId)))
                .orElseThrow(() -> new AccessDeniedException("No access to this account"));
        BigDecimal diff = reconciliationDifference(account, request);
        CategoryType type = request.asExpense() ? CategoryType.EXPENSE : CategoryType.ADJUSTMENT;
        Category category;
        if (request.categoryId() != null) {
            category = categoryRepository.findById(request.categoryId())
                    .orElseThrow(() -> new IllegalArgumentException("Nie znaleziono kategorii."));
        } else if (request.asExpense()) {
            throw new IllegalArgumentException("Wybierz kategorię wydatku.");
        } else {
            category = categoryRepository.findBySystemKey(SystemCategory.ADJUSTMENT)
                    .orElseThrow(() -> new IllegalStateException("Brak systemowej kategorii korekty."));
        }
        if (category.getType() != type || !category.isUsableIn(account.getGroup())) {
            throw new IllegalArgumentException("Kategoria nie pasuje do operacji lub grupy.");
        }
        Subcategory sub = null;
        if (request.subcategoryId() != null) {
            sub = subcategoryRepository.findById(request.subcategoryId())
                    .orElseThrow(() -> new IllegalArgumentException("Nie znaleziono podkategorii."));
        } else if (request.categoryId() == null) {
            sub = subcategoryRepository.findBySystemKey(SystemCategory.ADJUSTMENT_MANUAL).orElse(null);
        }
        if (sub != null && (!sub.getCategory().getId().equals(category.getId())
                || !sub.isUsableIn(account.getGroup()))) {
            throw new IllegalArgumentException("Podkategoria nie pasuje do kategorii lub grupy.");
        }

        Transaction entry = new Transaction();
        entry.setAccount(account);
        entry.setUser(userRepository.findById(userId).orElseThrow(() -> new UserException(userId)));
        entry.setTransactionDate(LocalDate.now());
        entry.setType(type);
        entry.setAmount(request.asExpense() ? diff.negate() : diff);
        entry.setDescription(request.asExpense() ? "Wydatek przy uzgodnieniu salda" : "Korekta salda");
        entry.setCategory(category);
        entry.setSubcategory(sub);
        transactionRepository.save(entry);
        account.setBalance(account.getBalance().add(diff));
    }

    public record Valuation(BigDecimal value, BigDecimal difference, String currency) {}

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Valuation previewValue(Long id, Long userId, PropertyValueRequest request) {
        Account account = accountRepository.findByIdAndGroupUsersId(id, userId)
                .orElseThrow(() -> new AccessDeniedException("No access to this account"));
        return valuation(account, request);
    }

    private static Valuation valuation(Account account, PropertyValueRequest request) {
        if (!account.isProperty()) {
            throw new IllegalArgumentException("Only a property account can be revalued");
        }
        if (account.getDeletedAt() != null) {
            throw new IllegalArgumentException("Account is archived");
        }
        BigDecimal value = request.value().setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal diff = value.subtract(account.getBalance());
        if (value.precision() > 38) throw new IllegalArgumentException("Wartość jest zbyt duża.");
        return new Valuation(value, diff, account.getCurrency());
    }

    @Transactional
    public Account revalueProperty(Long id, Long userId, PropertyValueRequest request) throws AccessDeniedException {
        Account account = accountRepository.findByIdWithLock(id)
                .filter(a -> a.getGroup().getUsers().stream().anyMatch(u -> u.getId().equals(userId)))
                .orElseThrow(() -> new AccessDeniedException("You are not owner of this account or account does not exist"));
        Valuation valuation = valuation(account, request);
        BigDecimal value = valuation.value();
        BigDecimal diff = valuation.difference();
        if (diff.signum() == 0) {
            return account;
        }
        User user = userRepository.findById(userId).orElseThrow(() -> new UserException(userId));
        Category category = categoryRepository.findBySystemKey(SystemCategory.ADJUSTMENT)
                .orElseThrow(() -> new IllegalStateException("System category ADJUSTMENT is missing (migration V15)"));
        Transaction transaction = new Transaction();
        transaction.setAmount(diff);
        transaction.setType(CategoryType.ADJUSTMENT);
        transaction.setDescription(request.description() != null && !request.description().isBlank()
                ? request.description().trim() : "Aktualizacja wyceny");
        transaction.setTransactionDate(request.date() != null ? request.date() : LocalDate.now());
        transaction.setCategory(category);
        transaction.setSubcategory(subcategoryRepository.findBySystemKey(SystemCategory.PROPERTY_VALUATION).orElse(null));
        transaction.setAccount(account);
        transaction.setUser(user);
        transactionRepository.save(transaction);
        account.setBalance(value);
        return account;
    }

    private void createInitialTransaction(Account account, BigDecimal amount, LocalDate date, User creator) {
        Category category = categoryRepository.findBySystemKey(SystemCategory.INITIAL_BALANCE)
                .orElseThrow(() -> new IllegalStateException("System category INITIAL_BALANCE is missing (migration V15)"));
        Subcategory subcategory = subcategoryRepository.findBySystemKey(SystemCategory.INITIAL_BALANCE).orElse(null);

        Transaction transaction = new Transaction();
        transaction.setAmount(amount);
        transaction.setType(CategoryType.INITIAL_BALANCE);
        transaction.setDescription("Initial balance");
        transaction.setTransactionDate(date);
        transaction.setCategory(category);
        transaction.setSubcategory(subcategory);
        transaction.setAccount(account);
        transaction.setUser(creator);
        transactionRepository.save(transaction);
    }

    private Account getOwnedAccount(Long id, Long userId) throws AccessDeniedException {
        return accountRepository.findByIdAndGroupUsersId(id, userId).
                orElseThrow(() -> new AccountException("Account not found or access denied"));
    }

    private static void requireGroupOwner(Account account, Long userId) {
        if (!account.getGroup().isOwnedBy(userId)) {
            throw new AccessDeniedException("Only the group owner can do this");
        }
    }
}
