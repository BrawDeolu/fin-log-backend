package com.finlog.integration;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpMethod;

/** Helpers for the admin dashboard tests. */
abstract class AdminTestSupport extends IntegrationTestBase {

    protected Session withRole(String role) throws Exception {
        Session s = register();
        jdbc.update("update users set role = ? where id = ?", role, s.userId());
        return s;
    }

    protected Session admin() throws Exception {
        return withRole("admin");
    }

    protected Session viewer() throws Exception {
        return withRole("viewer");
    }

    /** Created at an exact moment, with the setup flags the funnel counts. */
    protected Session userCreatedAt(String isoUtc, boolean confirmed, boolean onboarded) throws Exception {
        Session s = register();
        jdbc.update("update users set created_at = ?, email_verified = ? where id = ?",
                Timestamp.from(Instant.parse(isoUtc)), confirmed, s.userId());
        jdbc.update("update profiles set onboarded = ? where user_id = ?", onboarded, s.userId());
        return s;
    }

    protected void entryAt(UUID userId, String isoUtc, String via) {
        jdbc.update("insert into transactions(id,user_id,kind,amount,currency,category,raw_text,amount_home,fx_rate,"
                        + "created_at,occurred_at,via) values (?,?,'expense',100,'NGN','Other','seed',100,1,?,?,?)",
                UUID.randomUUID(), userId, Timestamp.from(Instant.parse(isoUtc)), Timestamp.from(Instant.parse(isoUtc)), via);
    }

    protected void eventAt(String isoUtc, String visitor, String type, String name, String source, String utmSource,
            String referrer, String device, UUID userId) {
        jdbc.update("insert into events(id,visitor_id,source,type,name,path,at,received_at,utm_source,referrer,device,user_id)"
                        + " values (?,?,?,?,?,'/',?,?,?,?,?,?)",
                UUID.randomUUID(), visitor, source, type, name, Timestamp.from(Instant.parse(isoUtc)),
                Timestamp.from(Instant.parse(isoUtc)), utmSource, referrer, device, userId);
    }

    protected void aiCall(String isoUtc, String feature, String model, int in, int out, double audio, boolean ok,
            String error, int ms, UUID userId) {
        jdbc.update("insert into ai_calls(id,at,feature,model,input_tokens,output_tokens,audio_seconds,success,error,"
                        + "duration_ms,user_id) values (?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), Timestamp.from(Instant.parse(isoUtc)), feature, model, in, out, audio, ok, error, ms, userId);
    }

    protected org.springframework.test.web.servlet.ResultActions get(String path, Session as) throws Exception {
        return call(HttpMethod.GET, path, as);
    }
}
