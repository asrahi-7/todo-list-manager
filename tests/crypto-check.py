#!/usr/bin/env python3
"""Browser end-to-end check for the security redesign.

Server A (RESET_DELAY_HOURS=0): register in the UI -> notes are
encrypted in the browser (API payload has no plaintext) ->
relogin decrypts -> page reload locks until password unlock ->
answer-only reset locks notes -> recovery code unlocks ->
manual delete of locked notes -> code reset preserves notes ->
lost-both reset deletes old notes and issues a fresh code.

Server B (RESET_DELAY_HOURS=24): during the delay the old
password still logs in, the banner shows, and Cancel stops the
reset. Also checks the admin panel has a reset queue and no
"set password" button.

Run: CHROME_PATH=/tmp/chrome-linux64/chrome python3 tests/crypto-check.py
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

from playwright.sync_api import sync_playwright

CHROME = os.environ.get("CHROME_PATH") or None
PROJECT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

results = []


def check(name, ok, extra=""):
    results.append((name, ok))
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else f"  {extra}"))


def start_server(port, delay_hours, dbname):
    env = dict(os.environ)
    env["JAVA_HOME"] = os.path.expanduser("~/tools/jdk-21.0.13.1+2")
    env["SERVER_PORT"] = str(port)
    env["SPRING_DATASOURCE_URL"] = f"jdbc:h2:mem:{dbname};DB_CLOSE_DELAY=-1"
    env["RESET_DELAY_HOURS"] = str(delay_hours)
    env.update({
        "SEED_ADMIN_PASSWORD": "testadmin1", "SEED_ADMIN_ANSWER": "testsubject", "SEED_ADMIN_CODE": "11112222",
        "SEED_RAHI_PASSWORD": "testrahi1", "SEED_RAHI_ANSWER": "testuniversity", "SEED_RAHI_CODE": "33334444",
        "SEED_GUEST_PASSWORD": "testguest1", "SEED_GUEST_ANSWER": "testcolour", "SEED_GUEST_CODE": "55556666",
    })
    jar = os.path.join(PROJECT, "target", "todo-web-1.0.0.jar")
    java = os.path.join(env["JAVA_HOME"], "bin", "java")
    proc = subprocess.Popen([java, "-jar", jar], cwd=PROJECT, env=env,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    base = f"http://localhost:{port}"
    for _ in range(90):
        try:
            urllib.request.urlopen(base + "/", timeout=2)
            return proc, base
        except Exception:
            time.sleep(1)
    proc.kill()
    raise RuntimeError("server did not start")


def api(base, method, path, token=None, body=None):
    req = urllib.request.Request(base + path, method=method)
    data = json.dumps(body).encode() if body is not None else None
    if data:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, data=data, timeout=20) as r:
            raw = r.read().decode()
            return r.status, (json.loads(raw) if raw else None), raw
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw), raw
        except Exception:
            return e.code, None, raw


def login_ui(page, base, username, password):
    page.goto(base + "/")
    page.wait_for_selector("#openLoginBtn")
    page.click("#openLoginBtn")
    page.fill("#loginUsername", username)
    page.fill("#loginPassword", password)
    page.click("#loginForm button[type=submit]")
    page.wait_for_selector("#logoutBtn:not(.hidden)")
    page.wait_for_timeout(800)


def logout_ui(page):
    page.click("#logoutBtn")
    page.wait_for_selector("#openLoginBtn:not(.hidden)")
    page.wait_for_timeout(400)


def server_a(browser):
    proc, base = start_server(18099, 0, "cryptocheck")
    try:
        page = browser.new_page()
        page.on("dialog", lambda d: d.accept())
        page.goto(base + "/")
        page.wait_for_selector("#todoList .task")

        # ---- register in the UI (keys generated in the browser) ----
        page.click("#openRegisterBtn")
        page.fill("#regUsername", "cryptouser")
        page.fill("#regFullName", "Crypto User")
        page.fill("#regEmail", "crypto@example.com")
        page.fill("#regPassword", "cryptopass1")
        page.fill("#regPassword2", "cryptopass1")
        page.fill("#regAnswer", "Blue")
        page.fill("#regTrustedContact", "rahi")
        page.click("#registerForm button[type=submit]")
        page.wait_for_selector("#registerSuccess:not(.hidden)")
        code = page.locator("#registerCodeValue").inner_text().strip()
        check("registration shows 8-digit recovery code", len(code) == 8 and code.isdigit(), code)
        warn = page.locator("#registerSuccess .code-warn").inner_text()
        check("registration warns code can never be reset", "never be reset" in warn, warn)
        page.click("#registerSuccessDoneBtn")

        _, admin, _ = api(base, "POST", "/api/auth/login", body={"username": "admin", "password": "testadmin1"})
        at = admin["token"]
        _, pending, _ = api(base, "GET", "/api/admin/pending", at)
        uid = next(p["id"] for p in pending if p["username"] == "cryptouser")
        api(base, "POST", f"/api/admin/users/{uid}/approve", at)

        # ---- login: encryption on, create a note ----
        login_ui(page, base, "cryptouser", "cryptopass1")
        page.click("button[data-tab='notes']")
        page.wait_for_selector("#notesCryptoBanner .crypto-ok")
        check("notes encryption is on after registration login", True)
        page.fill("#noteTitle", "TopSecretTitle")
        page.fill("#noteContent", "hidden body text 42")
        page.click("#noteSubmit")
        page.wait_for_selector(".note:has-text('TopSecretTitle')")
        check("note readable right after creating it", True)

        token = page.evaluate("localStorage.getItem('todoToken')")
        st, notes, raw = api(base, "GET", "/api/notes", token)
        # (The seeded guest note is claimed + encrypted too.)
        check("API stores ciphertext only (no plaintext anywhere)",
              st == 200 and len(notes) >= 1
              and all(n["encrypted"] is True and n["title"] is None for n in notes)
              and "TopSecretTitle" not in raw and "hidden body" not in raw
              and "Guest notes work too" not in raw, raw[:300])

        # ---- logout/login decrypts again ----
        logout_ui(page)
        login_ui(page, base, "cryptouser", "cryptopass1")
        page.click("button[data-tab='notes']")
        page.wait_for_selector(".note:has-text('TopSecretTitle')")
        check("note decrypts after relogin", True)

        # ---- page reload: locked until password unlock ----
        page.reload()
        page.wait_for_selector("#logoutBtn:not(.hidden)")
        page.click("button[data-tab='notes']")
        page.wait_for_selector(".note.locked-note")
        check("after reload notes are locked placeholders", True)
        page.fill("#cryptoUnlockPassword", "cryptopass1")
        page.click("#cryptoUnlockPwBtn")
        page.wait_for_selector(".note:has-text('TopSecretTitle')")
        check("password unlock after reload works", True)

        # ---- answer-only reset: locked, then code unlocks ----
        logout_ui(page)
        page.click("#openLoginBtn")
        page.click("#forgotLink")
        page.fill("#forgotUsername", "cryptouser")
        page.click("#forgotStartForm button[type=submit]")
        page.wait_for_selector("#forgotVerifyForm:not(.hidden)")
        page.fill("#forgotAnswer", "Blue")
        page.click("#forgotVerifyForm button[type=submit]")
        page.wait_for_selector("#forgotResetForm:not(.hidden)")
        page.fill("#forgotNewPassword", "cryptopass2")
        page.fill("#forgotNewPassword2", "cryptopass2")
        page.click("#forgotResetForm button[type=submit]")
        page.wait_for_selector("#loginForm:not(.hidden)")
        login_ui(page, base, "cryptouser", "cryptopass2")
        page.click("button[data-tab='notes']")
        page.wait_for_selector(".note.locked-note")
        check("answer-only reset leaves notes locked", True)
        page.fill("#cryptoUnlockCode", code)
        page.fill("#cryptoUnlockCodePw", "cryptopass2")
        page.click("#cryptoUnlockCodeBtn")
        page.wait_for_selector(".note:has-text('TopSecretTitle')")
        check("recovery code unlocks notes after answer reset", True)

        # ---- manual delete of locked notes ----
        page.fill("#noteTitle", "DeleteMeNote")
        page.fill("#noteContent", "bye")
        page.click("#noteSubmit")
        page.wait_for_selector(".note:has-text('DeleteMeNote')")
        logout_ui(page)
        page.click("#openLoginBtn")
        page.click("#forgotLink")
        page.fill("#forgotUsername", "cryptouser")
        page.click("#forgotStartForm button[type=submit]")
        page.wait_for_selector("#forgotVerifyForm:not(.hidden)")
        page.fill("#forgotAnswer", "Blue")
        page.click("#forgotVerifyForm button[type=submit]")
        page.wait_for_selector("#forgotResetForm:not(.hidden)")
        page.fill("#forgotNewPassword", "cryptopass3")
        page.fill("#forgotNewPassword2", "cryptopass3")
        page.click("#forgotResetForm button[type=submit]")
        page.wait_for_selector("#loginForm:not(.hidden)")
        login_ui(page, base, "cryptouser", "cryptopass3")
        page.click("button[data-tab='notes']")
        page.wait_for_selector(".note.locked-note")
        page.click("#cryptoDeleteLockedBtn")
        page.wait_for_selector("#noteEmpty:not(.hidden)")
        check("manual delete removes locked notes", True)
        # The key itself still exists: unlock with the code to write new notes.
        page.fill("#cryptoUnlockCode", code)
        page.fill("#cryptoUnlockCodePw", "cryptopass3")
        page.click("#cryptoUnlockCodeBtn")
        page.wait_for_selector("#notesCryptoBanner .crypto-ok")

        # ---- code reset preserves notes ----
        page.fill("#noteTitle", "SurvivorNote")
        page.fill("#noteContent", "still here")
        page.click("#noteSubmit")
        page.wait_for_selector(".note:has-text('SurvivorNote')")
        logout_ui(page)
        page.click("#openLoginBtn")
        page.click("#forgotLink")
        page.fill("#forgotUsername", "cryptouser")
        page.click("#forgotStartForm button[type=submit]")
        page.wait_for_selector("#forgotVerifyForm:not(.hidden)")
        page.fill("#forgotCode", code)
        page.click("#forgotVerifyForm button[type=submit]")
        page.wait_for_selector("#forgotResetForm:not(.hidden)")
        page.fill("#forgotNewPassword", "cryptopass4")
        page.fill("#forgotNewPassword2", "cryptopass4")
        page.click("#forgotResetForm button[type=submit]")
        page.wait_for_selector("#loginForm:not(.hidden)")
        login_ui(page, base, "cryptouser", "cryptopass4")
        page.click("button[data-tab='notes']")
        page.wait_for_selector(".note:has-text('SurvivorNote')")
        check("code reset preserves notes (auto-unlock)", True)

        # ---- lost-both: old notes deleted, fresh code ----
        logout_ui(page)
        page.click("#openLoginBtn")
        page.click("#forgotLink")
        page.click("#lostBothLink")
        page.fill("#lostUsername", "cryptouser")
        page.click("#lostStartForm button[type=submit]")
        page.wait_for_selector("#lostStatusBox:not(.hidden)")
        check("lost-both request created from UI", True)
        _, queue, _ = api(base, "GET", "/api/admin/reset-requests", at)
        rid = next(r["id"] for r in queue if r["username"] == "cryptouser")
        api(base, "POST", f"/api/admin/reset-requests/{rid}/approve", at, {"inPersonVerified": False})
        _, rahi, _ = api(base, "POST", "/api/auth/login", body={"username": "rahi", "password": "testrahi1"})
        api(base, "POST", f"/api/auth/reset-requests/{rid}/contact-approve", rahi["token"],
            {"inPersonVerified": False})
        page.click("#lostRefreshBtn")
        page.wait_for_selector("#lostCompleteForm:not(.hidden)")
        status_text = page.locator("#lostStatusMsg").inner_text()
        check("READY status warns notes will be deleted", "deleted" in status_text, status_text)
        _, reveal, _ = api(base, "POST", f"/api/admin/reset-requests/{rid}/reveal-code", at)
        page.fill("#lostCode", reveal["completionCode"])
        page.fill("#lostAnswer", "Green")
        page.fill("#lostNewPassword", "cryptopass5")
        page.fill("#lostNewPassword2", "cryptopass5")
        page.click("#lostCompleteForm button[type=submit]")
        page.wait_for_selector("#lostSuccessView:not(.hidden)")
        new_code = page.locator("#lostCodeValue").inner_text().strip()
        check("lost-both completion issues a fresh code",
              len(new_code) == 8 and new_code != code, new_code)
        page.click("#lostSuccessDoneBtn")
        login_ui(page, base, "cryptouser", "cryptopass5")
        page.wait_for_selector("#resetNoticeBanner:not(.hidden)")
        check("reset banner shows after lost-both completion", True)
        page.click("#dismissNoticeBtn")
        page.wait_for_selector("#resetNoticeBanner.hidden", state="attached")
        page.click("button[data-tab='notes']")
        page.wait_for_selector("#noteEmpty:not(.hidden)")
        check("old encrypted notes deleted by lost-both completion", True)
        page.fill("#noteTitle", "FreshNote")
        page.fill("#noteContent", "new start")
        page.click("#noteSubmit")
        page.wait_for_selector(".note:has-text('FreshNote')")
        check("new notes work with the fresh key", True)
        token = page.evaluate("localStorage.getItem('todoToken')")
        st, notes, raw = api(base, "GET", "/api/notes", token)
        check("fresh note stored as ciphertext",
              st == 200 and len(notes) == 1 and notes[0]["encrypted"] is True
              and "FreshNote" not in raw, raw[:200])
        page.close()
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=10)
        except Exception:
            proc.kill()


def server_b(browser):
    proc, base = start_server(18100, 24, "delaycheck")
    try:
        _, admin, _ = api(base, "POST", "/api/auth/login", body={"username": "admin", "password": "testadmin1"})
        at = admin["token"]
        _, rahi, _ = api(base, "POST", "/api/auth/login", body={"username": "rahi", "password": "testrahi1"})
        rt = rahi["token"]
        _, reg, _ = api(base, "POST", "/api/auth/register", body={
            "username": "delayuser", "fullName": "Delay User", "email": "delay@example.com",
            "password": "delaypass1", "confirmPassword": "delaypass1",
            "securityQuestion": "What is your favourite colour?", "securityAnswer": "Blue",
            "trustedContactUsername": "rahi"})
        api(base, "POST", f"/api/admin/users/{reg['user']['id']}/approve", at)
        api(base, "POST", "/api/auth/reset-request", body={"username": "delayuser"})
        _, queue, _ = api(base, "GET", "/api/admin/reset-requests", at)
        rid = next(r["id"] for r in queue if r["username"] == "delayuser")
        api(base, "POST", f"/api/admin/reset-requests/{rid}/approve", at, {"inPersonVerified": False})
        api(base, "POST", f"/api/auth/reset-requests/{rid}/contact-approve", rt,
            {"inPersonVerified": False})
        _, stt, _ = api(base, "GET", "/api/auth/reset-request/status?username=delayuser")
        check("24h delay: status is DELAY", stt["status"] == "DELAY", stt)

        page = browser.new_page()
        page.on("dialog", lambda d: d.accept())
        login_ui(page, base, "delayuser", "delaypass1")
        page.wait_for_selector("#resetDelayBanner:not(.hidden)")
        banner = page.locator("#resetDelayBanner").inner_text()
        check("delay banner shows with cancel option",
              "password reset is pending" in banner and "Cancel" in banner, banner[:200])
        page.click("#cancelResetBtn")
        page.wait_for_selector("#resetDelayBanner.hidden", state="attached")
        check("cancel button hides the banner", True)
        _, stt, _ = api(base, "GET", "/api/auth/reset-request/status?username=delayuser")
        check("request is CANCELLED after banner cancel", stt["status"] in ("CANCELLED", "NONE"), stt)
        logout_ui(page)
        login_ui(page, base, "delayuser", "delaypass1")
        check("old password keeps working after cancel", True)
        logout_ui(page)

        # admin panel: reset queue present, no set-password button
        login_ui(page, base, "admin", "testadmin1")
        page.click("button[data-tab='admin']")
        page.wait_for_selector("#resetQueueList .reset-req-item")
        check("admin reset queue renders requests", True)
        body_text = page.locator("#tab-admin").inner_text()
        check("admin panel has no set-password control",
              "Set a new password for" not in body_text and "Unlock reset tries" in body_text,
              body_text[:200])
        page.close()
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=10)
        except Exception:
            proc.kill()


def main():
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path=CHROME)
        server_a(browser)
        server_b(browser)
        browser.close()
    passed = sum(1 for _, ok in results if ok)
    print(f"\n=== {passed}/{len(results)} checks passed ===")
    sys.exit(0 if passed == len(results) else 1)


if __name__ == "__main__":
    main()
