package com.finlog.mcp;

import com.finlog.insight.InsightService;
import com.finlog.insight.dto.AdviceRequest;
import com.finlog.insight.dto.AdviceResponse;
import com.finlog.profile.BudgetItem;
import com.finlog.profile.Profile;
import com.finlog.profile.ProfileRepository;
import com.finlog.transaction.CategoryTotal;
import com.finlog.transaction.Transaction;
import com.finlog.transaction.TransactionRepository;
import com.finlog.transaction.TransactionService;
import com.finlog.transaction.dto.LogEntryRequest;
import com.finlog.transaction.dto.LogEntryResponse;
import com.finlog.transaction.dto.TransactionResponse;
import com.finlog.user.User;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The tools in MCP_CONTRACT.md section 4. Every one works on the signed-in person's own data only. */
@Component
@RequiredArgsConstructor
public class McpTools {

    /** A tool's answer: data for the assistant, or one plain sentence it can repeat. */
    public record Outcome(Object data, String error) {
        static Outcome ok(Object data) {
            return new Outcome(data, null);
        }

        static Outcome fail(String message) {
            return new Outcome(null, message);
        }
    }

    public static final String INSTRUCTIONS = "FinLog is the user's personal money log. Use log_money when the user "
            + "tells you about money they spent or received, passing their words as they said them. Use get_summary "
            + "for \"how am I doing\" questions and list_entries for specific entries. Amounts in results are "
            + "already in the right currency; don't convert them. FinLog is not a bank and cannot move money.";

    /** Months and weeks follow the user's clock; most FinLog users are in Nigeria (same default as /plan). */
    private static final ZoneId ZONE = ZoneId.of("Africa/Lagos");
    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");
    private static final UUID MAX_ID = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
    private static final int MAX_CUSTOM_DAYS = 366;

    private static final Map<String, String> REQUIRED_SCOPE = Map.of(
            "log_money", "log", "change_category", "log",
            "list_entries", "read", "get_summary", "read", "get_plan", "read", "list_categories", "read",
            "ask_coach", "coach");

    private final TransactionService transactions;
    private final TransactionRepository transactionRepository;
    private final ProfileRepository profiles;
    private final InsightService insights;
    private final ObjectMapper mapper;

    public String requiredScope(String tool) {
        return REQUIRED_SCOPE.get(tool);
    }

    public boolean exists(String tool) {
        return REQUIRED_SCOPE.containsKey(tool);
    }

    // ------------------------------------------------------------------ definitions

    public ArrayNode definitions(List<String> scopes) {
        ArrayNode out = mapper.createArrayNode();
        for (JsonNode tool : mapper.readTree(DEFINITIONS)) {
            if (scopes.contains(REQUIRED_SCOPE.get(tool.path("name").asString()))) {
                out.add(tool);
            }
        }
        return out;
    }

