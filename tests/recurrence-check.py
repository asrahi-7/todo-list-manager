#!/usr/bin/env python3
"""Per-day recurring-task clicking check (guest + logged-in).

Rules verified in the real UI:
- Completing today's occurrence of a daily task marks ONLY today
  done and creates exactly one pending occurrence for tomorrow.
- Rapid double-clicking the checkbox cannot duplicate tomorrow
  (checkbox is disabled while the request is in flight).
- Completing tomorrow's occurrence (from the Calendar view) creates
  exactly one pending day-after occurrence; earlier days stay done.

Usage: python3 tests/recurrence-check.py   (starts the jar itself)
Needs CHROME_PATH or a Playwright Chromium build.
"""
import json, os, subprocess, sys, time, urllib.request
from datetime import date, timedelta
from playwright.sync_api import sync_playwright

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA = os.environ.get("JAVA_HOME", os.path.expanduser("~/tools/jdk-21.0.13.1+2")) + "/bin/java"
if not os.path.exists(JAVA):
    JAVA = "java"
CHROME = os.environ.get("CHROME_PATH")
TODAY = date.today().isoformat()
TOMORROW = (date.today() + timedelta(days=1)).isoformat()
DAY_AFTER = (date.today() + timedelta(days=2)).isoformat()

_env = dict(os.environ)
_env["SPRING_DATASOURCE_URL"] = "jdbc:h2:mem:recurcheck;DB_CLOSE_DELAY=-1"
_env.update({
    "SEED_ADMIN_PASSWORD": "testadmin1", "SEED_ADMIN_ANSWER": "testsubject", "SEED_ADMIN_CODE": "11112222",
    "SEED_RAHI_PASSWORD": "testrahi1", "SEED_RAHI_ANSWER": "testuniversity", "SEED_RAHI_CODE": "33334444",
    "SEED_GUEST_PASSWORD": "testguest1", "SEED_GUEST_ANSWER": "testcolour", "SEED_GUEST_CODE": "55556666",
})
proc = subprocess.Popen([JAVA, "-jar", "target/todo-web-1.0.0.jar"], cwd=ROOT, env=_env,
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
failures = []


def check(name, cond, detail=""):
    print(("PASS " if cond else "FAIL ") + name + ((" | " + str(detail)) if detail and not cond else ""))
    if not cond:
        failures.append(name)


def login(u, p):
    req = urllib.request.Request("http://localhost:8080/api/auth/login", method="POST",
        data=json.dumps({"username": u, "password": p}).encode(),
        headers={"Content-Type": "application/json"})
    return json.loads(urllib.request.urlopen(req, timeout=20).read())


def task_states(page, title):
    """Return {dueDate: done} for all occurrences of the titled task."""
    return page.evaluate(
        """(title) => {
          const out = {};
          for (const el of document.querySelectorAll('#todoList .task')) {
            if (!el.textContent.includes(title)) continue;
            const m = el.textContent.match(/Due: (\\d{4}-\\d{2}-\\d{2})/);
            if (m) out[m[1]] = el.classList.contains('done');
          }
          return out;
        }""", title)


def click_checkbox(page, title, due):
    page.evaluate(
        """([title, due]) => {
          for (const el of document.querySelectorAll('#todoList .task, #calDayTasks .task')) {
            if (el.textContent.includes(title) && el.textContent.includes('Due: ' + due)) {
              el.querySelector('input[type=checkbox]').click();
              return;
            }
          }
        }""", [title, due])


def exercise(page, mode):
    # Show 20 tasks per page so every occurrence is on screen
    # (the default page size of 5 would hide later occurrences).
    page.select_option("#pageSize", "20")
    page.wait_for_timeout(1200)
    title = f"Daily {mode} task"
    page.fill("#todoTitle", title)
    page.fill("#todoDue", TODAY)
    page.select_option("#todoRecurrence", "DAILY")
    page.click("#todoSubmit")
    page.wait_for_timeout(2000)
    states = task_states(page, title)
    check(f"{mode}: daily task created pending today",
          states.get(TODAY) is False and len(states) == 1, states)

    # Rapid double-click on today's checkbox.
    page.evaluate(
        """(title) => {
          for (const el of document.querySelectorAll('#todoList .task')) {
            if (el.textContent.includes(title)) {
              const cb = el.querySelector('input[type=checkbox]');
              cb.click(); cb.click(); cb.click();
              return;
            }
          }
        }""", title)
    page.wait_for_timeout(2500)
    states = task_states(page, title)
    check(f"{mode}: triple-click completes today only, one tomorrow pending",
          states.get(TODAY) is True and states.get(TOMORROW) is False
          and len(states) == 2, states)

    # Complete tomorrow's occurrence from the Calendar view.
    page.evaluate("document.querySelector(\"button[data-tab='calendar']\").click()")
    page.wait_for_timeout(1500)
    page.evaluate(
        """(due) => {
          const cell = [...document.querySelectorAll('.cal-cell')]
            .find(c => c.dataset.date === due);
          if (cell) cell.click();
        }""", TOMORROW)
    page.wait_for_timeout(1200)
    click_checkbox(page, title, TOMORROW)
    page.wait_for_timeout(2500)
    page.evaluate("document.querySelector(\"button[data-tab='todos']\").click()")
    page.wait_for_timeout(1500)
    states = task_states(page, title)
    check(f"{mode}: calendar completion creates one day-after, earlier days stay done",
          states.get(TODAY) is True and states.get(TOMORROW) is True
          and states.get(DAY_AFTER) is False and len(states) == 3, states)


try:
    for _ in range(60):
        try:
            urllib.request.urlopen("http://localhost:8080/", timeout=2)
            break
        except Exception:
            time.sleep(2)
    time.sleep(3)

    launch_kw = {"args": ["--no-sandbox", "--disable-dev-shm-usage"]}
    if CHROME:
        launch_kw["executable_path"] = CHROME

    with sync_playwright() as p:
        browser = p.chromium.launch(**launch_kw)

        page = browser.new_page(viewport={"width": 1280, "height": 1000})
        page.goto("http://localhost:8080/", wait_until="load", timeout=60000)
        page.wait_for_timeout(3000)
        exercise(page, "guest")
        page.close()

        auth = login("rahi", "testrahi1")
        ctx = browser.new_context(viewport={"width": 1280, "height": 1000})
        ctx.add_init_script(
            f"localStorage.setItem('todoToken', {json.dumps(auth['token'])});"
            f"localStorage.setItem('todoUser', {json.dumps(json.dumps(auth['user']))});"
            "localStorage.setItem('todoGuestSeeded', '1');")
        page = ctx.new_page()
        page.goto("http://localhost:8080/", wait_until="load", timeout=60000)
        page.wait_for_timeout(3000)
        exercise(page, "logged-in")
        page.close()
        browser.close()
finally:
    proc.terminate()

print(f"\n=== recurrence check: {'ALL PASSED' if not failures else 'FAILED: ' + ', '.join(failures)} ===")
sys.exit(1 if failures else 0)
