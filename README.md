# Notification System

A centralised **notification service** built with **Java 21** and **Spring Boot 4**. Other applications send it notifications through a secured REST API, and the service delivers them **asynchronously** by **email** or **webhook**, with priorities, automatic retries and delivery tracking.

The repository contains two applications:

- **Notification Service** (`/`): the REST API, the persistent delivery queue, the background workers and an admin web UI.
- **Client App** (`/client-app`): a demo client that runs as two separate applications (*Portal Académico* and *Biblioteca*). Each one authenticates with **OAuth 2.0 (Auth0)**, submits notifications and receives webhooks.

---

## Features

**Delivery**
- **Email** (TO / CC / BCC) over SMTP and **webhooks** (HTTP POST with a JSON body)
- **Asynchronous processing**: the API answers `202 Accepted` right away, and background workers do the delivery
- **Priorities** (`HIGH`, `NORMAL`, `LOW`) scheduled with **Weighted Round Robin** (4 : 2 : 1 by default), so high-priority messages go first without starving the low-priority ones
- **Automatic retries** with **exponential backoff** (10 s, 20 s, 40 s…) and up to 3 attempts per notification
- **Full attempt history**: every attempt is stored with its date, result and error message
- **Bounce detection**: the service checks the mailbox over IMAP and marks emails that bounced as `FAILED`, including which recipients failed
- **SMTP rate-limit handling**: transient or throttling errors trigger a backoff and a global cooldown shared by all workers

**Security**
- REST API protected with **OAuth 2.0 Client Credentials** and **RS256 JWT** access tokens issued by **Auth0**
- **Permission-based authorization** (`notifications:create`, `notifications:read`) per client application
- The **sending application is taken from the token**, never from the request body, so a client cannot pretend to be another one
- **JWKS caching with outage tolerance**: tokens keep being validated even if Auth0 is briefly unreachable
- Consistent **JSON error responses** for `401` and `403`

**Other**
- Interactive API documentation with **Swagger UI / OpenAPI**
- Admin web UI (Thymeleaf) to create notifications and inspect their status and attempts
- **48 automated tests** (JUnit, Spring MVC Test, Spring Security Test, Mockito)

---

## Architecture

```mermaid
flowchart LR
    C[Client apps<br/>Portal Académico :8081<br/>Biblioteca :8082]
    A[Auth0<br/>OAuth 2.0]
    C -- "1 · client credentials" --> A
    C -- "2 · REST + Bearer JWT" --> API

    subgraph NS["Notification Service :8080"]
        API[REST API<br/>/api/v1/notifications] --> Q[(MySQL<br/>notifications + queue)]
        Q --> W[Workers<br/>WRR scheduler]
    end

    W -- SMTP --> E[Email]
    W -- "HTTP POST" --> WH[Webhook endpoints]
```

### How a notification is processed

```mermaid
sequenceDiagram
    participant C as Client app
    participant API as REST API
    participant DB as MySQL
    participant W as Worker
    participant D as Email / Webhook

    C->>API: POST /api/v1/notifications (Bearer JWT)
    API->>API: Validate token, permission and payload
    API->>DB: Save notification + queue item (one transaction)
    API-->>C: 202 Accepted + Location
    loop every 2 s
        W->>DB: Oldest ready item per priority
        W->>W: Pick next priority (Weighted Round Robin)
        W->>DB: Claim item atomically (CREATED/RETRYING to PROCESSING)
        W->>D: Deliver
        alt delivered
            W->>DB: Status SENT, remove from queue
        else failed, attempts left
            W->>DB: Status RETRYING, next attempt with exponential backoff
        else no attempts left
            W->>DB: Status FAILED, remove from queue
        end
    end
    C->>API: GET /api/v1/notifications/{id}/status
    API-->>C: 200 OK (status, attempts, failure reason)
```

### Notification lifecycle

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> PROCESSING : claimed by a worker
    PROCESSING --> RETRYING : failed, attempts left
    RETRYING --> PROCESSING : backoff elapsed
    PROCESSING --> SENT : delivered
    PROCESSING --> FAILED : no attempts left
    SENT --> FAILED : email bounce detected
