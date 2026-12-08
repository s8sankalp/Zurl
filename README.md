# Zurl: URL Shortener with Click Analytics

A full stack URL shortener built with **Spring Boot**, **PostgreSQL** and **React**. Users sign up, shorten long URLs into 6 character links, share them, and track clicks per day on an analytics dashboard.

The focus of this project is the backend: collision free short code generation, a simple and correct redirect path, per click analytics, and stateless JWT security.

<p>
  <img src="https://img.shields.io/badge/Java-17-orange" />
  <img src="https://img.shields.io/badge/Spring%20Boot-4.0.4-6DB33F" />
  <img src="https://img.shields.io/badge/Spring%20Security-JWT-6DB33F" />
  <img src="https://img.shields.io/badge/PostgreSQL-NeonDB-336791" />
  <img src="https://img.shields.io/badge/React-19-61DAFB" />
  <img src="https://img.shields.io/badge/Docker-Render-2496ED" />
</p>

**Live demo:** [zurl-rho.vercel.app](https://zurl-rho.vercel.app)

> The backend runs on Render's free tier, which sleeps when idle. The first request after a pause can take about 30 seconds while the server wakes up.

---

## Table of Contents

1. [Features](#features)
2. [System Architecture](#system-architecture)
3. [User Workflow](#user-workflow)
4. [Backend Layers](#backend-layers)
5. [How Short Codes Are Generated](#how-short-codes-are-generated)
6. [Request Flows](#request-flows)
7. [Security Design](#security-design)
8. [Data Model](#data-model)
9. [Analytics Design](#analytics-design)
10. [API Reference](#api-reference)
11. [Deployment](#deployment)
12. [Design Decisions and Trade offs](#design-decisions-and-trade-offs)
13. [Known Limitations](#known-limitations)
14. [Scaling Roadmap (Future Design, Not Built)](#scaling-roadmap-future-design-not-built)
15. [Tech Stack](#tech-stack)
16. [Project Structure](#project-structure)
17. [Running Locally](#running-locally)
18. [Testing](#testing)
19. [Further Reading](#further-reading)

---

## Features

| Feature | What it does |
|---|---|
| URL shortening | Turns a long URL into a 6 character Base62 code such as `baaaab` |
| Redirect | `GET /{code}` sends the visitor to the original URL with HTTP 302 |
| Click tracking | Every redirect increments a counter and stores a timestamped click event |
| Analytics | Clicks per day for a single link, and clicks per day across all of a user's links |
| Authentication | Register and login with BCrypt hashed passwords and stateless JWT |
| Authorization | All link management APIs need a valid token; users can only see and delete their own links |
| Dashboard | React SPA with link list, copy, delete, search and Recharts graphs |
| Containerized | Multi stage Docker build, deployed on Render |

---

## System Architecture

Zurl is a **monolith**: one Spring Boot service and one PostgreSQL database. The React frontend is a static SPA served separately.

```mermaid
flowchart LR
    U["User's Browser"]
    V["Vercel<br/>React SPA (static)"]
    subgraph R["Render: Docker container"]
        direction TB
        F["Spring Security<br/>CORS + JWT Filter"]
        C["REST Controllers"]
        S["Services"]
        RP["JPA Repositories"]
        F --> C --> S --> RP
    end
    DB[("NeonDB<br/>PostgreSQL")]

    U -- "loads UI" --> V
    U -- "REST API calls with Bearer token" --> F
    U -- "GET /code (redirect)" --> F
    RP -- "SQL via Hibernate" --> DB
```

**How the pieces talk:**

* The browser loads the UI from **Vercel**.
* The UI calls the backend on **Render** over HTTPS using Axios. An Axios interceptor adds `Authorization: Bearer <token>` to every request.
* Anyone who clicks a short link hits the backend directly at `/{shortUrl}` and gets redirected.
* The backend stores everything in **PostgreSQL on NeonDB**.

---

## User Workflow

```mermaid
flowchart TD
    A["Open Zurl"] --> B{"Has account?"}
    B -- "No" --> C["Sign up"]
    C --> D["Log in"]
    B -- "Yes" --> D
    D --> E["Receive JWT, stored in browser"]
    E --> F["Dashboard"]
    F --> G["Paste long URL and click Shorten"]
    G --> H["Get short link, copy and share"]
    H --> I["Someone opens the short link"]
    I --> J["Backend records the click"]
    J --> K["Visitor redirected to original URL"]
    F --> L["Open Analytics page"]
    L --> M["See clicks per day, last 30 days"]
    J -. "data shows up in" .-> M
```

---

## Backend Layers

The backend follows a standard layered design. Each layer only talks to the one below it.

```mermaid
flowchart TB
    REQ["HTTP Request"] --> SEC

    subgraph SEC["Security Layer"]
        CORS["CORS config"]
        JWT["JwtAuthenticationFilter"]
    end

    subgraph CTRL["Controller Layer"]
        AC["AuthController<br/>/api/auth/public/*"]
        UC["UrlMappingController<br/>/api/urls/*"]
        RC["RedirectController<br/>/{shortUrl}"]
    end

    subgraph SVC["Service Layer"]
        US["UserService<br/>register, login, JWT"]
        UMS["UrlMappingService<br/>Base62, redirect, analytics"]
    end

    subgraph REPO["Repository Layer (Spring Data JPA)"]
        UR["UserRepository"]
        UMR["UrlMappingRepository"]
        CER["ClickEventRepository"]
    end

    DB[("PostgreSQL")]

    SEC --> CTRL
    AC --> US
    UC --> UMS
    UC --> US
    RC --> UMS
    US --> UR
    UMS --> UMR
    UMS --> CER
    REPO --> DB
```

| Layer | Responsibility |
|---|---|
| Security | Checks CORS, reads and validates the JWT, sets the logged in user |
| Controller | Maps HTTP routes, reads request params, returns status codes |
| Service | All business logic: code generation, ownership checks, click logging, aggregation |
| Repository | Database access through Spring Data JPA derived queries |
| Entity | `User`, `UrlMapping`, `ClickEvent` mapped to tables by Hibernate |

---

## How Short Codes Are Generated

This is the core design choice of the project.

### The idea

Every saved URL gets a unique auto increment ID from PostgreSQL. Zurl turns that ID into a short code using **Base62 encoding**. Since IDs never repeat, codes never repeat. No collision checks, no retries.

```mermaid
flowchart LR
    A["Long URL"] --> B["INSERT row"]
    B --> C["DB returns id"]
    C --> D["n = id + 916132832"]
    D --> E["Base62 encode n"]
    E --> F["UPDATE row with code"]
    F --> G["Return short link"]
```

### Base62 alphabet

```
abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789
```

`a` = 0, `b` = 1, ..., `z` = 25, `A` = 26, ..., `9` = 61. These 62 characters are all safe to use in a URL.

### Why add 916132832?

`916132832` is exactly **62^5**. In Base62, 62^5 is the smallest 6 digit number (`baaaaa`). Adding it to every ID means:

* Even the very first link gets a full 6 character code instead of a 1 character code like `b`.
* All codes look uniform and professional.

### Worked examples

| Database ID | id + 62^5 | Short code |
|---|---|---|
| 1 | 916,132,833 | `baaaab` |
| 2 | 916,132,834 | `baaaac` |
| 1,000 | 916,133,832 | `baaaqi` |
| 1,000,000 | 917,132,832 | `baemjc` |

### Capacity

6 character codes cover numbers from 62^5 up to 62^6 minus 1:

* 62^6 = 56,800,235,584
* 62^6 minus 62^5 = **55,884,102,752 links** before codes grow to 7 characters

At 1 million new links a day, that lasts more than 150 years.

### Looking a code up

```mermaid
flowchart TD
    A["Request: GET /baaaab"] --> B["Find by short_url column"]
    B -- "Found" --> Z["Return mapping"]
    B -- "Not found" --> C["Base62 decode code to number"]
    C --> D["id = number minus 62^5"]
    D --> E["Find by primary key"]
    E -- "Found and code matches" --> Z
    E -- "Not found" --> N["404 Not Found"]
```

The decode fallback means a code can always be traced back to its row through the primary key, even if the `short_url` column was never filled.

### Why this approach over others

| Approach | Collisions | Length | Predictable | DB calls to create |
|---|---|---|---|---|
| **Base62 of DB ID (used)** | None, guaranteed unique | Fixed 6 chars | Yes, sequential | 2 (insert, update) |
| Random 6 char string | Possible, needs check and retry | Fixed | No | 2+ (check, insert, retries) |
| Hash (MD5/SHA) then truncate | Possible after truncation | Fixed | No | 2+ (check, insert) |

The trade off is predictability: since codes come from sequential IDs, someone could guess nearby codes. For a public link shortener that is acceptable, because short links are meant to be shared anyway. See the [Scaling Roadmap](#scaling-roadmap-future-design-not-built) for how to fix this if needed.

---

## Request Flows

### 1. Creating a short link

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant UI as React SPA
    participant F as JWT Filter
    participant C as UrlMappingController
    participant S as UrlMappingService
    participant DB as PostgreSQL

    User->>UI: Paste long URL, click Shorten
    UI->>F: POST /api/urls/shorten with Bearer token
    F->>F: Validate JWT, set logged in user
    F->>C: Forward request
    C->>S: createShortUrl(originalUrl, user)
    S->>DB: INSERT url_mapping (original_url, user_id, created_date)
    DB-->>S: Generated id
    S->>S: code = Base62(id + 62^5)
    S->>DB: UPDATE url_mapping SET short_url = code
    S-->>C: UrlMappingDTO
    C-->>UI: 200 OK with JSON
    UI-->>User: Show short link with copy button
```

The whole method runs in one `@Transactional` block, so the insert and update commit together.

### 2. Redirect and click tracking

```mermaid
sequenceDiagram
    autonumber
    actor V as Visitor
    participant RC as RedirectController
    participant S as UrlMappingService
    participant DB as PostgreSQL

    V->>RC: GET /baaaab
    RC->>S: getOriginalUrl("baaaab")
    S->>DB: SELECT by short_url
    DB-->>S: url_mapping row
    alt Link exists
        S->>DB: UPDATE click_count = click_count + 1
        S->>DB: INSERT click_event (click_date, url_mapping_id)
        S-->>RC: mapping
        RC-->>V: 302 Found, Location: original URL
        V->>V: Browser opens original URL
    else Link not found
        RC-->>V: 404 Not Found
    end
```

This endpoint is **public**. No login is needed to follow a short link.

### 3. Login and calling a protected API

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant UI as React SPA
    participant AC as AuthController
    participant US as UserService
    participant AM as AuthenticationManager
    participant DB as PostgreSQL
    participant F as JWT Filter
    participant UC as UrlMappingController

    User->>UI: Enter username and password
    UI->>AC: POST /api/auth/public/login
    AC->>US: authenticateUser(request)
    US->>AM: authenticate(username, password)
    AM->>DB: Load user by username
    AM->>AM: BCrypt compare passwords
    AM-->>US: Authenticated
    US->>US: Sign JWT (subject, roles, iat, exp)
    US-->>UI: token
    UI->>UI: Save token in localStorage

    Note over UI,UC: Later requests
    UI->>F: GET /api/urls/myurls with Bearer token
    F->>F: Verify signature and expiry
    F->>DB: Load user details
    F->>F: Set SecurityContext
    F->>UC: Forward request
    UC-->>UI: 200 OK, list of user's links
```

---

## Security Design

### Filter chain

```mermaid
flowchart TD
    A["Incoming request"] --> B["CORS check"]
    B -- "Origin not allowed" --> X1["Blocked by browser"]
    B -- "OK" --> C["JwtAuthenticationFilter"]
    C --> D{"Authorization: Bearer token?"}
    D -- "No" --> G
    D -- "Yes" --> E{"Signature and expiry valid?"}
    E -- "No" --> G
    E -- "Yes" --> F["Load user, set SecurityContext"]
    F --> G{"Route rule"}
    G -- "/api/auth/** or /{shortUrl}" --> OK["Allowed, public"]
    G -- "/api/urls/**" --> H{"Authenticated with ROLE_USER?"}
    H -- "Yes" --> OK2["Controller runs"]
    H -- "No" --> X2["401 / 403"]
```

### What is in place

| Concern | How Zurl handles it |
|---|---|
| Password storage | BCrypt hashing via `BCryptPasswordEncoder`; plain passwords are never stored |
| Session | Stateless JWT. The server keeps no session, so any instance can serve any request |
| Token signing | HMAC SHA key built from a Base64 secret in the `JWT_SECRET` env variable (jjwt 0.13) |
| Token contents | Username as subject, roles claim, issued at, expiry (about 20 days) |
| Route protection | `/api/urls/**` needs authentication; method level `@PreAuthorize("hasRole('USER')")` on every endpoint |
| Ownership | Delete and link details check that the link belongs to the logged in user |
| CORS | Only `http://localhost:5173` and `https://zurl-rho.vercel.app` are allowed |
| CSRF | Disabled, because auth uses a bearer header, not cookies, so CSRF attacks do not apply |
| Frontend | Token in `localStorage`, attached by an Axios interceptor; protected React routes redirect to login |

---

## Data Model

```mermaid
erDiagram
    USERS ||--o{ URL_MAPPING : "owns"
    URL_MAPPING ||--o{ CLICK_EVENT : "records"

    USERS {
        bigint id PK
        varchar email UK
        varchar username UK
        varchar password "BCrypt hash"
        varchar role "ROLE_USER"
    }
    URL_MAPPING {
        bigint id PK
        varchar original_url
        varchar short_url "Base62 code"
        int click_count
        timestamp created_date
        bigint user_id FK
    }
    CLICK_EVENT {
        bigint id PK
        timestamp click_date
        bigint url_mapping_id FK
    }
```

* One user owns many links. One link has many click events.
* Deleting a link also deletes its click events (`cascade = ALL`, `orphanRemoval = true`).
* `click_count` is a fast total for the dashboard. `click_event` keeps the full history for date based charts.
* Tables are created and updated by Hibernate (`ddl-auto=update`).

---

## Analytics Design

Zurl keeps two kinds of click data:

| Data | Where | Used for |
|---|---|---|
| Running total | `url_mapping.click_count` | Showing total clicks next to each link instantly |
| Raw events | `click_event` rows with timestamps | Charts of clicks per day over any date range |

**How a chart is built:**

```mermaid
flowchart LR
    A["UI asks for last 30 days"] --> B["Fetch click_event rows<br/>WHERE click_date BETWEEN start AND end"]
    B --> C["Group by date in Java<br/>Collectors.groupingBy"]
    C --> D["Map of date to count"]
    D --> E["Recharts line/bar chart"]
```

* **Per link:** `GET /api/urls/analytics/{shortUrl}` filters events for one link.
* **All links:** `GET /api/urls/totalClicks` fetches the user's links, then events where `url_mapping_id IN (...)` in the range.
* The frontend asks for the last 30 days by default.

---

## API Reference

Base URL (production): `https://shorter-backend.onrender.com`

### Public endpoints

| Method | Endpoint | Body / Params | Response |
|---|---|---|---|
| `POST` | `/api/auth/public/register` | `{ "username", "email", "password" }` | `200` text, or `400` if username or email taken |
| `POST` | `/api/auth/public/login` | `{ "username", "password" }` | `200 { "token": "..." }`, or `401` |
| `GET` | `/{shortUrl}` | none | `302` redirect to original URL, or `404` |

### Protected endpoints (need `Authorization: Bearer <token>`)

| Method | Endpoint | Body / Params | Response |
|---|---|---|---|
| `POST` | `/api/urls/shorten` | `{ "originalUrl": "https://..." }` | Link object |
| `GET` | `/api/urls/myurls` | none | List of the user's links |
| `GET` | `/api/urls/{shortUrl}` | none | One link's details (owner only), or `404` |
| `DELETE` | `/api/urls/{id}` | none | `200`, or `400` if not found or not the owner |
| `GET` | `/api/urls/analytics/{shortUrl}` | `startDate`, `endDate` as `2026-12-01T00:00:00` | `[{ "clickDate", "count" }]` |
| `GET` | `/api/urls/totalClicks` | `startDate`, `endDate` as `2026-12-01` | `{ "2026-12-01": 5, ... }` |

### Example link object

```json
{
  "id": 1,
  "originalUrl": "https://example.com/a/very/long/path",
  "shortUrl": "baaaab",
  "clickCount": 12,
  "createdDate": "2026-12-01T10:15:30",
  "username": "sankalp"
}
```

### Try it with curl

```bash
# Register
curl -X POST http://localhost:8080/api/auth/public/register \
  -H "Content-Type: application/json" \
  -d '{"username":"demo","email":"demo@mail.com","password":"secret123"}'

# Login and copy the token
curl -X POST http://localhost:8080/api/auth/public/login \
  -H "Content-Type: application/json" \
  -d '{"username":"demo","password":"secret123"}'

# Shorten
curl -X POST http://localhost:8080/api/urls/shorten \
  -H "Authorization: Bearer <TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"originalUrl":"https://github.com"}'

# Follow the short link (shows the 302)
curl -i http://localhost:8080/baaaab
```

---

## Deployment

```mermaid
flowchart LR
    DEV["Developer"] --> GH["GitHub repo"]

    subgraph BUILD["Docker multi stage build"]
        S1["Stage 1: maven:3.9 + JDK 17<br/>mvn clean package"]
        S2["Stage 2: temurin 17 JRE<br/>copy app.jar only"]
        S1 --> S2
    end

    GH --> BUILD
    BUILD --> RENDER["Render<br/>Spring Boot container :8080"]
    GH --> VERCEL["Vercel<br/>Vite build of React SPA"]
    ENV["Env variables<br/>DATABASE_URL, JWT_SECRET, ..."] --> RENDER
    RENDER --> NEON[("NeonDB PostgreSQL")]

    USER["User"] --> VERCEL
    USER --> RENDER
```

| Part | Platform | Notes |
|---|---|---|
| Frontend | Vercel | `vercel.json` rewrites all paths to `index.html` so React Router works on refresh |
| Backend | Render (Docker) | Multi stage image: build tools stay in stage 1, runtime image only has the JRE and the jar |
| Database | NeonDB | Managed serverless PostgreSQL |

The same code also runs on MySQL, because the DB driver and Hibernate dialect come from env variables.

---

## Design Decisions and Trade offs

| Decision | Why | Trade off |
|---|---|---|
| **Base62 of DB ID** | Unique by construction, no collision checks, short | Codes are sequential and guessable |
| **62^5 offset** | Every code is exactly 6 characters from day one | None really; just a constant |
| **302 instead of 301** | 301 is cached by browsers forever, so repeat clicks would never reach the server and analytics would undercount. 302 makes every click hit the backend | Slightly more load on the server |
| **Stateless JWT** | No session store needed; backend can scale horizontally later | Tokens cannot be revoked before expiry without extra work |
| **Synchronous click logging** | Simple and always consistent; the click is saved before the redirect returns | Adds DB writes to the hottest path |
| **Counter + event table** | Counter gives instant totals; events give flexible time range charts | Two writes per click |
| **Monolith** | Easy to build, deploy, debug and explain at this scale | All features scale together |

---

## Known Limitations

Being honest about these is part of the design.

1. **Click counter race condition.** The counter is read in Java, increased by one, and saved. Two clicks at the same moment can both read 10 and both write 11. Fix: an atomic query `UPDATE url_mapping SET click_count = click_count + 1 WHERE id = ?`.
2. **No index on `short_url`.** Every redirect looks up by `short_url`, which has no declared unique index, so lookups scan the table as it grows. Fix: `@Column(unique = true)` or an explicit index.
3. **Every redirect hits the database.** One read and two writes per click, with no cache.
4. **Two writes on create.** Insert to get the ID, then update to set the code.
5. **Analytics grouped in Java.** All matching click rows are loaded into memory before grouping. Fix: `GROUP BY DATE(click_date)` in SQL.
6. **Missing features.** No URL validation, link expiry, custom aliases, or rate limiting yet.

---

## Scaling Roadmap (Future Design, Not Built)

> Everything in this section is a plan. None of it is implemented in the current code.

### Back of the envelope estimate

Assume Zurl grows to **100 million new links per month** with a **100 : 1 read to write ratio**.

| Metric | Calculation | Result |
|---|---|---|
| Writes per second | 100M / (30 x 24 x 3600) | about 40 / sec |
| Redirects per second | 40 x 100 | about 4,000 / sec average |
| Peak redirects | about 5x average | about 20,000 / sec |
| Storage per link | URL + code + metadata | about 500 bytes |
| Storage per month | 100M x 500 bytes | about 50 GB |
| Storage for 5 years | 50 GB x 60 | about 3 TB |
| Hot cache (top 20% links) | 20% of daily lookups | a few GB, fits in Redis |

The system is **read heavy**, so the redirect path is what needs scaling.

### Target architecture

```mermaid
flowchart LR
    U["Users"] --> LB["Load Balancer"]
    LB --> A1["Zurl instance 1"]
    LB --> A2["Zurl instance 2"]
    LB --> A3["Zurl instance N"]

    A1 & A2 & A3 -- "1. lookup code" --> RD[("Redis cache")]
    RD -. "miss" .-> RR[("PostgreSQL read replicas")]
    A1 & A2 & A3 -- "create link" --> PG[("PostgreSQL primary")]
    PG -. "replication" .-> RR

    A1 & A2 & A3 -- "2. publish click event" --> K[["Kafka: click-events topic"]]
    K --> AC["Analytics consumer"]
    AC --> AGG[("Daily click aggregates")]

    RL["Rate limiter on /shorten"] --- LB
```

### Steps in order of impact

| Step | Change | Benefit |
|---|---|---|
| 1 | Unique index on `short_url`, atomic counter update | Fast lookups, correct counts |
| 2 | Redis cache aside for code to URL | Most redirects never touch PostgreSQL |
| 3 | Publish click events to Kafka, return 302 immediately | Redirect becomes cache read only; analytics written in the background |
| 4 | Aggregate clicks per day in a rollup table | Charts read a few rows instead of millions |
| 5 | Read replicas for PostgreSQL | Spread read load |
| 6 | Run several stateless instances behind a load balancer | Horizontal scaling (easy because JWT is stateless) |
| 7 | Rate limiting on link creation | Stop spam and abuse |
| 8 | ID range allocation or Snowflake IDs, optional ID shuffling | Remove the single DB sequence as a bottleneck; make codes less guessable |

### Current vs future

| Aspect | Current (built) | Future (planned) |
|---|---|---|
| Deployment | 1 container | N containers + load balancer |
| Redirect path | DB read + 2 DB writes | Redis read + async event |
| Click logging | Synchronous | Kafka consumer |
| Analytics | Group in Java | Pre aggregated rollups |
| Database | Single PostgreSQL | Primary + read replicas |
| Abuse protection | None | Rate limiter |

---

## Tech Stack

### Backend

| Technology | Purpose |
|---|---|
| Java 17 | Language |
| Spring Boot 4.0.4 | Application framework |
| Spring Security | Authentication and authorization |
| jjwt 0.13 | JWT creation and validation |
| Spring Data JPA + Hibernate | ORM and repositories |
| PostgreSQL (NeonDB) | Production database (MySQL also supported) |
| Lombok | Less boilerplate |
| dotenv java | Load env variables locally |
| JUnit 5 + Mockito | Unit tests |

### Frontend

| Technology | Purpose |
|---|---|
| React 19 + Vite | UI and build tool |
| React Router 7 | Client side routing with protected routes |
| Tailwind CSS v4 | Styling |
| Axios | HTTP client with auth interceptor |
| Recharts | Analytics charts |

### Infrastructure

| Technology | Purpose |
|---|---|
| Docker (multi stage) | Backend image |
| Render | Backend hosting |
| Vercel | Frontend hosting |
| NeonDB | Managed PostgreSQL |

---

## Project Structure

```text
Zurl/
├── shorter/                                  # Spring Boot backend
│   ├── src/main/java/com/url/shorter/
│   │   ├── Controller/
│   │   │   ├── AuthController.java           # register, login
│   │   │   ├── UrlMappingContoller.java      # shorten, list, delete, analytics
│   │   │   └── RedirectController.java       # GET /{shortUrl} -> 302
│   │   ├── services/
│   │   │   ├── UrlMappingService.java        # Base62, redirect, click logging, analytics
│   │   │   ├── UserService.java              # BCrypt, authentication, JWT issue
│   │   │   └── UserDetailsServiceImpl.java   # loads users for Spring Security
│   │   ├── security/
│   │   │   ├── WebSecurityConfig.java        # filter chain, CORS, route rules
│   │   │   └── jwt/                          # JwtUtils, JwtAuthenticationFilter
│   │   ├── models/                           # User, UrlMapping, ClickEvent
│   │   ├── repository/                       # Spring Data JPA interfaces
│   │   └── dtos/                             # request and response objects
│   ├── src/test/                             # JUnit 5 + Mockito tests
│   ├── Dockerfile                            # multi stage build
│   └── pom.xml
├── HakariLink-frontend/                      # React SPA
│   ├── src/
│   │   ├── pages/                            # Landing, Login, Signup, Dashboard, Links, Analytics
│   │   ├── components/                       # ShortenModal, Loader, UI parts
│   │   ├── context/AuthContext.jsx           # login state
│   │   ├── layouts/DashboardLayout.jsx       # sidebar layout
│   │   └── lib/api.js                        # Axios instance + token interceptor
│   └── vercel.json                           # SPA rewrites
├── architecture.png
├── ZURL_COMPLETE_INTERVIEW_AND_SYSTEM_DESIGN_MASTER_GUIDE.md
└── README.md
```

---

## Running Locally

### Prerequisites

* Java 17
* Node.js 18+ and npm
* PostgreSQL or MySQL running locally
* Docker (optional)

### 1. Backend

Create `shorter/.env`:

```env
# PostgreSQL
DATABASE_URL=jdbc:postgresql://localhost:5432/zurl
DATABASE_USERNAME=postgres
DATABASE_PASSWORD=yourpassword
DATABASE_DIALECT=org.hibernate.dialect.PostgreSQLDialect

# Or MySQL
# DATABASE_URL=jdbc:mysql://localhost:3306/zurl
# DATABASE_DIALECT=org.hibernate.dialect.MySQLDialect

JWT_SECRET=<a Base64 encoded secret, at least 256 bits>
FRONTEND_URL=http://localhost:5173
```

Generate a secret with `openssl rand -base64 32`.

```bash
cd shorter
./mvnw spring-boot:run
```

The backend starts at `http://localhost:8080`. Tables are created automatically.

### 2. Frontend

Create `HakariLink-frontend/.env`:

```env
VITE_API_URL=http://localhost:8080
```

```bash
cd HakariLink-frontend
npm install
npm run dev
```

The frontend starts at `http://localhost:5173`.

### 3. Backend with Docker (optional)

```bash
cd shorter
docker build --platform linux/amd64 -t zurl-backend .
docker run -p 8080:8080 --env-file .env zurl-backend
```

---

## Testing

```bash
cd shorter
./mvnw test
```

`UrlMappingServiceTest` uses **JUnit 5** and **Mockito** with mocked repositories, so it needs no database. It covers:

* Base62 encoding of known values
* Base62 decoding of known values
* Encode then decode round trip
* `createShortUrl` producing `Base62(id + 62^5)` from the saved ID

---

## Further Reading

[ZURL_COMPLETE_INTERVIEW_AND_SYSTEM_DESIGN_MASTER_GUIDE.md](ZURL_COMPLETE_INTERVIEW_AND_SYSTEM_DESIGN_MASTER_GUIDE.md) is a longer write up on the design, Spring internals, and system design questions around this project.

---

## Author

**Sankalp Suman**

* GitHub: [@s8sankalp](https://github.com/s8sankalp)
* LinkedIn: [sankalp-suman](https://www.linkedin.com/in/sankalp-suman-55764327b)
