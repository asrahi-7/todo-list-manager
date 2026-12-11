# To-Do List Manager (Web Version)

A complete, runnable task-management web application built with **Java + Spring Boot**.
It is the web upgrade of the console To-Do List Manager OOP project (Group **NOVA**,
Object Oriented Programming, Daffodil International University).

One Spring Boot application serves **both** the REST API and the web front end
(`index.html`), so a single deployment runs the whole software.

![Guest dashboard - the app opens straight into the interface](screenshots/01-guest-dashboard.png)
![Dashboard (logged in)](screenshots/02-dashboard.png)
![Calendar - month grid, click a date to see its tasks](screenshots/03-calendar.png)
![Login (opens from the header button, with Forgot password link)](screenshots/04-login-modal.png)
![Create account - includes the security question](screenshots/05-register.png)
![Registration success - the one-time 8-digit recovery code](screenshots/10-register-code.png)
![Forgot password - prove it is you with the code or the answer](screenshots/11-forgot-password.png)
![Profile - username can be edited](screenshots/06-profile.png)
![Profile security - security question, permanent recovery code, trusted contact](screenshots/12-profile-security.png)
![Admin Panel - role controls and pending approvals](screenshots/07-admin-panel.png)
![Reminders](screenshots/08-reminders.png)
![Steps - Namaz task with 2/5 progress](screenshots/13-steps-namaz.png)
![Steps editor - Namaz template in the task form](screenshots/14-steps-editor.png)
![Reminders - today's pending steps in time order](screenshots/15-reminders-steps.png)
![Notes - end-to-end encrypted in the browser](screenshots/09-notes.png)
![Admin password-reset queue - supervised lost-both resets](screenshots/16-reset-queue.png)
![Trusted-contact approval inbox](screenshots/17-contact-approval.png)
![Reset delay banner - old password still works, Cancel button](screenshots/18-delay-banner.png)
![Locked notes - unlock with the recovery code](screenshots/19-locked-notes.png)
![Reset notice banner after a supervised reset](screenshots/20-reset-banner.png)
![Lost both - supervised reset request](screenshots/21-lost-both.png)

---

## Features

### Guest mode (no account needed to start)
- Opening the site goes **straight into the app** — no login wall.
  Visitors can create, edit, complete and delete tasks, notes and tags,
  and use reminders, the calendar, search and CSV export as a **guest**.
- Guest data is stored in the browser (`localStorage`), so it survives
  page refreshes on the same device. A banner reminds guests that
  logging in saves everything permanently.
- **Guest data claim:** when a guest logs in, their guest tasks, notes
  and tags are automatically imported into their account
  (`POST /api/guest/claim`, tags de-duplicated by name) and the local
  guest copy is cleared. If they register first, the guest data stays
  in the browser until their account is approved and they log in —
  then it is claimed.
- Log In / Create Account live in the header and open a dialog;
  pressing **Enter** submits every form.

### Accounts & approval flow
- **Create Account** (public self-registration): username, full name, email,
  password + confirm password, plus a **security question and answer**
  (choose from preset questions or write your own). New accounts are
  created as **PENDING**.
- On successful registration the user is shown an **8-digit recovery
  code** (generated randomly, shown exactly once, with a copy button).
  Only BCrypt hashes of the answer and the code are stored.
- A pending user **cannot log in** — the login screen shows
  *"Your account is waiting for admin approval."*
- The admin reviews registrations in **Pending approvals** and clicks
  **Approve** (account becomes ACTIVE, login works) or **Reject**
  (login shows *"Your account was not approved."*)
- Account status model: `PENDING → ACTIVE / REJECTED`, plus `DISABLED`
  for accounts an admin switches off. Passwords are stored as BCrypt
  hashes, never plain text.

### Forgot password (security question + 8-digit code, no email)
- **Forgot password?** on the login dialog opens a 3-step flow:
  1. Enter your **username** — your security question is shown.
  2. Prove it is you with **either** the answer to your security
     question (case does not matter) **or** your 8-digit recovery code.
  3. Set a new password with a **single-use reset token** that expires
     in 10 minutes. All old sessions are logged out.
- Security details: answers and codes are checked against BCrypt
  hashes; reset tokens are stored as SHA-256 hashes; **5 wrong tries
  within 15 minutes** lock further tries for that username (an admin
  can unlock the tries — that is all an admin can do directly).
- **The recovery code can never be reset or regenerated.** It is
  issued once at registration and doubles as the notes-encryption
  code (see below). Nobody — not the admin, not the system — can
  re-issue it. **Save this code. If you forget your password and
  this code, your encrypted notes will be deleted.**
- In **Profile → Password recovery** you can change your security
  question/answer and choose a **trusted contact** (another user of
  this system) for the lost-both case below. Both ask for your
  current password.

### Lost both? Supervised reset (admin + trusted contact + delay)
If a user loses **both** the security answer and the recovery code,
self-service reset is impossible — and **an admin can never set or
learn a user's password** (that power was removed on purpose: an
admin who sets passwords could impersonate users). Instead:
1. The user requests a reset from **Forgot password → "I lost both
   my answer and my recovery code"**.
