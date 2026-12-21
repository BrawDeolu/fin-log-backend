package com.finlog.admin;

import com.finlog.account.AccountService;
import com.finlog.auth.AuthService;
import com.finlog.auth.RefreshTokenRepository;
import com.finlog.user.User;
import com.finlog.user.UserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Account facts only: counts, dates and flags. Nothing here may return an entry, an amount, a budget item,
 * a goal or coach advice (see AdminPrivacyIntegrationTest).
 */
@Service
@RequiredArgsConstructor
public class AdminUserService {

    public record UserRow(
            UUID userId, String email, Instant signedUpAt, Instant lastActiveAt, String currency,
            String signInMethod, boolean emailConfirmed, boolean onboarded, String status, String role,
            long entryCount) {
    }

    public record UserPage(int page, int pageSize, long total, List<UserRow> items) {
    }

    public record WeekCount(LocalDate weekStart, long entries) {
    }

    public record LinkedVisit(Instant firstSeenAt, String source, String device) {
    }

    public record UserDetail(
            UUID userId, String email, Instant signedUpAt, Instant lastActiveAt, String currency,
            String signInMethod, boolean emailConfirmed, boolean onboarded, String status, String role,
            long entryCount, long activeDevices, Instant lastSignInAt, List<WeekCount> entriesPerWeek,
            long coachQuestions, boolean hasPhoto, String disabledReason, LinkedVisit linkedVisit) {
    }

    private static final String ROW_SELECT = """
            select u.id, u.email, u.created_at, p.currency, u.google_id is not null as has_google,
                   u.password_hash is not null as has_password, u.email_verified,
                   coalesce(p.onboarded, false) as onboarded, u.disabled, u.role, u.last_sign_in_at,
                   u.disabled_reason, p.avatar_key is not null as has_photo,
                   (select count(*) from transactions t where t.user_id = u.id) as entry_count,
                   greatest((select max(t.created_at) from transactions t where t.user_id = u.id),
                            u.last_sign_in_at) as last_active
            from users u left join profiles p on p.user_id = u.id
            """;

    private final JdbcClient jdbc;
    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AccountService accountService;
    private final AuthService authService;
    private final AuditService auditService;
    private final com.finlog.mcp.ConnectionService assistantConnections;

    @Transactional(readOnly = true)
    public UserPage list(
            String q, String status, LocalDate signedUpFrom, LocalDate signedUpTo, String sort, Integer pageNumber) {
        int page = AdminTime.checkPage(pageNumber);
        StringBuilder where = new StringBuilder(" where true");
        List<Object[]> params = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            where.append(" and u.email ilike :q escape '\\'");
            String escaped = q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            params.add(new Object[] {"q", "%" + escaped + "%"});
        }
        if (status != null) {
            switch (status) {
                case "active" -> where.append(" and not u.disabled");
                case "disabled" -> where.append(" and u.disabled");
                case "unconfirmed" -> where.append(" and not u.email_verified");
                case "not_onboarded" -> where.append(" and not coalesce(p.onboarded, false)");
                default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown status.");
            }
        }
        if (signedUpFrom != null) {
            where.append(" and u.created_at >= :from");
            params.add(new Object[] {"from", Timestamp.from(AdminTime.start(signedUpFrom))});
        }
        if (signedUpTo != null) {
            where.append(" and u.created_at < :to");
            params.add(new Object[] {"to", Timestamp.from(AdminTime.endOf(signedUpTo))});
        }
        String order = switch (sort == null ? "newest" : sort) {
            case "newest" -> "created_at desc";
            case "oldest" -> "created_at asc";
            case "last_active" -> "last_active desc nulls last, created_at desc";
            case "most_entries" -> "entry_count desc, created_at desc";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown sort.");
        };

        var count = jdbc.sql("select count(*) from users u left join profiles p on p.user_id = u.id" + where);
        for (Object[] p : params) {
            count = count.param((String) p[0], p[1]);
        }
        long total = count.query(Long.class).single();