    private static final String DEFINITIONS = """
            [
              {"name":"log_money","title":"Log money",
               "description":"Use this when the user says they spent or received money. Pass their words as written, e.g. 'paid 4,800 for Uber and 2k for lunch'. FinLog finds each amount, decides money in or out, and picks a category. One call can log several entries.",
               "inputSchema":{"type":"object","required":["text"],"properties":{"text":{"type":"string","minLength":2,"maxLength":1000,"description":"The user's words about the money."}}},
               "annotations":{"readOnlyHint":false,"destructiveHint":false,"idempotentHint":false,"openWorldHint":false}},
              {"name":"list_entries","title":"List entries",
               "description":"Use this to find specific entries, e.g. 'what did I spend on transport last week?'. Newest first.",
               "inputSchema":{"type":"object","properties":{
                 "from":{"type":"string","format":"date","description":"First day, YYYY-MM-DD, in the user's time zone."},
                 "to":{"type":"string","format":"date","description":"Last day, YYYY-MM-DD."},
                 "category":{"type":"string","description":"One of list_categories."},
                 "kind":{"type":"string","enum":["income","expense"]},
                 "search":{"type":"string","maxLength":100,"description":"Words in the note or merchant."},
                 "limit":{"type":"integer","minimum":1,"maximum":100,"default":25},
                 "cursor":{"type":"string"}}},
               "annotations":{"readOnlyHint":true,"openWorldHint":false}},
              {"name":"get_summary","title":"Money summary",
               "description":"Use this for 'how am I doing' questions: money in, money out, net, spending by category and budget used, for a period. The budget is the monthly spend budget, so it is only shown for this_month and last_month.",
               "inputSchema":{"type":"object","properties":{
                 "period":{"type":"string","enum":["this_week","last_week","this_month","last_month","this_year","custom"],"default":"this_month"},
                 "from":{"type":"string","format":"date","description":"Only with period 'custom'."},
                 "to":{"type":"string","format":"date"}}},
               "annotations":{"readOnlyHint":true,"openWorldHint":false}},
              {"name":"get_plan","title":"Budget and goals",
               "description":"Use this to see the user's monthly income, spend budget, savings budget, budget items and goals.",
               "inputSchema":{"type":"object","properties":{}},
               "annotations":{"readOnlyHint":true,"openWorldHint":false}},
              {"name":"list_categories","title":"List categories",
               "description":"Use this to get the exact category names FinLog uses.",
               "inputSchema":{"type":"object","properties":{}},
               "annotations":{"readOnlyHint":true,"openWorldHint":false}},
              {"name":"change_category","title":"Change an entry's category",
               "description":"Use this when the user says an entry is in the wrong category. Get the entry id from list_entries first.",
               "inputSchema":{"type":"object","required":["entryId","category"],"properties":{
                 "entryId":{"type":"string"},
                 "category":{"type":"string","description":"One of list_categories."}}},
               "annotations":{"readOnlyHint":false,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false}},
              {"name":"ask_coach","title":"Ask the money coach",
               "description":"Use this when the user wants advice about their own money from FinLog's coach, e.g. 'how can I spend less on food?'. The coach reads their entries and plan.",
               "inputSchema":{"type":"object","required":["question"],"properties":{"question":{"type":"string","minLength":3,"maxLength":500}}},
               "annotations":{"readOnlyHint":false,"destructiveHint":false,"idempotentHint":false,"openWorldHint":false}}
            ]
            """;

    // ------------------------------------------------------------------ dispatch

    public Outcome call(String tool, JsonNode args, User user) {
        JsonNode a = args == null || !args.isObject() ? mapper.createObjectNode() : args;
        return switch (tool) {
            case "log_money" -> logMoney(user, a);
            case "list_entries" -> listEntries(user, a);
            case "get_summary" -> summary(user, a);
            case "get_plan" -> plan(user);
            case "list_categories" -> Outcome.ok(Map.of("categories", TransactionService.CATEGORIES));
            case "change_category" -> changeCategory(user, a);
            case "ask_coach" -> askCoach(user, a);
            default -> Outcome.fail("FinLog doesn't have a tool called " + tool + ".");
        };
    }

    // ------------------------------------------------------------------ log_money

    private Outcome logMoney(User user, JsonNode a) {
        String text = string(a, "text");
        if (text == null || text.strip().length() < 2 || text.length() > 1000) {
            return Outcome.fail("Tell FinLog what you spent or received, in 2 to 1,000 characters.");
        }
        LogEntryResponse response = transactions.logEntry(user, new LogEntryRequest(text, null, null), "assistant");
        if (!response.ok()) {
            String error = response.error() == null ? "FinLog couldn't log that. Try again." : response.error();
            if (error.startsWith("I couldn't find an amount")) {
                error = "FinLog couldn't find an amount in that. Try something like 'paid 4,800 for Uber'.";
            }
            return Outcome.fail(error);
        }
        List<TransactionResponse> entries = response.entries();
        List<String> parts = new ArrayList<>();
        for (TransactionResponse e : entries) {
            parts.add(("income".equals(e.kind()) ? "+" : "\u2212") + symbol(e.currency()) + money(e.amount())
                    + " " + e.category());
        }
        String message = "Logged " + entries.size() + (entries.size() == 1 ? " entry: " : " entries: ")
                + String.join(", ", parts) + ".";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entries", entries);
        out.put("message", message);
        return Outcome.ok(out);
    }