2. **Two different people must approve**: one admin **and** the
   user's own trusted contact (who approves from their own account,
   in Profile → "Password resets waiting for my approval"). An admin
   cannot approve their own request. With no trusted contact, an
   admin must tick **"identity verified in person"** (flagged in the
   audit log); if the requester is the only admin, the contact
   approval plus the in-person tick is used.
3. A **24-hour safety delay** starts (`RESET_DELAY_HOURS`, default
   24). During the delay the **old password keeps working**: logging
   in shows a banner — *"A password reset is pending for your
   account… If this was not you, cancel it"* — with a **Cancel
   Reset** button. Cancelling (from the banner, or with the
   answer/code on the forgot page) stops the reset completely.
   This is the collusion defence: even if an admin and a contact
   acted together, the real user keeps full access for a whole day
   and can cancel — nobody can act silently, and every step is
   written to the audit log.
4. After the delay the old password stops working. The admin (or
   contact) reveals a **one-time completion code** (hashed at rest,
   24-hour window, single use, 5 wrong tries lock it) and hands it
   to the user in person. The user enters it, sets a **new security
   question/answer and a new password themselves**, and receives a
   **fresh recovery code** for the fresh notes key. All sessions are
   invalidated, and the next login shows a banner: *"Your password
   was reset with admin + trusted-contact approval on …"*
5. Completing this reset **deletes the old encrypted notes**: the
   encryption code that could open them is lost and can never be
   reset, so they could never be read again. The user is warned
   clearly before completing. (Tasks are not affected.)

### Notes encryption (zero-knowledge)
- Notes are **encrypted in the browser** with WebCrypto: a random
  per-user data key (DEK, **AES-GCM 256**) encrypts every note's
  title and content locally. The DEK is wrapped twice with
  **PBKDF2**-derived keys (SHA-256, 210,000 iterations, per-user
  salt): once from the **password**, once from the **8-digit
  recovery code**. The server stores only the salt, the two wrapped
  DEKs and per-note ciphertext + IVs — it never receives plaintext
  notes, derived keys or the DEK, so **nobody, not even an admin,
  can read a user's notes**. Tasks stay plaintext (server features
  like reminders need them); note search matches decrypted notes
  locally in the browser.
- **Registration** generates the DEK in the browser, sends the
  password wrap with the register call, then uploads the code wrap
  with a one-time setup token once the code is issued. Accounts
  from before encryption set it up on first login (password +
  recovery code once); existing plaintext notes are **migrated**
  client-side to ciphertext at that moment. Guest notes are
  encrypted with the account key during the guest claim (or wait
  in the browser until the notes are unlocked).
- **Password change** (knows the old password): the browser rewraps
  the DEK with the new password only — the code wrap never changes.
- **Forgot via recovery code**: the browser unwraps the DEK with
  the code and rewraps it with the new password — notes preserved.
- **Forgot via security answer only**: the answer is too weak to
  wrap a key, so the notes stay **locked** (placeholders, count
  visible) until the recovery code is entered in the Notes tab.
  Locked notes are **never auto-deleted** in this path; the user
  may delete them manually (explicit button + confirmation) if the
  code is truly forgotten.
- **Lost-both reset**: old encrypted notes are deleted and a fresh
  DEK + fresh code start over (see above). This is the accepted
  trade-off of zero-knowledge encryption: without the code, the
  notes are mathematically unrecoverable — by anyone.

