-- Proof of consent for the newsletter (notification_settings.email_on).
ALTER TABLE notification_settings ADD COLUMN newsletter_consent_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE notification_settings ADD COLUMN newsletter_opted_out_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE notification_settings ADD COLUMN newsletter_source VARCHAR(20);

-- Landing page sign-ups: the first time each address asked. ip_hash is a keyed hash, never the address itself.
CREATE TABLE newsletter_signups (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    source VARCHAR(20) NOT NULL,
    ip_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

-- Changes still to be made in Kit, oldest first per address. No link to users: a deleted account still has to be
-- unsubscribed. Rows are removed once done.
CREATE TABLE kit_outbox (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    action VARCHAR(20) NOT NULL CHECK (action IN ('subscribe_app', 'subscribe_landing', 'unsubscribe')),
    first_name VARCHAR(255),
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX idx_kit_outbox_email ON kit_outbox (email, id);

-- People who turned the newsletter on before it was connected. updated_at is the closest date we have.
UPDATE notification_settings SET newsletter_consent_at = updated_at, newsletter_source = 'app' WHERE email_on;
INSERT INTO kit_outbox (email, action, first_name)
SELECT lower(u.email), 'subscribe_app', p.display_name
FROM notification_settings n
JOIN users u ON u.id = n.user_id
LEFT JOIN profiles p ON p.user_id = u.id
WHERE n.email_on AND u.email_verified AND NOT u.disabled;