        var query = jdbc.sql("select * from (" + ROW_SELECT + where + ") x order by " + order
                + ", id limit :limit offset :offset");
        for (Object[] p : params) {
            query = query.param((String) p[0], p[1]);
        }
        List<UserRow> items = query
                .param("limit", AdminTime.PAGE_SIZE)
                .param("offset", (long) (page - 1) * AdminTime.PAGE_SIZE)
                .query((rs, n) -> mapRow(rs))
                .list();
        return new UserPage(page, AdminTime.PAGE_SIZE, total, items);
    }

    @Transactional(readOnly = true)
    public UserDetail get(UUID userId) {
        var found = jdbc.sql(ROW_SELECT + " where u.id = :id").param("id", userId)
                .query((rs, n) -> new Object[] {mapRow(rs), rs.getTimestamp("last_sign_in_at"),
                        rs.getString("disabled_reason"), rs.getBoolean("has_photo")})
                .optional()
                .orElseThrow(this::notFound);
        UserRow row = (UserRow) found[0];

        long devices = jdbc.sql("select count(*) from refresh_tokens where user_id = :id"
                        + " and revoked_at is null and expires_at > now()")
                .param("id", userId).query(Long.class).single();
        long questions = jdbc.sql("select count(*) from insights where user_id = :id")
                .param("id", userId).query(Long.class).single();

        LocalDate thisWeek = AdminTime.bucketStart(AdminTime.today(), "week");
        LocalDate firstWeek = thisWeek.minusWeeks(7);
        var perWeek = new java.util.HashMap<LocalDate, Long>();
        jdbc.sql("select date_trunc('week', created_at at time zone 'Africa/Lagos')::date as w, count(*) as c"
                        + " from transactions where user_id = :id and created_at >= :from group by 1")
                .param("id", userId)
                .param("from", Timestamp.from(AdminTime.start(firstWeek)))
                .query((rs, n) -> {
                    perWeek.put(rs.getObject("w", LocalDate.class), rs.getLong("c"));
                    return null;
                })
                .list();
        List<WeekCount> weeks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            LocalDate w = firstWeek.plusWeeks(i);
            weeks.add(new WeekCount(w, perWeek.getOrDefault(w, 0L)));
        }

        LinkedVisit visit = jdbc.sql("""
                        select e.received_at, coalesce(nullif(e.utm_source, ''), nullif(e.referrer, ''), 'direct') as src,
                               e.device
                        from visitor_links vl
                        join events e on e.visitor_id = vl.visitor_id
                        where vl.user_id = :id order by e.received_at limit 1
                        """)
                .param("id", userId)
                .query((rs, n) -> new LinkedVisit(
                        rs.getTimestamp("received_at").toInstant(), rs.getString("src").toLowerCase(), rs.getString("device")))
                .optional()
                .orElse(null);

        Timestamp lastSignIn = (Timestamp) found[1];
        return new UserDetail(
                row.userId(), row.email(), row.signedUpAt(), row.lastActiveAt(), row.currency(), row.signInMethod(),
                row.emailConfirmed(), row.onboarded(), row.status(), row.role(), row.entryCount(), devices,
                lastSignIn == null ? null : lastSignIn.toInstant(), weeks, questions, (Boolean) found[3],
                (String) found[2], visit);
    }

    @Transactional
    public void resendConfirmation(User admin, UUID userId) {
        User user = find(userId);
        authService.resendConfirmationForAdmin(user);
        auditService.record(admin, "user.resend_confirmation", user, null);
    }

    @Transactional
    public void signOut(User admin, UUID userId) {
        User user = find(userId);
        refreshTokenRepository.revokeAllForUser(user.getId(), Instant.now());
        assistantConnections.revokeAllForUser(user.getId());
        auditService.record(admin, "user.signout", user, null);
    }

    @Transactional
    public void disable(User admin, UUID userId, String reason) {
        User user = find(userId);
        if (user.getId().equals(admin.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't disable your own account.");
        }
        user.setDisabled(true);
        user.setDisabledReason(reason);
        refreshTokenRepository.revokeAllForUser(user.getId(), Instant.now());
        auditService.record(admin, "user.disable", user, reason);
    }

    @Transactional
    public void enable(User admin, UUID userId) {
        User user = find(userId);
        user.setDisabled(false);
        user.setDisabledReason(null);
        auditService.record(admin, "user.enable", user, null);
    }

    @Transactional
    public void delete(User admin, UUID userId, String confirm, String reason) {
        if (!"DELETE".equals(confirm)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type DELETE to confirm.");
        }
        User user = find(userId);
        if (user.getId().equals(admin.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't delete your own account here.");
        }
        // The audit row keeps the email as it was; it has no foreign key to the account.
        auditService.record(admin, "user.delete", user, reason);
        accountService.deleteAccountAndData(user);
    }

    private User find(UUID userId) {
        return userRepository.findById(userId).orElseThrow(this::notFound);
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found.");
    }

    private static UserRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        boolean google = rs.getBoolean("has_google");
        boolean password = rs.getBoolean("has_password");
        Timestamp lastActive = rs.getTimestamp("last_active");
        return new UserRow(
                rs.getObject("id", UUID.class),
                rs.getString("email"),
                rs.getTimestamp("created_at").toInstant(),
                lastActive == null ? null : lastActive.toInstant(),
                rs.getString("currency"),
                google && password ? "both" : google ? "google" : "email",
                rs.getBoolean("email_verified"),
                rs.getBoolean("onboarded"),
                rs.getBoolean("disabled") ? "disabled" : "active",
                rs.getString("role"),
                rs.getLong("entry_count"));
    }
}