### For every user
- **Login** with username + password (token-based sessions)
- **Tasks (to-dos)** with title, description, category, priority
  (Low/Medium/High), due date, status (Pending / In Progress / Completed),
  **coloured tags** and **recurrence** (daily / weekly / monthly)
- **Per-day recurring clicking**: completing a recurring task finishes
  *only that day's* occurrence and creates exactly one next occurrence
  (unchecked) — future days are never completed automatically, each day
  needs its own click. Rapid/double clicks cannot duplicate a day: the
  checkbox disables while its request is in flight, and the backend
  checks (via a shared series id) that the next date has no occurrence
  yet before creating one
- **Steps (subtasks) with times**: split a task into a checklist of
  steps, each checked independently and each with an optional time of
  day (shown in time order). The task shows progress (e.g. 3/5) with a
  progress bar; checking every step completes the task, unchecking one
  reopens it. For a recurring task, the next day's copy starts with the
  same steps all unchecked. Includes a one-tap **"Namaz - 5 times
  daily"** template (Fajr, Dhuhr, Asr, Maghrib, Isha with editable
  times); the seeded demo user already has a Namaz task at 2/5
- Add, edit, delete and complete tasks (checkbox toggles Completed/Pending)
- **Filters**: by status, category, priority, tag; **search** by keyword;
  **sort** by due date, priority or newest; **pagination** (5/10/20 per page)
- **Dashboard statistics**: total, completed, pending, in-progress, due
  today, overdue, completion percentage with a progress bar; overdue
  tasks are highlighted in red
- **Reminders view**: Today's steps (pending steps of today's tasks in
  time order, each with its own checkbox), Overdue / Due today / Coming
  up (next 7 days), colour-coded by urgency (red overdue, amber today,
  green upcoming)
- **Task reminders (background thread)**: give any task a reminder
  date-time in the task form. A scheduler thread scans every 30
  seconds; when the moment comes it marks the task "Reminder fired"
  and writes a `REMINDER_FIRED` entry into your activity log.
  Completing the task silences its reminder; editing the reminder
  time re-arms it; a recurring task's next occurrence carries the
  reminder forward
- **Calendar view**: a real month grid — today highlighted, task dots
  and count badges on busy dates, red ring on overdue dates,
  previous/next month navigation; click a date to see its tasks and
  add a new task for that date
- **Global search**: one search box across tasks *and* notes
- **Export CSV**: download all your tasks as a spreadsheet file
- **Tags**: create your own coloured labels (e.g. red "Urgent") and
  attach them to tasks; filter by tag
- **Notes**: add, edit, delete personal notes — **end-to-end
  encrypted in your browser** (the server only stores ciphertext;
  locked notes show as placeholders until unlocked with your
  password or recovery code)
- **Activity log**: your own history (logins, tasks created/completed,
  password changes, every reset step, ...) — an audit trail
- **Profile page**: edit **username**, full name + email (renaming
  keeps you logged in — sessions are tied to your user id), change
  own password, manage **password recovery** (security
  question/answer + trusted contact; the recovery code itself can
  never be reset), and approve resets as someone's trusted contact
- **Dark / light theme** toggle (remembered on your device), with an
  animated, responsive interface (gradient accents, card shadows,
  view transitions, animated progress bar and task completion)
- Every user sees **only their own** tasks, notes, tags and activity
  (per-user data isolation)
- Data is stored in a SQL database — refreshing the page, logging out or
  restarting the server never loses data

### For the admin
- **Admin Panel** (visible only to ADMIN accounts)
- **Pending approvals** queue with Approve / Reject actions
- Add users directly (active immediately, no approval needed) as
  **USER or ADMIN** — multiple admins are supported. Public
  registration always creates a normal USER; only admins can grant
  the ADMIN role
- **Change roles**: promote a user to ADMIN or demote an admin back to
  USER from the user table. Safety guards: you cannot demote, disable
  or delete yourself, and at least one admin must always remain
- **Password help without impersonation**: an admin can **never set
  or see a user's password** (there is no such endpoint). The admin
  can only **unlock reset tries** after too many wrong forgot
  attempts, and work the **Password reset requests** queue:
  approve/cancel supervised lost-both resets and reveal the
  one-time completion code to hand over in person. The admin panel
  never shows user task/note content (notes are ciphertext anyway)
