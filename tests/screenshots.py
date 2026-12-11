#!/usr/bin/env python3
"""Take UI screenshots of the running app (guest-first UI).

Usage: python3 tests/screenshots.py   (starts the jar itself)
Shots: 01-guest-dashboard, 02-dashboard, 03-calendar, 04-login-modal,
05-register (with security question), 06-profile, 07-admin-panel,
08-reminders, 09-notes (encrypted), 10-register-code (one-time
recovery code), 11-forgot-password (step 2: question + code/answer),
12-profile-security (permanent code + trusted contact),
16-reset-queue (admin supervised-reset queue),
17-contact-approval (trusted-contact inbox),
18-delay-banner (24h delay banner with Cancel),
19-locked-notes (locked placeholders + unlock),
20-reset-banner (post-reset notice, second server with delay 0),
21-lost-both (supervised reset request view).

Requires: pip install playwright + a Chromium build
(`playwright install chromium`). If your Chromium lives elsewhere,
set CHROME_PATH=/path/to/chrome.
"""
import json, os, subprocess, sys, time, urllib.request
from playwright.sync_api import sync_playwright

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA = os.environ.get("JAVA_HOME", os.path.expanduser("~/tools/jdk-21.0.13.1+2")) + "/bin/java"
if not os.path.exists(JAVA):
    JAVA = "java"
CHROME = os.environ.get("CHROME_PATH")  # optional override