```

---

## Key design decisions

| Problem | Solution |
|---|---|
| The client should not wait for slow SMTP servers or webhooks | The API only **persists and enqueues** (`202 Accepted`); delivery happens in `@Scheduled` workers |
| A notification must never be lost if the service crashes | The notification and its queue item are saved **in the same transaction**, in a **database-backed queue** |
| Two workers must not deliver the same message | Each item is **claimed with an atomic conditional `UPDATE`** (`WHERE status IN ('CREATED','RETRYING')`); a worker that loses the race simply moves on |
| A crash in the middle of a delivery leaves items stuck in `PROCESSING` | **Recovery on startup**, plus a periodic recovery of locks older than 5 minutes |
| High-priority messages must go first, without starving the others | **Weighted Round Robin** over the oldest ready item of each priority; empty priorities are skipped without losing the cycle position |
| Temporary failures (network, SMTP limits) | Retries with **exponential backoff** at the queue level, plus backoff and a **global cooldown** inside the email channel |
| Adding a new channel (SMS, push…) should not change existing code | **Strategy + Factory**: each channel implements `DeliveryChannel` and is discovered automatically by `DeliveryChannelFactory` |
| Knowing whether an email really arrived | A periodic job searches IMAP for bounces (`In-Reply-To` + `X-Failed-Recipients`) for messages sent in the last 15 minutes |
| A client could fake its identity in the request | The source application comes from the **JWT** (custom claim, `azp` or `sub`), never from the body |
| Auth0 could be temporarily down | Signing keys are cached (30 min) with **24 h outage tolerance** |

---

## REST API

Base path: `/api/v1/notifications`. Every request needs `Authorization: Bearer <access token>`.

| Method | Endpoint | Permission | Description | Status codes |
|---|---|---|---|---|
| `POST` | `/api/v1/notifications` | `notifications:create` | Submit a notification | 202, 400, 401, 403 |
| `GET` | `/api/v1/notifications/{id}/status` | `notifications:read` | Delivery status | 200, 401, 403, 404 |
| `GET` | `/api/v1/notifications/{id}` | `notifications:read` | Full result, including the attempt history | 200, 401, 403, 404 |
| `GET` | `/api/v1/notifications?onlyMine=true` | `notifications:read` | List notifications (optionally only your own) | 200, 401, 403 |

Interactive documentation: **http://localhost:8080/swagger-ui.html**

### Example: email notification

```http
POST /api/v1/notifications
Authorization: Bearer eyJhbGciOiJSUzI1NiIs...
Content-Type: application/json

{
  "channelType": "EMAIL",
  "priority": "HIGH",
  "subject": "Grade published",
  "content": "Your Software Engineering grade is now available.",
  "recipients": [
    { "destination": "student@example.com", "type": "TO" },
    { "destination": "teacher@example.com", "type": "CC" }
  ]
}
```

### Example: webhook notification

```json
{
  "channelType": "WEBHOOK",
  "priority": "NORMAL",
  "subject": "Book available",
  "content": "The book you reserved is ready for pickup.",
  "recipients": [
    { "destination": "http://localhost:8081/webhook/notifications", "type": "WEBHOOK" }
  ]
}
```

The webhook endpoint receives a JSON body with `notificationId`, `sourceApplication`, `channelType`, `priority`, `subject`, `content`, `createdAt`, `deliveredAt` and any extra `metadata`.

---

## Getting started

### Requirements

- Java 21
- MySQL 8 (or Docker)
- An **Auth0** tenant (free plan is enough)
- An SMTP account for email delivery, e.g. Gmail with an **App Password** (IMAP enabled for bounce detection)

### 1. Database

```bash
docker run --name notifications-mysql -d -p 3306:3306 \
  -e MYSQL_ROOT_PASSWORD=root \
  -e MYSQL_DATABASE=sistema_notificacoes \
  mysql:8