- Remove users, enable/disable accounts
- User list with email, account status and per-user task/note counts
- **Admin dashboard statistics**: total/active/pending/rejected/disabled
  users, total tasks, completed tasks, overall completion %, notes
- **Recent activity (all users)**: system-wide audit view

### Demo accounts (seeded from environment variables)

No credentials are published in this repository or shown on the
website. Demo accounts are seeded on first run **only** when these
environment variables are set (values are provided privately, never
committed):

| Account | Password variable | Answer / code variables | Seeded state |
|---|---|---|---|
| `admin` | `SEED_ADMIN_PASSWORD` | `SEED_ADMIN_ANSWER`, `SEED_ADMIN_CODE` | ADMIN, ACTIVE |
| `rahi` | `SEED_RAHI_PASSWORD` | `SEED_RAHI_ANSWER`, `SEED_RAHI_CODE` | USER, ACTIVE, with demo tasks/tags/notes |
| `guest` | `SEED_GUEST_PASSWORD` | `SEED_GUEST_ANSWER`, `SEED_GUEST_CODE` | USER, PENDING (approve it in the Admin Panel to see the approval flow) |

The seeded security answers/codes exist so the forgot-password flow
can be demonstrated. Real users choose their own question and get a
random code at registration. Existing accounts are never modified by
seeding, so production keeps working with the variables unset.

> Change the admin password after the first login (Profile → Change password,
> or create your own admin account and remove the seeded one).

---

## Tech stack

| Layer | Technology |
|---|---|
| Language | Java 21 |
| Backend | Spring Boot 3.3 (Spring Web REST API) |
| Database access | Spring Data JPA + Hibernate |
| Database (local) | H2 file database (`./data`) — zero setup |
| Database (production) | PostgreSQL on **Neon** (free tier) |
| Password security | BCrypt (`spring-security-crypto`) |
| Front end | Plain HTML + CSS + JavaScript (single page, no build step) |
| Hosting (free) | **Render** free web service (Docker) |
| Tests | JUnit 5 + Mockito unit tests (140), Python API test script (261 checks), Playwright browser checks |

Everything runs on free tiers — no paid service, no credit card required.

---

## How to run locally (your laptop)

You need **JDK 21** installed. Then:

```bash
# 1. Build (creates target/todo-web-1.0.0.jar)
mvn -DskipTests package

# 2. Run
java -jar target/todo-web-1.0.0.jar
```

Open **http://localhost:8080** in your browser and log in with a demo account.

- Local data is saved in the `./data` folder (H2 file database), so your tasks
  and notes are still there after you stop and restart the app.
- Optional: `http://localhost:8080/h2-console` lets you view the SQL tables
  (JDBC URL `jdbc:h2:file:./data/tododb`, user `sa`, empty password).

---

## How to publish online for FREE (Neon + Render)

GitHub Pages and Vercel can only host static files — they cannot run a Java
backend. So the whole app (front end + back end together) is deployed as one
free **Render** web service, with a free **Neon** PostgreSQL database.

### Step 1 — Push this project to GitHub
Create a GitHub repository and push this folder to it.

### Step 2 — Create a free Neon Postgres database
1. Go to https://neon.tech and sign up (free, no credit card).
2. Create a project (any name, e.g. `todo-db`).
3. On the project dashboard, copy the connection details:
   host, database name, username, password.
4. Build the JDBC URL:
   `jdbc:postgresql://<host>/<database>?sslmode=require`
   Example: `jdbc:postgresql://ep-cool-rain-123456.aws.neon.tech/neondb?sslmode=require`

### Step 3 — Create a free Render web service
1. Go to https://render.com and sign up (free, "Sign in with GitHub" works).
2. **New → Web Service** → connect your GitHub repository.
3. Render reads `render.yaml` automatically (Docker, free plan).
   If asked manually: Environment = Docker, Plan = Free.
4. Add these environment variables:

   | Key | Value |
   |---|---|
   | `SPRING_PROFILES_ACTIVE` | `prod` |
   | `DB_URL` | `jdbc:postgresql://<host>/<database>?sslmode=require` |
   | `DB_USERNAME` | your Neon username |
   | `DB_PASSWORD` | your Neon password |

