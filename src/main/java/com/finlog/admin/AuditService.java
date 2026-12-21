package com.finlog.admin;

import com.finlog.user.User;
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

/** Append-only. Callers invoke {@link #record} inside the transaction of the change being audited. */
@Service
@RequiredArgsConstructor
public class AuditService {

    static final List<String> ACTIONS = List.of(
            "team.add", "team.remove", "user.disable", "user.enable", "user.delete", "user.signout",
            "user.resend_confirmation");

    public record AuditEntry(
            UUID id, Instant at, UUID adminId, String adminEmail, String action, UUID targetUserId,
            String targetEmail, String note) {
    }

    public record AuditPage(int page, int pageSize, long total, List<AuditEntry> items) {
    }

    private final JdbcClient jdbc;

    public void record(User admin, String action, User target, String note) {
        jdbc.sql("""
                        insert into audit_log(id, at, admin_id, admin_email, action, target_user_id, target_email, note)
                        values (:id, now(), :adminId, :adminEmail, :action, :targetId, :targetEmail, :note)
                        """)
                .param("id", UUID.randomUUID())
                .param("adminId", admin.getId())
                .param("adminEmail", admin.getEmail())
                .param("action", action)
                .param("targetId", target == null ? null : target.getId(), java.sql.Types.OTHER)
                .param("targetEmail", target == null ? null : target.getEmail(), java.sql.Types.VARCHAR)
                .param("note", note, java.sql.Types.VARCHAR)
                .update();
    }

    @Transactional(readOnly = true)
    public AuditPage list(LocalDate from, LocalDate to, UUID adminId, String action, Integer pageNumber) {
        int page = AdminTime.checkPage(pageNumber);
        if (action != null && !ACTIONS.contains(action)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Unknown action.");
        }
        if (from != null && to != null && to.isBefore(from)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The end date can't be before the start date.");
        }
        StringBuilder where = new StringBuilder(" where true");
        List<Object[]> params = new ArrayList<>();
        if (from != null) {
            where.append(" and at >= :from");
            params.add(new Object[] {"from", Timestamp.from(AdminTime.start(from))});
        }
        if (to != null) {
            where.append(" and at < :to");
            params.add(new Object[] {"to", Timestamp.from(AdminTime.endOf(to))});
        }
        if (adminId != null) {
            where.append(" and admin_id = :adminId");
            params.add(new Object[] {"adminId", adminId});
        }
        if (action != null) {
            where.append(" and action = :action");
            params.add(new Object[] {"action", action});
        }

        var count = jdbc.sql("select count(*) from audit_log" + where);
        for (Object[] p : params) {
            count = count.param((String) p[0], p[1]);
        }
        long total = count.query(Long.class).single();

        var query = jdbc.sql("select * from audit_log" + where + " order by at desc, id limit :limit offset :offset");
        for (Object[] p : params) {
            query = query.param((String) p[0], p[1]);
        }
        List<AuditEntry> items = query
                .param("limit", AdminTime.PAGE_SIZE)
                .param("offset", (long) (page - 1) * AdminTime.PAGE_SIZE)
                .query((rs, n) -> new AuditEntry(
                        rs.getObject("id", UUID.class),
                        rs.getTimestamp("at").toInstant(),
                        rs.getObject("admin_id", UUID.class),
                        rs.getString("admin_email"),
                        rs.getString("action"),
                        rs.getObject("target_user_id", UUID.class),
                        rs.getString("target_email"),
                        rs.getString("note")))
                .list();
        return new AuditPage(page, AdminTime.PAGE_SIZE, total, items);
    }
}