    // ------------------------------------------------------------------ list_entries

    private Outcome listEntries(User user, JsonNode a) {
        LocalDate from;
        LocalDate to;
        try {
            from = date(a, "from");
            to = date(a, "to");
        } catch (DateTimeException e) {
            return Outcome.fail("Dates must look like 2026-12-31.");
        }
        if (from != null && to != null && from.isAfter(to)) {
            return Outcome.fail("'from' must not be after 'to'.");
        }
        String kind = string(a, "kind");
        if (kind != null && !kind.equals("income") && !kind.equals("expense")) {
            return Outcome.fail("kind must be 'income' or 'expense'.");
        }
        String category = string(a, "category");
        if (category != null && !TransactionService.CATEGORIES.contains(category)) {
            return Outcome.fail("That isn't a FinLog category. Use list_categories to get the exact names.");
        }
        String search = string(a, "search");
        if (search != null && search.length() > 100) {
            return Outcome.fail("search can be at most 100 characters.");
        }
        int limit = 25;
        if (a.has("limit") && !a.get("limit").isNull()) {
            if (!a.get("limit").isIntegralNumber() || a.get("limit").asInt() < 1 || a.get("limit").asInt() > 100) {
                return Outcome.fail("limit must be a whole number from 1 to 100.");
            }
            limit = a.get("limit").asInt();
        }
        Instant cursorAt = FAR_FUTURE;
        UUID cursorId = MAX_ID;
        String cursor = string(a, "cursor");
        if (cursor != null) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
                cursorAt = Instant.parse(parts[0]);
                cursorId = UUID.fromString(parts[1]);
            } catch (RuntimeException e) {
                return Outcome.fail("That cursor isn't valid. Start again without one.");
            }
        }
        // Keep only letters, digits and spaces so the words can't act as LIKE wildcards.
        String words = search == null ? "" : search.strip().toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ");
        String pattern = words.isBlank() ? "" : "%" + words.strip() + "%";

        List<Transaction> rows = transactionRepository.search(
                user.getId(),
                from == null ? Instant.EPOCH : from.atStartOfDay(ZONE).toInstant(),
                to == null ? FAR_FUTURE : to.plusDays(1).atStartOfDay(ZONE).toInstant(),
                kind == null ? "" : kind, category == null ? "" : category, pattern,
                cursorAt, cursorId, PageRequest.of(0, limit + 1));
        boolean more = rows.size() > limit;
        List<Transaction> page = more ? rows.subList(0, limit) : rows;
        String next = null;
        if (more) {
            Transaction last = page.get(page.size() - 1);
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (last.getOccurredAt() + "|" + last.getId()).getBytes(StandardCharsets.UTF_8));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entries", page.stream().map(TransactionResponse::from).toList());
        out.put("nextCursor", next);
        out.put("currency", currency(user));
        return Outcome.ok(out);
    }

    // ------------------------------------------------------------------ get_summary

    private Outcome summary(User user, JsonNode a) {
        String period = a.has("period") && a.get("period").isString() ? a.get("period").asString() : "this_month";
        LocalDate today = LocalDate.now(ZONE);
        LocalDate from;
        LocalDate to;
        boolean monthly = false;
        switch (period) {
            case "this_week" -> {
                from = today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
                to = from.plusDays(6);
            }
            case "last_week" -> {
                from = today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).minusWeeks(1);
                to = from.plusDays(6);
            }
            case "this_month" -> {
                from = today.withDayOfMonth(1);
                to = today.with(TemporalAdjusters.lastDayOfMonth());
                monthly = true;
            }
            case "last_month" -> {
                from = today.withDayOfMonth(1).minusMonths(1);
                to = from.with(TemporalAdjusters.lastDayOfMonth());
                monthly = true;
            }
            case "this_year" -> {
                from = today.withDayOfYear(1);
                to = today.with(TemporalAdjusters.lastDayOfYear());
            }
            case "custom" -> {
                try {
                    from = date(a, "from");
                    to = date(a, "to");
                } catch (DateTimeException e) {
                    return Outcome.fail("Dates must look like 2026-12-31.");
                }
                if (from == null || to == null) {
                    return Outcome.fail("A custom period needs both 'from' and 'to'.");
                }
                if (from.isAfter(to)) {
                    return Outcome.fail("'from' must not be after 'to'.");
                }
                if (ChronoUnit.DAYS.between(from, to) >= MAX_CUSTOM_DAYS) {
                    return Outcome.fail("A custom period can be at most a year long.");
                }
            }
            default -> {
                return Outcome.fail("period must be this_week, last_week, this_month, last_month, this_year or custom.");
            }
        }

        Totals current = totals(user, from, to);
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        Totals previous = totals(user, from.minusDays(days), from.minusDays(1));
        Profile profile = profiles.findByUserId(user.getId()).orElse(null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from.toString());
        out.put("to", to.toString());
        out.put("currency", profile == null ? "NGN" : profile.getCurrency());
        out.put("moneyIn", money2(current.in()));
        out.put("moneyOut", money2(current.out()));
        out.put("net", money2(current.in().subtract(current.out())));
        out.put("entryCount", current.count());
        out.put("byCategory", current.byCategory().entrySet().stream()
                .sorted(Map.Entry.<String, BigDecimal[]>comparingByValue(Comparator.comparing((BigDecimal[] v) -> v[0]).reversed()))
                .map(e -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("category", e.getKey());
                    row.put("amount", money2(e.getValue()[0]));
                    row.put("count", e.getValue()[1].longValue());
                    return row;
                }).toList());

        // Same arithmetic as the Pulse tab (PlanService.budget): the monthly budget against spending that month.
        BigDecimal budget = profile == null ? null : profile.getMonthlyBudget();
        if (monthly && budget != null && budget.signum() > 0) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("spendBudget", money2(budget));
            b.put("spent", money2(current.out()));
            b.put("left", money2(budget.subtract(current.out())));
            b.put("usedPercent", current.out().multiply(BigDecimal.valueOf(100)).divide(budget, 0, RoundingMode.HALF_UP).intValue());
            out.put("budget", b);
        } else {
            out.put("budget", null);
        }
        BigDecimal savings = profile == null ? null : profile.getSavingsTarget();
        out.put("savings", savings != null && savings.signum() > 0 ? Map.of("savingsBudget", money2(savings)) : null);
        out.put("comparedToPrevious", Map.of("moneyOut", money2(previous.out())));
        return Outcome.ok(out);
    }

    private record Totals(BigDecimal in, BigDecimal out, long count, Map<String, BigDecimal[]> byCategory) {
    }

    private Totals totals(User user, LocalDate from, LocalDate to) {
        List<CategoryTotal> rows = transactionRepository.totalsByCategory(
                user.getId(), from.atStartOfDay(ZONE).toInstant(), to.plusDays(1).atStartOfDay(ZONE).toInstant());
        BigDecimal in = BigDecimal.ZERO;
        BigDecimal out = BigDecimal.ZERO;
        long count = 0;
        Map<String, BigDecimal[]> byCategory = new LinkedHashMap<>();
        for (CategoryTotal r : rows) {
            count += r.getCount();
            if ("income".equals(r.getKind())) {
                in = in.add(r.getTotal());
            } else {
                out = out.add(r.getTotal());
                byCategory.merge(r.getCategory(), new BigDecimal[] {r.getTotal(), BigDecimal.valueOf(r.getCount())},
                        (x, y) -> new BigDecimal[] {x[0].add(y[0]), x[1].add(y[1])});
            }
        }
        return new Totals(in, out, count, byCategory);
    }

    // ------------------------------------------------------------------ get_plan

    private Outcome plan(User user) {
        Profile p = profiles.findByUserId(user.getId()).orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("currency", p == null ? "NGN" : p.getCurrency());
        out.put("monthlyIncome", p == null ? null : p.getMonthlyIncome());
        out.put("spendBudget", p == null ? null : p.getMonthlyBudget());
        out.put("savingsBudget", p == null ? null : p.getSavingsTarget());
        List<Map<String, Object>> items = new ArrayList<>();
        if (p != null) {
            for (BudgetItem item : p.getBudgetItems()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("label", item.label());
                row.put("amount", item.amount());
                items.add(row);
            }
        }
        out.put("budgetItems", items);
        out.put("goals", p == null ? null : p.getGoals());
        return Outcome.ok(out);
    }

    // ------------------------------------------------------------------ change_category

    private Outcome changeCategory(User user, JsonNode a) {
        String entryId = string(a, "entryId");
        String category = string(a, "category");
        if (entryId == null || category == null) {
            return Outcome.fail("Give the entry id (from list_entries) and the category (from list_categories).");
        }
        UUID id;
        try {
            id = UUID.fromString(entryId.strip());
        } catch (IllegalArgumentException e) {
            return Outcome.fail("FinLog couldn't find that entry. Use list_entries to get its id.");
        }
        if (!TransactionService.CATEGORIES.contains(category)) {
            return Outcome.fail("That isn't a FinLog category. Use list_categories to get the exact names.");
        }
        try {
            return Outcome.ok(transactions.updateCategory(user, id, category));
        } catch (ResponseStatusException e) {
            return Outcome.fail(e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                    ? "FinLog couldn't find that entry. Use list_entries to get its id."
                    : String.valueOf(e.getReason()));
        }
    }

    // ------------------------------------------------------------------ ask_coach

    private Outcome askCoach(User user, JsonNode a) {
        String question = string(a, "question");
        if (question == null || question.strip().length() < 3 || question.length() > 500) {
            return Outcome.fail("Ask the coach a question of 3 to 500 characters.");
        }
        if (!transactionRepository.existsByUserId(user.getId())) {
            return Outcome.fail("Log a few entries first, then the coach will have something to say.");
        }
        AdviceResponse response = insights.getAdvice(user, new AdviceRequest(question.strip()));
        if (!response.ok()) {
            return Outcome.fail(response.error() == null ? "The coach couldn't answer right now. Try again shortly." : response.error());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("headline", response.insight().headline());
        out.put("advice", response.advice());
        out.put("createdAt", response.insight().createdAt());
        return Outcome.ok(out);
    }

    // ------------------------------------------------------------------ helpers

    private String currency(User user) {
        return profiles.findByUserId(user.getId()).map(Profile::getCurrency).orElse("NGN");
    }

    private static String string(JsonNode a, String field) {
        JsonNode n = a.get(field);
        return n != null && n.isString() && !n.asString().isBlank() ? n.asString() : null;
    }

    private static LocalDate date(JsonNode a, String field) {
        String value = string(a, field);
        return value == null ? null : LocalDate.parse(value.strip());
    }

    private static BigDecimal money2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    static String money(BigDecimal amount) {
        DecimalFormat f = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        return f.format(amount);
    }

    static String symbol(String currency) {
        return switch (currency) {
            case "NGN" -> "\u20A6";
            case "USD" -> "$";
            case "GBP" -> "\u00A3";
            case "EUR" -> "\u20AC";
            case "GHS" -> "GH\u20B5";
            case "KES" -> "KSh ";
            case "ZAR" -> "R";
            default -> currency + " ";
        };
    }
}
