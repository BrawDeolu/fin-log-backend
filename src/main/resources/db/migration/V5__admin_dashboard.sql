-- A1 roles, U3 disabled accounts
ALTER TABLE users ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'user';
ALTER TABLE users ADD COLUMN role_updated_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE users ADD COLUMN disabled BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE users ADD COLUMN disabled_reason VARCHAR(300);
ALTER TABLE users ADD COLUMN last_sign_in_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE users ADD CONSTRAINT users_role_check CHECK (role IN ('user', 'viewer', 'admin'));
CREATE INDEX users_created_at_idx ON users (created_at);

-- G4: how the words were entered; AI1: category changes made after logging
ALTER TABLE transactions ADD COLUMN via VARCHAR(10) NOT NULL DEFAULT 'text';
ALTER TABLE transactions ADD COLUMN category_changed_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE transactions ADD CONSTRAINT transactions_via_check CHECK (via IN ('text', 'voice'));
CREATE INDEX transactions_created_at_idx ON transactions (created_at);

-- A3: audit log. No foreign keys: rows must outlive the accounts they mention.
CREATE TABLE audit_log (
    id UUID PRIMARY KEY,
    at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    admin_id UUID NOT NULL,
    admin_email VARCHAR(255) NOT NULL,
    action VARCHAR(40) NOT NULL,
    target_user_id UUID,
    target_email VARCHAR(255),
    note VARCHAR(300)
);
CREATE INDEX audit_log_at_idx ON audit_log (at DESC);
CREATE INDEX audit_log_admin_idx ON audit_log (admin_id);

-- G1: usage events. No IP address and no user agent are stored.
CREATE TABLE events (
    id UUID PRIMARY KEY,
    visitor_id VARCHAR(40) NOT NULL,
    source VARCHAR(10) NOT NULL,
    type VARCHAR(20) NOT NULL,
    name VARCHAR(80),
    path VARCHAR(200) NOT NULL,
    at TIMESTAMP WITH TIME ZONE NOT NULL,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    referrer VARCHAR(255),
    utm_source VARCHAR(100),
    utm_medium VARCHAR(100),
    utm_campaign VARCHAR(100),
    device VARCHAR(10),
    standalone BOOLEAN,
    user_id UUID REFERENCES users (id) ON DELETE SET NULL
);
CREATE INDEX events_type_received_idx ON events (type, received_at);
CREATE INDEX events_visitor_idx ON events (visitor_id);
CREATE INDEX events_user_idx ON events (user_id) WHERE user_id IS NOT NULL;

-- G1: the landing visit a new account came from (first link per user only).
CREATE TABLE visitor_links (
    user_id UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    visitor_id VARCHAR(40) NOT NULL,
    linked_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX visitor_links_visitor_idx ON visitor_links (visitor_id);

-- AI1: one row per call to an AI provider. Never the prompt or the reply.
CREATE TABLE ai_calls (
    id UUID PRIMARY KEY,
    at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    feature VARCHAR(12) NOT NULL,
    model VARCHAR(80) NOT NULL,
    input_tokens INT NOT NULL DEFAULT 0,
    output_tokens INT NOT NULL DEFAULT 0,
    audio_seconds NUMERIC(10, 2) NOT NULL DEFAULT 0,
    success BOOLEAN NOT NULL,
    error VARCHAR(200),
    duration_ms INT NOT NULL DEFAULT 0,
    user_id UUID REFERENCES users (id) ON DELETE SET NULL
);
CREATE INDEX ai_calls_at_idx ON ai_calls (at);
