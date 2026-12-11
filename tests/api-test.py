#!/usr/bin/env python3
"""Automated API test for To-Do List Manager (web version).
Usage: python3 tests/api-test.py [base_url]   (default http://localhost:8080)
Covers: auth good/bad, self-registration + admin approval flow
(pending cannot login -> approve -> login works; rejected cannot
login), admin user management, enable/disable, per-user isolation,
todo CRUD + filters + stats + pagination, tags, recurring tasks,
reminders, calendar grouping, CSV export, global search, notes CRUD,
profile edit, password change, activity log.
Persistence-across-restart is tested by the shell wrapper (run-tests.sh).
"""
import json, sys, time, urllib.request, urllib.error
from datetime import date, timedelta

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8080"
results = []
TODAY = date.today()

def call(method, path, token=None, body=None):
    req = urllib.request.Request(BASE + path, method=method)
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, data=data, timeout=20) as r:
            raw = r.read().decode()
            return r.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw}

def call_raw(method, path, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status, r.headers.get_content_type(), r.read().decode()
    except urllib.error.HTTPError as e:
        return e.code, None, e.read().decode()

def check(name, cond, detail=""):
    results.append((name, bool(cond), detail))
    print(("PASS " if cond else "FAIL ") + name + ((" | " + str(detail)) if detail and not cond else ""))

# 1. Bad login rejected
st, _ = call("POST", "/api/auth/login", body={"username": "admin", "password": "wrong"})
check("wrong password rejected (401)", st == 401, st)

# 2. Admin login
st, admin = call("POST", "/api/auth/login", body={"username": "admin", "password": "testadmin1"})
check("admin login", st == 200 and admin and admin.get("token"), st)
at = admin["token"] if admin else None
check("admin role is ADMIN and status ACTIVE",
      admin and admin["user"]["role"] == "ADMIN" and admin["user"]["status"] == "ACTIVE")

# 3. Admin creates user (active immediately)
st, u = call("POST", "/api/admin/users", at, {"username": "testuser", "password": "test1234", "fullName": "Test User", "role": "USER"})
check("admin creates user ACTIVE", st == 201 and u["status"] == "ACTIVE", (st, u))
test_id = u["id"] if u else None

# duplicate username -> 409
st, _ = call("POST", "/api/admin/users", at, {"username": "testuser", "password": "test1234"})
check("duplicate username rejected (409)", st == 409, st)

# 4. User login
st, usr = call("POST", "/api/auth/login", body={"username": "testuser", "password": "test1234"})
check("user login", st == 200 and usr and usr.get("token"), st)
ut = usr["token"] if usr else None

# 5. Non-admin blocked from admin endpoints
st, _ = call("GET", "/api/admin/users", ut)
check("non-admin blocked from admin list (403)", st == 403, st)
st, _ = call("GET", "/api/admin/stats", ut)
check("non-admin blocked from admin stats (403)", st == 403, st)
st, _ = call("GET", "/api/admin/pending", ut)
check("non-admin blocked from pending list (403)", st == 403, st)
st, _ = call("GET", "/api/admin/activity", ut)
check("non-admin blocked from admin activity (403)", st == 403, st)

# 6. No token -> 401
st, _ = call("GET", "/api/todos")
check("no token rejected (401)", st == 401, st)

# 7. Self-registration + approval flow
def reg_body(username, email, password="student123", confirm=None,
             question="What is your favourite colour?", answer="Blue"):
    return {"username": username, "fullName": "Test Person", "email": email,
            "password": password, "confirmPassword": confirm or password,
            "securityQuestion": question, "securityAnswer": answer}

st, reg = call("POST", "/api/auth/register", body=reg_body("newstudent", "newstudent@example.com"))
check("register creates PENDING account (201)", st == 201 and reg["user"]["status"] == "PENDING", (st, reg))
new_id = reg["user"]["id"] if reg and reg.get("user") else None
check("register message mentions approval", reg and "approval" in reg.get("message", ""), reg)
newstudent_code = (reg or {}).get("recoveryCode", "")
check("register returns 8-digit recovery code",
      len(newstudent_code) == 8 and newstudent_code.isdigit(), reg)
st, _ = call("POST", "/api/auth/register", body={
    "username": "noquestion", "fullName": "No Question", "email": "noq@example.com",
    "password": "student123", "confirmPassword": "student123"})
check("register without security question rejected (400)", st == 400, st)

st, err = call("POST", "/api/auth/login", body={"username": "newstudent", "password": "student123"})
check("pending user cannot login (403 + approval message)",
      st == 403 and "waiting for admin approval" in err.get("error", ""), (st, err))
st, _ = call("POST", "/api/auth/login", body={"username": "newstudent", "password": "wrongpass"})
check("pending user wrong password is generic 401", st == 401, st)

st, err = call("POST", "/api/auth/register", body=reg_body("mismatch", "mm@example.com", confirm="different1"))
check("register mismatched passwords rejected (400)", st == 400, (st, err))
st, _ = call("POST", "/api/auth/register", body=reg_body("rahi", "copy@example.com"))
check("register duplicate username rejected (409)", st == 409, st)
st, _ = call("POST", "/api/auth/register", body=reg_body("copyemail", "newstudent@example.com"))
check("register duplicate email rejected (409)", st == 409, st)
st, _ = call("POST", "/api/auth/register", body=reg_body("bademail", "not-an-email"))
check("register invalid email rejected (400)", st == 400, st)

# admin sees the pending queue (seeded guest + newstudent)
st, pending = call("GET", "/api/admin/pending", at)
names = [p["username"] for p in pending] if pending else []
check("admin pending list has guest + newstudent", st == 200 and "guest" in names and "newstudent" in names, (st, names))

# non-admin cannot approve
st, _ = call("POST", f"/api/admin/users/{new_id}/approve", ut)
check("non-admin cannot approve (403)", st == 403, st)

# enable endpoint refuses pending accounts (must use approve)
st, err = call("PUT", f"/api/admin/users/{new_id}/enabled", at, {"enabled": True})
check("enable on pending refused with approve hint (400)", st == 400 and "Approve" in err.get("error", ""), (st, err))

# approve -> login works
st, appr = call("POST", f"/api/admin/users/{new_id}/approve", at)
check("admin approves pending user", st == 200 and appr["status"] == "ACTIVE", (st, appr))
st, _ = call("POST", f"/api/admin/users/{new_id}/approve", at)
check("approving twice refused (400)", st == 400, st)
st, nusr = call("POST", "/api/auth/login", body={"username": "newstudent", "password": "student123"})
check("approved user can login", st == 200 and nusr.get("token"), st)
nt = nusr["token"] if nusr else None

# reject flow
st, reg2 = call("POST", "/api/auth/register", body=reg_body("rejectme", "rejectme@example.com"))
rej_id = reg2["user"]["id"]
st, rej = call("POST", f"/api/admin/users/{rej_id}/reject", at)
check("admin rejects pending user", st == 200 and rej["status"] == "REJECTED", (st, rej))
st, err = call("POST", "/api/auth/login", body={"username": "rejectme", "password": "student123"})
check("rejected user cannot login (403 + not approved message)",
      st == 403 and "was not approved" in err.get("error", ""), (st, err))
st, _ = call("PUT", f"/api/admin/users/{rej_id}/enabled", at, {"enabled": True})
check("rejected user cannot be enabled (400)", st == 400, st)
st, _ = call("DELETE", f"/api/admin/users/{rej_id}", at)
check("admin deletes rejected user", st == 200, st)

# approve the seeded guest too (demo account)
st, pending = call("GET", "/api/admin/pending", at)
guest = next((p for p in pending if p["username"] == "guest"), None)
st, _ = call("POST", f"/api/admin/users/{guest['id']}/approve", at)
check("seeded guest approved", st == 200, st)
st, gusr = call("POST", "/api/auth/login", body={"username": "guest", "password": "testguest1"})
check("guest can login after approval", st == 200 and gusr.get("token"), st)

# 8. Todo CRUD (testuser)
st, t1 = call("POST", "/api/todos", ut, {"title": "Write report", "description": "OOP report", "category": "Study", "dueDate": "2026-12-20", "priority": "HIGH"})
check("create todo", st == 201 and t1["title"] == "Write report" and t1["status"] == "PENDING", (st, t1))
tid = t1["id"]
st, t2 = call("POST", "/api/todos", ut, {"title": "Old task", "category": "Personal", "dueDate": "2020-01-01", "priority": "LOW"})
check("create overdue todo", st == 201 and t2["overdue"] is True, (st, t2))

st, lst = call("GET", "/api/todos", ut)
check("list todos (2)", st == 200 and len(lst) == 2, (st, lst))

st, edited = call("PUT", f"/api/todos/{tid}", ut, {"title": "Write final report", "description": "updated", "category": "Study", "dueDate": "2026-12-21", "priority": "MEDIUM", "status": "IN_PROGRESS"})
check("edit todo", st == 200 and edited["title"] == "Write final report" and edited["status"] == "IN_PROGRESS", (st, edited))

st, tog = call("POST", f"/api/todos/{tid}/toggle", ut)
check("toggle todo to completed", st == 200 and tog["done"] is True, (st, tog))

# filters
st, f = call("GET", "/api/todos?status=COMPLETED", ut)
check("filter status=COMPLETED (1)", st == 200 and len(f) == 1, (st, f))
st, f = call("GET", "/api/todos?category=Personal", ut)
check("filter category=Personal (1)", st == 200 and len(f) == 1, (st, f))
st, f = call("GET", "/api/todos?priority=LOW", ut)
check("filter priority=LOW (1)", st == 200 and len(f) == 1, (st, f))
st, f = call("GET", "/api/todos?search=report", ut)
check("search 'report' (1)", st == 200 and len(f) == 1, (st, f))
st, f = call("GET", "/api/todos?sort=priority", ut)
check("sort by priority returns list", st == 200 and len(f) == 2, (st, f))

# pagination
st, pg = call("GET", "/api/todos/paged?page=0&size=1", ut)
check("paged list page 0 size 1", st == 200 and len(pg["items"]) == 1 and pg["totalItems"] == 2 and pg["totalPages"] == 2, (st, pg))
st, pg = call("GET", "/api/todos/paged?page=1&size=1", ut)
check("paged list page 1 differs", st == 200 and len(pg["items"]) == 1 and pg["page"] == 1, (st, pg))

# stats
st, s = call("GET", "/api/todos/stats", ut)
check("stats total=2 completed=1 overdue=1 pct=50",
      st == 200 and s["total"] == 2 and s["completed"] == 1 and s["overdue"] == 1 and s["completionPercent"] == 50, (st, s))

# categories
st, cats = call("GET", "/api/todos/categories", ut)
check("categories contain Study+Personal", st == 200 and set(cats) == {"Study", "Personal"}, (st, cats))

# 9. Tags
st, tag = call("POST", "/api/tags", ut, {"name": "Exam", "color": "#e53935"})
check("create tag", st == 201 and tag["name"] == "Exam" and tag["color"] == "#e53935", (st, tag))
tag_id = tag["id"]
st, _ = call("POST", "/api/tags", ut, {"name": "exam", "color": "#000000"})
check("duplicate tag name rejected (409)", st == 409, st)
st, t3 = call("POST", "/api/todos", ut, {"title": "Tagged task", "category": "Study", "tagIds": [tag_id]})
check("create todo with tag", st == 201 and len(t3["tags"]) == 1 and t3["tags"][0]["name"] == "Exam", (st, t3))
st, f = call("GET", f"/api/todos?tagId={tag_id}", ut)
check("filter by tag (1)", st == 200 and len(f) == 1 and f[0]["title"] == "Tagged task", (st, f))
st, taglist = call("GET", "/api/tags", ut)
check("tag list shows taskCount=1", st == 200 and taglist[0]["taskCount"] == 1, (st, taglist))
st, _ = call("DELETE", f"/api/tags/{tag_id}", ut)
check("delete tag", st == 200, st)
st, f = call("GET", f"/api/todos?search=Tagged", ut)
check("task survives tag deletion without tag", st == 200 and len(f) == 1 and f[0]["tags"] == [], (st, f))

# 10. Recurring tasks (newstudent, clean account)
due_today = TODAY.isoformat()
st, rt1 = call("POST", "/api/todos", nt, {"title": "Daily standup notes", "dueDate": due_today, "recurrence": "DAILY"})
check("create daily recurring todo", st == 201 and rt1["recurrence"] == "DAILY", (st, rt1))
st, tog = call("POST", f"/api/todos/{rt1['id']}/toggle", nt)
check("complete recurring todo", st == 200 and tog["done"] is True, (st, tog))
st, lst = call("GET", "/api/todos", nt)
next_due = (TODAY + timedelta(days=1)).isoformat()
check("next occurrence created for tomorrow",
      st == 200 and len(lst) == 2 and any(t["dueDate"] == next_due and t["status"] == "PENDING" for t in lst), (st, lst))
check("today's occurrence is done, tomorrow's is not (per-day clicking)",
      any(t["dueDate"] == due_today and t["status"] == "COMPLETED" for t in lst)
      and not any(t["dueDate"] == next_due and t["status"] == "COMPLETED" for t in lst), lst)
# double-complete protection: reopen + complete again must NOT duplicate tomorrow
st, _ = call("POST", f"/api/todos/{rt1['id']}/toggle", nt)   # reopen
st, _ = call("POST", f"/api/todos/{rt1['id']}/toggle", nt)   # complete again
st, lst = call("GET", "/api/todos", nt)
tomorrows = [t for t in lst if t["dueDate"] == next_due]
check("reopen + complete again creates no duplicate tomorrow",
      st == 200 and len(lst) == 2 and len(tomorrows) == 1, (st, lst))
# completing tomorrow's occurrence creates exactly one day-after occurrence
tomorrow_id = tomorrows[0]["id"]
st, _ = call("POST", f"/api/todos/{tomorrow_id}/toggle", nt)
check("complete tomorrow's occurrence", st == 200, st)
st, lst = call("GET", "/api/todos", nt)
day_after = (TODAY + timedelta(days=2)).isoformat()
check("day-after occurrence created pending, earlier days stay done",
      st == 200 and len(lst) == 3
      and any(t["dueDate"] == day_after and t["status"] == "PENDING" for t in lst)
      and any(t["dueDate"] == due_today and t["status"] == "COMPLETED" for t in lst)
      and any(t["dueDate"] == next_due and t["status"] == "COMPLETED" for t in lst), (st, lst))
# rapid double toggle on the day-after occurrence: complete, reopen, complete -> still one next
day_after_id = next(t["id"] for t in lst if t["dueDate"] == day_after)
call("POST", f"/api/todos/{day_after_id}/toggle", nt)
call("POST", f"/api/todos/{day_after_id}/toggle", nt)
call("POST", f"/api/todos/{day_after_id}/toggle", nt)
st, lst = call("GET", "/api/todos", nt)
day3 = (TODAY + timedelta(days=3)).isoformat()
check("rapid toggles still create exactly one next occurrence",
      st == 200 and len(lst) == 4 and len([t for t in lst if t["dueDate"] == day3]) == 1, (st, lst))

# 11. Reminders + calendar (newstudent)
st, _ = call("POST", "/api/todos", nt, {"title": "Late thing", "dueDate": (TODAY - timedelta(days=2)).isoformat()})
st, _ = call("POST", "/api/todos", nt, {"title": "Today thing", "dueDate": due_today})
st, _ = call("POST", "/api/todos", nt, {"title": "Soon thing", "dueDate": (TODAY + timedelta(days=3)).isoformat()})
st, rem = call("GET", "/api/todos/reminders", nt)
check("reminders overdue=1", st == 200 and len(rem["overdue"]) == 1 and rem["overdue"][0]["title"] == "Late thing", (st, rem))
check("reminders dueToday=1", st == 200 and len(rem["dueToday"]) == 1 and rem["dueToday"][0]["title"] == "Today thing", (st, rem))
check("reminders upcoming has soon + tomorrow occurrence",
      st == 200 and len(rem["upcoming"]) == 2, (st, rem))
st, cal = call("GET", "/api/todos/calendar", nt)
check("calendar groups by date sorted",
      st == 200 and len(cal) >= 4 and cal[0]["date"] < cal[-1]["date"]
      and any(d["date"] == due_today for d in cal), (st, cal))

# 12. CSV export
st, ctype, csv_text = call_raw("GET", "/api/todos/export.csv", nt)
check("CSV export content type + header",
      st == 200 and ctype == "text/csv" and csv_text.startswith("ID,Title,Description"), (st, ctype, csv_text[:60]))
check("CSV export contains tasks", "Late thing" in csv_text and "Daily standup notes" in csv_text, csv_text[:200])

# 13. Per-user isolation
st, rahi = call("POST", "/api/auth/login", body={"username": "rahi", "password": "testrahi1"})
rt = rahi["token"]
st, rlist = call("GET", "/api/todos", rt)
check("other user sees only own todos", st == 200 and all(t["title"] != "Write final report" for t in rlist), (st, rlist))
st, _ = call("POST", f"/api/todos/{tid}/toggle", rt)
check("other user cannot toggle my todo (404)", st == 404, st)
st, _ = call("DELETE", f"/api/todos/{tid}", rt)
check("other user cannot delete my todo (404)", st == 404, st)
st, rtag = call("POST", "/api/tags", rt, {"name": "RahiOnly", "color": "#123456"})
st, _ = call("POST", "/api/todos", ut, {"title": "Steal tag", "tagIds": [rtag["id"]]})
check("cannot attach another user's tag (404)", st == 404, st)
st, rrem = call("GET", "/api/todos/reminders", rt)
check("rahi reminders: 1 overdue, 2 due today (seeded weekly + Namaz)",
      st == 200 and len(rrem["overdue"]) == 1 and len(rrem["dueToday"]) == 2, (st, rrem))
check("rahi reminders: today's pending steps are Asr/Maghrib/Isha",
      [s["stepTitle"] for s in rrem["todaySteps"]] == ["Asr", "Maghrib", "Isha"], rrem["todaySteps"])

# 14. Notes CRUD + global search
st, n1 = call("POST", "/api/notes", ut, {"title": "Shopping", "content": "milk, eggs"})
check("create note", st == 201, (st, n1))
nid = n1["id"]
st, nlist = call("GET", "/api/notes", ut)
check("list notes (1)", st == 200 and len(nlist) == 1, (st, nlist))
st, nedit = call("PUT", f"/api/notes/{nid}", ut, {"title": "Shopping list", "content": "milk, eggs, rice"})
check("edit note", st == 200 and nedit["title"] == "Shopping list", (st, nedit))
st, _ = call("DELETE", f"/api/notes/{nid}", rt)
check("other user cannot delete my note (404)", st == 404, st)

st, srch = call("GET", "/api/search?q=report", ut)
check("global search finds todo", st == 200 and len(srch["todos"]) == 1, (st, srch))
st, srch = call("GET", "/api/search?q=shopping", ut)
check("global search finds note", st == 200 and len(srch["notes"]) == 1, (st, srch))
st, srch = call("GET", "/api/search?q=final%20report", rt)
check("global search is per-user (other user's task invisible)",
      st == 200 and len(srch["todos"]) == 0, (st, srch))
st, srch = call("GET", "/api/search?q=lab%20report", rt)
check("global search finds own seeded task",
      st == 200 and any(t["title"] == "Finish lab report" for t in srch["todos"]), (st, srch))

# 15. Delete todo
st, _ = call("DELETE", f"/api/todos/{t2['id']}", ut)
check("delete todo", st == 200, st)

# 16. Profile edit
st, prof = call("PUT", "/api/auth/profile", ut, {"fullName": "Test User Renamed", "email": "testuser@example.com"})
check("profile update", st == 200 and prof["fullName"] == "Test User Renamed" and prof["email"] == "testuser@example.com", (st, prof))
st, _ = call("PUT", "/api/auth/profile", ut, {"fullName": "Test User Renamed", "email": "newstudent@example.com"})
check("profile duplicate email rejected (409)", st == 409, st)

# 17. Change password
st, _ = call("POST", "/api/auth/change-password", ut, {"currentPassword": "wrong", "newPassword": "newpass1"})
check("change password with wrong current rejected (400)", st == 400, st)
st, _ = call("POST", "/api/auth/change-password", ut, {"currentPassword": "test1234", "newPassword": "newpass1"})
check("change password ok", st == 200, st)
st, _ = call("POST", "/api/auth/login", body={"username": "testuser", "password": "test1234"})
check("old password no longer works (401)", st == 401, st)
st, usr2 = call("POST", "/api/auth/login", body={"username": "testuser", "password": "newpass1"})
check("new password works", st == 200 and usr2.get("token"), st)
ut = usr2["token"]

# 18. Admin disable/enable
st, dis = call("PUT", f"/api/admin/users/{test_id}/enabled", at, {"enabled": False})
check("admin disables user (DISABLED)", st == 200 and dis["status"] == "DISABLED", (st, dis))
st, err = call("POST", "/api/auth/login", body={"username": "testuser", "password": "newpass1"})
check("disabled user cannot login (403)", st == 403 and "disabled" in err.get("error", ""), (st, err))
st, _ = call("GET", "/api/todos", ut)
check("disabled user's old token blocked (403)", st == 403, st)
st, _ = call("PUT", f"/api/admin/users/{test_id}/enabled", at, {"enabled": True})
check("admin re-enables user", st == 200, st)
st, usr3 = call("POST", "/api/auth/login", body={"username": "testuser", "password": "newpass1"})
check("re-enabled user can login", st == 200 and usr3.get("token"), st)
ut = usr3["token"]

# 19. Activity log
st, act = call("GET", "/api/activity?limit=50", nt)
actions = [a["action"] for a in act] if act else []
check("own activity has REGISTERED + TASK_COMPLETED",
      st == 200 and "REGISTERED" in actions and "TASK_COMPLETED" in actions, (st, actions))
st, aact = call("GET", "/api/admin/activity?limit=50", at)
aactions = [a["action"] for a in aact] if aact else []
check("admin activity has USER_APPROVED + USER_REJECTED",
      st == 200 and "USER_APPROVED" in aactions and "USER_REJECTED" in aactions, (st, aactions))

# admin stats + list
st, as_ = call("GET", "/api/admin/stats", at)
check("admin stats has status counts + completion %",
      st == 200 and as_["totalUsers"] >= 5 and as_["pendingCount"] == 0
      and as_["activeCount"] >= 5 and "completionPercent" in as_, (st, as_))
st, ulist = call("GET", "/api/admin/users", at)
check("admin user list has status + counts",
      st == 200 and any(u["username"] == "testuser" and u["status"] == "ACTIVE" for u in ulist), (st, ulist))

# admin cannot delete self
st, me = call("GET", "/api/auth/me", at)
st, _ = call("DELETE", f"/api/admin/users/{me['id']}", at)
check("admin cannot delete self (400)", st == 400, st)

# 20. Admin deletes test user (cleanup for restart-persistence phase uses rahi data instead)
st, _ = call("DELETE", f"/api/admin/users/{test_id}", at)
check("admin deletes user", st == 200, st)
st, _ = call("POST", "/api/auth/login", body={"username": "testuser", "password": "newpass1"})
check("deleted user cannot login (401)", st == 401, st)

# 21. Username change (profile) - session must survive the rename
st, prof = call("PUT", "/api/auth/profile", nt,
                {"username": "newstudent2", "fullName": "New Student", "email": "newstudent@example.com"})
check("username change ok", st == 200 and prof["username"] == "newstudent2", (st, prof))
st, me = call("GET", "/api/auth/me", nt)
check("old token still works after rename (session kept)",
      st == 200 and me["username"] == "newstudent2", (st, me))
st, _ = call("POST", "/api/auth/login", body={"username": "newstudent", "password": "student123"})
check("old username no longer logs in (401)", st == 401, st)
st, nusr2 = call("POST", "/api/auth/login", body={"username": "newstudent2", "password": "student123"})
check("new username logs in", st == 200 and nusr2.get("token"), st)
nt = nusr2["token"]
st, err = call("PUT", "/api/auth/profile", nt,
               {"username": "rahi", "fullName": "New Student", "email": "newstudent@example.com"})
check("rename to taken username rejected (409)", st == 409 and "taken" in err.get("error", ""), (st, err))
st, act = call("GET", "/api/activity?limit=50", nt)
check("activity log has USERNAME_CHANGED",
      st == 200 and any(a["action"] == "USERNAME_CHANGED" for a in act), (st, act))

# 22. Guest data claim (browser guest data -> account on login)
st, _ = call("POST", "/api/guest/claim", body={"tags": [], "todos": [], "notes": []})
check("guest claim without login rejected (401)", st == 401, st)
guest_payload = {
    "tags": [{"name": "GuestTag", "color": "#7c3aed"}],
    "todos": [
        {"title": "Guest task one", "description": "made as guest", "category": "Study",
         "dueDate": (TODAY + timedelta(days=1)).isoformat(), "priority": "HIGH",
         "status": "PENDING", "recurrence": "NONE", "tagNames": ["GuestTag", "Urgent"]},
        {"title": "Guest done task", "category": "Personal", "priority": "LOW",
         "status": "COMPLETED", "recurrence": "WEEKLY", "dueDate": TODAY.isoformat(), "tagNames": []}
    ],
    "notes": [{"title": "Guest note", "content": "written before login"}]
}
st, claim = call("POST", "/api/guest/claim", nt, guest_payload)
check("guest claim imports 2 todos + 1 note + 2 tags",
      st == 200 and claim["importedTodos"] == 2 and claim["importedNotes"] == 1 and claim["importedTags"] == 2,
      (st, claim))
st, lst = call("GET", "/api/todos?search=Guest", nt)
check("claimed todos listed under the user",
      st == 200 and len(lst) == 2 and any(t["status"] == "COMPLETED" for t in lst), (st, lst))
guest_one = next((t for t in lst if t["title"] == "Guest task one"), {})
check("claimed todo kept fields + tags",
      guest_one.get("priority") == "HIGH" and guest_one.get("category") == "Study"
      and {tg["name"] for tg in guest_one.get("tags", [])} == {"GuestTag", "Urgent"}, guest_one)
st, nlist = call("GET", "/api/notes", nt)
check("claimed note listed", st == 200 and any(n["title"] == "Guest note" for n in nlist), (st, nlist))
# second claim with same tag name -> de-duplicated
st, claim2 = call("POST", "/api/guest/claim", nt,
                  {"tags": [{"name": "guesttag", "color": "#000000"}], "todos": [], "notes": []})
check("claim de-duplicates tags by name", st == 200 and claim2["importedTags"] == 0, (st, claim2))
# isolation: rahi cannot see the claimed data
st, srch = call("GET", "/api/search?q=Guest%20task", rt)
check("claimed data invisible to other users", st == 200 and len(srch["todos"]) == 0, (st, srch))
st, act = call("GET", "/api/activity?limit=50", nt)
check("activity log has GUEST_DATA_CLAIMED",
      st == 200 and any(a["action"] == "GUEST_DATA_CLAIMED" for a in act), (st, act))
# full flow: register -> pending blocked -> approve -> login -> claim
st, reg3 = call("POST", "/api/auth/register", body=reg_body("claimer", "claimer@example.com", password="claimer123"))
claimer_id = reg3["user"]["id"]
st, _ = call("POST", "/api/auth/login", body={"username": "claimer", "password": "claimer123"})
check("claimer pending cannot login (403)", st == 403, st)
st, _ = call("POST", f"/api/admin/users/{claimer_id}/approve", at)
st, cusr = call("POST", "/api/auth/login", body={"username": "claimer", "password": "claimer123"})
check("claimer approved + login", st == 200 and cusr.get("token"), st)
ct = cusr["token"]
st, claim3 = call("POST", "/api/guest/claim", ct,
                  {"tags": [], "todos": [{"title": "First guest task", "priority": "MEDIUM"}], "notes": []})
check("claim after approval works", st == 200 and claim3["importedTodos"] == 1, (st, claim3))
st, clist = call("GET", "/api/todos", ct)
check("claimer sees claimed task", st == 200 and len(clist) == 1, (st, clist))

# 23. Multiple admins: promote / demote / reset password
st, _ = call("PUT", f"/api/admin/users/{new_id}/role", nt, {"role": "ADMIN"})
check("non-admin cannot change roles (403)", st == 403, st)
st, prom = call("PUT", f"/api/admin/users/{new_id}/role", at, {"role": "ADMIN"})
check("admin promotes user to ADMIN", st == 200 and prom["role"] == "ADMIN", (st, prom))
st, _ = call("GET", "/api/admin/users", nt)
check("promoted user can use admin endpoints", st == 200, st)
st, err = call("PUT", f"/api/admin/users/{new_id}/role", nt, {"role": "USER"})
check("admin cannot demote self (400)", st == 400, (st, err))
st, dem = call("PUT", f"/api/admin/users/{new_id}/role", at, {"role": "USER"})
check("admin demotes back to USER", st == 200 and dem["role"] == "USER", (st, dem))
st, _ = call("GET", "/api/admin/users", nt)
check("demoted user blocked from admin endpoints (403)", st == 403, st)
# admin-created ADMIN account (multiple admins via create)
st, a2 = call("POST", "/api/admin/users", at,
              {"username": "admin2", "password": "admin2123", "fullName": "Second Admin", "role": "ADMIN"})
check("admin creates second ADMIN directly", st == 201 and a2["role"] == "ADMIN", (st, a2))
st, a2login = call("POST", "/api/auth/login", body={"username": "admin2", "password": "admin2123"})
check("second admin can login", st == 200 and a2login["user"]["role"] == "ADMIN", st)
# admins can NEVER set a password: the endpoint is gone
st, _ = call("POST", f"/api/admin/users/{new_id}/reset-password", at, {"newPassword": "resetpass1"})
check("admin set-password endpoint is gone (404)", st == 404, st)
st, nusr3 = call("POST", "/api/auth/login", body={"username": "newstudent2", "password": "student123"})
check("user password unchanged by admin (old password still works)",
      st == 200 and nusr3.get("token"), st)
nt = nusr3["token"]
st, aact = call("GET", "/api/admin/activity?limit=60", at)
aactions = [a["action"] for a in aact] if aact else []
check("admin activity has ROLE_CHANGED",
      st == 200 and "ROLE_CHANGED" in aactions, (st, aactions))

# 24. Forgot password: security question + 8-digit recovery code
# (newstudent2's current password is "student123")
st, err = call("POST", "/api/auth/forgot/start", body={"username": "nosuchuser"})
check("forgot/start unknown user (404 + contact admin)",
      st == 404 and "asrahi420@gmail.com" in err.get("error", ""), (st, err))
st, fs = call("POST", "/api/auth/forgot/start", body={"username": "newstudent2"})
check("forgot/start returns the security question",
      st == 200 and fs["securityQuestion"] == "What is your favourite colour?", (st, fs))
st, err = call("POST", "/api/auth/forgot/verify",
               body={"username": "newstudent2", "answer": "green"})
check("forgot wrong answer rejected (400 + contact admin)",
      st == 400 and "asrahi420@gmail.com" in err.get("error", ""), (st, err))
st, err = call("POST", "/api/auth/forgot/verify",
               body={"username": "newstudent2", "code": "00000000"})
check("forgot wrong code rejected (400)", st == 400, (st, err))
st, fv = call("POST", "/api/auth/forgot/verify",
              body={"username": "newstudent2", "answer": "  BLUE "})
check("forgot correct answer (case-insensitive) issues token",
      st == 200 and fv.get("resetToken") and fv["expiresInMinutes"] == 10, (st, fv))
reset_token = fv["resetToken"]
st, err = call("POST", "/api/auth/forgot/reset",
               body={"resetToken": reset_token, "newPassword": "forgotpass1", "confirmPassword": "different1"})
check("forgot reset mismatched passwords rejected (400)", st == 400, (st, err))
st, fr = call("POST", "/api/auth/forgot/reset",
              body={"resetToken": reset_token, "newPassword": "forgotpass1", "confirmPassword": "forgotpass1"})
check("forgot reset succeeds", st == 200, (st, fr))
st, _ = call("POST", "/api/auth/login", body={"username": "newstudent2", "password": "student123"})
check("old password fails after forgot reset (401)", st == 401, st)
st, _ = call("GET", "/api/todos", nt)
check("old session invalidated after forgot reset (401)", st == 401, st)
st, nusr4 = call("POST", "/api/auth/login", body={"username": "newstudent2", "password": "forgotpass1"})
check("new password works after forgot reset", st == 200 and nusr4.get("token"), st)
nt = nusr4["token"]
st, err = call("POST", "/api/auth/forgot/reset",
               body={"resetToken": reset_token, "newPassword": "anotherpass1", "confirmPassword": "anotherpass1"})
check("reset token is single-use (400 on reuse)", st == 400 and "already used" in err.get("error", ""), (st, err))
st, err = call("POST", "/api/auth/forgot/reset",
               body={"resetToken": "deadbeef" * 8, "newPassword": "anotherpass1", "confirmPassword": "anotherpass1"})
check("unknown reset token rejected (400)", st == 400, (st, err))

# code path (claimer uses the code returned at registration)
claimer_code = reg3["recoveryCode"]
st, fs = call("POST", "/api/auth/forgot/start", body={"username": "claimer"})
check("claimer forgot/start ok", st == 200, (st, fs))
st, fv = call("POST", "/api/auth/forgot/verify",
              body={"username": "claimer", "code": claimer_code})
check("forgot correct recovery code issues token", st == 200 and fv.get("resetToken"), (st, fv))
st, _ = call("POST", "/api/auth/forgot/reset",
             body={"resetToken": fv["resetToken"], "newPassword": "claimer999", "confirmPassword": "claimer999"})
check("claimer reset via code succeeds", st == 200, st)
st, cusr2 = call("POST", "/api/auth/login", body={"username": "claimer", "password": "claimer999"})
check("claimer logs in with reset password", st == 200 and cusr2.get("token"), st)
ct = cusr2["token"]

# attempt limit: 5 wrong tries lock the 6th (even a correct one)
st, reg4 = call("POST", "/api/auth/register", body=reg_body("lockme", "lockme@example.com"))
lock_id = reg4["user"]["id"]
st, _ = call("POST", f"/api/admin/users/{lock_id}/approve", at)
for i in range(5):
    st, _ = call("POST", "/api/auth/forgot/verify", body={"username": "lockme", "answer": "wrong"})
    check(f"lockme wrong try {i + 1} rejected (400)", st == 400, st)
st, err = call("POST", "/api/auth/forgot/verify", body={"username": "lockme", "answer": "blue"})
check("6th try locked out (429 + contact admin)",
      st == 429 and "asrahi420@gmail.com" in err.get("error", ""), (st, err))
# admin unlocks the tries (never touches the password)
st, _ = call("POST", f"/api/admin/users/{lock_id}/unlock-reset", nt)
check("non-admin cannot unlock reset tries (403)", st == 403, st)
st, _ = call("POST", f"/api/admin/users/{lock_id}/unlock-reset", at)
check("admin unlocks reset tries", st == 200, st)
st, fv = call("POST", "/api/auth/forgot/verify", body={"username": "lockme", "answer": "blue"})
check("correct answer works after admin unlock",
      st == 200 and fv.get("resetToken") and fv.get("proofType") == "ANSWER", (st, fv))
st, aact = call("GET", "/api/admin/activity?limit=80", at)
aactions = [a["action"] for a in aact] if aact else []
check("admin activity has RESET_UNLOCKED", st == 200 and "RESET_UNLOCKED" in aactions, (st, aactions))

# profile security: info, permanent code (no regenerate), change Q/A
st, _ = call("GET", "/api/auth/security")
check("security info without login rejected (401)", st == 401, st)
st, sinfo = call("GET", "/api/auth/security", nt)
check("security info shows question + has code",
      st == 200 and sinfo["securityQuestion"] == "What is your favourite colour?"
      and sinfo["hasRecoveryCode"] is True, (st, sinfo))
st, _ = call("POST", "/api/auth/security/regenerate-code", nt, {"currentPassword": "forgotpass1"})
check("regenerate-code endpoint is gone (404)", st == 404, st)
st, fv = call("POST", "/api/auth/forgot/verify",
              body={"username": "newstudent2", "code": newstudent_code})
check("original recovery code still works (code is permanent)",
      st == 200 and fv.get("resetToken") and fv.get("proofType") == "CODE", (st, fv))
st, _ = call("PUT", "/api/auth/security", nt,
             {"currentPassword": "wrongpass", "securityQuestion": "What is your hometown?",
              "securityAnswer": "Rajshahi"})
check("change Q/A with wrong password rejected (400)", st == 400, st)
st, _ = call("PUT", "/api/auth/security", nt,
             {"currentPassword": "forgotpass1", "securityQuestion": "What is your hometown?",
              "securityAnswer": "Rajshahi"})
check("change Q/A ok", st == 200, st)
st, fs = call("POST", "/api/auth/forgot/start", body={"username": "newstudent2"})
check("forgot/start shows the new question",
      st == 200 and fs["securityQuestion"] == "What is your hometown?", (st, fs))
st, err = call("POST", "/api/auth/forgot/verify",
               body={"username": "newstudent2", "answer": "blue"})
check("old answer no longer works (400)", st == 400, (st, err))
st, fv = call("POST", "/api/auth/forgot/verify",
              body={"username": "newstudent2", "answer": "rajshahi"})
check("new answer works", st == 200 and fv.get("resetToken"), (st, fv))
st, act = call("GET", "/api/activity?limit=80", nt)
aactions = [a["action"] for a in act] if act else []
check("activity has PASSWORD_RESET_SELF + SECURITY_UPDATED",
      st == 200 and "PASSWORD_RESET_SELF" in aactions and "SECURITY_UPDATED" in aactions,
      (st, aactions))

# seeded test accounts (SEED_* env vars from run-tests.sh)
st, fs = call("POST", "/api/auth/forgot/start", body={"username": "admin"})
check("admin forgot/start returns seeded question",
      st == 200 and fs["securityQuestion"] == "What is your favourite subject?", (st, fs))
st, fv = call("POST", "/api/auth/forgot/verify", body={"username": "admin", "code": "11112222"})
check("seeded admin code verifies", st == 200 and fv.get("resetToken"), (st, fv))
st, _ = call("POST", "/api/auth/forgot/reset",
             body={"resetToken": fv["resetToken"], "newPassword": "testadmin1", "confirmPassword": "testadmin1"})
check("admin reset via code succeeds (password set back)", st == 200, st)
st, admin2login = call("POST", "/api/auth/login", body={"username": "admin", "password": "testadmin1"})
check("admin still logs in after code reset", st == 200 and admin2login.get("token"), st)
at = admin2login["token"]
st, fv = call("POST", "/api/auth/forgot/verify", body={"username": "rahi", "answer": "testuniversity"})
check("seeded rahi answer verifies", st == 200 and fv.get("resetToken"), (st, fv))
st, fs = call("POST", "/api/auth/forgot/start", body={"username": "guest"})
check("seeded guest question present",
      st == 200 and fs["securityQuestion"] == "What is your favourite colour?", (st, fs))

# legacy account (admin-created, no security question) -> contact admin, then set it in profile
a2t = a2login["token"]
st, err = call("POST", "/api/auth/forgot/start", body={"username": "admin2"})
check("legacy account without question gets contact-admin message (400)",
      st == 400 and "asrahi420@gmail.com" in err.get("error", ""), (st, err))
st, _ = call("PUT", "/api/auth/security", a2t,
             {"currentPassword": "admin2123", "securityQuestion": "What is your favourite subject?",
              "securityAnswer": "Math"})
check("legacy account can set security Q/A in profile", st == 200, st)
st, fs = call("POST", "/api/auth/forgot/start", body={"username": "admin2"})
check("legacy account forgot/start works after setting Q/A", st == 200, (st, fs))

# 25. Steps (subtasks with times): Namaz-style daily task
st, namaz = call("POST", "/api/todos", rt, {
    "title": "NamazTest", "category": "Personal", "dueDate": TODAY.isoformat(),
    "priority": "HIGH", "recurrence": "DAILY",
    "steps": [{"title": "Fajr", "time": "05:00"}, {"title": "Dhuhr", "time": "13:00"},
              {"title": "Asr", "time": "16:30"}, {"title": "Maghrib", "time": "18:00"},
              {"title": "Isha", "time": "20:00"}]})
check("create task with 5 steps", st == 201 and namaz["stepsTotal"] == 5 and namaz["stepsDone"] == 0,
      (st, namaz))
check("steps carry times in time order",
      [s["title"] for s in namaz["steps"]] == ["Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"]
      and namaz["steps"][0]["time"] == "05:00", namaz["steps"])
namaz_id = namaz["id"]
step_ids = [s["id"] for s in namaz["steps"]]

st, after1 = call("POST", f"/api/todos/{namaz_id}/steps/{step_ids[0]}/toggle", rt)
check("check one step -> 1/5 IN_PROGRESS",
      st == 200 and after1["stepsDone"] == 1 and after1["status"] == "IN_PROGRESS", (st, after1))
st, after2 = call("POST", f"/api/todos/{namaz_id}/steps/{step_ids[1]}/toggle", rt)
check("check second step -> 2/5", st == 200 and after2["stepsDone"] == 2, (st, after2))

st, rem = call("GET", "/api/todos/reminders", rt)
ts = [s for s in rem.get("todaySteps", []) if s["taskTitle"] == "NamazTest"]
check("reminders list today's pending steps in time order",
      [s["stepTitle"] for s in ts] == ["Asr", "Maghrib", "Isha"]
      and ts[0]["time"] == "16:30", rem.get("todaySteps"))

for sid in step_ids[2:]:
    st, after = call("POST", f"/api/todos/{namaz_id}/steps/{sid}/toggle", rt)
check("all steps done completes the task",
      st == 200 and after["stepsDone"] == 5 and after["status"] == "COMPLETED" and after["done"],
      (st, after))
st, all_todos = call("GET", "/api/todos", rt)
tomorrow_namaz = [t for t in all_todos if t["title"] == "NamazTest" and t["dueDate"] == (TODAY + timedelta(days=1)).isoformat()]
check("next day created with steps reset",
      len(tomorrow_namaz) == 1 and tomorrow_namaz[0]["status"] == "PENDING"
      and tomorrow_namaz[0]["stepsTotal"] == 5 and tomorrow_namaz[0]["stepsDone"] == 0,
      tomorrow_namaz)

st, reopened = call("POST", f"/api/todos/{namaz_id}/steps/{step_ids[4]}/toggle", rt)
check("uncheck a step reopens progress (4/5)",
      st == 200 and reopened["stepsDone"] == 4 and reopened["status"] == "IN_PROGRESS", (st, reopened))
st, rechecked = call("POST", f"/api/todos/{namaz_id}/steps/{step_ids[4]}/toggle", rt)
check("recheck completes again", st == 200 and rechecked["status"] == "COMPLETED", (st, rechecked))
st, all_todos = call("GET", "/api/todos", rt)
tomorrow_namaz = [t for t in all_todos if t["title"] == "NamazTest" and t["dueDate"] == (TODAY + timedelta(days=1)).isoformat()]
check("recheck does not duplicate tomorrow", len(tomorrow_namaz) == 1, tomorrow_namaz)

st, with_extra = call("POST", f"/api/todos/{namaz_id}/steps", rt,
                      {"title": "Tahajjud", "time": "04:00"})
check("add step endpoint", st == 201 and with_extra["stepsTotal"] == 6, (st, with_extra))
tahajjud_id = [s["id"] for s in with_extra["steps"] if s["title"] == "Tahajjud"][0]
st, edited = call("PUT", f"/api/todos/{namaz_id}/steps/{tahajjud_id}", rt,
                  {"title": "Tahajjud (night)", "time": "03:30"})
check("edit step endpoint", st == 200 and edited["steps"][0]["title"] == "Tahajjud (night)"
      and edited["steps"][0]["time"] == "03:30", (st, edited))
st, removed = call("DELETE", f"/api/todos/{namaz_id}/steps/{tahajjud_id}", rt)
check("delete step endpoint", st == 200 and removed["stepsTotal"] == 5, (st, removed))

st, _ = call("POST", f"/api/todos/{namaz_id}/steps/{step_ids[0]}/toggle", ct)
check("another user cannot toggle the step (404)", st == 404, st)
st, _ = call("POST", f"/api/todos/{namaz_id}/steps/999999/toggle", rt)
check("unknown step id -> 404", st == 404, st)

# task-level toggle checks/unchecks every step
st, tdone = call("POST", f"/api/todos/{tomorrow_namaz[0]['id']}/toggle", rt)
check("task toggle checks all steps", st == 200 and tdone["stepsDone"] == 5 and tdone["done"],
      (st, tdone))
st, all_todos = call("GET", "/api/todos", rt)
day_after = [t for t in all_todos if t["title"] == "NamazTest" and t["dueDate"] == (TODAY + timedelta(days=2)).isoformat()]
check("completing tomorrow creates day-after with fresh steps",
      len(day_after) == 1 and day_after[0]["stepsDone"] == 0, day_after)

# guest claim preserves steps
st, claim2 = call("POST", "/api/guest/claim", ct, {
    "tags": [], "notes": [],
    "todos": [{"title": "GuestNamaz", "dueDate": TODAY.isoformat(), "recurrence": "DAILY",
               "status": "IN_PROGRESS", "tagNames": [],
               "steps": [{"title": "Fajr", "time": "05:00", "done": True},
                         {"title": "Isha", "time": "20:00", "done": False}]}]})
check("guest claim with steps accepted", st == 200 and claim2["importedTodos"] == 1, (st, claim2))
st, gtodos = call("GET", "/api/todos", ct)
gn = [t for t in gtodos if t["title"] == "GuestNamaz"]
check("claimed steps keep times and checked state",
      len(gn) == 1 and gn[0]["stepsTotal"] == 2 and gn[0]["stepsDone"] == 1
      and gn[0]["steps"][0]["time"] == "05:00" and gn[0]["status"] == "IN_PROGRESS", gn)

# 26. Notes encryption (zero-knowledge): server stores ciphertext only
def enc_body(username, email, password="encpass123", contact=None):
    b = reg_body(username, email, password=password)
    b["notesKeySalt"] = "c2FsdA=="
    b["wrappedDekPassword"] = "aXY=.Y3Q="
    if contact:
        b["trustedContactUsername"] = contact
    return b

def enc_note(ct="Y2lwaGVy", version=1):
    return {"title": None, "content": None, "encrypted": True,
            "encryptedTitle": ct, "titleIv": "aXYx",
            "encryptedContent": ct + "Q29udGVudA==", "contentIv": "aXYy",
            "keyVersion": version}

st, reg5 = call("POST", "/api/auth/register", body=enc_body("encuser", "enc@example.com", contact="rahi"))
check("register with notes keys + trusted contact (201)", st == 201, (st, reg5))
enc_id = reg5["user"]["id"]
enc_code = reg5["recoveryCode"]
check("register returns keySetupToken", bool(reg5.get("keySetupToken")), reg5)
st, _ = call("POST", "/api/auth/register-keys", body={
    "keySetupToken": reg5["keySetupToken"], "salt": "c2FsdA==",
    "wrappedDekPassword": "aXY=.Y3Q=", "wrappedDekRecovery": "aXY=.Y3Q="})
check("register-keys stores wrapped keys", st == 200, st)
st, _ = call("POST", "/api/auth/register-keys", body={
    "keySetupToken": reg5["keySetupToken"], "salt": "c2FsdA==",
    "wrappedDekPassword": "aXY=.Y3Q=", "wrappedDekRecovery": "aXY=.Y3Q="})
check("keySetupToken is single-use (400)", st == 400, st)
st, _ = call("POST", "/api/auth/register", body=enc_body("selfcontact", "sc@example.com", contact="selfcontact"))
check("register with self as trusted contact rejected (400)", st == 400, st)
st, _ = call("POST", f"/api/admin/users/{enc_id}/approve", at)
st, enc_login = call("POST", "/api/auth/login", body={"username": "encuser", "password": "encpass123"})
et = enc_login["token"]
st, keys = call("GET", "/api/auth/notes-keys", et)
check("notes-keys hasKeys after registration setup",
      st == 200 and keys["hasKeys"] is True and keys["notesLocked"] is False, (st, keys))
st, en1 = call("POST", "/api/notes", et, enc_note())
check("create encrypted note (201, no plaintext stored)",
      st == 201 and en1["encrypted"] is True and en1["title"] is None
      and en1["encryptedTitle"] == "Y2lwaGVy", (st, en1))
st, _ = call("POST", "/api/notes", et, {"title": "Plain", "content": "should fail"})
check("plaintext note rejected once keys exist (400)", st == 400, st)
st, _ = call("POST", "/api/notes", et, enc_note(version=99))
check("encrypted note with stale keyVersion rejected (400)", st == 400, st)
st, srch = call("GET", "/api/search?q=Y2lwaGVy", et)
check("server search cannot see inside encrypted notes",
      st == 200 and len(srch["notes"]) == 0, (st, srch))
st, sinfo = call("GET", "/api/auth/security", et)
check("security info shows trusted contact + notes encryption",
      st == 200 and sinfo["trustedContactUsername"] == "rahi"
      and sinfo["notesKeysReady"] is True and sinfo["notesRecoveryReady"] is True, (st, sinfo))

# answer-only reset: notes stay locked (preserved), manual delete works
st, fv = call("POST", "/api/auth/forgot/verify", body={"username": "encuser", "answer": "blue"})
check("encuser answer verify -> ANSWER proof", st == 200 and fv.get("proofType") == "ANSWER", (st, fv))
st, _ = call("POST", "/api/auth/forgot/reset",
             body={"resetToken": fv["resetToken"], "newPassword": "encpass999", "confirmPassword": "encpass999"})
check("encuser answer reset ok", st == 200, st)
st, enc_login = call("POST", "/api/auth/login", body={"username": "encuser", "password": "encpass999"})
et = enc_login["token"]
st, keys = call("GET", "/api/auth/notes-keys", et)
check("notes locked after answer-only reset", st == 200 and keys["notesLocked"] is True, (st, keys))
st, nlist = call("GET", "/api/notes", et)
check("locked notes preserved (not auto-deleted)", st == 200 and len(nlist) == 1, (st, nlist))
st, delres = call("DELETE", "/api/notes/locked", et)
check("manual delete of locked notes works", st == 200 and delres["deleted"] == 1, (st, delres))
st, nlist = call("GET", "/api/notes", et)
check("locked notes gone after manual delete", st == 200 and len(nlist) == 0, (st, nlist))

# code reset: notes preserved, rewrap unlocks, code never changes
st, en2 = call("POST", "/api/notes", et, enc_note("TmV3"))
check("new encrypted note after manual delete", st == 201, (st, en2))
st, fv = call("POST", "/api/auth/forgot/verify", body={"username": "encuser", "code": enc_code})
check("encuser code verify -> CODE proof", st == 200 and fv.get("proofType") == "CODE", (st, fv))
st, _ = call("POST", "/api/auth/forgot/reset",
             body={"resetToken": fv["resetToken"], "newPassword": "encpass777", "confirmPassword": "encpass777"})
check("encuser code reset ok", st == 200, st)
st, enc_login = call("POST", "/api/auth/login", body={"username": "encuser", "password": "encpass777"})
et = enc_login["token"]
st, keys = call("GET", "/api/auth/notes-keys", et)
check("notes locked until browser rewraps after code reset",
      st == 200 and keys["notesLocked"] is True, (st, keys))
st, keys = call("PUT", "/api/auth/notes-keys/rewrap-password", et, {"wrappedKey": "bmV3.aXY="})
check("rewrap with new password unlocks notes", st == 200 and keys["notesLocked"] is False, (st, keys))
st, nlist = call("GET", "/api/notes", et)
check("note preserved through code reset", st == 200 and len(nlist) == 1, (st, nlist))
# password change marks locked server-side; code still permanent
st, _ = call("POST", "/api/auth/change-password", et,
             {"currentPassword": "encpass777", "newPassword": "encpass555"})
check("encuser password change ok", st == 200, st)
st, keys = call("GET", "/api/auth/notes-keys", et)
check("password change marks notes locked until rewrap", st == 200 and keys["notesLocked"] is True, (st, keys))
st, keys = call("PUT", "/api/auth/notes-keys/rewrap-password", et, {"wrappedKey": "bmV3Mg==.aXY="})
check("rewrap after password change unlocks", st == 200 and keys["notesLocked"] is False, (st, keys))
st, fv = call("POST", "/api/auth/forgot/verify", body={"username": "encuser", "code": enc_code})
check("recovery code unchanged across password changes", st == 200 and fv.get("proofType") == "CODE", (st, fv))

# migration: plaintext note -> setup keys -> encrypted via PUT
st, reg6 = call("POST", "/api/auth/register", body=reg_body("miguser", "mig@example.com", password="migpass123"))
mig_id = reg6["user"]["id"]
st, _ = call("POST", f"/api/admin/users/{mig_id}/approve", at)
st, mig_login = call("POST", "/api/auth/login", body={"username": "miguser", "password": "migpass123"})
mt = mig_login["token"]
st, mn = call("POST", "/api/notes", mt, {"title": "Legacy note", "content": "old plaintext"})
check("legacy plaintext note before setup", st == 201 and mn["encrypted"] is False, (st, mn))
st, keys = call("POST", "/api/auth/notes-keys/setup", mt,
                {"salt": "c2FsdA==", "wrappedDekPassword": "aXY=.Y3Q=", "wrappedDekRecovery": "aXY=.Y3Q="})
check("notes-keys setup for legacy account", st == 200 and keys["hasKeys"] is True, (st, keys))
st, mn2 = call("PUT", f"/api/notes/{mn['id']}", mt, enc_note("TWlncmF0ZWQ="))
check("migration PUT encrypts legacy note",
      st == 200 and mn2["encrypted"] is True and mn2["title"] is None, (st, mn2))
st, _ = call("PUT", f"/api/notes/{mn['id']}", mt, {"title": "Back to plain", "content": "x"})
check("encrypted note cannot be downgraded (400)", st == 400, st)

# 27. Lost-both reset lifecycle (RESET_DELAY_HOURS=0 in run-tests.sh)
st, reg7 = call("POST", "/api/auth/register", body=enc_body("lostuser", "lost@example.com", password="lostpass123", contact="rahi"))
lost_id = reg7["user"]["id"]
lost_old_code = reg7["recoveryCode"]
st, _ = call("POST", "/api/auth/register-keys", body={
    "keySetupToken": reg7["keySetupToken"], "salt": "c2FsdA==",
    "wrappedDekPassword": "aXY=.Y3Q=", "wrappedDekRecovery": "aXY=.Y3Q="})
st, _ = call("POST", f"/api/admin/users/{lost_id}/approve", at)
st, lost_login = call("POST", "/api/auth/login", body={"username": "lostuser", "password": "lostpass123"})
lt = lost_login["token"]
st, _ = call("POST", "/api/notes", lt, enc_note("TG9zdA=="))
check("lostuser encrypted note created", st == 201, st)
st, lstat = call("POST", "/api/auth/reset-request", body={"username": "lostuser"})
check("lost-both request created (PENDING_APPROVALS)",
      st == 200 and lstat["status"] == "PENDING_APPROVALS" and lstat["encryptedNotes"] == 1, (st, lstat))
st, _ = call("POST", "/api/auth/login", body={"username": "lostuser", "password": "lostpass123"})
check("old password still works while approvals pending", st == 200, st)
st, queue = call("GET", "/api/admin/reset-requests", at)
lost_req = next((r for r in queue if r["username"] == "lostuser"), {})
check("admin queue shows the request", st == 200 and lost_req.get("status") == "PENDING_APPROVALS", (st, lost_req))
lrid = lost_req["id"]
st, inbox = call("GET", "/api/auth/reset-requests/contact-inbox", rt)
check("trusted contact inbox shows the request",
      st == 200 and any(r["id"] == lrid for r in inbox), (st, inbox))
st, _ = call("POST", f"/api/auth/reset-requests/{lrid}/contact-approve", ct, {"inPersonVerified": False})
check("wrong contact cannot approve (403)", st == 403, st)
st, _ = call("POST", f"/api/admin/reset-requests/{lrid}/approve", at, {"inPersonVerified": False})
check("admin approves lost-both request", st == 200, st)
st, lstat = call("GET", "/api/auth/reset-request/status?username=lostuser")
check("still pending until contact approves", st == 200 and lstat["status"] == "PENDING_APPROVALS"
      and lstat["adminApproved"] is True, (st, lstat))
st, _ = call("POST", f"/api/auth/reset-requests/{lrid}/contact-approve", rt, {"inPersonVerified": False})
check("trusted contact approves", st == 200, st)
st, lstat = call("GET", "/api/auth/reset-request/status?username=lostuser")
check("delay 0 in tests -> READY with deletion warning",
      st == 200 and lstat["status"] == "READY" and "deleted" in lstat["message"], (st, lstat))
st, err = call("POST", "/api/auth/login", body={"username": "lostuser", "password": "lostpass123"})
check("old password rejected once READY (403)", st == 403 and "ready to complete" in err.get("error", ""), (st, err))
st, _ = call("GET", "/api/todos", lt)
check("old session blocked once READY (403)", st == 403, st)
st, reveal = call("POST", f"/api/admin/reset-requests/{lrid}/reveal-code", at)
check("admin reveals completion code", st == 200 and len(reveal.get("completionCode", "")) == 8, (st, reveal))
st, _ = call("POST", "/api/auth/reset-request/complete", body={
    "username": "lostuser", "code": "00000000", "securityQuestion": "What is your hometown?",
    "securityAnswer": "Dhaka", "newPassword": "lostnew123", "confirmPassword": "lostnew123"})
check("wrong completion code rejected (400)", st == 400, st)
st, done = call("POST", "/api/auth/reset-request/complete", body={
    "username": "lostuser", "code": reveal["completionCode"], "securityQuestion": "What is your hometown?",
    "securityAnswer": "Dhaka", "newPassword": "lostnew123", "confirmPassword": "lostnew123"})
check("lost-both completion succeeds + deletes encrypted notes",
      st == 200 and done["deletedNotes"] == 1 and len(done.get("recoveryCode", "")) == 8
      and done["recoveryCode"] != lost_old_code and bool(done.get("keySetupToken")), (st, done))
st, _ = call("GET", "/api/todos", lt)
check("sessions invalidated at completion (401)", st == 401, st)
st, lost_login2 = call("POST", "/api/auth/login", body={"username": "lostuser", "password": "lostnew123"})
check("new password works after lost-both completion", st == 200 and lost_login2.get("token"), st)
lt = lost_login2["token"]
check("reset banner flag set after completion", lost_login2["user"].get("resetNoticeAt") is not None, lost_login2["user"])
st, nlist = call("GET", "/api/notes", lt)
check("old encrypted notes deleted by lost-both completion", st == 200 and len(nlist) == 0, (st, nlist))
st, _ = call("POST", "/api/auth/reset-notice/dismiss", lt)
st, me = call("GET", "/api/auth/me", lt)
check("reset banner dismiss works", st == 200 and me.get("resetNoticeAt") is None, (st, me))
st, fv = call("POST", "/api/auth/forgot/verify", body={"username": "lostuser", "code": done["recoveryCode"]})
check("fresh recovery code works after lost-both", st == 200 and fv.get("proofType") == "CODE", (st, fv))
st, act = call("GET", "/api/activity?limit=80", lt)
aactions = [a["action"] for a in act] if act else []
check("audit log has full lost-both trail",
      st == 200 and all(a in aactions for a in
      ["RESET_REQUESTED", "RESET_ADMIN_APPROVED", "RESET_CONTACT_APPROVED",
       "RESET_DELAY_STARTED", "RESET_CODE_REVEALED", "RESET_COMPLETED_LOST_BOTH"]), (st, aactions))

# cancel path: cancel by proof restores normal state
st, reg8 = call("POST", "/api/auth/register", body=enc_body("lostuser2", "lost2@example.com", password="lostpass123", contact="rahi"))
lost2_id = reg8["user"]["id"]
st, _ = call("POST", f"/api/admin/users/{lost2_id}/approve", at)
st, _ = call("POST", "/api/auth/reset-request", body={"username": "lostuser2"})
st, queue = call("GET", "/api/admin/reset-requests", at)
l2rid = next(r["id"] for r in queue if r["username"] == "lostuser2")
st, _ = call("POST", f"/api/admin/reset-requests/{l2rid}/approve", at, {"inPersonVerified": False})
st, _ = call("POST", f"/api/auth/reset-requests/{l2rid}/contact-approve", rt, {"inPersonVerified": False})
st, lstat = call("POST", "/api/auth/reset-request/cancel",
                 body={"username": "lostuser2", "answer": "blue"})
check("cancel by proof cancels the reset", st == 200 and lstat["status"] == "CANCELLED", (st, lstat))
st, _ = call("POST", "/api/auth/login", body={"username": "lostuser2", "password": "lostpass123"})
check("old password keeps working after cancel", st == 200, st)
st, _ = call("POST", "/api/auth/reset-request/complete", body={
    "username": "lostuser2", "code": "99998888", "securityQuestion": "What is your hometown?",
    "securityAnswer": "Dhaka", "newPassword": "lostnew123", "confirmPassword": "lostnew123"})
check("cancelled reset cannot be completed (400)", st == 400, st)

# admin self-approval blocked
st, _ = call("POST", "/api/auth/reset-request", body={"username": "admin"})
st, queue = call("GET", "/api/admin/reset-requests", at)
arid = next(r["id"] for r in queue if r["username"] == "admin")
st, err = call("POST", f"/api/admin/reset-requests/{arid}/approve", at, {"inPersonVerified": True})
check("admin cannot approve own reset (400)", st == 400 and "your own" in err.get("error", ""), (st, err))
st, _ = call("POST", f"/api/admin/reset-requests/{arid}/cancel", at)
check("admin cancels own stray request", st == 200, st)

# no trusted contact: in-person verification required
st, reg9 = call("POST", "/api/auth/register", body=enc_body("lostuser3", "lost3@example.com", password="lostpass123"))
lost3_id = reg9["user"]["id"]
st, _ = call("POST", f"/api/admin/users/{lost3_id}/approve", at)
st, _ = call("POST", "/api/auth/reset-request", body={"username": "lostuser3"})
st, queue = call("GET", "/api/admin/reset-requests", at)
l3rid = next(r["id"] for r in queue if r["username"] == "lostuser3")
st, err = call("POST", f"/api/admin/reset-requests/{l3rid}/approve", at, {"inPersonVerified": False})
check("no-contact approval without in-person rejected (400)",
      st == 400 and "in person" in err.get("error", ""), (st, err))
st, _ = call("POST", f"/api/admin/reset-requests/{l3rid}/approve", at, {"inPersonVerified": True})
check("no-contact approval with in-person works", st == 200, st)
st, lstat = call("GET", "/api/auth/reset-request/status?username=lostuser3")
check("in-person path reaches READY (delay 0)", st == 200 and lstat["status"] == "READY"
      and lstat["inPersonVerified"] is True, (st, lstat))
st, _ = call("POST", "/api/auth/reset-request/cancel",
             body={"username": "lostuser3", "code": reg9["recoveryCode"]})
check("cancel by code works", st == 200, st)

# ---- reminder scheduler (background thread) ----
from datetime import datetime, timedelta
past_reminder = (datetime.now() - timedelta(minutes=1)).isoformat(timespec="seconds")
st, rem_todo = call("POST", "/api/todos", rt, {
    "title": "REMINDER-TEST", "category": "Test", "reminderAt": past_reminder})
check("todo with past reminder created", st == 201
      and rem_todo.get("reminderAt") is not None
      and rem_todo.get("reminderNotified") is False, (st, rem_todo))
rem_id = rem_todo["id"]
fired = False
notified = False
for _ in range(23):  # poll up to ~46s: the scheduler scans every 30s
    time.sleep(2)
    st, act = call("GET", "/api/activity?limit=30", rt)
    if st == 200 and any(a["action"] == "REMINDER_FIRED"
                         and "REMINDER-TEST" in (a.get("details") or "") for a in act):
        fired = True
    st, todos_now = call("GET", "/api/todos", rt)
    mine = next((t for t in todos_now if t["id"] == rem_id), None)
    if mine and mine.get("reminderNotified") is True:
        notified = True
    if fired and notified:
        break
check("scheduler fired the reminder (REMINDER_FIRED in activity log)", fired)
check("todo shows reminderNotified=true after firing", notified)
st, _ = call("DELETE", f"/api/todos/{rem_id}", rt)
check("reminder test todo deleted", st == 200, st)

# Leave a marker todo on rahi for the restart-persistence check
st, marker = call("POST", "/api/todos", rt, {"title": "PERSISTENCE-MARKER", "category": "Test"})
check("persistence marker created", st == 201, (st, marker))

passed = sum(1 for _, ok, _ in results if ok)
print(f"\n=== {passed}/{len(results)} checks passed ===")
sys.exit(0 if passed == len(results) else 1)
