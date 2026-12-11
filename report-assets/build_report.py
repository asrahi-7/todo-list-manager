#!/usr/bin/env python3
"""Edit OOP_Project_Report.docx into the WEB version report, keeping structure."""
import copy
from docx import Document
from docx.shared import Inches, Pt
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml.ns import qn

SRC = "/home/hatch/workspace/your_files/oop-project-todo/OOP_Project_Report.docx"
DST = "/home/hatch/workspace/your_files/oop-project-todo/OOP_Project_Report_Web.docx"
SHOTS = "/home/hatch/workspace/oop-project/todo-web/screenshots"
ASSETS = "/home/hatch/workspace/oop-project/todo-web/report-assets"

d = Document(SRC)
P = d.paragraphs
T21, T22, TPLAN, TALLOC, TRISK, TCOST = d.tables[0], d.tables[1], d.tables[2], d.tables[3], d.tables[4], d.tables[5]

def set_text(p, text):
    if not p.runs:
        p.add_run(text)
        return
    p.runs[0].text = text
    for r in p.runs[1:]:
        r.text = ""

def set_idx(i, text):
    set_text(P[i], text)

def new_para_after(ref_p, text, style=None, bold=False, size=None, align=None):
    new_el = copy.deepcopy(ref_p._p)
    # strip drawings/runs content, keep pPr
    for child in list(new_el):
        if child.tag.endswith('}r') or child.tag.endswith('}hyperlink'):
            new_el.remove(child)
    ref_p._p.addnext(new_el)
    from docx.text.paragraph import Paragraph
    np = Paragraph(new_el, ref_p._parent)
    if not (style or "").startswith("Heading"):
        pPr = new_el.find(qn('w:pPr'))
        if pPr is not None:
            numPr = pPr.find(qn('w:numPr'))
            if numPr is not None:
                pPr.remove(numPr)
    if style:
        np.style = d.styles[style]
    run = np.add_run(text)
    run.font.name = "Times New Roman"
    if bold:
        run.bold = True
    if size:
        run.font.size = Pt(size)
    if align is not None:
        np.alignment = align
    return np

def add_picture_para(ref_p, path, width_in=5.6):
    np = new_para_after(ref_p, "", style="Normal", align=WD_ALIGN_PARAGRAPH.CENTER)
    run = np.add_run()
    run.add_picture(path, width=Inches(width_in))
    return np

def clear_para(p):
    for child in list(p._p):
        if child.tag.endswith('}r') or child.tag.endswith('}hyperlink'):
            p._p.remove(child)

def set_cell(cell, text, bold=False):
    cell.text = ""
    p = cell.paragraphs[0]
    run = p.add_run(text)
    run.font.name = "Times New Roman"
    run.font.size = Pt(11)
    run.bold = bold
    run.font.color.rgb = None

def fill_table(tbl, rows):
    # adjust row count
    while len(tbl.rows) < len(rows):
        tbl.add_row()
    while len(tbl.rows) > len(rows):
        tr = tbl.rows[-1]._tr
        tr.getparent().remove(tr)
    for r, row in enumerate(rows):
        for c, val in enumerate(row):
            set_cell(tbl.rows[r].cells[c], val, bold=(r == 0))
        for c in range(len(row), len(tbl.rows[r].cells)):
            set_cell(tbl.rows[r].cells[c], "")

def insert_table_after(ref_p, template_tbl, rows):
    new_tbl_el = copy.deepcopy(template_tbl._tbl)
    ref_p._p.addnext(new_tbl_el)
    from docx.table import Table
    tbl = Table(new_tbl_el, ref_p._parent)
    fill_table(tbl, rows)
    return tbl

# ================= ABSTRACT =================
set_idx(56, "Students and professionals handle many tasks every day, and it is easy to forget some of them when they are kept only in memory or on loose paper. This project presents a To-Do List Manager, a web-based task management application built with Java and Spring Boot that helps users organize daily tasks from any device with a browser. The system supports user accounts with admin-approved registration, a guest mode that lets visitors start using the app immediately and later claim their data into an account, task management with tags, priorities, due dates, reminders and a month calendar, tasks split into timed steps, recurring tasks, private notes, search, CSV export and an activity log. Security is a main focus of the design: passwords are stored as BCrypt hashes, a forgotten password can be reset with a security question or an 8-digit recovery code, a fully supervised reset process with two approvals and a 24-hour safety delay protects users who lose both, and notes are end-to-end encrypted in the browser so that not even an admin can read them. The project is developed using Object Oriented Programming concepts including classes and objects, encapsulation, inheritance, polymorphism through interfaces, abstraction, collections, enums and exception handling. The system was tested with 130 unit tests, 257 API tests and browser checks, and all tests passed. The application is deployed live on free hosting with a PostgreSQL database, so it can be opened and used from anywhere.")

