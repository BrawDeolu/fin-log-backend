package com.finlog.admin;

import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only dashboard data. Viewers and admins may call all of it. */
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
public class AdminDashboardController {

    private final FunnelService funnelService;
    private final OverviewService overviewService;
    private final AiStatsService aiStatsService;
    private final StatusService statusService;
    private final ReminderStatsService reminderStatsService;

    @GetMapping("/funnel")
    public FunnelService.Funnel funnel(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String bucket) {
        return funnelService.funnel(from, to, bucket);
    }

    @GetMapping("/funnel/sources")
    public FunnelService.Sources sources(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return funnelService.sources(from, to);
    }

    @GetMapping("/funnel/clicks")
    public List<FunnelService.ClickRow> clicks(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return funnelService.clicks(from, to);
    }

    @GetMapping("/funnel/onboarding")
    public FunnelService.Onboarding onboarding(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return funnelService.onboarding(from, to);
    }

    @GetMapping("/overview")
    public OverviewService.Overview overview(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return overviewService.get(date);
    }

    @GetMapping("/ai")
    public AiStatsService.AiStats ai(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String bucket) {
        return aiStatsService.stats(from, to, bucket);
    }

    @GetMapping("/reminders")
    public ReminderStatsService.ReminderStats reminders(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reminderStatsService.stats(from, to);
    }

    @GetMapping("/status")
    public StatusService.SystemStatus status() {
        return statusService.check();
    }
}
