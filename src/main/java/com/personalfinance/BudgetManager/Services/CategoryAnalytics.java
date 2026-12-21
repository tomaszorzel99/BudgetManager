package com.personalfinance.BudgetManager.Services;

import com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.*;
import com.personalfinance.BudgetManager.Model.CategoryType;
import com.personalfinance.BudgetManager.Repositories.FinancialAnalyticsRepository.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static com.personalfinance.BudgetManager.DTO.FinancialAnalyticsDTO.percent;
import static com.personalfinance.BudgetManager.Services.FinancialStatistics.*;
import static java.math.BigDecimal.ZERO;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;

/** Kluczem kategorii jest jej identyfikator. Nazwę grupy dodajemy do etykiety, gdy nazwy się powtarzają. */
final class CategoryAnalytics {
    private CategoryAnalytics() {}

    private static Map<Long, String> labels(List<? extends CategoryInfo> raw) {
        Map<Long, CategoryInfo> distinct = new TreeMap<>();
        raw.forEach(r -> distinct.putIfAbsent(r.getCategoryId(), r));
        Map<String, Integer> counts = new HashMap<>();
        distinct.values().forEach(r -> counts.merge(r.getCategoryName(), 1, Integer::sum));
        Map<Long, String> names = new HashMap<>();
        Set<String> used = new HashSet<>();
        distinct.forEach((id, row) -> {
            String name = row.getCategoryName();
            if (counts.get(name) > 1) name += " · " + Objects.requireNonNullElse(row.getGroupName(), "Wspólne");
            if (!used.add(name)) name += " #" + id;
            names.put(id, name);
        });
        return names;
    }

    private static String subName(String name) {
        return name == null || name.isBlank() ? "Bez podkategorii" : name;
    }

    static Breakdown breakdown(List<CategoryTotal> source, CategoryType type) {
        List<CategoryTotal> rows = source.stream().filter(r -> r.getKind() == type).toList();
        Map<Long, String> labels = labels(rows);
        BigDecimal total = rows.stream().map(CategoryTotal::getAmount).reduce(ZERO, BigDecimal::add);
        long count = rows.stream().mapToLong(CategoryTotal::getEntries).sum();
        List<Category> categories = new ArrayList<>();
        rows.stream().collect(groupingBy(CategoryTotal::getCategoryId)).forEach((id, items) -> {
            BigDecimal sum = items.stream().map(CategoryTotal::getAmount).reduce(ZERO, BigDecimal::add);
            List<Subcategory> subs = items.stream()
                    .map(r -> new Subcategory(r.getSubcategoryId(), subName(r.getSubcategoryName()),
                            r.getAmount(), percent(r.getAmount(), sum)))
                    .sorted(comparing(Subcategory::amount).reversed().thenComparing(Subcategory::name))
                    .toList();
            categories.add(new Category(id, labels.get(id), items.getFirst().getCategoryColor(),
                    sum, percent(sum, total), subs));
        });
        categories.sort(comparing(Category::amount).reversed().thenComparing(Category::name));
        return new Breakdown(total, count, categories);
    }

    static Cashflow cashflow(Categories data) {
        BigDecimal in = data.income().total(), out = data.expenses().total();
        BigDecimal balance = in.subtract(out), total = in.max(out);
        List<FlowNode> left = nodes(data.income(), 6, "Pozostałe przychody", total);
        List<FlowNode> right = nodes(data.expenses(), 9, "Pozostałe wydatki", total);
        if (balance.signum() > 0) {
            right.add(new FlowNode("Nadwyżka", null, balance, percent(balance, total), "SURPLUS"));
        } else if (balance.signum() < 0) {
            left.add(new FlowNode("Deficyt", null, balance.abs(), percent(balance.abs(), total), "DEFICIT"));
        }
        return new Cashflow(data.currency(), in, out, balance, percent(balance, in), total, left, right);
    }