# ================= CHAPTER 1 =================
set_idx(126, "This chapter introduces the project, its motivation and objectives, the methodology followed, the expected outcome, and the organization of the report.")
set_idx(128, "In our daily life we have many tasks to do — class assignments, lab reports, personal work and many other things. Keeping all of them in memory is difficult, and important tasks are often forgotten. A to-do list is a simple solution: write the tasks down, and finish them one by one. This project, To-Do List Manager, is a digital to-do list built as a web application. A user opens the website and can immediately start adding tasks as a guest, or create an account so that tasks, notes and tags are saved permanently and can be opened from any device. Tasks can have due dates, priorities, tags and timed steps, and the system shows reminders and a calendar so that nothing is missed.")
set_idx(130, "The motivation of this project is to solve a small but real problem — forgetting daily tasks — while practicing the core concepts of Object Oriented Programming in a complete, working system. A to-do list is an ideal OOP exercise because a real-life task can be modeled naturally as an object with data (title, due date, status) and behavior (complete, repeat, remind). Building this project as a web application also taught us how real software is structured in layers, how user accounts and security are handled, and how an application is deployed so that real users can open it from anywhere. The final system is something a student can actually use every day.")
set_idx(133, "• To build a complete, easy-to-use web-based task management system in Java.")
set_idx(134, "• To model real-life things such as users, tasks, notes and tags using classes and objects.")
set_idx(135, "• To apply encapsulation, inheritance, polymorphism and abstraction in a layered design.")
set_idx(136, "• To store data permanently in a SQL database using object-relational mapping.")
set_idx(137, "• To protect user accounts with safe password storage, safe password recovery and encrypted private notes.")
set_idx(138, "• To test the system properly and deploy it live so that it can be used from any device.")
set_idx(140, "First, the requirements of the system were analyzed: what operations a user needs on a task list, and what an admin needs to manage accounts. Then the system was designed in layers — controller, service, repository and database — with entity classes for users, tasks, notes, tags and reset records. After that, the backend was implemented with Spring Boot and the front end with HTML, CSS and JavaScript. The system was tested step by step with unit tests, API tests and browser checks, security weaknesses found during review were fixed with a redesigned password-reset process and encrypted notes, and finally the application was deployed live on free hosting.")
set_idx(142, "The outcome of this project is a working web-based To-Do List Manager, live at https://todo-list-manager-zuim.onrender.com. A visitor can use it immediately as a guest; a registered user gets a permanent account after admin approval. Users can manage tasks with tags, priorities, due dates, timed steps and recurrence, keep encrypted private notes, see reminders and a calendar, search everything, export tasks to CSV and review their activity log. An admin panel manages accounts and supervised password resets. The source code is published on GitHub, and the same application also runs locally from a single jar file.")
set_idx(144, "Chapter 2 presents the background study: the OOP concepts used, similar existing applications, and the gap analysis. Chapter 3 describes the design and methodology, including the layered architecture and class diagram, requirements, project plan and task allocation. Chapter 4 presents the implementation, the security design, testing, results, screenshots and deployment. Chapter 5 discusses engineering standards, impact and ethical aspects. Chapter 6 concludes the report with limitations and future work.")

# ================= CHAPTER 2 =================
set_idx(147, "This chapter presents the background knowledge needed to understand the project: the Object Oriented Programming concepts used, similar existing applications, and the gap analysis.")
set_idx(149, "Object Oriented Programming organizes a program around objects, which combine data and behavior. The main concepts used in this project are class and object, encapsulation, inheritance, polymorphism, abstraction, constructors, method overriding, collections, enums and exception handling. A class is a blueprint and an object is created from it; in this project the TodoItem class is the blueprint of a task, and every task in the system is an object. Encapsulation keeps data private and gives access through methods, so the fields of an entity cannot be changed directly from outside. Inheritance is used through a common BaseEntity class that gives every entity an id and creation and update times. Polymorphism is used through service interfaces: the rest of the system calls a service interface, and the implementation class provides the behavior. Abstraction is used in the repository layer, where Spring Data JPA generates database operations from interface methods. Collections such as List store tasks, tags and steps. Enums such as Role, Priority and TaskStatus keep fixed choices safe and readable. Exception handling with custom exception classes and one global handler converts errors into clean messages instead of crashes [1][2].")
set_idx(151, "The background study for this project covers the OOP concepts and Java and web technologies used in the system. The concepts, their key ideas and their use in this project are summarized in Table 2.1.")
set_idx(154, "Similar existing applications include: Google Tasks, a simple task list connected with Gmail and Google Calendar that needs internet and a Google account; Microsoft To Do, a task app with lists, reminders and sync that needs an account for sync; Todoist, a popular task manager with projects and labels where many features need a paid plan; the paper diary or notebook, which is simple but cannot search, edit easily or back up tasks; and mobile notes apps, which can list tasks but do not track task status (pending/done) properly. Most account-based apps also recover forgotten passwords only through email, and their admins and servers can normally read user data.")
set_idx(156, "The existing apps are powerful, but a new user must create an account before doing anything, password recovery depends on email access, and private notes are readable by the service provider. Paper diaries work offline but cannot track status or back up data. Our proposed system fills these gaps: it opens straight into the app in guest mode with no account needed, guest data is claimed into the account at login, password recovery works with a security question or a recovery code without email, a supervised reset with two approvals and a 24-hour delay protects users who lose everything, and notes are encrypted in the browser so the server itself cannot read them. The comparison is shown in Table 2.2.")
set_idx(158, "This chapter covered the OOP concepts behind the project and compared existing task applications. The proposed system focuses on immediate use without an account barrier, permanent data for registered users, and strong account and note security.")

