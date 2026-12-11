#!/bin/bash
# Full test: start app -> API tests -> restart app -> verify data survived.
set -u
cd "$(dirname "$0")/.."
JAVA=~/tools/jdk-21.0.13.1+2/bin/java
JAR=target/todo-web-1.0.0.jar
LOG=tests/test-log.txt
rm -rf data
: > "$LOG"

start_app() {
  # RESET_DELAY_HOURS=0: the lost-both safety delay is skipped in
  # tests so the full lifecycle runs in seconds (production = 24).
  # SEED_*: throwaway test-only credentials for the ephemeral test
  # database (real demo credentials are never committed).
  RESET_DELAY_HOURS=0 \
  APP_ASYNC_ENABLED=false \
  SEED_ADMIN_PASSWORD=testadmin1 SEED_ADMIN_ANSWER=testsubject SEED_ADMIN_CODE=11112222 \
  SEED_RAHI_PASSWORD=testrahi1 SEED_RAHI_ANSWER=testuniversity SEED_RAHI_CODE=33334444 \
  SEED_GUEST_PASSWORD=testguest1 SEED_GUEST_ANSWER=testcolour SEED_GUEST_CODE=55556666 \
  $JAVA -jar "$JAR" > tests/app-run.log 2>&1 &
  echo $!
}
wait_up() {
  for i in $(seq 1 60); do
    if curl -s -o /dev/null http://localhost:8080/; then return 0; fi
    sleep 2
  done
  return 1
}

echo "=== Phase 1: fresh start + API tests ===" | tee -a "$LOG"
PID=$(start_app)
wait_up || { echo "APP FAILED TO START" | tee -a "$LOG"; cat tests/app-run.log | tail -30; exit 1; }
python3 tests/api-test.py 2>&1 | tee -a "$LOG"
RC1=${PIPESTATUS[0]}

echo "" | tee -a "$LOG"
echo "=== Phase 2: restart app, data must survive ===" | tee -a "$LOG"
kill $PID; sleep 3
PID=$(start_app)
wait_up || { echo "APP FAILED TO RESTART" | tee -a "$LOG"; exit 1; }
python3 - <<'PYEOF' 2>&1 | tee -a "$LOG"
import json, urllib.request, sys
def call(method, path, token=None, body=None):
    req = urllib.request.Request("http://localhost:8080" + path, method=method)
    data = json.dumps(body).encode() if body else None
    if data: req.add_header("Content-Type", "application/json")
    if token: req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, data=data, timeout=20) as r:
        return r.status, json.loads(r.read().decode() or "null")
st, login = call("POST", "/api/auth/login", body={"username": "rahi", "password": "testrahi1"})
ok1 = st == 200
print(("PASS " if ok1 else "FAIL ") + "login works after restart")
st, todos = call("GET", "/api/todos", login["token"])
found = any(t["title"] == "PERSISTENCE-MARKER" for t in todos)
print(("PASS " if found else "FAIL ") + "data persists across restart (marker todo found)")
st, notes = call("GET", "/api/notes", login["token"])
ok3 = len(notes) >= 2
print(("PASS " if ok3 else "FAIL ") + "seed notes still present after restart")
st, glogin = call("POST", "/api/auth/login", body={"username": "guest", "password": "testguest1"})
ok4 = st == 200
print(("PASS " if ok4 else "FAIL ") + "approved guest still ACTIVE after restart")
st, tags = call("GET", "/api/tags", login["token"])
ok5 = st == 200 and len(tags) >= 3
print(("PASS " if ok5 else "FAIL ") + "seed tags still present after restart")
sys.exit(0 if (ok1 and found and ok3 and ok4 and ok5) else 1)
PYEOF
RC2=${PIPESTATUS[0]}
kill $PID; sleep 2

echo "" | tee -a "$LOG"
if [ $RC1 -eq 0 ] && [ $RC2 -eq 0 ]; then
  echo "ALL TESTS PASSED" | tee -a "$LOG"
else
  echo "SOME TESTS FAILED (phase1=$RC1 phase2=$RC2)" | tee -a "$LOG"
fi
exit $(( RC1 + RC2 ))