5. Click **Create Web Service** and wait for the first deploy (a few minutes).
6. Open your live URL, e.g. `https://todo-list-manager.onrender.com`,
   and log in with the admin account seeded via `SEED_ADMIN_PASSWORD`
   (set it in the Render environment for the first deploy; the value
   is private and never committed).

### Honest note about the free tier
Render free services **sleep after ~15 minutes of inactivity**. The first
visit after sleep takes about **30–60 seconds** to wake up; after that it is
fast. Your data is safe in Neon Postgres while it sleeps. For the class demo,
either open the site a minute early to wake it, or run the local jar
(`java -jar target/todo-web-1.0.0.jar`) as a reliable fallback.

---

## Project structure

```
todo-web/
├── pom.xml                     Maven build file
├── Dockerfile                  Container build for Render
├── render.yaml                 Render free web service definition
├── src/main/java/com/nova/todomanager/
│   ├── TodoWebApplication.java     entry point
│   ├── model/                      JPA entities + enums
│   │   ├── BaseEntity.java             abstract parent (id, createdAt)
│   │   ├── AppUser.java                user account (role, AccountStatus, security Q/A + recovery-code hashes)
│   │   ├── TodoItem.java               task (tags, recurrence, ...)
│   │   ├── PasswordResetToken.java     single-use reset token (SHA-256 hash, 10-min expiry)
│   │   ├── Note.java / Tag.java / ActivityLog.java
│   │   ├── Role / Priority / TaskStatus / AccountStatus /
│   │   │   Recurrence / ActivityAction     enums (some with behaviour)
│   ├── repository/                 Spring Data JPA interfaces
│   ├── service/                    business logic (interface + impl)
│   │   Auth, PasswordReset, ResetRequest (supervised lost-both reset),
│   │   NotesKey (wrapped encryption keys), Admin, Todo, Note, Tag,
│   │   Search, Activity services + ResetDelayGuard
│   ├── controller/                 REST endpoints
│   ├── dto/Dtos.java               request/response records
│   ├── exception/                  custom exceptions + global handler
│   └── config/                     BCrypt bean, demo-data seeder
├── src/main/resources/
│   ├── application.properties          local profile (H2 file DB)
│   ├── application-prod.properties     production profile (Postgres via env)
│   └── static/                         index.html + style.css + app.js
├── src/test/java/...               JUnit unit tests
└── tests/                          API test script + runner + screenshots
```

## OOP concepts used (and where)