# Table 2.1
fill_table(T21, [
    ["Concept / Source", "Key Idea", "Use in This Project"],
    ["Class and Object", "A class is a blueprint; an object is created from it", "TodoItem, AppUser, Note, Tag classes; every task and user is an object"],
    ["Encapsulation", "Private data with public methods", "Entity fields are private; access through getters and service methods"],
    ["Inheritance", "A child class reuses a parent class", "All entities extend BaseEntity (id, createdAt, updatedAt)"],
    ["Polymorphism", "One interface, many implementations", "Service interfaces (TodoService, AuthService, ...) with Impl classes"],
    ["Abstraction", "Hide details behind an interface", "Repository interfaces; Spring Data JPA generates the SQL"],
    ["Constructor", "Runs when an object is created", "Entities and DTOs are created with constructors and builders"],
    ["Method Overriding", "Child redefines a parent method", "Service implementations override interface methods (@Override)"],
    ["Collections", "Store a changing number of items", "List<TodoItem>, List<Tag>, List<Step> for tasks, tags and steps"],
    ["Enums", "Fixed set of named constants", "Role, AccountStatus, Priority, TaskStatus, Recurrence, ResetRequestStatus"],
    ["Exception Handling", "Handle errors without crashing", "ApiException, NotFoundException and one GlobalExceptionHandler"],
    ["Generics", "Type-safe reusable code", "Optional<AppUser>, List<TodoItem>, ResponseEntity<T>"],
    ["File / CSV I/O", "Read and write files", "CSV export of tasks; activity log records every change"],
])

# Table 2.2 gap analysis
fill_table(T22, [
    ["Criterion", "Google Tasks", "MS To Do", "Todoist", "Paper Diary", "Proposed"],
    ["Use without an account", "No", "No", "No", "Yes", "Yes (guest mode)"],
    ["Free to use", "Yes", "Yes", "Partly", "Yes", "Yes"],
    ["Task status tracking", "Yes", "Yes", "Yes", "No", "Yes"],
    ["Timed steps in a task", "No", "Partly", "Partly", "No", "Yes"],
    ["Password recovery without email", "No", "No", "No", "N/A", "Yes (question / code)"],
    ["Notes unreadable by server", "No", "No", "No", "Yes", "Yes (encrypted)"],
    ["Works on any device (web)", "Yes", "Yes", "Yes", "No", "Yes"],
])

# ================= CHAPTER 3 =================
set_idx(161, "This chapter describes the system design, requirements, detailed design of the layers and classes, the project plan, task allocation, and the risks and challenges.")
set_idx(167, "The To-Do List Manager is a web application. One Spring Boot application serves both the REST API and the web front end, so a single deployment runs the whole software. The browser shows the interface (HTML, CSS and JavaScript) and talks to the server with JSON requests. The server is organized in layers: controllers receive requests, services contain the business rules, repositories talk to the database, and entity classes model the data. A visitor can use the app as a guest with data kept in the browser; after login the same interface works with permanent account data from the database.")
set_idx(172, "")
set_idx(174, "Figure 3.1: Layered architecture and main classes of the To-Do List Manager")
P[174].alignment = WD_ALIGN_PARAGRAPH.CENTER
set_idx(176, "The stakeholders of this system are regular users, who organize their daily tasks and notes, and admins, who approve accounts and supervise password resets. The functional requirements are listed in Table 3.1. The non-functional requirements are: passwords must never be stored or shown in plain text; private notes must be unreadable by the server and by admins; every important action must be recorded in an audit log; the interface must be usable on desktop and mobile browsers; and the system must run on free hosting. The tools required are Java (JDK 21), Spring Boot, Maven, a SQL database (PostgreSQL in production, H2 locally) and a modern web browser.")

FR_ROWS = [
    ["ID", "Functional Requirement", "Implemented In"],
    ["FR1", "A visitor can use the app as a guest without an account", "Guest mode (front end + GuestClaimService)"],
    ["FR2", "A user can register with a security question; the account waits for admin approval", "AuthService.register"],
    ["FR3", "Registration shows an 8-digit recovery code exactly once", "AuthService.register"],
    ["FR4", "An approved user can log in and out; guest data is claimed into the account at login", "AuthService.login, GuestClaimService"],
    ["FR5", "A user can add, edit, complete and delete tasks with title, description, due date, priority and status", "TodoService / TodoController"],
    ["FR6", "A user can create tags and attach them to tasks", "TagService"],
    ["FR7", "A task can be split into timed steps; a Namaz (five daily prayers) template is provided", "TodoService steps + Namaz template"],
    ["FR8", "Tasks can repeat; each day of a recurring task is completed separately", "TodoService recurrence (seriesId)"],
    ["FR9", "Reminders and a month calendar show due and overdue tasks", "TodoService reminders, Calendar view"],
    ["FR10", "A user can keep private notes, encrypted in the browser", "NoteService + browser WebCrypto"],
    ["FR11", "Search finds tasks and notes; tasks can be exported to CSV", "SearchService, CSV export endpoint"],
    ["FR12", "An activity log records important actions of the account", "ActivityService / ActivityLog"],
    ["FR13", "A forgotten password can be reset with the security answer or the recovery code", "PasswordResetService"],
    ["FR14", "A user who lost both can request a supervised reset (two approvals + 24-hour delay)", "ResetRequestService"],
    ["FR15", "An admin can approve, reject, disable and delete accounts and manage other admins", "AdminService / AdminController"],
    ["FR16", "A user can edit profile information, change password and choose a trusted contact", "AuthService profile endpoints"],
]
fr_caption = new_para_after(P[176], "Table 3.1: Functional requirements", style="Body Text")
insert_table_after(fr_caption, T21, FR_ROWS)