SEED_ENV = {
    "SEED_ADMIN_PASSWORD": "testadmin1", "SEED_ADMIN_ANSWER": "testsubject", "SEED_ADMIN_CODE": "11112222",
    "SEED_RAHI_PASSWORD": "testrahi1", "SEED_RAHI_ANSWER": "testuniversity", "SEED_RAHI_CODE": "33334444",
    "SEED_GUEST_PASSWORD": "testguest1", "SEED_GUEST_ANSWER": "testcolour", "SEED_GUEST_CODE": "55556666",
}
_env = dict(os.environ)
_env["SPRING_DATASOURCE_URL"] = "jdbc:h2:mem:shots;DB_CLOSE_DELAY=-1"
_env.update(SEED_ENV)
proc = subprocess.Popen([JAVA, "-jar", "target/todo-web-1.0.0.jar"], cwd=ROOT, env=_env,
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def login(u, p):
    req = urllib.request.Request("http://localhost:8080/api/auth/login", method="POST",
        data=json.dumps({"username": u, "password": p}).encode(),
        headers={"Content-Type": "application/json"})
    return json.loads(urllib.request.urlopen(req, timeout=20).read())


def api(method, path, token=None, body=None, base="http://localhost:8080"):
    req = urllib.request.Request(base + path, method=method)
    data = json.dumps(body).encode() if body is not None else None
    if data:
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
            return e.code, None


def ui_login(page, u, p):
    page.goto("http://localhost:8080/", wait_until="load", timeout=60000)
    page.wait_for_timeout(1500)
    page.click("#openLoginBtn")
    page.fill("#loginUsername", u)
    page.fill("#loginPassword", p)
    page.click("#loginForm button[type=submit]")
    page.wait_for_selector("#logoutBtn:not(.hidden)")
    page.wait_for_timeout(1500)


def wait_styled(page, selector):
    """Slow machines sometimes screenshot before CSS applies - wait for it."""
    for _ in range(10):
        bg = page.evaluate(
            f"getComputedStyle(document.querySelector('{selector}')).backgroundColor")
        if bg not in ("rgba(0, 0, 0, 0)", "transparent"):
            return
        page.wait_for_timeout(1500)


def authed_page(browser, auth):
    ctx = browser.new_context(viewport={"width": 1280, "height": 1000})
    ctx.add_init_script(
        f"localStorage.setItem('todoToken', {json.dumps(auth['token'])});"
        f"localStorage.setItem('todoUser', {json.dumps(json.dumps(auth['user']))});"
        "localStorage.setItem('todoGuestSeeded', '1');")
    return ctx.new_page()


def goto_app(page):
    for _ in range(8):
        page.goto("http://localhost:8080/", wait_until="load", timeout=60000)
        page.wait_for_timeout(3500)
        if page.locator("#todoList .task").count() > 0:
            return


try:
    for _ in range(60):
        try:
            urllib.request.urlopen("http://localhost:8080/", timeout=2)
            break
        except Exception:
            time.sleep(2)
    time.sleep(3)  # let the demo-data seeder finish

    launch_kw = {"args": ["--no-sandbox", "--disable-dev-shm-usage"]}
    if CHROME:
        launch_kw["executable_path"] = CHROME

    with sync_playwright() as p:
        browser = p.chromium.launch(**launch_kw)

        # 01 guest dashboard (no login - interface opens directly)
        page = browser.new_page(viewport={"width": 1280, "height": 1000})
        goto_app(page)
        wait_styled(page, ".topbar")
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/01-guest-dashboard.png")

        # 03 calendar grid (guest, sample task is due today)
        page.evaluate("document.querySelector(\"button[data-tab='calendar']\").click()")
        page.wait_for_timeout(2000)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/03-calendar.png")

        # 04 login modal + 05 register (opened from the header buttons)
        page.click("#openLoginBtn")
        page.wait_for_timeout(1200)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/04-login-modal.png")

        # 11 forgot password step 2 (question shown, code OR answer)
        page.click("#forgotLink")
        page.wait_for_timeout(600)
        page.fill("#forgotUsername", "rahi")
        page.click("#forgotStartForm button[type=submit]")
        page.wait_for_timeout(1500)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/11-forgot-password.png")
        page.click("#forgotBackToLogin2")
        page.wait_for_timeout(600)

        # 21 lost-both supervised reset view
        page.click("#forgotLink")
        page.wait_for_timeout(600)
        page.click("#lostBothLink")
        page.wait_for_timeout(1000)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/21-lost-both.png")
        page.click("#lostBackToLogin")
        page.wait_for_timeout(600)

        # 05 register with the security-question fields visible
        page.click("#showRegisterBtn")
        page.wait_for_timeout(1000)
        page.evaluate("document.getElementById('regQuestionSelect').scrollIntoView({block: 'center'})")
        page.wait_for_timeout(800)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/05-register.png")

        # 10 registration success: the one-time 8-digit recovery code
        page.fill("#regUsername", "shotuser")
        page.fill("#regFullName", "Shot User")
        page.fill("#regEmail", "shotuser@example.com")
        page.fill("#regPassword", "shotpass1")
        page.fill("#regPassword2", "shotpass1")
        page.fill("#regAnswer", "blue")
        page.fill("#regTrustedContact", "rahi")
        page.click("#registerForm button[type=submit]")
        page.wait_for_timeout(2500)
        shotuser_code = page.locator("#registerCodeValue").inner_text().strip()
        page.evaluate("document.getElementById('registerCodeValue').textContent = '00000000'")
        page.wait_for_timeout(300)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/10-register-code.png")
        page.close()

        # Prepare a supervised reset: approve shotuser, request, admin approves.
        at = login("admin", "testadmin1")["token"]
        _, pending = api("GET", "/api/admin/pending", at)
        shot_id = next(p["id"] for p in pending if p["username"] == "shotuser")
        api("POST", f"/api/admin/users/{shot_id}/approve", at)
        api("POST", "/api/auth/reset-request", body={"username": "shotuser"})
        _, queue = api("GET", "/api/admin/reset-requests", at)
        shot_rid = next(r["id"] for r in queue if r["username"] == "shotuser")
        api("POST", f"/api/admin/reset-requests/{shot_rid}/approve", at,
            {"inPersonVerified": False})

        # 02 dashboard + 06 profile + 08 reminders + 09 notes (demo user)
        page = authed_page(browser, login("rahi", "testrahi1"))
        goto_app(page)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/02-dashboard.png")
        page.evaluate("document.querySelector(\"button[data-tab='profile']\").click()")
        page.wait_for_timeout(1500)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/06-profile.png")
        # 12 profile security section (permanent code + trusted contact)
        page.evaluate("document.getElementById('securityCard').scrollIntoView()")
        page.wait_for_timeout(1500)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/12-profile-security.png")
        # 17 trusted-contact approval inbox (shotuser's reset waits for rahi)
        page.evaluate("document.getElementById('contactInboxCard').scrollIntoView()")
        page.wait_for_timeout(1500)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/17-contact-approval.png")
        page.evaluate("document.querySelector(\"button[data-tab='reminders']\").click()")
        page.wait_for_timeout(2000)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/08-reminders.png")
        # 09 notes: set up encryption (test code), seeded notes migrate
        page.evaluate("document.querySelector(\"button[data-tab='notes']\").click()")
        page.wait_for_timeout(1500)
        if page.locator("#cryptoSetupBtn").count():
            page.fill("#cryptoSetupPassword", "testrahi1")
            page.fill("#cryptoSetupCode", "33334444")
            page.click("#cryptoSetupBtn")
            page.wait_for_selector("#notesCryptoBanner .crypto-ok")
            page.wait_for_timeout(1500)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/09-notes.png")
        # 13 steps: Namaz task with 2/5 progress (scroll it into view)
        page.evaluate("document.querySelector(\"button[data-tab='todos']\").click()")
        page.wait_for_timeout(1500)
        page.evaluate("""[...document.querySelectorAll('#todoList .task')]
            .find(t => t.textContent.includes('Namaz'))?.scrollIntoView({block: 'center'})""")
        page.wait_for_timeout(1200)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/13-steps-namaz.png")
        # 14 steps editor: Namaz template filled in the form
        page.click("#namazTemplateBtn")
        page.wait_for_timeout(800)
        page.evaluate("document.getElementById('todoForm').scrollIntoView()")
        page.wait_for_timeout(800)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/14-steps-editor.png")
        # 15 reminders: today's steps card
        page.evaluate("document.querySelector(\"button[data-tab='reminders']\").click()")
        page.wait_for_timeout(1500)
        page.evaluate("document.querySelector('.rem-steps').scrollIntoView()")
        page.wait_for_timeout(800)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/15-reminders-steps.png")
        page.close()

        # 18 delay banner: contact approves -> 24h delay, old password works
        rt = login("rahi", "testrahi1")["token"]
        api("POST", f"/api/auth/reset-requests/{shot_rid}/contact-approve", rt,
            {"inPersonVerified": False})
        page = authed_page(browser, login("shotuser", "shotpass1"))
        goto_app(page)
        page.wait_for_selector("#resetDelayBanner:not(.hidden)")
        page.wait_for_timeout(1000)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/18-delay-banner.png")
        page.close()
        # Cancel the reset by proof so shotuser can continue normally.
        api("POST", "/api/auth/reset-request/cancel",
            body={"username": "shotuser", "answer": "blue"})

        # 19 locked notes: set up encryption, add a note, answer-reset via API
        page = browser.new_page(viewport={"width": 1280, "height": 1000})
        page.on("dialog", lambda d: d.accept())
        ui_login(page, "shotuser", "shotpass1")
        page.evaluate("document.querySelector(\"button[data-tab='notes']\").click()")
        page.wait_for_timeout(1500)
        if page.locator("#cryptoSetupBtn").count():
            page.fill("#cryptoSetupPassword", "shotpass1")
            page.fill("#cryptoSetupCode", shotuser_code)
            page.click("#cryptoSetupBtn")
            page.wait_for_selector("#notesCryptoBanner .crypto-ok")
        page.fill("#noteTitle", "Demo secret note")
        page.fill("#noteContent", "Only this browser can read this.")
        page.click("#noteSubmit")
        page.wait_for_selector(".note:has-text('Demo secret note')")
        page.click("#logoutBtn")
        page.wait_for_timeout(800)
        _, fv = api("POST", "/api/auth/forgot/verify",
                    body={"username": "shotuser", "answer": "blue"})
        api("POST", "/api/auth/forgot/reset",
            body={"resetToken": fv["resetToken"], "newPassword": "shotpass2",
                  "confirmPassword": "shotpass2"})
        ui_login(page, "shotuser", "shotpass2")
        page.evaluate("document.querySelector(\"button[data-tab='notes']\").click()")
        page.wait_for_selector(".note.locked-note")
        page.wait_for_timeout(1000)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/19-locked-notes.png")
        page.close()

        # One more pending request so the admin queue shot has a live row.
        _, pending = api("GET", "/api/admin/pending", at)
        guest_row = next((p for p in pending if p["username"] == "guest"), None)
        if guest_row:
            api("POST", f"/api/admin/users/{guest_row['id']}/approve", at)
            api("POST", "/api/auth/reset-request", body={"username": "guest"})

        # 07 admin panel: pending approvals + role controls
        page = authed_page(browser, login("admin", "testadmin1"))
        for _ in range(8):
            page.goto("http://localhost:8080/", wait_until="load", timeout=60000)
            page.wait_for_timeout(3500)
            page.evaluate("document.getElementById('adminTab').click()")
            page.wait_for_timeout(3000)
            if page.locator(".pending-item").count() >= 1 and page.locator(".role-select").count() >= 1:
                break
        # Scroll to the user table so the role controls are visible.
        page.evaluate("document.getElementById('userTableBody').scrollIntoView()")
        page.wait_for_timeout(1200)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/07-admin-panel.png")
        # 16 admin password-reset queue
        page.evaluate("document.querySelector('.reset-queue-card').scrollIntoView()")
        page.wait_for_timeout(1200)
        page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/16-reset-queue.png")
        page.close()

        # 20 reset notice banner: second server with delay 0, complete a reset
        env2 = dict(os.environ)
        env2["SERVER_PORT"] = "8081"
        env2["SPRING_DATASOURCE_URL"] = "jdbc:h2:mem:shotbanner;DB_CLOSE_DELAY=-1"
        env2["RESET_DELAY_HOURS"] = "0"
        env2.update(SEED_ENV)
        proc2 = subprocess.Popen([JAVA, "-jar", "target/todo-web-1.0.0.jar"], cwd=ROOT,
                                 env=env2, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            base2 = "http://localhost:8081"
            for _ in range(60):
                try:
                    urllib.request.urlopen(base2 + "/", timeout=2)
                    break
                except Exception:
                    time.sleep(2)
            time.sleep(3)
            st, adm2 = api("POST", "/api/auth/login", body={"username": "admin", "password": "testadmin1"}, base=base2)
            assert st == 200, ("admin login server2", st, adm2)
            at2 = adm2["token"]
            st, reg2 = api("POST", "/api/auth/register", body={
                "username": "banneruser", "fullName": "Banner User", "email": "banner@example.com",
                "password": "bannerpass1", "confirmPassword": "bannerpass1",
                "securityQuestion": "What is your favourite colour?", "securityAnswer": "Blue",
                "trustedContactUsername": "rahi"}, base=base2)
            assert st in (200, 201), ("register server2", st, reg2)
            st, r = api("POST", f"/api/admin/users/{reg2['user']['id']}/approve", at2, base=base2)
            assert st == 200, ("approve server2", st, r)
            st, r = api("POST", "/api/auth/reset-request", body={"username": "banneruser"}, base=base2)
            assert st in (200, 201), ("reset-request server2", st, r)
            _, q2 = api("GET", "/api/admin/reset-requests", at2, base=base2)
            rid2 = next(r["id"] for r in q2 if r["username"] == "banneruser")
            st, r = api("POST", f"/api/admin/reset-requests/{rid2}/approve", at2,
                {"inPersonVerified": False}, base=base2)
            assert st == 200, ("admin approve server2", st, r)
            _, rahi2 = api("POST", "/api/auth/login", body={"username": "rahi", "password": "testrahi1"}, base=base2)
            st, r = api("POST", f"/api/auth/reset-requests/{rid2}/contact-approve", rahi2["token"],
                {"inPersonVerified": False}, base=base2)
            assert st == 200, ("contact approve server2", st, r)
            st, rev2 = api("POST", f"/api/admin/reset-requests/{rid2}/reveal-code", at2, base=base2)
            assert st == 200, ("reveal server2", st, rev2)
            st, r = api("POST", "/api/auth/reset-request/complete", body={
                "username": "banneruser", "code": rev2["completionCode"],
                "securityQuestion": "What is your hometown?", "securityAnswer": "Dhaka",
                "newPassword": "bannerpass2", "confirmPassword": "bannerpass2"}, base=base2)
            assert st == 200, ("complete server2", st, r)
            page = browser.new_page(viewport={"width": 1280, "height": 1000})
            page.goto(base2 + "/", wait_until="load", timeout=60000)
            page.wait_for_timeout(1500)
            page.click("#openLoginBtn")
            page.fill("#loginUsername", "banneruser")
            page.fill("#loginPassword", "bannerpass2")
            page.click("#loginForm button[type=submit]")
            page.wait_for_selector("#resetNoticeBanner:not(.hidden)")
            page.wait_for_timeout(1000)
            page.screenshot(timeout=90000, path=f"{ROOT}/screenshots/20-reset-banner.png")
            page.close()
        finally:
            proc2.terminate()
        browser.close()
    print("screenshots done")
finally:
    proc.terminate()
