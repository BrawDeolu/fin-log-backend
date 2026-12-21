-- MCP connector: assistants (Claude, ChatGPT...) that act for a person through /mcp.

-- Entries logged by an assistant are saved with via = 'assistant'.
ALTER TABLE transactions DROP CONSTRAINT transactions_via_check;
ALTER TABLE transactions ALTER COLUMN via TYPE VARCHAR(12);
ALTER TABLE transactions ADD CONSTRAINT transactions_via_check CHECK (via IN ('text', 'voice', 'assistant'));

-- Registered apps (dynamic client registration, or a client-id metadata document cached from a URL).
CREATE TABLE oauth_clients (
    id UUID PRIMARY KEY,
    client_id VARCHAR(500) NOT NULL UNIQUE,
    secret_hash VARCHAR(64),
    auth_method VARCHAR(30) NOT NULL DEFAULT 'none',
    name VARCHAR(60) NOT NULL,
    logo_uri VARCHAR(500),
    client_uri VARCHAR(500),
    redirect_uris TEXT NOT NULL,            -- one per line
    metadata_fetched_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

-- Started by /oauth/authorize, answered on the consent screen. Lives 10 minutes.
CREATE TABLE connect_requests (
    id UUID PRIMARY KEY,
    client_pk UUID NOT NULL REFERENCES oauth_clients (id) ON DELETE CASCADE,
    redirect_uri TEXT NOT NULL,
    state TEXT,
    code_challenge VARCHAR(128) NOT NULL,
    scopes VARCHAR(40) NOT NULL,            -- space separated
    resource VARCHAR(500),
    user_id UUID REFERENCES users (id) ON DELETE CASCADE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    answered_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX connect_requests_expires_idx ON connect_requests (expires_at);

-- One active connection per person per app.
CREATE TABLE connections (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    client_pk UUID NOT NULL REFERENCES oauth_clients (id) ON DELETE CASCADE,
    scopes VARCHAR(40) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_used_at TIMESTAMP WITH TIME ZONE,
    revoked_at TIMESTAMP WITH TIME ZONE
);
CREATE UNIQUE INDEX connections_active_idx ON connections (user_id, client_pk) WHERE revoked_at IS NULL;
CREATE INDEX connections_user_idx ON connections (user_id);

-- Authorization codes and tokens are stored hashed (HMAC-SHA256), never in the clear.
CREATE TABLE oauth_codes (
    code_hash VARCHAR(64) PRIMARY KEY,
    connection_id UUID NOT NULL REFERENCES connections (id) ON DELETE CASCADE,
    redirect_uri TEXT NOT NULL,
    code_challenge VARCHAR(128) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX oauth_codes_connection_idx ON oauth_codes (connection_id);

CREATE TABLE oauth_tokens (
    id UUID PRIMARY KEY,
    connection_id UUID NOT NULL REFERENCES connections (id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    kind VARCHAR(7) NOT NULL CHECK (kind IN ('access', 'refresh')),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE,       -- refresh tokens work once
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX oauth_tokens_connection_idx ON oauth_tokens (connection_id);