set_idx(179, "The system follows a layered design. The entity layer models the data: BaseEntity gives every entity an auto-generated id and created and updated timestamps; AppUser stores the account (username, BCrypt password hash, role, account status, security question and answer hash, recovery code hash, trusted contact and the wrapped notes-encryption keys); TodoItem stores a task (title, description, due date, priority, status, recurrence and its steps and tags); Note stores a note (for encrypted notes only ciphertext and initialization vectors); Tag, Step, ActivityLog, PasswordResetToken and ResetRequest complete the model, with enums Role, AccountStatus, Priority, TaskStatus, Recurrence, ResetRequestStatus and ActivityAction keeping fixed choices type-safe. The repository layer is a set of Spring Data JPA interfaces, so database operations are declared as methods and generated automatically. The service layer contains the business rules behind interfaces: AuthService handles registration and login, TodoService, NoteService, TagService, SearchService and ActivityService handle daily features, GuestClaimService imports guest data at login, PasswordResetService handles the normal forgot-password flow, ResetRequestService handles the supervised lost-both reset, NotesKeyService stores the wrapped encryption keys, and AdminService handles account management. The controller layer exposes REST endpoints and converts requests and responses through DTO classes, so entity internals are never exposed directly. SecurityUtil creates and checks JWT login tokens, and a GlobalExceptionHandler converts exceptions from any layer into clean error replies. The front end is a single-page interface in index.html; it also performs the notes encryption in the browser with the WebCrypto API, so plaintext notes never leave the user's device.")
set_idx(181, "The project was completed in stages: requirement analysis and system design (layered architecture and class diagram); backend implementation (entities, repositories, services, controllers); front-end implementation (guest mode, dashboard, calendar, admin panel); security review and redesign (supervised password reset and encrypted notes); testing with unit, API and browser tests; deployment to live hosting; and finally report writing and presentation preparation. All milestones were completed, with evidence in Chapters 3 and 4 of this report.")
set_idx(185, "The main challenges faced during development, their impact and how they were handled are shown in Table 3.4.")
set_idx(187, "The design separates the system into layers with clear responsibilities: entities model the data, repositories store it, services enforce the rules, controllers expose the API, and the browser presents the interface and encrypts private notes. This separation keeps the code organized, testable and easy to extend.")

# Table 3.2 project plan (tables[2])
fill_table(TPLAN, [
    ["Milestone", "Planned Period", "Actual Status", "Evidence"],
    ["Problem selection and requirement analysis", "Stage 1", "Completed", "Chapter 1, Section 3.1.3"],
    ["System design (layered architecture, class diagram)", "Stage 1", "Completed", "Figure 3.1"],
    ["Backend implementation (Spring Boot, database)", "Stage 2", "Completed", "Chapter 4, Figure 4.10"],
    ["Front-end implementation (guest mode, dashboard, calendar)", "Stage 2", "Completed", "Figures 4.1-4.5"],
    ["Security redesign (supervised reset, encrypted notes)", "Stage 3", "Completed", "Section 4.2, Figures 4.6-4.9"],
    ["Testing (unit, API and browser tests)", "Stage 3", "Completed", "Table 4.1"],
    ["Deployment (GitHub, Render, Neon PostgreSQL)", "Stage 4", "Completed", "Section 4.5, live URL"],
    ["Report writing and presentation preparation", "Stage 4", "Completed", "This report"],
])

# Table 3.3 task allocation (tables[3])
fill_table(TALLOC, [
    ["Student", "ID", "Responsibility"],
    ["Md Ashfaq Shahamat Rahi", "252-15-903", "Backend and database design, security design (password reset, notes encryption), deployment"],
    ["Anindo Paul", "252-15-935", "Front-end interface (dashboard, calendar, forms), output testing"],
    ["Mim Maha Zabin", "252-15-900", "Requirement analysis, notes and encryption interface, report writing"],
    ["Kotha Bhowal", "252-15-305", "Documentation, presentation preparation, testing support"],
])

