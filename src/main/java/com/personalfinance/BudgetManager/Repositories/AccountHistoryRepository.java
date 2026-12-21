package com.personalfinance.BudgetManager.Repositories;

import com.personalfinance.BudgetManager.DTO.AccountHistoryEntryDTO;
import com.personalfinance.BudgetManager.Model.CategoryType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

@Repository
public class AccountHistoryRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public AccountHistoryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // Kierunek operacji wynika z tej samej reguły co Transaction.signedAmount().
    // Korekta ADJUSTMENT ma znak zapisany w kwocie.
    private static final List<String> NEGATIVE_TYPES = Arrays.stream(CategoryType.values())
            .filter(t -> t.signed(BigDecimal.ONE).signum() < 0).map(Enum::name).toList();

    // Najpierw tylko klucze, daty i kwoty. Dane opisowe dołączamy po wybraniu strony.
    private static final String MOVEMENTS = """
            SELECT transaction_date AS booked, created_at, updated_at, id, 0 AS source_kind,
                   CASE WHEN type IN (:negativeTypes) THEN -amount ELSE amount END AS delta
            FROM transactions WHERE account_id = :account AND transaction_date >= :start
            UNION ALL
            SELECT transfer_date, created_at, updated_at, id, 1, -amount
            FROM transfers WHERE from_account_id = :account AND transfer_date >= :start
            UNION ALL
            SELECT transfer_date, created_at, updated_at, id, 2, received_amount
            FROM transfers WHERE to_account_id = :account AND transfer_date >= :start
            """;

    private static final String TOTALS = """
            SELECT booked, COUNT(*) AS items,
                   SUM(CASE WHEN delta > 0 THEN delta ELSE 0 END) AS inflow,
                   SUM(CASE WHEN delta < 0 THEN -delta ELSE 0 END) AS outflow
            FROM (
            """ + MOVEMENTS + """
            ) movements GROUP BY booked ORDER BY booked
            """;

    // Saldo po operacji to bieżące saldo pomniejszone o wszystkie nowsze operacje,
    // w tym te na wcześniejszych stronach. Ustalona kolejność rozstrzyga identyczne daty i ID.
    private static final String PAGE = """
            SELECT p.*, t.type AS tx_type, COALESCE(t.description, tr.description) AS details,
                   c.name AS category_name, c.color AS category_color, s.name AS sub_name,
                   u.name AS author, a.name AS counterparty
            FROM (
                SELECT m.*,
                       COALESCE(SUM(delta) OVER (
                           ORDER BY booked DESC, created_at DESC, id DESC, source_kind DESC
                           ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
                       ), 0) AS newer,
                       MAX(updated_at) OVER () AS last_update, COUNT(*) OVER () AS items
                FROM (
            """ + MOVEMENTS + """
                ) m
                ORDER BY booked DESC, created_at DESC, id DESC, source_kind DESC
                LIMIT :take OFFSET :skip
            ) p
            LEFT JOIN transactions t ON p.source_kind = 0 AND t.id = p.id
            LEFT JOIN transfers tr ON p.source_kind <> 0 AND tr.id = p.id
            LEFT JOIN categories c ON c.id = t.category_id
            LEFT JOIN subcategory s ON s.id = t.subcategory_id
            LEFT JOIN users u ON u.id = COALESCE(t.user_id, tr.user_id)
            LEFT JOIN accounts a ON a.id = CASE WHEN p.source_kind = 1 THEN tr.to_account_id ELSE tr.from_account_id END
            ORDER BY p.booked DESC, p.created_at DESC, p.id DESC, p.source_kind DESC
            """;

    public record Day(LocalDate date, long count, BigDecimal inflow, BigDecimal outflow) {}
    public record Row(AccountHistoryEntryDTO entry, long count, String lastUpdate) {}

    private static MapSqlParameterSource parameters(long account, LocalDate from) {
        return new MapSqlParameterSource("account", account)
                .addValue("start", from == null ? LocalDate.of(1000, 1, 1) : from)
                .addValue("negativeTypes", NEGATIVE_TYPES);
    }

    public List<Day> days(long account, LocalDate from) {
        return jdbc.query(TOTALS, parameters(account, from), (rs, i) -> new Day(
                rs.getObject("booked", LocalDate.class), rs.getLong("items"),
                rs.getBigDecimal("inflow"), rs.getBigDecimal("outflow")));
    }

    public List<Row> page(long account, LocalDate from, BigDecimal current, long skip, int take) {
        var params = parameters(account, from).addValue("skip", skip).addValue("take", take);
        return jdbc.query(PAGE, params, (rs, i) -> {
            String kind = switch (rs.getInt("source_kind")) {
                case 0 -> "TRANSACTION";
                case 1 -> "TRANSFER_OUT";
                case 2 -> "TRANSFER_IN";
                default -> throw new IllegalStateException("Unknown movement type");
            };
            var entry = new AccountHistoryEntryDTO(kind, rs.getLong("id"), rs.getObject("booked", LocalDate.class),
                    kind.equals("TRANSACTION") ? rs.getString("tx_type") : "TRANSFER",
                    rs.getString("details"), rs.getString("category_name"), rs.getString("sub_name"),
                    rs.getString("category_color"), rs.getString("counterparty"), rs.getString("author"),
                    rs.getBigDecimal("delta"), current.subtract(rs.getBigDecimal("newer")));
            return new Row(entry, rs.getLong("items"), rs.getString("last_update"));
        });
    }
}
