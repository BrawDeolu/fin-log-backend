-- Notification choices (stored only; sending reminders is a separate task).
CREATE TABLE notification_settings (
    user_id UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    daily_on BOOLEAN NOT NULL DEFAULT true,
    daily_time VARCHAR(5) NOT NULL DEFAULT '20:00',
    budget_on BOOLEAN NOT NULL DEFAULT true,
    budget_at INT NOT NULL DEFAULT 80,
    weekly_on BOOLEAN NOT NULL DEFAULT true,
    weekly_day VARCHAR(10) NOT NULL DEFAULT 'Sunday',
    coach_on BOOLEAN NOT NULL DEFAULT true,
    email_on BOOLEAN NOT NULL DEFAULT false,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

-- Profile photo: random file key, null when there is no photo.
ALTER TABLE profiles ADD COLUMN avatar_key VARCHAR(64);

-- Multi-currency: amount stays in `currency`; amount_home is the same value in the main currency.
ALTER TABLE transactions ADD COLUMN amount_home NUMERIC(14, 2);
ALTER TABLE transactions ADD COLUMN fx_rate NUMERIC(18, 8);
UPDATE transactions SET amount_home = amount, fx_rate = 1;
ALTER TABLE transactions ALTER COLUMN amount_home SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN fx_rate SET NOT NULL;

-- Short line written by the coach for the Pulse preview.
ALTER TABLE insights ADD COLUMN headline VARCHAR(80);
