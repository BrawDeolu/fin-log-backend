--liquibase formatted sql

--changeset finlog:001-create-users
CREATE TABLE users (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

--changeset finlog:002-create-profiles
CREATE TABLE profiles (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL UNIQUE REFERENCES users (id) ON DELETE CASCADE,
    display_name VARCHAR(80),
    currency VARCHAR(8) NOT NULL DEFAULT 'NGN',
    monthly_income NUMERIC(14, 2),
    monthly_budget NUMERIC(14, 2),
    savings_target NUMERIC(14, 2),
    goals TEXT,
    onboarded BOOLEAN NOT NULL DEFAULT false,
    budget_items JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

--changeset finlog:003-create-transactions
CREATE TABLE transactions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    kind VARCHAR(10) NOT NULL DEFAULT 'expense',
    amount NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(8) NOT NULL DEFAULT 'NGN',
    category VARCHAR(50) NOT NULL DEFAULT 'Other',
    merchant VARCHAR(255),
    note VARCHAR(500),
    raw_text TEXT NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX transactions_user_occurred_idx ON transactions (user_id, occurred_at DESC);

--changeset finlog:004-create-insights
CREATE TABLE insights (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    question TEXT,
    advice TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX insights_user_created_idx ON insights (user_id, created_at DESC);