# Table 3.4 risk (tables[4])
fill_table(TRISK, [
    ["Risk / Challenge", "Impact", "Mitigation"],
    ["Admin-set password lets an admin impersonate a user", "Serious security hole; private data exposed", "Admins can never set a password; supervised reset needs two approvals + 24-hour delay + audit log"],
    ["User forgets password and recovery code", "Account locked forever", "Supervised lost-both reset with trusted contact and safety delay"],
    ["Encryption key lost with password", "Encrypted notes unreadable", "Key is wrapped by both password and recovery code; code reset preserves notes"],
    ["Database rejects new enum values (check constraints)", "Features fail only in production", "Startup fix drops generated check constraints; production verified after deploy"],
    ["Double-click completes a recurring task twice", "Wrong completion state", "Per-day completion is idempotent through a series id"],
    ["Free hosting sleeps when idle", "Slow first load during demo", "Open the site 1-2 minutes before the demo; local jar kept as fallback"],
])

# ================= CHAPTER 4 =================
set_idx(193, "The project was implemented in Java 21 with Spring Boot. The source code is organized in packages: model (entity classes and enums), repository (Spring Data JPA interfaces), service (interfaces and implementations with the business rules), controller (REST endpoints), dto (request and response objects), exception (custom exceptions and the global handler) and config (application setup). Spring Data JPA maps the entity classes to database tables: PostgreSQL on Neon for the live site and an H2 in-memory database for local runs and tests. Login sessions use JWT tokens, and passwords, security answers and recovery codes are stored only as BCrypt hashes. The front end is a single-page interface (index.html with CSS and JavaScript) served by the same application; notes encryption runs in the browser through the WebCrypto API (AES-GCM-256 with PBKDF2 key derivation). The project builds with Maven into a runnable jar (java -jar) and is deployed as a Docker-based service on Render, with the source code published on GitHub.")

# Security section: insert before Testing heading (para 194)
_sec_el = copy.deepcopy(P[194]._p)
P[194]._p.addprevious(_sec_el)
from docx.text.paragraph import Paragraph as _Para
sec_h = _Para(_sec_el, P[194]._parent)
set_text(sec_h, "Security Design")
sec1 = new_para_after(sec_h, "Account security was reviewed carefully during development, because a task manager holds private data. The first design let an admin set a new password for a user; review showed this is a serious weakness, because an admin who sets a password can log in as that user and read everything. The design was therefore changed so that an admin can never set or know a user's password. Passwords, security answers and recovery codes are stored only as BCrypt hashes, and login uses short-lived JWT tokens.", style="Body Text")
sec2 = new_para_after(sec1, "A user who forgets the password can reset it by proving identity with either the security answer or the 8-digit recovery code shown once at registration. A correct proof gives a single-use reset token that expires in 10 minutes; five wrong tries within 15 minutes lock further tries, and an admin can only unlock the tries. A user who has lost both the answer and the code uses the supervised reset: an admin and the user's chosen trusted contact must both approve, and the system enforces that the two approvals come from two different people and that nobody approves their own request. After the approvals a 24-hour safety delay starts. During the delay the old password keeps working and the user sees a warning banner with a Cancel button, so a reset started by someone else can be stopped by the real user. Only after the delay does the old password stop working, and a one-time completion code lets the user set a new password and a new security question. Every step is written to the audit log, and the next login shows a notice about the reset. This design means that even a dishonest admin and trusted contact together cannot take over an account silently: the real user keeps access during the delay, can cancel, and the attempt remains permanently recorded.", style="Body Text")
sec3 = new_para_after(sec2, "Private notes are protected with zero-knowledge encryption. In the browser, a random data key encrypts each note with AES-GCM-256. The data key itself is wrapped (encrypted) twice: once with a key derived from the password and once with a key derived from the recovery code, using PBKDF2 with a per-user salt. The server stores only the salt, the wrapped keys and the note ciphertext, so the server and its admins cannot read the notes. Resetting with the recovery code preserves the notes; resetting with only the security answer leaves the notes locked until the recovery code is entered; after a supervised lost-both reset the old encrypted notes are deleted with a clear warning, because the encryption code is lost. The recovery code can never be reset or regenerated, which the interface states clearly at registration. Figure 4.10 shows part of the approval code that enforces the two-different-people rule.", style="Body Text")

set_idx(195, "The system was tested at three levels. Unit tests (JUnit) check the service rules directly, including the password-reset approvals, the delay and cancel behaviour, and the notes-key handling: 130 tests, all passed. API tests call the real HTTP endpoints of a running server and check complete flows such as registration, approval, login, guest data claim, task steps, recurring completion, password reset and the supervised reset: 257 checks, all passed, including a restart test proving that data survives a server restart. Browser checks drive the real interface and verify that note payloads sent to the server are ciphertext only, that locked notes unlock with the recovery code, and that the delay banner and cancel button work: all checks passed. The main test cases are summarized in Table 4.1, and screenshots of the running system are shown below.")

