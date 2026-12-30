# FinLog Application

FinLog is a personal finance logging API. Users log spending and income in plain language, an AI model (Anthropic Claude) extracts structured transactions from the text, and the API offers budgeting plans, insights and advice on top of that data.

## Tech stack

- Java 21, Spring Boot 4.1
- Spring Web MVC, Spring Data JPA, Spring Security (JWT), Bean Validation
- PostgreSQL 16 with Flyway migrations
- Anthropic Claude for transaction extraction and advice
- Email via Resend (HTTP API) or SMTP; falls back to logging emails locally
- Maven (wrapper included), Docker / Docker Compose

## Project layout

```
src/main/java/com/finlog/
  ai/           Claude client and extracted-transaction model
  auth/         Register, login, refresh tokens, email confirmation/codes, Google sign-in
  config/       Typed properties, Jackson config, JWT secret guard
  insight/      Money coach: computed facts and saved advice
  install/      Install status endpoint
  mail/         Email sending (Resend / SMTP / log)
  newsletter/   Newsletter sign-ups through Kit
  plan/         Budget plan
  profile/      User profile and budget items
  reminder/     Log reminder emails and "nothing spent" days
  security/     Security config, JWT service/filter, Google token verification
  transaction/  Transactions and natural-language logging
  user/         User entity
src/main/resources/db/migration/   Flyway migrations (V1..V8)
deploy/                            deploy.sh and nginx config
docs/IMPLEMENTATION.md             Implementation notes
postman/                           Postman collection
```

## Getting started

### Prerequisites

- JDK 21
- Docker (for local Postgres)

### Run locally

```bash
# 1. Start Postgres (localhost:5432, db "finlog", user/password postgres/postgres)
docker compose up -d

# 2. Run the app
export ANTHROPIC_API_KEY=sk-ant-...   # optional, needed for AI features
./mvnw spring-boot:run
```

The API is served under the `/api` context path at `http://localhost:8080/api`. Flyway applies migrations on startup.

Quick check: `curl http://localhost:8080/api/install/status`

### Tests

```bash
./mvnw test
```

## Configuration

All settings are environment variables with local-friendly defaults (see `src/main/resources/application.yaml` and `.env.example`).

| Variable | Purpose | Default |
| --- | --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Database connection | `jdbc:postgresql://localhost:5432/finlog`, `postgres`, `postgres` |
| `JWT_SECRET` | JWT signing key (32+ bytes). The app refuses to start in `prod`/`staging` with a missing, short or dev default value | dev-only value |
| `JWT_EXPIRATION_MINUTES` | Access token lifetime | `60` |
| `REFRESH_TOKEN_DAYS` | Refresh token lifetime | `30` |
| `REQUIRE_EMAIL_CONFIRMATION` | Require email confirmation before sign-in | `false` |
| `GOOGLE_CLIENT_IDS` | Comma-separated Google OAuth client IDs | empty |
| `APP_URL` | Frontend base URL used in emails | `http://localhost:3000` |
| `CORS_ALLOWED_ORIGINS` | Comma-separated allowed browser origins (wildcards supported) | `localhost:3000`, `localhost:5173` |
| `MAIL_FROM`, `RESEND_API_KEY` | Resend email delivery | unset (emails are logged) |
| `SPRING_MAIL_HOST`, `_PORT`, `_USERNAME`, `_PASSWORD` | SMTP delivery alternative | unset |
| `REMINDER_CRON` | When due log reminder emails are sent; `-` turns them off | every 15 minutes |
| `KIT_API_KEY`, `KIT_LANDING_FORM_ID`, `KIT_APP_TAG_ID` | Newsletter through Kit; until all three are set, changes wait in the database | empty |
| `KIT_WEBHOOK_SECRET` | Checks Kit's unsubscribe webhook (`POST /api/webhooks/kit`) | empty (answers 401) |
| `ANTHROPIC_API_KEY`, `ANTHROPIC_MODEL` | Claude access | empty, `claude-sonnet-5-5` |
| `ADMIN_EMAILS` | Comma-separated emails that become admins (admin dashboard) when they sign in | empty |
| `AI_PRICES` | JSON of per-model prices used for the dashboard's AI cost estimate (see `docs/IMPLEMENTATION.md`) | `{}` |

## API overview

All routes are prefixed with `/api`.

| Area | Endpoints |
| --- | --- |
| Auth (`/auth`) | `POST /register`, `/login`, `/refresh`, `/logout`, `/google`, `/confirm-email`, `/resend-confirmation`, `/email-code/send`, `/email-code/verify`; `GET /me` |
| Transactions (`/transactions`) | `GET`, `POST /log` (natural-language entry), `DELETE /{id}` |
| Profile (`/profile`) | `GET`, `PUT` |
| Plan (`/plan`) | `GET` |
| Insights (`/insights`) | `GET`, `POST /advice` |
| Settings and streak | `GET`/`PUT /settings/notifications`; `GET /streak/no-spend`, `PUT`/`DELETE /streak/no-spend/{date}` |
| Newsletter | `POST /newsletter/subscribe` (public), `POST /webhooks/kit` (signed) |
| Install | `GET /install/status` |

A ready-to-import Postman collection is in `postman/FinLog.postman_collection.json`.

## Deployment

Production runs via `docker-compose.prod.yml` behind nginx (`deploy/nginx-finlog.conf`).

1. Copy `.env.example` to `.env` on the server and fill in real values. Never commit the real `.env`.
2. Run `deploy/deploy.sh`.

CI is defined in `.github/workflows/ci.yml`.