    private static List<FlowNode> nodes(Breakdown side, int limit, String other, BigDecimal total) {
        List<FlowNode> nodes = new ArrayList<>();
        BigDecimal rest = ZERO;
        for (Category c : side.categories()) {
            if (side.categories().size() > limit && nodes.size() >= limit - 1) {
                rest = rest.add(c.amount());
            } else {
                nodes.add(new FlowNode(c.name(), c.color(), c.amount(), percent(c.amount(), total), "CATEGORY"));
            }
        }
        if (rest.signum() > 0) nodes.add(new FlowNode(other, null, rest, percent(rest, total), "OTHER"));
        return nodes;
    }

    static Comparison comparison(String currency, CategoryType type, YearMonth first, int n,
                                 List<CategoryMonth> source) {
        List<LocalDate> dates = new ArrayList<>();
        for (int i = 0; i < n; i++) dates.add(first.plusMonths(i).atDay(1));
        Map<Long, String> names = labels(source);
        List<BigDecimal> totals = zeros(n);
        List<Row> rows = new ArrayList<>();
        source.stream().collect(groupingBy(CategoryMonth::getCategoryId)).forEach((id, group) -> {
            List<BigDecimal> values = zeros(n);
            for (CategoryMonth item : group) {
                int i = index(first, item.getYearNumber(), item.getMonthNumber());
                values.set(i, values.get(i).add(item.getAmount()));
                totals.set(i, totals.get(i).add(item.getAmount()));
            }
            rows.add(row(id, names.get(id), group.getFirst().getCategoryColor(), values));
        });
        rows.sort(comparing(Row::sum).reversed().thenComparing(Row::name));
        return new Comparison(currency, type, dates, rows, row(null, "Razem", null, totals));
    }

    // Jeden sprzedawca może występować w kilku kategoriach. Puste opisy rozdzielamy po ID.
    private record ExpenseKey(String description, Long categoryId, Long subcategoryId) {}

    static Ranking ranking(String currency, boolean byDescription, List<ExpenseTotal> entries) {
        Map<Long, String> labels = labels(entries);
        Map<ExpenseKey, Bucket> buckets = new HashMap<>();
        BigDecimal total = ZERO;
        for (ExpenseTotal item : entries) {
            String text = byDescription ? Objects.toString(item.getDescription(), "")
                    .replaceAll("(?U)\\s+", " ").strip() : "";
            ExpenseKey key = text.isEmpty()
                    ? new ExpenseKey(null, item.getCategoryId(), item.getSubcategoryId())
                    : new ExpenseKey(text.toLowerCase(Locale.ROOT), null, null);
            String display = text.isEmpty() ? subName(item.getSubcategoryName())
                    + (byDescription ? " (bez opisu)" : "") : text;
            buckets.computeIfAbsent(key, k -> new Bucket()).add(display, item);
            total = total.add(item.getAmount());
        }
        BigDecimal denominator = total;
        List<Expense> rows = buckets.values().stream()
                .sorted(comparing((Bucket b) -> b.amount).reversed()
                        .thenComparing(b -> mostCommon(b.names)).thenComparing(b -> mostCommon(b.categories)))
                .limit(10).map(b -> b.toExpense(labels, denominator)).toList();
        return new Ranking(currency, total, rows);
    }

    private static <K extends Comparable<? super K>> K mostCommon(Map<K, Long> counts) {
        return counts.entrySet().stream().min(Map.Entry.<K, Long>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey())).orElseThrow().getKey();
    }

    private static final class Bucket {
        private final Map<Long, Long> categories = new HashMap<>();
        private final Map<Long, String> colors = new HashMap<>();
        private final Map<String, Long> names = new HashMap<>();
        private BigDecimal amount = ZERO;
        private long count;
        private LocalDate lastDate;

        void add(String display, ExpenseTotal item) {
            amount = amount.add(item.getAmount());
            count += item.getEntries();
            names.merge(display, item.getEntries(), Long::sum);
            categories.merge(item.getCategoryId(), item.getEntries(), Long::sum);
            colors.put(item.getCategoryId(), item.getCategoryColor());
            if (lastDate == null || lastDate.isBefore(item.getLastDate())) lastDate = item.getLastDate();
        }

        Expense toExpense(Map<Long, String> labels, BigDecimal total) {
            Long id = mostCommon(categories);
            return new Expense(mostCommon(names), id, labels.get(id), colors.get(id), count, amount,
                    average(amount, count), percent(amount, total), lastDate);
        }
    }
}