TEST_ROWS = [
    ["Test Case", "Expected Result", "Result"],
    ["Register a new account", "Account created as PENDING; recovery code shown once", "Pass"],
    ["Login before approval", "Blocked with 'waiting for admin approval'", "Pass"],
    ["Admin approves the account", "Login succeeds", "Pass"],
    ["Guest creates tasks, then logs in", "Guest tasks, notes and tags appear in the account", "Pass"],
    ["Add, edit, complete and delete a task", "List and statistics update correctly", "Pass"],
    ["Namaz steps template (5 steps)", "Progress shows 0/5 to 5/5; next day resets", "Pass"],
    ["Complete a recurring task twice (double-click)", "Only one day is completed", "Pass"],
    ["Forgot password with security answer", "New password set; old password rejected", "Pass"],
    ["Forgot password with recovery code", "New password set; encrypted notes preserved", "Pass"],
    ["Wrong answer/code five times", "Tries locked; admin can unlock", "Pass"],
    ["Lost-both reset: same person approves twice", "Second approval rejected (two different people)", "Pass"],
    ["Lost-both reset: delay window", "Old password works; banner shows Cancel", "Pass"],
    ["Cancel reset during delay", "Reset cancelled; old password keeps working", "Pass"],
    ["Admin tries to set a user password", "No such function exists (endpoint removed)", "Pass"],
    ["Note saved and reloaded", "Server payload is ciphertext; browser decrypts", "Pass"],
    ["Server restart", "All data still present", "Pass"],
    ["Unit test suite (JUnit)", "130/130 passed", "Pass"],
    ["API test suite", "257/257 passed", "Pass"],
]
test_caption = new_para_after(P[195], "Table 4.1: Test cases and results", style="Body Text")
insert_table_after(test_caption, T21, TEST_ROWS)

# ---- Figures block: rebuild paras 196-205 ----
# remove old figure paras (196..205) elements
for i in range(205, 195, -1):
    el = P[i]._p
    el.getparent().remove(el)

FIGS = [
    (f"{SHOTS}/01-guest-dashboard.png", "Figure 4.1: The site opens straight into the app in guest mode"),
    (f"{SHOTS}/02-dashboard.png", "Figure 4.2: Dashboard after login, with task statistics"),
    (f"{SHOTS}/03-calendar.png", "Figure 4.3: Month calendar; clicking a date shows its tasks"),
    (f"{SHOTS}/13-steps-namaz.png", "Figure 4.4: A task split into timed steps (Namaz template)"),
    (f"{SHOTS}/07-admin-panel.png", "Figure 4.5: Admin panel with pending approvals and account controls"),
    (f"{SHOTS}/10-register-code.png", "Figure 4.6: Registration success showing the one-time recovery code"),
    (f"{SHOTS}/16-reset-queue.png", "Figure 4.7: Admin queue for supervised password-reset requests"),
    (f"{SHOTS}/18-delay-banner.png", "Figure 4.8: Safety-delay banner; the old password still works and the reset can be cancelled"),
    (f"{SHOTS}/19-locked-notes.png", "Figure 4.9: Locked encrypted notes, unlockable with the recovery code"),
    (f"{ASSETS}/code-reset-approve.png", "Figure 4.10: ResetRequestServiceImpl.adminApprove() - approvals must come from two different people"),
]
anchor = test_caption
# find the table element just inserted; anchor figures after it by using test_caption's next sibling chain:
# simpler: insert figures before the Results heading (original para 206 element)
results_h = P[206]
prev = None
for path, cap in FIGS:
    img_p = new_para_after(results_h, "", style="Normal", align=WD_ALIGN_PARAGRAPH.CENTER)
    # move img_p before results_h
    results_h._p.addprevious(img_p._p)
    img_p.paragraph_format.keep_with_next = True
    run = img_p.add_run()
    run.add_picture(path, width=Inches(4.0 if "code-" in path else 4.7))
    cap_p = new_para_after(img_p, cap, style="Normal", align=WD_ALIGN_PARAGRAPH.CENTER)

set_idx(207, "All test suites passed: 130 unit tests, 257 API checks and the browser checks. The screenshots show the complete flow of the system: a visitor starts in guest mode, registers and receives a recovery code, an admin approves the account, and the user manages tasks with steps, tags, reminders and a calendar. The security flow is also visible: the admin reset queue, the safety-delay banner with its Cancel button, and locked encrypted notes. The live deployment was verified end to end after every release, including the rule that one person cannot give both reset approvals and that an admin has no function to set a user's password.")
set_idx(209, "The system is deployed live and can be demonstrated from any browser at https://todo-list-manager-zuim.onrender.com (the free hosting sleeps when idle, so the link is opened one to two minutes before the demonstration). The source code is published at https://github.com/asrahi-7/todo-list-manager, the application runs on Render's free tier, and the production database is PostgreSQL on Neon. For the demonstration, the presenter opens the site in guest mode, creates a task, registers an account and shows the recovery code, approves the account from the admin panel, logs in and shows the guest data claimed into the account, demonstrates tasks with steps and the calendar, shows the encrypted notes and the locked-notes state after a refresh, and finally walks through the supervised password-reset queue and the delay banner. The same application also runs locally from a single jar file as an offline fallback.")
set_idx(211, "The implementation is complete and all tests pass. The system meets every functional requirement listed in Table 3.1, and the security design protects accounts and private notes even against a dishonest admin.")