| Concept | Where in the code |
|---|---|
| **Encapsulation** | All entity fields are `private`; access only through getters/setters (`model/*`). Behaviour lives inside the objects: `TodoItem.toggleDone()`, `isOverdue()`, `nextOccurrence()`; `AppUser.canLogin()`. |
| **Inheritance** | `AppUser`, `TodoItem`, `Note`, `Tag`, `ActivityLog` extend the abstract `BaseEntity` (shared `id` + `createdAt`). Custom exceptions extend `ApiException`. |
| **Polymorphism** | Controllers depend on service **interfaces** (`AuthService`, `TodoService`, ...); the `*Impl` classes override the methods. The `Recurrence` enum declares an abstract `nextDate()` that each constant (DAILY/WEEKLY/MONTHLY) implements differently. |
| **Abstraction** | Interfaces hide implementation details; DTO records hide entity internals from the API (the password hash never leaves the server). |
| **Interfaces** | Service interfaces + repository interfaces (`UserRepository`, `TodoRepository`, ...) — Spring Data generates the SQL implementations at runtime. |
| **Exception handling** | Custom exceptions (`NotFoundException`, `UnauthorizedException`, `ForbiddenException`) + one `GlobalExceptionHandler` that converts them to JSON errors. |
| **Enums with behaviour** | `AccountStatus` (PENDING/ACTIVE/REJECTED/DISABLED) carries `canLogin()` and `loginBlockMessage()`; `Recurrence` computes next dates; plus `Role`, `Priority`, `TaskStatus`, `ActivityAction`. |
| **Collections & Streams** | `List`/`Set`/`Map`/`TreeMap`; Stream filtering, sorting with `Comparator`, grouping by date (`Collectors.groupingBy`) for the calendar, a `ConcurrentHashMap` of login sessions (token → user id, so username changes keep the session), and a `HashMap` name→tag lookup that de-duplicates tags during the guest-data claim. |
| **Guarded state transitions** | `AdminServiceImpl.setRole/setEnabled/deleteUser` refuse unsafe moves (demoting yourself, removing the last admin) — invariants enforced in the service layer, covered by unit tests. |
| **Generics** | `JpaRepository<AppUser, Long>`, `Optional<T>`, and a generic `PageResponse<T>` used for pagination. |
| **Relationships (JPA)** | One-to-many (user → tasks/notes/tags), many-to-many (tasks ↔ tags via a join table). |
| **Composition** | A `TodoItem` owns its `Step`s (`@OneToMany` with cascade + orphan removal): steps are created, edited and deleted only through their task, deleting the task deletes its steps, and `nextOccurrence()` deep-copies the steps (reset to unchecked) into the next day's task. The task derives its status from its steps (`syncStatusWithSteps()`). |
| **Validation** | `@NotBlank`, `@Size`, `@Email` on DTOs; invalid input returns a clean 400 JSON error. |
| **Password-recovery security design** | Security answers + 8-digit codes stored only as BCrypt hashes (`SecurityUtil.normalizeAnswer` makes answers case-insensitive); reset tokens are random, single-use, 10-minute expiry, stored as SHA-256 hashes (`PasswordResetToken.isUsableAt`); an in-memory `Map` of failed attempts rate-limits guessing (5 tries / 15 min); a successful reset invalidates all sessions. The recovery code is permanent — there is no regenerate operation anywhere. |
| **Supervised reset state machine** | `ResetRequest` + `ResetRequestStatus.effectiveStatus()` model PENDING_APPROVALS → DELAY → READY → COMPLETED/CANCELLED/EXPIRED; `ResetRequestServiceImpl` enforces two-different-people approvals, self-approval and in-person guards; `ResetDelayGuard` keeps the old password working during the delay and blocks it only once READY. Every transition is audit-logged. |
| **Zero-knowledge notes encryption** | Browser-side WebCrypto (AES-GCM DEK wrapped by PBKDF2 keys from password + recovery code); the server stores only opaque wrapped blobs and ciphertext (`NotesKeyService`, `Note.applyCiphertext`, key versions). Encrypted notes can never be downgraded to plaintext, and the audit log never contains an encrypted note's title. |
| **Multithreading** | Two dedicated thread pools beside the web server's request threads (`config/ThreadingConfig`): `reminder-*` scheduler threads run `ReminderScheduler.scanDueReminders()` every 30 s (`@Scheduled`), and `activity-*` worker threads write audit rows asynchronously (`@Async("activityExecutor")` in `ActivityServiceImpl`, each in its own transaction). Failed-attempt counters in the password-reset services are guarded by `synchronized` blocks so concurrent guesses cannot corrupt the count. |

### Multithreading in this project

The application runs several kinds of threads at the same time:

- **Request threads** — the embedded Tomcat server handles many
  users' HTTP requests concurrently (one thread per request).
- **Reminder scheduler threads (`reminder-*`)** — a
  `ThreadPoolTaskScheduler` (pool size 2) wakes every 30 seconds and
  runs `ReminderScheduler.scanDueReminders()`: it queries for tasks
  whose `reminderAt` has passed, marks them notified and logs
  `REMINDER_FIRED`. The server log prints the firing thread's name.
- **Activity worker threads (`activity-*`)** — a
  `ThreadPoolTaskExecutor` (core 2, max 4, queue 100) writes
  activity-log rows via `@Async`. A user request finishes its real
  work and returns without waiting for the audit insert; the write
  loads the actor by id inside its own transaction on the worker
  thread. (`app.async.enabled=false` switches back to inline writes
  for tests.)
- **Thread safety** — the failed-attempt maps in
  `PasswordResetServiceImpl` and `ResetRequestServiceImpl` are
  updated inside `synchronized` blocks, and login sessions live in a
  `ConcurrentHashMap`, so concurrent requests cannot corrupt shared
  state.

**Demo it:** create a task with a reminder one minute in the future,
wait for the card to switch to "Reminder fired", then open the
Activity tab and show the `REMINDER_FIRED` entry — it was written
by a background thread while nobody was clicking anything.

## API endpoints

