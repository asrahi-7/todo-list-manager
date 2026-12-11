#!/usr/bin/env python3
"""Browser check for steps/times (Namaz-style tasks).

Guest mode: seeded Namaz shows 2/5 progress; checking the remaining
steps completes today and creates tomorrow with steps reset; the
Reminders tab lists today's pending steps in time order.
Logged-in mode: the Namaz template button fills the form; saving
creates the daily task; steps toggle independently.

Run: CHROME_PATH=/tmp/chrome-linux64/chrome python3 tests/steps-check.py
"""
import os
import subprocess
import sys
import time
import urllib.request

from playwright.sync_api import sync_playwright

PORT = 18098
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
    env["SPRING_DATASOURCE_URL"] = "jdbc:h2:mem:stepscheck;DB_CLOSE_DELAY=-1"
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


def namaz_card(page, title="Namaz"):
    cards = page.locator(".task", has_text=title)
    return cards.first


def main():
    proc = start_server()
    try:
        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=CHROME)
            page = browser.new_page()
            page.goto(BASE + "/")
            page.wait_for_selector("#todoList .task")

            # ---- guest: seeded Namaz with 2/5 progress ----
            page.select_option("#pageSize", "20")
            page.wait_for_selector(".task:has-text('Namaz') .steps-count")
            card = namaz_card(page)
            progress = card.locator(".steps-count").inner_text()
            check("guest seeded Namaz shows 2/5 steps", progress.startswith("2/5"), progress)
            step_titles = card.locator(".step-title").all_inner_texts()
            check("guest Namaz steps in time order",
                  step_titles == ["Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"], step_titles)
            times = card.locator(".step-time").all_inner_texts()
            check("guest steps show times", times == ["05:00", "13:00", "16:30", "18:00", "20:00"], times)

            # reminders: today's pending steps
            page.click("button[data-tab='reminders']")
            page.wait_for_selector("#remTodaySteps .today-step")
            rem_titles = page.locator("#remTodaySteps .step-title").all_inner_texts()
            check("reminders list today's pending steps",
                  rem_titles == ["Asr", "Maghrib", "Isha"], rem_titles)

            # check Asr from reminders
            page.locator("#remTodaySteps .today-step").first.locator("input").check()
            page.wait_for_function(
                "document.querySelectorAll('#remTodaySteps .today-step').length === 2")
            rem_titles = page.locator("#remTodaySteps .step-title").all_inner_texts()
            check("checking a step in reminders removes it from pending",
                  rem_titles == ["Maghrib", "Isha"], rem_titles)

            # back to tasks: finish the remaining steps of TODAY's card only
            page.click("button[data-tab='todos']")
            page.wait_for_selector(".task:has-text('Namaz') .steps-count")
            card = namaz_card(page)
            progress = card.locator(".steps-count").inner_text()
            check("progress now 3/5 after reminders check", progress.startswith("3/5"), progress)
            for _ in range(6):
                today_card = page.locator("#todoList .task", has_text="Namaz").filter(
                    has=page.locator(".due.today"))
                if today_card.count() == 0:
                    break
                unchecked = today_card.first.locator(".step-check:not(:checked)")
                if unchecked.count() == 0:
                    break
                unchecked.first.check()
                page.wait_for_timeout(500)
            page.wait_for_selector("#todoList .task.done:has-text('Namaz')")
            namaz_cards = page.locator("#todoList .task", has_text="Namaz")
            check("guest: today done + tomorrow created (2 Namaz cards)",
                  namaz_cards.count() == 2, namaz_cards.count())
            tomorrow = page.locator("#todoList .task:not(.done)", has_text="Namaz").first
            t_progress = tomorrow.locator(".steps-count").inner_text()
            check("guest: tomorrow's steps reset to 0/5", t_progress.startswith("0/5"), t_progress)

            # ---- logged in: Namaz template (fresh context: no guest claim) ----
            page.close()
            page = browser.new_page()
            page.goto(BASE + "/")
            page.wait_for_selector("#todoList .task")
            page.click("#openLoginBtn")
            page.fill("#loginUsername", "rahi")
            page.fill("#loginPassword", "testrahi1")
            page.click("#loginForm button[type=submit]")
            page.wait_for_selector("#appView:not(.hidden)")
            page.wait_for_selector(".task:has-text('Namaz') .steps-count")
            card = namaz_card(page)
            progress = card.locator(".steps-count").inner_text()
            check("logged-in seeded Namaz shows 2/5", progress.startswith("2/5"), progress)

            # template fills a fresh form
            page.click("#namazTemplateBtn")
            check("template sets title", page.input_value("#todoTitle") == "Namaz")
            check("template sets daily repeat", page.input_value("#todoRecurrence") == "DAILY")
            rows = page.locator("#stepsEditor .step-row")
            check("template adds 5 step rows", rows.count() == 5, rows.count())
            first_title = rows.nth(0).locator(".step-title-input").input_value()
            first_time = rows.nth(0).locator(".step-time-input").input_value()
            check("template first step Fajr 05:00", first_title == "Fajr" and first_time == "05:00",
                  (first_title, first_time))
            # Enter inside a step row must NOT submit the form
            rows.nth(4).locator(".step-title-input").press("Enter")
            page.wait_for_timeout(300)
            check("Enter in step row adds a row, form intact",
                  page.locator("#stepsEditor .step-row").count() == 6
                  and page.input_value("#todoTitle") == "Namaz")
            page.locator("#stepsEditor .step-row").nth(5).locator(".step-remove").click()

            # save as a second task and toggle one step
            page.fill("#todoTitle", "Namaz Copy")
            page.click("#todoSubmit")
            page.wait_for_selector(".task:has-text('Namaz Copy') .steps-count")
            copy_card = namaz_card(page, "Namaz Copy")
            copy_card.locator(".step-check").first.check()
            page.wait_for_function(
                "document.querySelector(\".task\") && [...document.querySelectorAll('.task')]"
                ".some(c => c.textContent.includes('Namaz Copy') && c.textContent.includes('1/5'))")
            check("logged-in: checking one step shows 1/5", True)

            browser.close()
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=10)
        except Exception:
            proc.kill()

    passed = sum(1 for _, ok in results if ok)
    print(f"\n=== {passed}/{len(results)} checks passed ===")
    sys.exit(0 if passed == len(results) else 1)


if __name__ == "__main__":
    main()