# ================= CHAPTER 5 =================
set_idx(218, "The code follows standard Java naming conventions (classes start with a capital letter, methods and variables with a small letter) and the layered structure used by Spring Boot applications. The REST API uses standard HTTP methods and status codes, passwords are hashed with BCrypt, and notes encryption uses the standard AES-GCM algorithm through the browser WebCrypto API.")
set_idx(220, "Not applicable; the system is pure software and runs on any computer or phone with a modern web browser. The server runs on free cloud hosting.")
set_idx(222, "The system uses standard web communication: HTTPS between the browser and the server, JSON request and response bodies, and JWT tokens for login sessions. Database communication uses the PostgreSQL wire protocol through JDBC.")
set_idx(226, "The system helps students organize assignments, lab work and personal tasks, reducing missed deadlines and stress. Timed steps, such as the five daily prayers template, help users follow daily routines, and guest mode removes the account barrier for new users.")
set_idx(228, "A digital task list reduces paper use compared to paper diaries and sticky notes. The system is free, runs on low-end devices through the browser, and uses free-tier cloud services, so it does not add cost or waste for its users.")
set_idx(230, "User privacy is protected by design. Passwords, security answers and recovery codes are stored only as BCrypt hashes; private notes are encrypted in the user's browser, so the server and its admins cannot read them; and no admin function can set or reveal a user's password. Every important account action is recorded in an audit log, and the supervised reset process gives the real user a 24-hour window to cancel a reset they did not request. Only the data needed for the service is collected.")
set_idx(232, "The system runs on free hosting and a free database tier, so it can be used for years at zero running cost. The layered design and test suites make the code maintainable: new features can be added as new services and endpoints without disturbing existing ones, and the same jar runs locally if hosting ever changes.")
set_idx(234, "This project required no financial cost: it was developed with free tools (JDK 21, Spring Boot, Maven) on the team members' own computers, the source code is hosted free on GitHub, the live site runs on Render's free tier, and the production database uses Neon's free PostgreSQL tier. The cost summary is shown in Table 5.1.")

fill_table(TCOST, [
    ["Cost Item", "Estimated Cost", "Actual Cost"],
    ["Development tools (JDK 21, Spring Boot, Maven)", "0 BDT (free)", "0 BDT"],
    ["Hardware (team laptops)", "0 BDT (own devices)", "0 BDT"],
    ["Source hosting (GitHub)", "0 BDT (free)", "0 BDT"],
    ["Live hosting (Render free tier)", "0 BDT (free)", "0 BDT"],
    ["Database (Neon PostgreSQL free tier)", "0 BDT (free)", "0 BDT"],
])

# ================= CHAPTER 6 =================
set_idx(248, "The To-Do List Manager is a complete Object Oriented Programming project delivered as a live web application. It models real-life users, tasks, notes and tags as objects, organizes the code in controller, service, repository and entity layers, protects data through encapsulation and BCrypt hashing, uses inheritance, polymorphism, abstraction, collections and enums throughout, and preserves data in a SQL database. Its security design — safe password recovery, a supervised reset with two approvals and a 24-hour delay, and zero-knowledge encrypted notes — protects users even against a dishonest admin. All functional requirements were implemented, verified through 130 unit tests, 257 API tests and browser checks, and the system is deployed live for real use.")
set_idx(250, "The limitations of this system are: the free hosting sleeps when idle, so the first load after a quiet period takes about a minute; encrypted notes must be unlocked again after every page refresh, because the key is kept only in browser memory; a user who loses both the password and the recovery code loses the old encrypted notes after a supervised reset; reminders are shown inside the app only, with no email or push notification; and guest data is stored in one browser, so it does not follow the user to another device until they log in.")
set_idx(252, "Future work includes: email or push notifications for reminders; shared task lists for group work; attachments on tasks; a mobile application using the same REST API; two-factor authentication for admin accounts; and offline synchronization for guest data across devices.")

# References
set_idx(254, "[1] H. Schildt, Java: The Complete Reference, McGraw Hill.")
set_idx(255, "[2] Oracle, \"The Java Tutorials,\" docs.oracle.com/javase/tutorial.")
set_idx(256, "[3] VMware, \"Spring Boot Reference Documentation,\" docs.spring.io/spring-boot.")
set_idx(257, "[4] Course materials of Object Oriented Programming (CSE221/CSE222), Daffodil International University, Fall 2026.")
ref5 = new_para_after(P[257], "[5] Mozilla, \"Web Crypto API,\" developer.mozilla.org (AES-GCM and PBKDF2 usage).", style="Body Text")
ref6 = new_para_after(ref5, "[6] OWASP Foundation, \"OWASP Cheat Sheet Series: Authentication and Password Storage,\" cheatsheetseries.owasp.org.", style="Body Text")

# ================= Figure 3.1 image replace =================
# find paragraph holding a drawing among 169..171
p = P[173]
clear_para(p)
p.alignment = WD_ALIGN_PARAGRAPH.CENTER
run = p.add_run()
run.add_picture(f"{ASSETS}/class-diagram.png", width=Inches(5.4))

