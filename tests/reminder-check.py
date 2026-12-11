#!/usr/bin/env python3
"""Browser check for task reminders (background scheduler thread).

Logged in as rahi: the task form has a Reminder datetime input;
creating a task with a reminder one minute in the past makes the
card show a Reminder badge, and within ~40 seconds the scheduler
fires it - the card switches to "Reminder fired" and the Activity
tab gains a REMINDER_FIRED entry. This server runs with async
activity logging ENABLED, so the async write path is exercised too.

Run: CHROME_PATH=/tmp/chrome-linux64/chrome python3 tests/reminder-check.py
"""
import os
import subprocess
import sys
import time
import urllib.request
from datetime import datetime, timedelta

from playwright.sync_api import sync_playwright

PORT = 18099
BASE = f"http://localhost:{PORT}"
CHROME = os.environ.get("CHROME_PATH") or None
PROJECT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

results = []


def check(name, ok, extra=""):
    results.append((name, ok))
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else f"  {extra}"))


def start_server():
    env = dict(os.environ)
    env["JAVA_HOME"] = os.path.expanduser("~/tools/jdk-21.0.13.1+2")
    env["SERVER_PORT"] = str(PORT)
    env["SPRING_DATASOURCE_URL"] = "jdbc:h2:mem:remindercheck;DB_CLOSE_DELAY=-1"
    env.update({
        "SEED_ADMIN_PASSWORD": "testadmin1", "SEED_ADMIN_ANSWER": "testsubject", "SEED_ADMIN_CODE": "11112222",
        "SEED_RAHI_PASSWORD": "testrahi1", "SEED_RAHI_ANSWER": "testuniversity", "SEED_RAHI_CODE": "33334444",
        "SEED_GUEST_PASSWORD": "testguest1", "SEED_GUEST_ANSWER": "testcolour", "SEED_GUEST_CODE": "55556666",
    })
    jar = os.path.join(PROJECT, "target", "todo-web-1.0.0.jar")
    java = os.path.join(env["JAVA_HOME"], "bin", "java")
    proc = subprocess.Popen([java, "-jar", jar], cwd=PROJECT, env=env,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(90):
        try:
            urllib.request.urlopen(BASE + "/", timeout=2)
            return proc
        except Exception:
            time.sleep(1)
    proc.kill()
    raise RuntimeError("server did not start")


def login(page, username, password):
    page.click("#openLoginBtn")
    page.wait_for_selector("#authModal:not(.hidden)", timeout=10000)
    page.fill("#loginUsername", username)
    page.fill("#loginPassword", password)
    page.click("#loginForm button[type=submit]")
    page.wait_for_selector("#logoutBtn:not(.hidden)", timeout=20000)


def main():
    proc = start_server()
    try:
        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=CHROME)
            page = browser.new_page()
            page.goto(BASE + "/")
            page.wait_for_selector("#todoList .task")

            login(page, "rahi", "testrahi1")
            page.wait_for_selector("#todoList .task")

            # The form carries a Reminder datetime input.
            reminder_input = page.locator("#todoReminder")
            check("task form has a Reminder datetime input",
                  reminder_input.count() == 1
                  and reminder_input.get_attribute("type") == "datetime-local")

            # Create a task whose reminder is one minute in the past.
            page.select_option("#pageSize", "20")
            past = (datetime.now() - timedelta(minutes=1)).strftime("%Y-%m-%dT%H:%M")
            page.fill("#todoTitle", "Reminder browser task")
            page.fill("#todoReminder", past)
            page.click("#todoSubmit")
            page.wait_for_selector(".task:has-text('Reminder browser task') .badge.reminder",
                                   timeout=15000)
            card = page.locator(".task", has_text="Reminder browser task").first
            badge = card.locator(".badge.reminder").inner_text()
            check("card shows the reminder badge", "Reminder" in badge, badge)

            # The scheduler scans every 30s: the badge must flip to fired.
            fired = False
            for _ in range(24):
                page.click("#refreshTodosBtn") if page.locator("#refreshTodosBtn").count() else None
                page.evaluate("loadTodos()")
                page.wait_for_timeout(2000)
                card = page.locator(".task", has_text="Reminder browser task").first
                if card.locator(".badge.reminder.fired").count():
                    fired = True
                    break
            check("scheduler fired the reminder (card shows 'Reminder fired')", fired)

            # Activity tab shows the REMINDER_FIRED audit entry
            # (written asynchronously - poll briefly).
            page.click("[data-tab='activity']")
            page.wait_for_selector("#activityList .activity-item", timeout=15000)
            activity_text = ""
            for _ in range(10):
                page.evaluate("loadActivity()")
                page.wait_for_timeout(1500)
                activity_text = page.locator("#activityList").inner_text()
                if "REMINDER_FIRED" in activity_text:
                    break
            check("activity log contains REMINDER_FIRED",
                  "REMINDER_FIRED" in activity_text
                  and "Reminder browser task" in activity_text,
                  activity_text[:200])

            browser.close()
    finally:
        proc.kill()

    passed = sum(1 for _, ok in results if ok)
    print(f"\n=== {passed}/{len(results)} checks passed ===")
    sys.exit(0 if passed == len(results) else 1)


if __name__ == "__main__":
    main()