| Method | Endpoint | Who | Purpose |
|---|---|---|---|
| POST | `/api/auth/register` | anyone | Self-register with security Q/A + optional trusted contact + browser-wrapped notes keys (account starts PENDING; response shows the one-time 8-digit recovery code + key-setup token) |
| POST | `/api/auth/register-keys` | anyone (one-time token) | Upload wrapped notes keys right after registration / lost-both completion |
| POST | `/api/auth/login` | anyone | Log in, returns token (ACTIVE accounts only; response carries reset-delay/banner data) |
| POST | `/api/auth/forgot/start` | anyone | Forgot password step 1: username → security question (404/400 + contact-admin message when not usable) |
| POST | `/api/auth/forgot/verify` | anyone | Step 2: recovery code OR security answer → single-use reset token + proof type (429 after 5 wrong tries / 15 min) |
| POST | `/api/auth/forgot/reset` | anyone | Step 3: spend reset token, set new password, end all sessions (notes lock until the browser rewraps their key) |
| GET | `/api/auth/security` | logged in | Own security question, code status, trusted contact, notes-encryption status |
| PUT | `/api/auth/security` | logged in | Change security question/answer (current password required) |
| PUT | `/api/auth/security/trusted-contact` | logged in | Choose/change trusted contact (current password required) |
| GET | `/api/auth/notes-keys` | logged in | Own wrapped notes keys (opaque blobs) + locked state |
| POST | `/api/auth/notes-keys/setup` | logged in | First-time notes-encryption setup |
| PUT | `/api/auth/notes-keys/rewrap-password` | logged in | Store fresh password wrap (password change / code unlock) |
| PUT | `/api/auth/notes-keys/rewrap-recovery` | logged in | Store the recovery-code wrap (finishes setup; the code never changes) |
| POST | `/api/auth/reset-request` | anyone | Start a lost-both supervised reset |
| GET | `/api/auth/reset-request/status?username=` | anyone | Follow a lost-both reset (approvals, delay, deletion warning) |
| POST | `/api/auth/reset-request/cancel` | anyone | Cancel by proving the answer/code |
| POST | `/api/auth/reset-request/cancel-authenticated` | logged in | Cancel from the delay banner |
| POST | `/api/auth/reset-request/complete` | anyone | Spend the completion code: new Q/A + password + fresh code (old encrypted notes deleted) |
| GET | `/api/auth/reset-requests/contact-inbox` | logged in | Resets waiting for my trusted-contact approval |
| POST | `/api/auth/reset-requests/{id}/contact-approve` | trusted contact | Contact approval (in-person flag where required) |
| POST | `/api/auth/reset-requests/{id}/reveal-code` | admin/contact | Reveal the one-time completion code (READY only) |
| POST | `/api/auth/reset-notice/dismiss` | logged in | Dismiss the post-reset banner |
| GET | `/api/auth/me` | logged in | Current user profile |
| PUT | `/api/auth/profile` | logged in | Edit username + full name + email (409 if username taken; session survives rename) |
| POST | `/api/guest/claim` | logged in | Import browser guest tasks/notes/tags into the account (tags de-duplicated by name) |
| POST | `/api/auth/change-password` | logged in | Change own password |
| POST | `/api/auth/logout` | logged in | Log out |
| GET | `/api/todos?status=&category=&priority=&tagId=&search=&sort=` | logged in | List own tasks with filters |
| GET | `/api/todos/paged?page=&size=&...` | logged in | Paginated task list |
| GET | `/api/todos/stats` | logged in | Own dashboard statistics |
| GET | `/api/todos/categories` | logged in | Own category list |
| GET | `/api/todos/reminders` | logged in | Today's pending steps + Overdue / due today / next 7 days |
| GET | `/api/todos/calendar` | logged in | Tasks grouped by due date |
| GET | `/api/todos/export.csv` | logged in | Download tasks as CSV |
| POST | `/api/todos` | logged in | Create task (supports `recurrence`, `tagIds`, `steps`) |
| PUT | `/api/todos/{id}` | owner | Edit task |
| POST | `/api/todos/{id}/toggle` | owner | Complete / reopen (recurring → exactly one next occurrence; with steps, checks/unchecks all steps) |
| POST | `/api/todos/{id}/steps` | owner | Add a step `{title, time}` |
| PUT | `/api/todos/{id}/steps/{stepId}` | owner | Edit a step's title/time |
| DELETE | `/api/todos/{id}/steps/{stepId}` | owner | Remove a step |
| POST | `/api/todos/{id}/steps/{stepId}/toggle` | owner | Check/uncheck one step (all checked → task completes) |
| DELETE | `/api/todos/{id}` | owner | Delete task |
| GET/POST | `/api/tags` | logged in | List / create tags |
| PUT/DELETE | `/api/tags/{id}` | owner | Edit / delete tag |
| GET/POST | `/api/notes` | logged in | List / create notes (ciphertext only once encryption is set up) |
| PUT/DELETE | `/api/notes/{id}` | owner | Edit / delete note (plaintext→ciphertext PUT = migration) |
| DELETE | `/api/notes/locked` | owner | Manually delete own locked notes (explicit choice only) |
| GET | `/api/search?q=` | logged in | Search own tasks + legacy plaintext notes (encrypted notes are matched in the browser) |
| GET | `/api/activity?limit=` | logged in | Own activity history |
| GET | `/api/admin/users` | admin | List all users |
| GET | `/api/admin/pending` | admin | Approval queue (PENDING accounts) |
| POST | `/api/admin/users` | admin | Create user (ACTIVE immediately) |
| POST | `/api/admin/users/{id}/approve` | admin | Approve pending account |
| POST | `/api/admin/users/{id}/reject` | admin | Reject pending account |
| PUT | `/api/admin/users/{id}/enabled` | admin | Enable/disable account |
| PUT | `/api/admin/users/{id}/role` | admin | Promote to ADMIN / demote to USER (guards: no self-demote, keep ≥1 admin) |
| POST | `/api/admin/users/{id}/unlock-reset` | admin | Clear the forgot-password try-limit (never touches the password) |
| GET | `/api/admin/reset-requests` | admin | Supervised lost-both reset queue |
| POST | `/api/admin/reset-requests/{id}/approve` | admin | Admin approval (never own request; in-person flag where required) |
| POST | `/api/admin/reset-requests/{id}/cancel` | admin | Cancel a reset request |
| POST | `/api/admin/reset-requests/{id}/reveal-code` | admin | Reveal the one-time completion code (READY only) |
| DELETE | `/api/admin/users/{id}` | admin | Delete user + their data |
| GET | `/api/admin/stats` | admin | System statistics |
| GET | `/api/admin/activity?limit=` | admin | Recent activity, all users |

