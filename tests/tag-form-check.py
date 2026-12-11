#!/usr/bin/env python3
"""Regression check: adding a tag inside the task form must never
wipe the already-typed task fields (title/description/due date).

Bug history: pressing Enter in the "New tag name" input submitted
the whole task form, which saved a half-written task and cleared
every field above. The fix intercepts Enter to add the tag instead.

Usage: python3 tests/tag-form-check.py   (starts the jar itself)
Needs CHROME_PATH or a Playwright Chromium build.
"""
import json, os, subprocess, sys, time, urllib.request
from playwright.sync_api import sync_playwright

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA = os.environ.get("JAVA_HOME", os.path.expanduser("~/tools/jdk-21.0.13.1+2")) + "/bin/java"
if not os.path.exists(JAVA):
    JAVA = "java"
CHROME = os.environ.get("CHROME_PATH")

PORT = 18096
BASE = f"http://localhost:{PORT}"
_env = dict(os.environ)
_env["SERVER_PORT"] = str(PORT)
# Fresh in-memory DB per run: the file DB would keep yesterday's
# EnterTag/ClickTag and tag creation would 409 on re-runs.
_env["SPRING_DATASOURCE_URL"] = "jdbc:h2:mem:tagformcheck;DB_CLOSE_DELAY=-1"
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
    req = urllib.request.Request(BASE + "/api/auth/login", method="POST",
        data=json.dumps({"username": u, "password": p}).encode(),
        headers={"Content-Type": "application/json"})
    return json.loads(urllib.request.urlopen(req, timeout=20).read())


def fill_form(page, title):
    page.fill("#todoTitle", title)
    page.fill("#todoDesc", "important description text")
    page.fill("#todoDue", "2026-12-25")
    page.fill("#todoCategory", "Study")


def fields_intact(page, title):
    return (page.input_value("#todoTitle") == title
            and page.input_value("#todoDesc") == "important description text"
            and page.input_value("#todoDue") == "2026-12-25"
            and page.input_value("#todoCategory") == "Study")


def exercise(page, mode, title):
    # Show every task on one page so the saved card is findable.
    page.select_option("#pageSize", "20")
    page.wait_for_timeout(600)
    fill_form(page, title)
    # 1) Type a tag name and press ENTER (the original bug trigger).
    page.fill("#newTagName", "EnterTag")
    page.press("#newTagName", "Enter")
    page.wait_for_timeout(1500)
    check(f"{mode}: fields intact after Enter in tag input", fields_intact(page, title),
          page.input_value("#todoTitle"))
    checked = page.evaluate(
        "[...document.querySelectorAll('.tag-check:checked')].map(c => c.closest('label').textContent.trim())")
    check(f"{mode}: Enter-created tag exists and is ticked",
          any("EnterTag" in t for t in checked), checked)
    # 2) Add another tag via the Add Tag button click.
    page.fill("#newTagName", "ClickTag")
    page.click("#createTagBtn")
    page.wait_for_timeout(1500)
    check(f"{mode}: fields intact after Add Tag click", fields_intact(page, title),
          page.input_value("#todoTitle"))
    checked = page.evaluate(
        "[...document.querySelectorAll('.tag-check:checked')].map(c => c.closest('label').textContent.trim())")
    check(f"{mode}: both tags ticked", any("EnterTag" in t for t in checked)
          and any("ClickTag" in t for t in checked), checked)
    # 3) Save and confirm the task carries both tags.
    page.click("#todoSubmit")
    page.wait_for_timeout(2000)
    card = page.evaluate(
        """(title) => {
          const el = [...document.querySelectorAll('#todoList .task')]
            .find(t => t.textContent.includes(title));
          return el ? el.textContent : '';
        }""", title)
    check(f"{mode}: saved task shows both tags",
          "EnterTag" in card and "ClickTag" in card, card[:200])


try:
    for _ in range(60):
        try:
            urllib.request.urlopen(BASE + "/", timeout=2)
            break
        except Exception:
            time.sleep(2)
    time.sleep(3)

    launch_kw = {"args": ["--no-sandbox", "--disable-dev-shm-usage"]}
    if CHROME:
        launch_kw["executable_path"] = CHROME

    with sync_playwright() as p:
        browser = p.chromium.launch(**launch_kw)

        # Guest mode
        page = browser.new_page(viewport={"width": 1280, "height": 1000})
        page.goto(BASE + "/", wait_until="load", timeout=60000)
        page.wait_for_timeout(3000)
        exercise(page, "guest", "Guest tag bug task")
        page.close()

        # Logged-in mode (rahi)
        auth = login("rahi", "testrahi1")
        ctx = browser.new_context(viewport={"width": 1280, "height": 1000})
        ctx.add_init_script(
            f"localStorage.setItem('todoToken', {json.dumps(auth['token'])});"
            f"localStorage.setItem('todoUser', {json.dumps(json.dumps(auth['user']))});"
            "localStorage.setItem('todoGuestSeeded', '1');")
        page = ctx.new_page()
        page.goto(BASE + "/", wait_until="load", timeout=60000)
        page.wait_for_timeout(3000)
        exercise(page, "logged-in", "Logged-in tag bug task")
        page.close()
        browser.close()
finally:
    proc.terminate()

print(f"\n=== tag-form check: {'ALL PASSED' if not failures else 'FAILED: ' + ', '.join(failures)} ===")
sys.exit(1 if failures else 0)
