package com.finlog.tracking;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Usage events are kept for 13 months. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataRetentionJob {

    private final JdbcClient jdbc;

    @Scheduled(cron = "0 30 3 * * *")
    public void deleteOldEvents() {
        int deleted = purgeEvents();
        if (deleted > 0) {
            log.info("Deleted {} usage events older than 13 months", deleted);
        }
    }

    public int purgeEvents() {
        return jdbc.sql("delete from events where received_at < now() - interval '13 months'").update();
    }
}