Authentication: send the login token as `Authorization: Bearer <token>`.
Another user's task/note/tag id returns **404** (never leaked); admin
endpoints return **403** for normal users; missing/expired token returns
**401**; a pending/rejected/disabled account logging in returns **403**
with a clear message.

## Tests

```bash
# Unit tests (JUnit, 140 tests: services, approval rules, recurrence, steps,
# username change, role guards, guest-data claim, forgot-password
# flow, supervised lost-both reset lifecycle (delay + cancel +
# approvals), notes-key wrapping rules, encrypted-note guards,
# reminder scheduler + async activity thread pool)
mvn test

# Full API test: starts the app (RESET_DELAY_HOURS=0), runs 261 checks
# (auth, approval flow, tags, recurrence, steps, reminders, calendar,
# CSV, search, isolation, username change, guest claim, role guards,
# admin set-password endpoint gone, forgot-password end-to-end,
# permanent recovery code, notes encryption, lost-both lifecycle,
# background reminder scheduler firing, ...),
# restarts the app and verifies the data survived
bash tests/run-tests.sh
```

Results are saved to `tests/test-log.txt`.

Browser regression checks (Playwright, each starts its own server):
`tests/tag-form-check.py` (adding a tag never wipes the task form),
`tests/recurrence-check.py` (per-day clicking: one click = one day,
triple-clicks and calendar completions never duplicate or cascade),
`tests/steps-check.py` (Namaz steps: progress, reminders steps,
all-done creates tomorrow with steps reset, template button),
`tests/crypto-check.py` (notes encryption end-to-end: ciphertext-only
API payloads, lock/unlock paths, lost-both note deletion, 24h delay
banner + cancel, admin reset queue).

## Team

Group **NOVA** — Md Ashfaq Shahamat Rahi (252-15-903), Anindo Paul (252-15-935),
Mim Maha Zabin (252-15-900), Kotha Bhowal (252-15-305).
Object Oriented Programming (CSE221), Daffodil International University.