```

The tables are created automatically by Hibernate on the first run.

### 2. Auth0

1. Create an **API** with the identifier `https://sistema-notificacoes-api`, signing algorithm **RS256**, and the permissions `notifications:create` and `notifications:read`.
2. Enable **RBAC** and **Add Permissions in the Access Token** in the API settings.
3. Create two **Machine-to-Machine applications** authorised for that API:
   - **Portal Académico**: `notifications:create` and `notifications:read`
   - **Biblioteca**: `notifications:create` only, to see the `403 Forbidden` behaviour on read operations

Optionally, add the application name to the token with an Auth0 Action, as the custom claim `https://sistema-notificacoes/app_name`. Without it, the service uses the token's client ID (`azp`).

### 3. Configuration

Create a `.env` file in the repository root:

```env
# Database
DB_HOST=localhost
DB_NAME=sistema_notificacoes
DB_USER=root
DB_PASS=root

# SMTP / IMAP (e.g. Gmail App Password)
EMAIL_USER=your-address@gmail.com
EMAIL_PASS=your-app-password

# Auth0
AUTH0_DOMAIN=your-tenant.eu.auth0.com
AUTH0_AUDIENCE=https://sistema-notificacoes-api

# Client App credentials (one M2M application each)
PORTAL_AUTH0_CLIENT_ID=...
PORTAL_AUTH0_CLIENT_SECRET=...
BIBLIOTECA_AUTH0_CLIENT_ID=...
BIBLIOTECA_AUTH0_CLIENT_SECRET=...
```

The file is listed in `.gitignore` and is loaded automatically by both applications.

### 4. Run the Notification Service

```bash
./mvnw spring-boot:run
```

- Admin UI: http://localhost:8080
- Swagger UI: http://localhost:8080/swagger-ui.html

### 5. Run the Client App

```bash
cd client-app
./mvnw spring-boot:run
```

With no profile selected, it starts **both** client applications in the same process:

| Application | URL | Permissions |
|---|---|---|
| Portal Académico | http://localhost:8081 | create + read |
| Biblioteca | http://localhost:8082 | create |

To start only one: `./mvnw spring-boot:run -Dspring-boot.run.profiles=portal` (or `biblioteca`).

### Try it

1. In **Portal Académico**, send a **webhook** notification to `http://localhost:8082/webhook/notifications`. A few seconds later it appears in Biblioteca's *received webhooks* list.
2. Open the notification in Portal Académico to follow its status and attempts.
3. In **Biblioteca**, try to list notifications: the API answers `403 Forbidden`, because that application has no read permission.
4. Send a webhook to a URL that is offline and watch the `RETRYING` attempts with increasing delays until it becomes `FAILED`.

### Run the tests

```bash
./mvnw test
cd client-app && ./mvnw test
```

---

## Project structure

```
SistemaDeNotificacoes/
├── src/main/java/.../sistemaNotificacoes/
│   ├── controllers/            # Admin UI (Thymeleaf) and REST API (controllers/api)
│   ├── services/               # NotificationService, NotificationQueueService
│   ├── workers/                # @Scheduled queue processing and bounce checks
│   ├── scheduler/              # Weighted Round Robin
│   ├── delivery/               # DeliveryChannel strategy, factory, email and webhook
│   ├── security/               # OAuth2 resource server, JWT validation, client identity
│   ├── domain/                 # JPA entities and enums
│   ├── dao/                    # Spring Data repositories (queue queries, atomic claim)
│   ├── dto/                    # API and form DTOs
│   └── config/                 # OpenAPI
├── src/test/                   # Service, queue, channel and API security tests
└── client-app/
    └── src/main/java/.../clientapp/
        ├── client/             # OAuth2 token client (cached), API client, webhook inbox
        ├── controllers/        # Client UI and webhook receiver
        └── dto/
```

---

## Tech stack

**Backend:** Java 21 · Spring Boot 4 · Spring Web MVC · Spring Data JPA (Hibernate) · Spring Security (OAuth2 Resource Server) · Spring Mail (SMTP / IMAP) · Bean Validation · Thymeleaf
**Database:** MySQL
**Security:** OAuth 2.0 Client Credentials · Auth0 · RS256 JWT · Nimbus JOSE (JWKS)
**Documentation:** springdoc-openapi (Swagger UI)
**Tests:** JUnit 5 · Mockito · Spring MVC Test · Spring Security Test
