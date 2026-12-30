-- Days the person marked "Nothing spent today"; they count towards the logging streak.
CREATE TABLE no_spend_days (
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    day DATE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, day)
);

-- Reminder emails are opt-out. timezone is an IANA name; null until the app sends it (Africa/Lagos is used).
ALTER TABLE notification_settings ADD COLUMN reminder_email_on BOOLEAN NOT NULL DEFAULT true;
ALTER TABLE notification_settings ADD COLUMN timezone VARCHAR(64);

-- Kept apart from the settings so saving settings can never overwrite it.
-- last_sent_on: the user's own date. paused_at: gone quiet; no more reminders until they log after this.
CREATE TABLE reminder_state (
    user_id UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    last_sent_on DATE,
    paused_at TIMESTAMP WITH TIME ZONE
);

-- One row per reminder sent, for the dashboard and for rotating the copy.
CREATE TABLE reminder_emails (
    id UUID PRIMARY KEY,
    user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    sent_at TIMESTAMP WITH TIME ZONE NOT NULL,
    copy_key VARCHAR(20) NOT NULL,
    streak INT NOT NULL
);
CREATE INDEX idx_reminder_emails_sent_at ON reminder_emails (sent_at);
CREATE INDEX idx_reminder_emails_user ON reminder_emails (user_id, sent_at DESC);

-- source: app (settings screen) or email (the link or the mail app's unsubscribe button).
CREATE TABLE reminder_opt_outs (
    id UUID PRIMARY KEY,
    user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    source VARCHAR(10) NOT NULL
);
CREATE INDEX idx_reminder_opt_outs_at ON reminder_opt_outs (at);

-- People who are already quiet at launch start paused, so they get no email out of the blue.
INSERT INTO reminder_state (user_id, paused_at)
SELECT u.id, now()
FROM users u
WHERE u.created_at < now() - interval '14 days'
  AND NOT EXISTS (
      SELECT 1 FROM transactions t WHERE t.user_id = u.id AND t.created_at >= now() - interval '14 days');