# ================= List of Figures / Tables =================
lof = ["Figure 3.1: Layered architecture and main classes of the To-Do List Manager",
       "Figure 4.1: The site opens straight into the app in guest mode",
       "Figure 4.2: Dashboard after login, with task statistics",
       "Figure 4.3: Month calendar; clicking a date shows its tasks",
       "Figure 4.4: A task split into timed steps (Namaz template)",
       "Figure 4.5: Admin panel with pending approvals and account controls",
       "Figure 4.6: Registration success showing the one-time recovery code",
       "Figure 4.7: Admin queue for supervised password-reset requests",
       "Figure 4.8: Safety-delay banner; the old password still works and the reset can be cancelled",
       "Figure 4.9: Locked encrypted notes, unlockable with the recovery code",
       "Figure 4.10: ResetRequestServiceImpl.adminApprove() - approvals must come from two different people"]
set_idx(111, lof[0])
anchor = P[111]
for line in lof[1:]:
    anchor = new_para_after(anchor, line, style="Body Text")
# remove old LoF lines 112..116
for i in range(116, 111, -1):
    el = P[i]._p
    el.getparent().remove(el)

lot = ["Table 2.1: Summary of background study",
       "Table 2.2: Gap analysis of similar applications",
       "Table 3.1: Functional requirements",
       "Table 3.2: Project plan",
       "Table 3.3: Task allocation",
       "Table 3.4: Risks, challenges and mitigation",
       "Table 4.1: Test cases and results",
       "Table 5.1: Cost summary"]
set_idx(118, lot[0])
anchor = P[118]
for line in lot[1:]:
    anchor = new_para_after(anchor, line, style="Normal")
for i in range(123, 118, -1):
    el = P[i]._p
    el.getparent().remove(el)

# TOC entries with final printed page numbers
TOC = {
 58: ("Approval", "i"), 59: ("Declaration", "ii"), 60: ("Acknowledgements", "iii"),
 61: ("Abstract", "iv"), 62: ("List of Figures", "vii"), 63: ("List of Tables", "viii"),
 64: ("1  Introduction", "1"), 65: ("1.1  Introduction", "1"), 66: ("1.2  Motivation", "1"),
 67: ("1.3  Objectives", "1"), 68: ("1.4  Methodology", "2"), 69: ("1.5  Project Outcome", "2"),
 70: ("1.6  Organization of the Report", "2"), 71: ("2  Background", "4"),
 72: ("2.1  Introduction", "4"), 73: ("2.2  Literature Review", "4"),
 74: ("2.2.1  Similar Applications / Existing Solutions", "5"), 75: ("2.3  Gap Analysis", "5"),
 76: ("2.4  Summary", "5"), 77: ("3  Design and Methodology", "7"),
 78: ("3.1  Methodology / Requirements Analysis & Design Specification", "7"),
 79: ("3.1.1  Overview", "7"), 80: ("3.1.2  Proposed Methodology / System Design", "7"),
 81: ("3.1.3  Requirements Analysis and Design Specification", "8"),
 82: ("3.2  Detailed Design / Experimental Design", "9"), 83: ("3.3  Project Plan", "10"),
 84: ("3.4  Task Allocation", "11"), 85: ("3.5  Risk, Challenges and Mitigation", "11"),
 86: ("3.6  Summary", "11"), 87: ("4  Implementation and Results", "12"),
 88: ("4.1  Implementation / Experimental Setup", "12"), 89: ("4.2  Security Design", "13"),
 90: ("4.3  Testing and Evaluation / Performance / Comparative Analysis", "13"),
 91: ("4.4  Results and Discussion", "19"), 92: ("4.6  Summary", "20"),
 93: ("5  Engineering Standards and Design Challenges", "21"),
 94: ("5.1  Compliance with the Standards", "21"), 95: ("5.1.1  Software Standards", "21"),
 96: ("5.1.2  Hardware Standards", "21"), 97: ("5.1.3  Communication Standards", "21"),
 98: ("5.2  Impact on Society, Environment and Sustainability", "21"),
 99: ("5.2.1  Impact on Life", "21"), 100: ("5.2.2  Impact on Society & Environment", "21"),
 101: ("5.2.3  Ethical Aspects", "21"), 102: ("5.2.4  Sustainability Plan", "22"),
 103: ("5.3  Project Management and Financial Analysis", "22"), 104: ("5.4  Summary", "22"),
 105: ("6  Conclusion", "23"), 106: ("6.1  Summary", "23"), 107: ("6.2  Limitation", "23"),
 108: ("6.3  Future Work", "23"), 109: ("References", "24"),
}
for i, (t, pg) in TOC.items():
    dots = "." * max(3, 62 - len(t))
    set_idx(i, f"{t}{dots}{pg}")
a = new_para_after(P[91], "4.5  Final System Demonstration and Deployment" + "." * 16 + "20", style="Normal")

for _p in d.paragraphs:
    if _p.style.name.startswith("Heading"):
        _p.paragraph_format.keep_with_next = True
d.save(DST)
print("saved", DST)
