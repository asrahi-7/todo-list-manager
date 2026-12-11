// To-Do List Manager front end (plain JavaScript, no build step).
//
// GUEST-FIRST: the app opens straight into the interface. Without a
// login, tasks/notes/tags live in localStorage ("guest data"). When
// the user logs in, guest data is sent once to POST /api/guest/claim
// and becomes part of their account; the local copy is then cleared.
// The login token is kept in localStorage and sent as
// "Authorization: Bearer <token>" on every API call.

const state = {
  token: localStorage.getItem("todoToken") || null,
  user: JSON.parse(localStorage.getItem("todoUser") || "null"),
  status: "",
  category: "",
  priority: "",
  tagId: "",
  search: "",
  sort: "dueDate",
  page: 0,
  pageSize: 5,
  totalPages: 1,
  editingTodoId: null,
  editingNoteId: null,
  todos: [],
  tags: [],
  // Notes encryption (zero-knowledge): the data key lives ONLY in
  // memory, never in localStorage. loginPassword is kept in memory
  // for the session so notes can unlock right after login.
  dek: null,
  keyVersion: 1,
  notesKeys: null,      // last /api/auth/notes-keys response
  notesCache: [],       // decrypted display notes (for search)
  loginPassword: null,
  cryptoInitDone: false,
  calYear: new Date().getFullYear(),
  calMonth: new Date().getMonth(),
  calSelected: todayStr(),
  calTasks: []
};

const $ = (id) => document.getElementById(id);
const isGuest = () => !state.token;

function todayStr(d = new Date()) {
  const p = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

async function api(path, options = {}) {
  const headers = { "Content-Type": "application/json" };
  if (state.token) headers["Authorization"] = "Bearer " + state.token;
  const res = await fetch(path, { ...options, headers });
  let data = null;
  try { data = await res.json(); } catch (e) { /* empty body */ }
  if (!res.ok) {
    const msg = (data && data.error) || ("Request failed (" + res.status + ")");
    if (res.status === 401 && state.token && !path.includes("/api/auth/login")) {
      enterGuestMode(true);
    }
    throw new Error(msg);
  }
  return data;
}

function esc(s) {
  return String(s ?? "").replace(/[&<>"']/g, (c) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

function toast(message, kind = "") {
  const box = $("toastBox");
  const el = document.createElement("div");
  el.className = "toast " + kind;
  el.textContent = message;
  box.appendChild(el);
  setTimeout(() => { el.classList.add("out"); setTimeout(() => el.remove(), 380); }, 3400);
}

/* ---------- Notes encryption (WebCrypto, zero-knowledge) ----------
 * A random data key (DEK, AES-GCM 256) encrypts every note in the
 * browser. The DEK itself is wrapped twice with PBKDF2-derived
 * keys (210k iterations, per-user salt): once from the password,
 * once from the 8-digit recovery code. The server stores only the
 * salt, the two wrapped DEKs and per-note ciphertext - it can
 * never read a note. The recovery code can never be reset: it
 * wraps the DEK for the life of that DEK. */

const PBKDF2_ITERATIONS = 210000;
const subtle = window.crypto.subtle;
const textEnc = new TextEncoder();
const textDec = new TextDecoder();

function b64encode(bytes) {
  let s = "";
  const arr = new Uint8Array(bytes);
  for (let i = 0; i < arr.length; i += 0x8000) {
    s += String.fromCharCode.apply(null, arr.subarray(i, i + 0x8000));
  }
  return btoa(s);
}
function b64decode(b64) {
  const s = atob(b64);
  const arr = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) arr[i] = s.charCodeAt(i);
  return arr;
}
function randomB64(n) {
  const arr = new Uint8Array(n);
  window.crypto.getRandomValues(arr);
  return b64encode(arr);
}

async function deriveKek(secret, saltB64) {
  const material = await subtle.importKey("raw", textEnc.encode(secret), "PBKDF2", false, ["deriveKey"]);
  return subtle.deriveKey(
    { name: "PBKDF2", salt: b64decode(saltB64), iterations: PBKDF2_ITERATIONS, hash: "SHA-256" },
    material, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
}

async function generateDek() {
  return subtle.generateKey({ name: "AES-GCM", length: 256 }, true, ["encrypt", "decrypt"]);
}

async function wrapDek(dek, secret, saltB64) {
  const kek = await deriveKek(secret, saltB64);
  const raw = await subtle.exportKey("raw", dek);
  const iv = new Uint8Array(12);
  window.crypto.getRandomValues(iv);
  const ct = await subtle.encrypt({ name: "AES-GCM", iv }, kek, raw);
  return b64encode(iv) + "." + b64encode(ct);
}

async function unwrapDek(wrapped, secret, saltB64) {
  const [ivB64, ctB64] = String(wrapped).split(".");
  const kek = await deriveKek(secret, saltB64);
  const raw = await subtle.decrypt({ name: "AES-GCM", iv: b64decode(ivB64) }, kek, b64decode(ctB64));
  return subtle.importKey("raw", raw, { name: "AES-GCM" }, true, ["encrypt", "decrypt"]);
}

async function encryptText(dek, text) {
  const iv = new Uint8Array(12);
  window.crypto.getRandomValues(iv);
  const ct = await subtle.encrypt({ name: "AES-GCM", iv }, dek, textEnc.encode(text ?? ""));
  return { ct: b64encode(ct), iv: b64encode(iv) };
}

async function decryptText(dek, ctB64, ivB64) {
  const pt = await subtle.decrypt({ name: "AES-GCM", iv: b64decode(ivB64) }, dek, b64decode(ctB64));
  return textDec.decode(pt);
}

/** Encrypt a plain {title, content} into the API's ciphertext shape. */
async function encryptNotePayload(title, content) {
  const t = await encryptText(state.dek, title);
  const c = await encryptText(state.dek, content ?? "");
  return {
    title: null, content: null, encrypted: true,
    encryptedTitle: t.ct, titleIv: t.iv,
    encryptedContent: c.ct, contentIv: c.iv,
    keyVersion: state.keyVersion
  };
}

/** Turn one API note into a display note (decrypts when possible). */
async function toDisplayNote(n) {
  const base = { id: n.id, createdAt: n.createdAt, encrypted: !!n.encrypted };
  if (!n.encrypted) {
    return { ...base, title: n.title || "", content: n.content || "", locked: false, plain: true };
  }
  if (!state.dek) return { ...base, title: "", content: "", locked: true };
  try {
    const title = await decryptText(state.dek, n.encryptedTitle, n.titleIv);
    const content = await decryptText(state.dek, n.encryptedContent, n.contentIv);
    return { ...base, title, content, locked: false };
  } catch (e) {
    return { ...base, title: "", content: "", locked: true };
  }
}

function clearCryptoState() {
  state.dek = null;
  state.notesKeys = null;
  state.notesCache = [];
  state.loginPassword = null;
  state.cryptoInitDone = false;
}

/**
 * After login: fetch the wrapped keys and try to unlock the DEK.
 * Order: password wrap -> pending recovery code (from a code-based
 * forgot reset in this browser) -> locked state with an unlock
 * prompt. Then migrate any legacy plaintext notes.
 */
async function initNotesCrypto(password) {
  if (isGuest()) return;
  if (password) state.loginPassword = password;
  try {
    state.notesKeys = await api("/api/auth/notes-keys");
  } catch (e) {
    state.notesKeys = null;
    renderNotesCryptoBanner();
    return;
  }
  const keys = state.notesKeys;
  state.keyVersion = keys.currentKeyVersion || 1;
  state.dek = null;
  if (keys.hasKeys) {
    const pw = password || state.loginPassword;
    if (pw && keys.wrappedDekPassword) {
      try { state.dek = await unwrapDek(keys.wrappedDekPassword, pw, keys.salt); }
      catch (e) { state.dek = null; }
    }
    if (!state.dek) {
      // A recovery-code forgot reset in this browser leaves the
      // code here so notes unlock + rewrap automatically.
      try {
        const pending = JSON.parse(sessionStorage.getItem("todoPendingCode") || "null");
        if (pending && state.user && pending.username === state.user.username
            && keys.wrappedDekRecovery) {
          state.dek = await unwrapDek(keys.wrappedDekRecovery, pending.code, keys.salt);
          if (state.dek && pw) {
            const wrapped = await wrapDek(state.dek, pw, keys.salt);
            state.notesKeys = await api("/api/auth/notes-keys/rewrap-password", {
              method: "PUT", body: JSON.stringify({ wrappedKey: wrapped })
            });
            sessionStorage.removeItem("todoPendingCode");
            toast("Notes unlocked with your recovery code.", "ok");
          }
        }
      } catch (e) { /* stays locked; the unlock prompt explains */ }
    }
  }
  state.cryptoInitDone = true;
  renderNotesCryptoBanner();
  if (state.dek) await migratePlaintextNotes();
  await loadNotes();
  // Guest notes deferred while locked can move in now.
  if (state.dek && guestHasData()) await claimGuestData();
}

/** One-time migration: encrypt legacy plaintext notes with the DEK. */
async function migratePlaintextNotes() {
  if (!state.dek || isGuest()) return;
  try {
    const raw = await api("/api/notes");
    const plain = raw.filter((n) => !n.encrypted);
    for (const n of plain) {
      const payload = await encryptNotePayload(n.title || "", n.content || "");
      await api(`/api/notes/${n.id}`, { method: "PUT", body: JSON.stringify(payload) });
    }
    if (plain.length) toast(plain.length + " note(s) migrated to encrypted form.", "ok");
  } catch (e) { /* migration retries at next login */ }
}

/** The notes-tab banner: setup / locked / ready states. */
function renderNotesCryptoBanner() {
  const box = $("notesCryptoBanner");
  if (!box) return;
  if (isGuest() || !state.notesKeys) { box.classList.add("hidden"); box.innerHTML = ""; return; }
  const keys = state.notesKeys;
  box.classList.remove("hidden");
  if (!keys.hasKeys) {
    box.innerHTML = `
      <h3>🔒 Turn on notes encryption</h3>
      <p class="hint">Your notes will be encrypted in your browser — the server will only store
        ciphertext, so nobody (not even an admin) can read them. Enter your password and your
        8-digit recovery code once to set it up. The code can never be reset.</p>
      <div class="crypto-actions">
        <label>Password *<input id="cryptoSetupPassword" type="password" autocomplete="current-password"></label>
        <label>Recovery code<input id="cryptoSetupCode" type="text" inputmode="numeric" maxlength="12" placeholder="8-digit code"></label>
        <button type="button" id="cryptoSetupBtn" class="btn primary">Enable encryption</button>
      </div>
      <p class="hint">No code handy? Enable with the password only now and add the code wrap
        later from this banner — but if you then forget the password, the notes cannot be recovered.</p>
      <p id="cryptoBannerError" class="error"></p>`;
    if (state.loginPassword) $("cryptoSetupPassword").value = state.loginPassword;
    $("cryptoSetupBtn").addEventListener("click", setupNotesCrypto);
    return;
  }
  if (!state.dek) {
    const lockedCount = state.notesCache.filter((n) => n.locked).length;
    box.innerHTML = `
      <h3>🔒 Your notes are locked</h3>
      <p class="hint">${lockedCount ? lockedCount + " encrypted note(s) are waiting. " : ""}
        Unlock them with your password, or with your 8-digit recovery code
        (needed after a security-answer password reset). Locked notes are never deleted
        automatically.</p>
      <div class="crypto-actions">
        <label>Password<input id="cryptoUnlockPassword" type="password" autocomplete="current-password"></label>
        <button type="button" id="cryptoUnlockPwBtn" class="btn primary">Unlock with password</button>
      </div>
      <div class="crypto-actions">
        <label>Recovery code<input id="cryptoUnlockCode" type="text" inputmode="numeric" maxlength="12" placeholder="8-digit code"></label>
        <label>Current password<input id="cryptoUnlockCodePw" type="password" autocomplete="current-password"></label>
        <button type="button" id="cryptoUnlockCodeBtn" class="btn primary">Unlock with code</button>
      </div>
      <div class="crypto-actions">
        <button type="button" id="cryptoDeleteLockedBtn" class="btn danger">Delete locked notes</button>
        <span class="hint">Only if you truly forgot the encryption code — this cannot be undone.</span>
      </div>
      <p id="cryptoBannerError" class="error"></p>`;
    if (state.loginPassword) {
      $("cryptoUnlockPassword").value = state.loginPassword;
      $("cryptoUnlockCodePw").value = state.loginPassword;
    }
    $("cryptoUnlockPwBtn").addEventListener("click", unlockWithPassword);
    $("cryptoUnlockCodeBtn").addEventListener("click", unlockWithCode);
    $("cryptoDeleteLockedBtn").addEventListener("click", deleteLockedNotesUi);
    return;
  }
  if (!keys.wrappedDekRecovery) {
    box.innerHTML = `
      <h3>🔒 Notes encryption is on — one step left</h3>
      <p class="hint">Add your recovery-code wrap so a forgotten password does not lock your
        notes forever. Enter your 8-digit recovery code (it never changes):</p>
      <div class="crypto-actions">
        <label>Recovery code<input id="cryptoRecoveryCode" type="text" inputmode="numeric" maxlength="12" placeholder="8-digit code"></label>
        <button type="button" id="cryptoRecoveryBtn" class="btn primary">Save code wrap</button>
      </div>
      <p id="cryptoBannerError" class="error"></p>`;
    $("cryptoRecoveryBtn").addEventListener("click", saveRecoveryWrap);
    return;
  }
  box.innerHTML = `<p class="crypto-ok">🔒 Notes are end-to-end encrypted — only this browser can read them.</p>`;
}

function cryptoBannerError(msg) {
  const el = $("cryptoBannerError");
  if (el) el.textContent = msg;
  toast(msg, "err");
}

async function setupNotesCrypto() {
  const pw = $("cryptoSetupPassword").value;
  const code = $("cryptoSetupCode").value.replace(/\s+/g, "");
  if (!pw) { cryptoBannerError("Enter your password to set up notes encryption."); return; }
  try {
    const salt = randomB64(16);
    const dek = await generateDek();
    const wrappedPassword = await wrapDek(dek, pw, salt);
    const wrappedRecovery = code ? await wrapDek(dek, code, salt) : null;
    state.notesKeys = await api("/api/auth/notes-keys/setup", {
      method: "POST",
      body: JSON.stringify({ salt, wrappedDekPassword: wrappedPassword, wrappedDekRecovery: wrappedRecovery })
    });
    state.dek = dek;
    state.keyVersion = state.notesKeys.currentKeyVersion || 1;
    state.loginPassword = pw;
    toast("Notes encryption is on.", "ok");
    renderNotesCryptoBanner();
    await migratePlaintextNotes();
    await loadNotes();
    if (guestHasData()) await claimGuestData();
  } catch (err) { cryptoBannerError(err.message); }
}

async function unlockWithPassword() {
  const pw = $("cryptoUnlockPassword").value;
  if (!pw) { cryptoBannerError("Enter your password."); return; }
  try {
    state.dek = await unwrapDek(state.notesKeys.wrappedDekPassword, pw, state.notesKeys.salt);
    state.loginPassword = pw;
    toast("Notes unlocked.", "ok");
    renderNotesCryptoBanner();
    await migratePlaintextNotes();
    await loadNotes();
    if (guestHasData()) await claimGuestData();
  } catch (e) {
    cryptoBannerError("That password does not unlock the notes. If you reset your password with the security answer, unlock with your recovery code instead.");
  }
}

async function unlockWithCode() {
  const code = $("cryptoUnlockCode").value.replace(/\s+/g, "");
  const pw = $("cryptoUnlockCodePw").value || state.loginPassword;
  if (!code) { cryptoBannerError("Enter your 8-digit recovery code."); return; }
  if (!pw) { cryptoBannerError("Enter your current password too (the key is rewrapped with it)."); return; }
  try {
    const dek = await unwrapDek(state.notesKeys.wrappedDekRecovery, code, state.notesKeys.salt);
    const wrapped = await wrapDek(dek, pw, state.notesKeys.salt);
    state.notesKeys = await api("/api/auth/notes-keys/rewrap-password", {
      method: "PUT", body: JSON.stringify({ wrappedKey: wrapped })
    });
    state.dek = dek;
    state.loginPassword = pw;
    toast("Notes unlocked with your recovery code.", "ok");
    renderNotesCryptoBanner();
    await migratePlaintextNotes();
    await loadNotes();
    if (guestHasData()) await claimGuestData();
  } catch (e) {
    cryptoBannerError("That recovery code does not unlock the notes. Check the 8 digits and try again.");
  }
}

async function saveRecoveryWrap() {
  const code = $("cryptoRecoveryCode").value.replace(/\s+/g, "");
  if (!code || !state.dek) { cryptoBannerError("Enter your 8-digit recovery code."); return; }
  try {
    const wrapped = await wrapDek(state.dek, code, state.notesKeys.salt);
    state.notesKeys = await api("/api/auth/notes-keys/rewrap-recovery", {
      method: "PUT", body: JSON.stringify({ wrappedKey: wrapped })
    });
    toast("Recovery-code wrap saved. Keep the code safe — it can never be reset.", "ok");
    renderNotesCryptoBanner();
  } catch (err) { cryptoBannerError(err.message); }
}

async function deleteLockedNotesUi() {
  if (!confirm("Delete your locked notes? This cannot be undone. Only do this if you truly forgot your encryption code.")) return;
  try {
    const res = await api("/api/notes/locked", { method: "DELETE" });
    toast(res.message + ".", "ok");
    state.notesKeys = await api("/api/auth/notes-keys");
    renderNotesCryptoBanner();
    await loadNotes();
  } catch (err) { cryptoBannerError(err.message); }
}

/* ---------- Theme (dark / light) ---------- */

function applyTheme(theme) {
  document.documentElement.setAttribute("data-theme", theme);
  localStorage.setItem("todoTheme", theme);
  $("themeBtn").textContent = theme === "dark" ? "Light" : "Dark";
}
applyTheme(localStorage.getItem("todoTheme") || "light");
$("themeBtn").addEventListener("click", () => {
  const now = document.documentElement.getAttribute("data-theme");
  applyTheme(now === "dark" ? "light" : "dark");
});

/* ---------- Guest data (localStorage) ---------- */

const GUEST_KEY = "todoGuestData";
const GUEST_SEEDED_KEY = "todoGuestSeeded";
let guestSeq = Date.now();

function guestId(prefix) { return prefix + (++guestSeq).toString(36); }

function guestLoad() {
  try {
    const raw = JSON.parse(localStorage.getItem(GUEST_KEY) || "null");
    if (raw && Array.isArray(raw.todos)) return raw;
  } catch (e) { /* fall through */ }
  return { todos: [], notes: [], tags: [], activity: [] };
}

function guestSave(data) {
  localStorage.setItem(GUEST_KEY, JSON.stringify(data));
}

function guestLog(data, action, details) {
  data.activity.unshift({ action, details, createdAt: new Date().toISOString() });
  data.activity = data.activity.slice(0, 50);
}

function guestSeedIfFirstVisit() {
  if (localStorage.getItem(GUEST_SEEDED_KEY)) return;
  localStorage.setItem(GUEST_SEEDED_KEY, "1");
  const data = guestLoad();
  if (data.todos.length || data.notes.length) return;
  const tag = { id: guestId("gt"), name: "Sample", color: "#7c3aed" };
  data.tags.push(tag);
  const soon = new Date(); soon.setDate(soon.getDate() + 2);
  data.todos.push(
    { id: guestId("g"), title: "Welcome! This is a sample task", description: "You are in guest mode - everything works. Log in later and your tasks move into your account.",
      category: "General", dueDate: todayStr(), priority: "HIGH", status: "PENDING", recurrence: "NONE", tags: [tag], createdAt: new Date().toISOString() },
    { id: guestId("g"), title: "Try completing me, then check the Calendar tab", description: "",
      category: "General", dueDate: todayStr(soon), priority: "MEDIUM", status: "PENDING", recurrence: "NONE", tags: [], createdAt: new Date().toISOString() },
    { id: guestId("g"), title: "Namaz", description: "Five daily prayers - check each one as you pray. Finishing all five creates tomorrow's copy.",
      category: "Personal", dueDate: todayStr(), priority: "HIGH", status: "IN_PROGRESS", recurrence: "DAILY", seriesId: guestId("s"), tags: [],
      steps: [
        { id: guestId("gs"), title: "Fajr", time: "05:00", done: true },
        { id: guestId("gs"), title: "Dhuhr", time: "13:00", done: true },
        { id: guestId("gs"), title: "Asr", time: "16:30", done: false },
        { id: guestId("gs"), title: "Maghrib", time: "18:00", done: false },
        { id: guestId("gs"), title: "Isha", time: "20:00", done: false }
      ],
      createdAt: new Date().toISOString() }
  );
  data.notes.push({ id: guestId("gn"), title: "Guest notes work too", content: "Notes, tags, reminders and the calendar all work without an account.", createdAt: new Date().toISOString() });
  guestLog(data, "GUEST_STARTED", "Started using the app as a guest");
  guestSave(data);
}

function guestHasData() {
  const d = guestLoad();
  return d.todos.length > 0 || d.notes.length > 0;
}

/* Normalize a task (guest or server) with done/overdue flags. */
function decorate(t) {
  const done = t.status === "COMPLETED";
  const overdue = !!t.dueDate && !done && t.dueDate < todayStr();
  const steps = sortedSteps(t.steps);
  // Guest mode has no server scheduler: a past reminder reads as
  // fired. Logged-in tasks trust the server's reminderNotified.
  const reminderNotified = !!t.reminderNotified
    || (isGuest() && !!t.reminderAt && !done && new Date(t.reminderAt) <= new Date());
  return {
    ...t, done, overdue, steps, reminderNotified,
    stepsTotal: steps.length,
    stepsDone: steps.filter((s) => s.done).length
  };
}

/* Steps display in time order: timed steps first, then untimed. */
function sortedSteps(steps) {
  return [...(steps || [])].sort((a, b) =>
    String(a.time || "99:99").localeCompare(String(b.time || "99:99")));
}

/* A task with steps derives its status from them (mirrors the server). */
function syncStatusWithSteps(item) {
  const steps = item.steps || [];
  if (!steps.length) return;
  const done = steps.filter((s) => s.done).length;
  item.status = done === steps.length ? "COMPLETED" : (done > 0 ? "IN_PROGRESS" : "PENDING");
}

/**
 * Guest-side per-day rule: completing a recurring occurrence creates
 * exactly one next occurrence (steps reset to unchecked) and never
 * a duplicate for a date the series already has.
 */
function guestMaybeCreateNext(data, item) {
  if (!(item.recurrence && item.recurrence !== "NONE" && item.dueDate)) return;
  const next = nextRecurrenceDate(item.dueDate, item.recurrence);
  const alreadyThere = next && data.todos.some((t) => t.dueDate === next
    && (item.seriesId ? t.seriesId === item.seriesId
                      : (t.title === item.title && t.recurrence === item.recurrence)));
  if (next && !alreadyThere) {
    data.todos.unshift({
      ...item, id: guestId("g"), dueDate: next, status: "PENDING",
      steps: (item.steps || []).map((s) => ({ ...s, id: guestId("gs"), done: false })),
      createdAt: new Date().toISOString()
    });
  }
}

function nextRecurrenceDate(dateStr, recurrence) {
  const d = new Date(dateStr + "T00:00:00");
  if (recurrence === "DAILY") d.setDate(d.getDate() + 1);
  else if (recurrence === "WEEKLY") d.setDate(d.getDate() + 7);
  else if (recurrence === "MONTHLY") d.setMonth(d.getMonth() + 1);
  else return null;
  return todayStr(d);
}

/* Guest-side filtering/sorting mirroring the server rules. */
function guestFilterSort(todos) {
  let list = todos.map(decorate);
  if (state.status) list = list.filter((t) => t.status === state.status);
  if (state.category) list = list.filter((t) => t.category === state.category);
  if (state.priority) list = list.filter((t) => t.priority === state.priority);
  if (state.tagId) list = list.filter((t) => (t.tags || []).some((tag) => String(tag.id) === String(state.tagId)));
  if (state.search) {
    const q = state.search.toLowerCase();
    list = list.filter((t) => (t.title + " " + (t.description || "")).toLowerCase().includes(q));
  }
  const prio = { HIGH: 0, MEDIUM: 1, LOW: 2 };
  if (state.sort === "priority") list.sort((a, b) => prio[a.priority] - prio[b.priority]);
  else if (state.sort === "created") list.sort((a, b) => String(b.createdAt).localeCompare(String(a.createdAt)));
  else list.sort((a, b) => String(a.dueDate || "9999-12-31").localeCompare(String(b.dueDate || "9999-12-31")));
  return list;
}

/* ---------- Data layer (guest vs server) ---------- */

async function fetchTodosPage() {
  if (isGuest()) {
    const all = guestFilterSort(guestLoad().todos);
    const totalPages = Math.max(1, Math.ceil(all.length / state.pageSize));
    const page = Math.min(state.page, totalPages - 1);
    return {
      items: all.slice(page * state.pageSize, page * state.pageSize + state.pageSize),
      page, totalPages, totalItems: all.length
    };
  }
  const params = new URLSearchParams();
  if (state.status) params.set("status", state.status);
  if (state.category) params.set("category", state.category);
  if (state.priority) params.set("priority", state.priority);
  if (state.tagId) params.set("tagId", state.tagId);
  if (state.search) params.set("search", state.search);
  params.set("sort", state.sort);
  params.set("page", state.page);
  params.set("size", state.pageSize);
  return api("/api/todos/paged?" + params.toString());
}

async function fetchAllTodos() {
  if (isGuest()) return guestLoad().todos.map(decorate);
  return api("/api/todos");
}

async function fetchStats() {
  if (isGuest()) {
    const all = guestLoad().todos.map(decorate);
    const today = todayStr();
    const completed = all.filter((t) => t.done).length;
    return {
      total: all.length, completed,
      pending: all.filter((t) => t.status === "PENDING").length,
      inProgress: all.filter((t) => t.status === "IN_PROGRESS").length,
      overdue: all.filter((t) => t.overdue).length,
      dueToday: all.filter((t) => t.dueDate === today && !t.done).length,
      completionPercent: all.length ? Math.round(completed * 100 / all.length) : 0
    };
  }
  return api("/api/todos/stats");
}

async function fetchCategories() {
  if (isGuest()) return [...new Set(guestLoad().todos.map((t) => t.category || "General"))].sort();
  return api("/api/todos/categories");
}

async function fetchReminders() {
  if (isGuest()) {
    const all = guestLoad().todos.map(decorate).filter((t) => t.dueDate && !t.done);
    const today = todayStr();
    const in7 = todayStr(new Date(Date.now() + 7 * 86400000));
    const todaySteps = all.filter((t) => t.dueDate === today)
      .flatMap((t) => (t.steps || []).filter((s) => !s.done)
        .map((s) => ({ taskId: t.id, taskTitle: t.title, stepId: s.id, stepTitle: s.title, time: s.time || null })))
      .sort((a, b) => String(a.time || "99:99").localeCompare(String(b.time || "99:99")));
    return {
      overdue: all.filter((t) => t.dueDate < today),
      dueToday: all.filter((t) => t.dueDate === today),
      upcoming: all.filter((t) => t.dueDate > today && t.dueDate <= in7),
      todaySteps
    };
  }
  return api("/api/todos/reminders");
}

async function fetchNotes() {
  if (isGuest()) return guestLoad().notes;
  return api("/api/notes");
}

async function dataCreateTodo(payload) {
  if (isGuest()) {
    const data = guestLoad();
    const tags = data.tags.filter((t) => payload.tagIds.map(String).includes(String(t.id)));
    const item = { id: guestId("g"), ...payload, tags, createdAt: new Date().toISOString() };
    // Recurring series id: every occurrence of one repeating task shares it.
    if (item.recurrence && item.recurrence !== "NONE" && !item.seriesId) {
      item.seriesId = guestId("s");
    }
    item.steps = (payload.steps || []).map((s) => ({
      id: s.id || guestId("gs"), title: s.title, time: s.time || null, done: !!s.done
    }));
    syncStatusWithSteps(item);
    delete item.tagIds;
    data.todos.unshift(item);
    guestLog(data, "TASK_CREATED", "Created task '" + item.title + "'");
    guestSave(data);
    return item;
  }
  return api("/api/todos", { method: "POST", body: JSON.stringify(payload) });
}

async function dataUpdateTodo(id, payload) {
  if (isGuest()) {
    const data = guestLoad();
    const item = data.todos.find((t) => String(t.id) === String(id));
    if (!item) throw new Error("Task not found");
    const wasDone = item.status === "COMPLETED";
    const oldReminderAt = item.reminderAt || null;
    // Reconcile steps: keep checked state for steps that survive the edit.
    const oldById = new Map((item.steps || []).map((s) => [String(s.id), s]));
    Object.assign(item, payload);
    // A new reminder moment re-arms the reminder (mirrors the server).
    if ((payload.reminderAt || null) !== oldReminderAt) item.reminderNotified = false;
    item.tags = data.tags.filter((t) => payload.tagIds.map(String).includes(String(t.id)));
    delete item.tagIds;
    item.steps = (payload.steps || []).map((s) => {
      const old = s.id != null ? oldById.get(String(s.id)) : null;
      return {
        id: old ? old.id : guestId("gs"),
        title: s.title, time: s.time || null,
        done: s.done != null ? !!s.done : (old ? !!old.done : false)
      };
    });
    syncStatusWithSteps(item);
    if (!wasDone && item.status === "COMPLETED") guestMaybeCreateNext(data, item);
    guestLog(data, "TASK_UPDATED", "Updated task '" + item.title + "'");
    guestSave(data);
    return item;
  }
  return api(`/api/todos/${id}`, { method: "PUT", body: JSON.stringify(payload) });
}

async function dataToggleTodo(id) {
  if (isGuest()) {
    const data = guestLoad();
    const item = data.todos.find((t) => String(t.id) === String(id));
    if (!item) throw new Error("Task not found");
    const completing = item.status !== "COMPLETED";
    if ((item.steps || []).length) {
      // Task-level click checks (or unchecks) every step at once.
      item.steps.forEach((s) => { s.done = completing; });
      syncStatusWithSteps(item);
    } else {
      item.status = completing ? "COMPLETED" : "PENDING";
    }
    guestLog(data, completing ? "TASK_COMPLETED" : "TASK_REOPENED",
      (completing ? "Completed" : "Reopened") + " task '" + item.title + "'");
    // Per-day clicking: completing finishes ONLY this occurrence and
    // creates exactly one next occurrence (unchecked, steps reset).
    if (completing) guestMaybeCreateNext(data, item);
    guestSave(data);
    return item;
  }
  return api(`/api/todos/${id}/toggle`, { method: "POST" });
}

/** Check/uncheck one step of a task (guest mirror + server endpoint). */
async function dataToggleStep(todoId, stepId) {
  if (isGuest()) {
    const data = guestLoad();
    const item = data.todos.find((t) => String(t.id) === String(todoId));
    if (!item) throw new Error("Task not found");
    const step = (item.steps || []).find((s) => String(s.id) === String(stepId));
    if (!step) throw new Error("Step not found");
    const wasDone = item.status === "COMPLETED";
    step.done = !step.done;
    syncStatusWithSteps(item);
    const done = item.steps.filter((s) => s.done).length;
    guestLog(data, step.done ? "STEP_COMPLETED" : "STEP_REOPENED",
      (step.done ? "Checked" : "Unchecked") + " step '" + step.title + "' of '" + item.title
      + "' (" + done + "/" + item.steps.length + ")");
    if (!wasDone && item.status === "COMPLETED") {
      guestLog(data, "TASK_COMPLETED", "Completed task '" + item.title + "'");
      guestMaybeCreateNext(data, item);
    }
    guestSave(data);
    return item;
  }
  return api(`/api/todos/${todoId}/steps/${stepId}/toggle`, { method: "POST" });
}

async function dataDeleteTodo(id) {
  if (isGuest()) {
    const data = guestLoad();
    const item = data.todos.find((t) => String(t.id) === String(id));
    data.todos = data.todos.filter((t) => String(t.id) !== String(id));
    if (item) guestLog(data, "TASK_DELETED", "Deleted task '" + item.title + "'");
    guestSave(data);
    return;
  }
  return api(`/api/todos/${id}`, { method: "DELETE" });
}

async function dataCreateNote(payload) {
  if (isGuest()) {
    const data = guestLoad();
    const note = { id: guestId("gn"), ...payload, createdAt: new Date().toISOString() };
    data.notes.unshift(note);
    guestLog(data, "NOTE_CREATED", "Created note '" + note.title + "'");
    guestSave(data);
    return note;
  }
  // Logged in: encrypt in the browser; only ciphertext is sent.
  const body = state.dek
    ? await encryptNotePayload(payload.title, payload.content)
    : { title: payload.title, content: payload.content, encrypted: false, keyVersion: 0 };
  return api("/api/notes", { method: "POST", body: JSON.stringify(body) });
}

async function dataUpdateNote(id, payload) {
  if (isGuest()) {
    const data = guestLoad();
    const note = data.notes.find((n) => String(n.id) === String(id));
    if (!note) throw new Error("Note not found");
    Object.assign(note, payload);
    guestLog(data, "NOTE_UPDATED", "Updated note '" + note.title + "'");
    guestSave(data);
    return note;
  }
  const body = state.dek
    ? await encryptNotePayload(payload.title, payload.content)
    : { title: payload.title, content: payload.content, encrypted: false, keyVersion: 0 };
  return api(`/api/notes/${id}`, { method: "PUT", body: JSON.stringify(body) });
}

async function dataDeleteNote(id) {
  if (isGuest()) {
    const data = guestLoad();
    data.notes = data.notes.filter((n) => String(n.id) !== String(id));
    guestSave(data);
    return;
  }
  return api(`/api/notes/${id}`, { method: "DELETE" });
}

async function dataCreateTag(name, color) {
  if (isGuest()) {
    const data = guestLoad();
    if (data.tags.some((t) => t.name.toLowerCase() === name.toLowerCase())) {
      throw new Error("A tag with this name already exists");
    }
    const tag = { id: guestId("gt"), name, color };
    data.tags.push(tag);
    guestLog(data, "TAG_CREATED", "Created tag '" + name + "'");
    guestSave(data);
    return tag;
  }
  return api("/api/tags", { method: "POST", body: JSON.stringify({ name, color }) });
}

/* ---------- Auth modal / login / register / logout ---------- */

function openAuth(which = "login") {
  $("authModal").classList.remove("hidden");
  switchAuth(which);
  setTimeout(() => $(which === "login" ? "loginUsername" : "regUsername").focus(), 60);
}
function closeAuth() { $("authModal").classList.add("hidden"); }

/* ---------- Password recovery: security questions ---------- */

const SECURITY_QUESTIONS = [
  "What is your favourite subject?",
  "What is your university name?",
  "What is your favourite colour?",
  "What is your mother's first name?",
  "What is the name of your hometown?",
  "What was the name of your first school?"
];
const CUSTOM_QUESTION = "__custom__";

function fillQuestionSelect(selectId, customId) {
  const sel = $(selectId);
  sel.innerHTML = SECURITY_QUESTIONS
    .map((q) => `<option value="${esc(q)}">${esc(q)}</option>`).join("")
    + `<option value="${CUSTOM_QUESTION}">Write my own question...</option>`;
  sel.addEventListener("change", () => {
    const custom = sel.value === CUSTOM_QUESTION;
    $(customId).classList.toggle("hidden", !custom);
    if (custom) $(customId).focus();
  });
}
function chosenQuestion(selectId, customId) {
  const sel = $(selectId);
  return sel.value === CUSTOM_QUESTION ? $(customId).value.trim() : sel.value;
}
fillQuestionSelect("regQuestionSelect", "regQuestionCustom");
fillQuestionSelect("secQuestionSelect", "secQuestionCustom");
fillQuestionSelect("lostQuestionSelect", "lostQuestionCustom");

async function copyText(text, btn) {
  try {
    await navigator.clipboard.writeText(text);
    if (btn) { const old = btn.textContent; btn.textContent = "Copied!"; setTimeout(() => btn.textContent = old, 1600); }
    toast("Recovery code copied.", "ok");
  } catch (e) {
    toast("Copy failed - write the code down: " + text, "err");
  }
}

$("openLoginBtn").addEventListener("click", () => openAuth("login"));
$("openRegisterBtn").addEventListener("click", () => openAuth("register"));
$("bannerLoginBtn").addEventListener("click", () => openAuth("login"));
$("profileLoginBtn").addEventListener("click", () => openAuth("login"));
$("profileRegisterBtn").addEventListener("click", () => openAuth("register"));
$("authCloseBtn").addEventListener("click", closeAuth);
$("authModal").addEventListener("click", (e) => { if (e.target === $("authModal")) closeAuth(); });
document.addEventListener("keydown", (e) => { if (e.key === "Escape") closeAuth(); });

$("showLoginBtn").addEventListener("click", () => switchAuth("login"));
$("showRegisterBtn").addEventListener("click", () => switchAuth("register"));

const AUTH_VIEWS = {
  login: "loginForm",
  register: "registerForm",
  forgot1: "forgotStartForm",
  forgot2: "forgotVerifyForm",
  forgot3: "forgotResetForm",
  regSuccess: "registerSuccess",
  lost: "lostBothView",
  lostSuccess: "lostSuccessView"
};

function switchAuth(which) {
  for (const [name, id] of Object.entries(AUTH_VIEWS)) {
    $(id).classList.toggle("hidden", name !== which);
  }
  $("showLoginBtn").classList.toggle("active",
    which === "login" || which.startsWith("forgot") || which.startsWith("lost"));
  $("showRegisterBtn").classList.toggle("active", which === "register" || which === "regSuccess");
}

/* Move guest data into the account right after a successful login.
 * Guest notes are encrypted with the account key before upload.
 * If the notes are locked (no DEK yet), the guest notes wait in
 * this browser and move in right after the unlock. */
async function claimGuestData() {
  if (!guestHasData()) return;
  const d = guestLoad();
  const deferNotes = d.notes.length > 0 && state.notesKeys && state.notesKeys.hasKeys && !state.dek;
  let notePayloads = [];
  if (!deferNotes) {
    for (const n of d.notes) {
      notePayloads.push(state.dek
        ? await encryptNotePayload(n.title, n.content || "")
        : { title: n.title, content: n.content || null, encrypted: false, keyVersion: 0 });
    }
  }
  const payload = {
    tags: d.tags.map((t) => ({ name: t.name, color: t.color })),
    todos: d.todos.map((t) => ({
      title: t.title, description: t.description || null, category: t.category || null,
      dueDate: t.dueDate || null, priority: t.priority, status: t.status,
      recurrence: t.recurrence || "NONE", reminderAt: t.reminderAt || null,
      tagNames: (t.tags || []).map((tag) => tag.name),
      // Guest step ids are browser strings; the server assigns real ids.
      steps: (t.steps || []).map((s) => ({ id: null, title: s.title, time: s.time || null, done: !!s.done }))
    })),
    notes: notePayloads
  };
  try {
    const res = await api("/api/guest/claim", { method: "POST", body: JSON.stringify(payload) });
    if (deferNotes) {
      // Keep only the notes locally; they claim after the unlock.
      guestSave({ todos: [], notes: d.notes, tags: [], activity: [] });
      toast("Guest tasks saved. Your guest notes will move in after you unlock your notes.", "ok");
    } else {
      guestSave({ todos: [], notes: [], tags: [], activity: [] });
      if (res.importedTodos + res.importedNotes + res.importedTags > 0) {
        toast(res.message + " — welcome!", "ok");
      }
    }
  } catch (e) {
    toast("Logged in, but guest data could not be imported yet: " + e.message, "err");
  }
}

$("loginForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("loginError").textContent = "";
  $("loginMsg").textContent = "";
  try {
    const data = await api("/api/auth/login", {
      method: "POST",
      body: JSON.stringify({
        username: $("loginUsername").value.trim(),
        password: $("loginPassword").value
      })
    });
    state.token = data.token;
    state.user = data.user;
    localStorage.setItem("todoToken", state.token);
    localStorage.setItem("todoUser", JSON.stringify(state.user));
    closeAuth();
    showApp();
    // Unlock the notes key with the password just entered, then
    // claim guest data (guest notes get encrypted with the key).
    await initNotesCrypto($("loginPassword").value);
    await claimGuestData();
    renderResetBanners();
    toast("Welcome back, " + (state.user.fullName || state.user.username) + "!", "ok");
  } catch (err) {
    // Pending / rejected / disabled accounts get their clear message here.
    $("loginError").textContent = err.message;
  }
});

$("registerForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("registerError").textContent = "";
  $("registerMsg").textContent = "";
  if ($("regPassword").value !== $("regPassword2").value) {
    $("registerError").textContent = "Passwords do not match.";
    return;
  }
  const question = chosenQuestion("regQuestionSelect", "regQuestionCustom");
  if (!question || question.length < 5) {
    $("registerError").textContent = "Please write your security question.";
    return;
  }
  try {
    // Notes encryption starts here: generate the data key in the
    // browser and wrap it with the chosen password. The recovery
    // code wrap follows once the server returns the code.
    const salt = randomB64(16);
    const dek = await generateDek();
    const wrappedPassword = await wrapDek(dek, $("regPassword").value, salt);
    const data = await api("/api/auth/register", {
      method: "POST",
      body: JSON.stringify({
        username: $("regUsername").value.trim(),
        fullName: $("regFullName").value.trim(),
        email: $("regEmail").value.trim(),
        password: $("regPassword").value,
        confirmPassword: $("regPassword2").value,
        securityQuestion: question,
        securityAnswer: $("regAnswer").value.trim(),
        trustedContactUsername: $("regTrustedContact").value.trim() || null,
        notesKeySalt: salt,
        wrappedDekPassword: wrappedPassword
      })
    });
    if (data.keySetupToken && data.recoveryCode) {
      try {
        const wrappedRecovery = await wrapDek(dek, data.recoveryCode, salt);
        await api("/api/auth/register-keys", {
          method: "POST",
          body: JSON.stringify({
            keySetupToken: data.keySetupToken, salt,
            wrappedDekPassword: wrappedPassword, wrappedDekRecovery: wrappedRecovery
          })
        });
      } catch (e) {
        toast("Account created, but the notes-key upload needs a retry at first login.", "err");
      }
    }
    $("registerForm").reset();
    $("regQuestionCustom").classList.add("hidden");
    // Show the one-time recovery code prominently before anything else.
    $("registerSuccessMsg").textContent = data.message;
    $("registerCodeValue").textContent = data.recoveryCode;
    $("loginUsername").value = data.user.username;
    switchAuth("regSuccess");
    toast("Account created - save your recovery code!", "ok");
  } catch (err) {
    $("registerError").textContent = err.message;
  }
});

$("registerCodeCopyBtn").addEventListener("click", (e) =>
  copyText($("registerCodeValue").textContent.trim(), e.currentTarget));
$("registerSuccessDoneBtn").addEventListener("click", () => {
  switchAuth("login");
  $("loginMsg").textContent = "Account created. You can log in after an admin approves it.";
  setTimeout(() => $("loginPassword").focus(), 60);
});

/* ---------- Forgot password (3 steps) ---------- */

const forgotState = { username: "", resetToken: "", proofType: "", code: "" };

function showForgot(which) {
  switchAuth(which);
  const focusId = { forgot1: "forgotUsername", forgot2: "forgotAnswer", forgot3: "forgotNewPassword" }[which];
  if (focusId) setTimeout(() => $(focusId).focus(), 60);
}

$("forgotLink").addEventListener("click", (e) => {
  e.preventDefault();
  $("forgotUsername").value = $("loginUsername").value.trim();
  $("forgotStartError").textContent = "";
  $("forgotStartContact").classList.add("hidden");
  showForgot("forgot1");
});
for (const id of ["forgotBackToLogin1", "forgotBackToLogin2", "forgotBackToLogin3"]) {
  $(id).addEventListener("click", (e) => { e.preventDefault(); switchAuth("login"); });
}

$("forgotStartForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("forgotStartError").textContent = "";
  $("forgotStartContact").classList.add("hidden");
  try {
    const data = await api("/api/auth/forgot/start", {
      method: "POST",
      body: JSON.stringify({ username: $("forgotUsername").value.trim() })
    });
    forgotState.username = data.username;
    $("forgotQuestion").textContent = data.securityQuestion;
    $("forgotAnswer").value = "";
    $("forgotCode").value = "";
    $("forgotVerifyError").textContent = "";
    $("forgotVerifyContact").classList.add("hidden");
    showForgot("forgot2");
  } catch (err) {
    $("forgotStartError").textContent = err.message;
    $("forgotStartContact").classList.remove("hidden");
  }
});

$("forgotVerifyForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("forgotVerifyError").textContent = "";
  $("forgotVerifyContact").classList.add("hidden");
  const code = $("forgotCode").value.replace(/\s+/g, "");
  const answer = $("forgotAnswer").value.trim();
  if (!code && !answer) {
    $("forgotVerifyError").textContent = "Enter your 8-digit recovery code OR the answer to your security question.";
    return;
  }
  try {
    const data = await api("/api/auth/forgot/verify", {
      method: "POST",
      body: JSON.stringify({ username: forgotState.username, code: code || null, answer: answer || null })
    });
    forgotState.resetToken = data.resetToken;
    forgotState.proofType = data.proofType || (code ? "CODE" : "ANSWER");
    forgotState.code = forgotState.proofType === "CODE" ? code : "";
    $("forgotResetForm").reset();
    $("forgotResetError").textContent = "";
    $("forgotResetContact").classList.add("hidden");
    showForgot("forgot3");
    toast("Identity verified. Set your new password.", "ok");
  } catch (err) {
    $("forgotVerifyError").textContent = err.message;
    $("forgotVerifyContact").classList.remove("hidden");
  }
});

$("forgotResetForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("forgotResetError").textContent = "";
  $("forgotResetContact").classList.add("hidden");
  if ($("forgotNewPassword").value !== $("forgotNewPassword2").value) {
    $("forgotResetError").textContent = "Passwords do not match.";
    return;
  }
  try {
    await api("/api/auth/forgot/reset", {
      method: "POST",
      body: JSON.stringify({
        resetToken: forgotState.resetToken,
        newPassword: $("forgotNewPassword").value,
        confirmPassword: $("forgotNewPassword2").value
      })
    });
    forgotState.resetToken = "";
    // Code-based reset: keep the code for this browser session so
    // the notes unlock + rewrap automatically at the next login.
    // Answer-based reset: notes stay locked until the code is entered.
    if (forgotState.proofType === "CODE" && forgotState.code) {
      sessionStorage.setItem("todoPendingCode", JSON.stringify({
        username: forgotState.username, code: forgotState.code
      }));
    }
    forgotState.code = "";
    switchAuth("login");
    $("loginUsername").value = forgotState.username;
    $("loginPassword").value = "";
    $("loginMsg").textContent = forgotState.proofType === "CODE"
      ? "Password reset successfully. Log in with your new password — your notes will unlock automatically."
      : "Password reset successfully. Log in with your new password. Your notes stay locked until you enter your recovery code in the Notes tab.";
    toast("Password reset successfully.", "ok");
    setTimeout(() => $("loginPassword").focus(), 60);
  } catch (err) {
    $("forgotResetError").textContent = err.message;
    $("forgotResetContact").classList.remove("hidden");
  }
});

/* ---------- Lost-both reset (supervised, with delay) ---------- */

const lostState = { username: "" };

function showLost() {
  switchAuth("lost");
  setTimeout(() => $("lostUsername").focus(), 60);
}

$("lostBothLink").addEventListener("click", (e) => {
  e.preventDefault();
  $("lostUsername").value = $("forgotUsername").value.trim() || $("loginUsername").value.trim();
  $("lostError").textContent = "";
  $("lostMsg").textContent = "";
  showLost();
});
$("lostBackToLogin").addEventListener("click", (e) => { e.preventDefault(); switchAuth("login"); });

function renderLostStatus(st) {
  lostState.username = st.username;
  $("lostStatusBox").classList.remove("hidden");
  $("lostStatusText").textContent = st.status;
  $("lostStatusMsg").textContent = st.message || "";
  const approvals = [];
  approvals.push(st.adminApproved ? "Admin approved ✓" : "Admin approval pending");
  approvals.push(st.trustedContactUsername
    ? (st.contactApproved ? "Trusted contact (" + st.trustedContactUsername + ") approved ✓"
      : "Trusted contact (" + st.trustedContactUsername + ") approval pending")
    : "No trusted contact (admin verifies identity in person)");
  if (st.inPersonVerified) approvals.push("Identity verified in person ✓");
  if (st.delayEndsAt) approvals.push("Delay ends: " + String(st.delayEndsAt).replace("T", " ").slice(0, 16));
  $("lostStatusNotes").textContent = approvals.join(" · ")
    + (st.encryptedNotes > 0
      ? " · " + st.encryptedNotes + " encrypted note(s) will be deleted when this reset completes."
      : "");
  $("lostCompleteForm").classList.toggle("hidden", st.status !== "READY");
}

async function refreshLostStatus() {
  const username = lostState.username || $("lostUsername").value.trim();
  if (!username) return;
  const st = await api("/api/auth/reset-request/status?username=" + encodeURIComponent(username));
  renderLostStatus(st);
}

$("lostStartForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("lostError").textContent = "";
  $("lostMsg").textContent = "";
  try {
    const st = await api("/api/auth/reset-request", {
      method: "POST",
      body: JSON.stringify({ username: $("lostUsername").value.trim() })
    });
    renderLostStatus(st);
    $("lostMsg").textContent = "Reset requested. Ask your admin and trusted contact to approve it.";
  } catch (err) { $("lostError").textContent = err.message; }
});

$("lostRefreshBtn").addEventListener("click", async () => {
  $("lostError").textContent = "";
  try { await refreshLostStatus(); } catch (err) { $("lostError").textContent = err.message; }
});

$("lostCancelForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("lostError").textContent = "";
  const code = $("lostCancelCode").value.replace(/\s+/g, "");
  const answer = $("lostCancelAnswer").value.trim();
  if (!code && !answer) {
    $("lostError").textContent = "Enter your recovery code OR your security answer to cancel.";
    return;
  }
  try {
    const st = await api("/api/auth/reset-request/cancel", {
      method: "POST",
      body: JSON.stringify({ username: lostState.username, code: code || null, answer: answer || null })
    });
    renderLostStatus(st);
    $("lostMsg").textContent = "Reset cancelled. Your old password works normally.";
    toast("Reset cancelled.", "ok");
  } catch (err) { $("lostError").textContent = err.message; }
});

$("lostCompleteForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("lostError").textContent = "";
  if ($("lostNewPassword").value !== $("lostNewPassword2").value) {
    $("lostError").textContent = "Passwords do not match.";
    return;
  }
  const question = chosenQuestion("lostQuestionSelect", "lostQuestionCustom");
  if (!question || question.length < 5) {
    $("lostError").textContent = "Please write your new security question.";
    return;
  }
  if (!confirm("Your old encrypted notes will be deleted because the encryption code is lost. This cannot be undone. Continue?")) {
    return;
  }
  try {
    const data = await api("/api/auth/reset-request/complete", {
      method: "POST",
      body: JSON.stringify({
        username: lostState.username,
        code: $("lostCode").value.replace(/\s+/g, ""),
        securityQuestion: question,
        securityAnswer: $("lostAnswer").value.trim(),
        newPassword: $("lostNewPassword").value,
        confirmPassword: $("lostNewPassword2").value
      })
    });
    // Fresh notes key for the fresh start: wrap it with the new
    // password + the new code and upload it right away.
    if (data.keySetupToken && data.recoveryCode) {
      try {
        const salt = randomB64(16);
        const dek = await generateDek();
        const wrappedPassword = await wrapDek(dek, $("lostNewPassword").value, salt);
        const wrappedRecovery = await wrapDek(dek, data.recoveryCode, salt);
        await api("/api/auth/register-keys", {
          method: "POST",
          body: JSON.stringify({
            keySetupToken: data.keySetupToken, salt,
            wrappedDekPassword: wrappedPassword, wrappedDekRecovery: wrappedRecovery
          })
        });
      } catch (err) {
        toast("Password reset done; notes-key setup will finish at your first login.", "err");
      }
    }
    $("lostSuccessMsg").textContent = data.message;
    $("lostCodeValue").textContent = data.recoveryCode;
    $("loginUsername").value = lostState.username;
    switchAuth("lostSuccess");
    toast("Password reset complete - save your new code!", "ok");
  } catch (err) { $("lostError").textContent = err.message; }
});

$("lostCodeCopyBtn").addEventListener("click", (e) =>
  copyText($("lostCodeValue").textContent.trim(), e.currentTarget));
$("lostSuccessDoneBtn").addEventListener("click", () => {
  switchAuth("login");
  $("loginMsg").textContent = "Log in with your new password.";
  setTimeout(() => $("loginPassword").focus(), 60);
});

/* ---------- Reset banners (delay warning + completion notice) ---------- */

function renderResetBanners() {
  const delayBanner = $("resetDelayBanner");
  const noticeBanner = $("resetNoticeBanner");
  if (isGuest() || !state.user) {
    delayBanner.classList.add("hidden");
    noticeBanner.classList.add("hidden");
    return;
  }
  if (state.user.resetDelayEndsAt) {
    $("resetDelayWhen").textContent =
      String(state.user.resetDelayEndsAt).replace("T", " ").slice(0, 16);
    delayBanner.classList.remove("hidden");
  } else {
    delayBanner.classList.add("hidden");
  }
  if (state.user.resetNoticeAt) {
    $("resetNoticeWhen").textContent =
      String(state.user.resetNoticeAt).replace("T", " ").slice(0, 16);
    noticeBanner.classList.remove("hidden");
  } else {
    noticeBanner.classList.add("hidden");
  }
}

async function refreshMe() {
  state.user = await api("/api/auth/me");
  localStorage.setItem("todoUser", JSON.stringify(state.user));
  renderResetBanners();
}

$("cancelResetBtn").addEventListener("click", async () => {
  try {
    await api("/api/auth/reset-request/cancel-authenticated", { method: "POST" });
    await refreshMe();
    toast("Reset cancelled. Your old password keeps working as before.", "ok");
  } catch (err) { toast(err.message, "err"); }
});

$("dismissNoticeBtn").addEventListener("click", async () => {
  try {
    await api("/api/auth/reset-notice/dismiss", { method: "POST" });
    await refreshMe();
  } catch (err) { toast(err.message, "err"); }
});

function enterGuestMode(sessionExpired = false) {
  state.token = null;
  state.user = null;
  clearCryptoState();
  localStorage.removeItem("todoToken");
  localStorage.removeItem("todoUser");
  if (sessionExpired) toast("Your session expired - you are browsing as a guest now.", "err");
  showApp();
}

async function doLogout() {
  try { await api("/api/auth/logout", { method: "POST" }); } catch (e) { /* ignore */ }
  enterGuestMode();
  toast("Logged out. You are browsing as a guest.", "ok");
}
$("logoutBtn").addEventListener("click", doLogout);

function showApp() {
  const guest = isGuest();
  $("guestBanner").classList.toggle("hidden", !guest);
  $("authButtons").classList.toggle("hidden", !guest);
  $("logoutBtn").classList.toggle("hidden", guest);
  $("adminTab").classList.toggle("hidden", guest || state.user.role !== "ADMIN");
  $("whoami").textContent = guest
    ? "Guest mode"
    : (state.user.fullName || state.user.username) + " (" + state.user.username + " · " + state.user.role + ")";
  $("profileGuest").classList.toggle("hidden", !guest);
  $("profileMain").classList.toggle("hidden", guest);
  $("activityGuestHint").classList.toggle("hidden", !guest);
  renderResetBanners();
  if (!guest) renderProfile();
  resetTodoForm();
  resetNoteForm();
  loadTags();
  loadTodos();
  loadNotes();
  if (!guest && state.user.role === "ADMIN") refreshAdmin();
}

/* ---------- Tabs ---------- */

document.querySelectorAll(".tab").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".tab").forEach((b) => b.classList.remove("active"));
    btn.classList.add("active");
    document.querySelectorAll(".tabpage").forEach((p) => { p.classList.add("hidden"); p.classList.remove("active"); });
    const page = $("tab-" + btn.dataset.tab);
    page.classList.remove("hidden");
    page.classList.add("active");
    if (btn.dataset.tab === "reminders") loadReminders();
    if (btn.dataset.tab === "calendar") loadCalendar();
    if (btn.dataset.tab === "activity") loadActivity();
    if (btn.dataset.tab === "notes") loadNotes();
    if (btn.dataset.tab === "profile" && !isGuest()) renderProfile();
    if (btn.dataset.tab === "admin") refreshAdmin();
  });
});

function goToTab(name) {
  document.querySelector(`.tab[data-tab="${name}"]`).click();
}

/* ---------- Global search (tasks + notes) ---------- */

$("globalSearchForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const q = $("globalSearch").value.trim();
  if (!q) return;
  let data;
  if (isGuest()) {
    const needle = q.toLowerCase();
    const d = guestLoad();
    data = {
      query: q,
      todos: d.todos.map(decorate).filter((t) => (t.title + " " + (t.description || "")).toLowerCase().includes(needle)),
      notes: d.notes.filter((n) => (n.title + " " + (n.content || "")).toLowerCase().includes(needle))
    };
  } else {
    data = await api("/api/search?q=" + encodeURIComponent(q));
    // Encrypted notes are matched locally after decryption (the
    // server only holds ciphertext and cannot search them).
    if (state.dek) {
      if (!state.notesCache.length) await loadNotes();
      const needle = q.toLowerCase();
      const seen = new Set(data.notes.map((n) => n.id));
      for (const n of state.notesCache) {
        if (n.locked || seen.has(n.id)) continue;
        if ((n.title + " " + (n.content || "")).toLowerCase().includes(needle)) {
          data.notes.push(n);
        }
      }
    }
  }
  const box = $("searchResults");
  box.classList.remove("hidden");
  $("globalSearchClear").classList.remove("hidden");
  let html = `<p class="hint">Results for "<strong>${esc(data.query)}</strong>": ` +
    `${data.todos.length} task(s), ${data.notes.length} note(s)</p>`;
  if (data.todos.length) {
    html += "<h4>Tasks</h4>" + data.todos.map((t) =>
      `<div class="activity-item"><span class="activity-action">${esc(statusLabel(t.status))}</span> ${esc(t.title)}` +
      (t.dueDate ? ` <span class="when">due ${esc(t.dueDate)}</span>` : "") + "</div>").join("");
  }
  if (data.notes.length) {
    html += "<h4>Notes</h4>" + data.notes.map((n) =>
      `<div class="activity-item"><span class="activity-action">NOTE</span> ${esc(n.title)}</div>`).join("");
  }
  if (!data.todos.length && !data.notes.length) {
    html += '<p class="empty">Nothing matched your search.</p>';
  }
  box.innerHTML = html;
});
$("globalSearchClear").addEventListener("click", () => {
  $("globalSearch").value = "";
  $("searchResults").classList.add("hidden");
  $("searchResults").innerHTML = "";
  $("globalSearchClear").classList.add("hidden");
});

/* ---------- Tags ---------- */

async function loadTags() {
  if (isGuest()) {
    const d = guestLoad();
    state.tags = d.tags.map((t) => ({
      ...t, taskCount: d.todos.filter((todo) => (todo.tags || []).some((x) => String(x.id) === String(t.id))).length
    }));
  } else {
    state.tags = await api("/api/tags");
  }
  renderTagPicker(selectedTagIds());
  const sel = $("filterTag");
  const current = sel.value;
  sel.innerHTML = '<option value="">All tags</option>' +
    state.tags.map((t) => `<option value="${t.id}">${esc(t.name)} (${t.taskCount})</option>`).join("");
  sel.value = current;
}

function renderTagPicker(selectedIds = []) {
  const box = $("tagCheckboxes");
  $("tagPickerEmpty").classList.toggle("hidden", state.tags.length > 0);
  box.innerHTML = state.tags.map((t) => `
    <label>
      <input type="checkbox" class="tag-check" value="${t.id}" ${selectedIds.map(String).includes(String(t.id)) ? "checked" : ""}>
      <span class="tag-dot" style="background:${esc(t.color)}"></span>${esc(t.name)}
    </label>`).join("");
}

function selectedTagIds() {
  return [...document.querySelectorAll(".tag-check:checked")].map((c) => isGuest() ? c.value : Number(c.value));
}

/*
 * Quick-create a tag from inside the task form.
 * IMPORTANT: this must never disturb the task being written above
 * (title, description, dates, ...). Only the tag picker re-renders;
 * the typed form values and the already-ticked tags are kept, and
 * the new tag is ticked automatically so it attaches on save.
 */
async function createTagFromInput() {
  const name = $("newTagName").value.trim();
  if (!name) { toast("Type a tag name first.", "err"); return; }
  try {
    const created = await dataCreateTag(name, $("newTagColor").value);
    $("newTagName").value = "";
    const keep = selectedTagIds().map(String);
    if (created && created.id != null) keep.push(String(created.id));
    await loadTags();
    renderTagPicker(keep);
    $("newTagName").focus();
    toast("Tag added.", "ok");
  } catch (err) { toast(err.message, "err"); }
}

$("createTagBtn").addEventListener("click", createTagFromInput);

/*
 * The tag-name input lives inside the task <form>, so pressing Enter
 * there would normally submit the whole form (creating the task and
 * wiping everything typed above). Intercept Enter: it adds the tag
 * instead, exactly like clicking "Add Tag".
 */
$("newTagName").addEventListener("keydown", (e) => {
  if (e.key === "Enter") {
    e.preventDefault();
    createTagFromInput();
  }
});

/* ---------- Todos ---------- */

function animateNumber(el, target) {
  const from = parseInt(el.textContent, 10) || 0;
  if (from === target) { el.textContent = target; return; }
  const start = performance.now();
  const step = (now) => {
    const p = Math.min(1, (now - start) / 450);
    el.textContent = Math.round(from + (target - from) * p);
    if (p < 1) requestAnimationFrame(step);
  };
  requestAnimationFrame(step);
}

async function loadTodos() {
  const data = await fetchTodosPage();
  state.todos = data.items.map(decorate);
  state.page = data.page;
  state.totalPages = Math.max(1, data.totalPages);
  $("pageInfo").textContent = `Page ${data.page + 1} of ${state.totalPages} (${data.totalItems} tasks)`;
  $("prevPageBtn").disabled = data.page <= 0;
  $("nextPageBtn").disabled = data.page >= state.totalPages - 1;
  renderTodos();
  loadStats();
  loadCategories();
}

async function loadStats() {
  const s = await fetchStats();
  animateNumber($("statTotal"), s.total);
  animateNumber($("statCompleted"), s.completed);
  animateNumber($("statPending"), s.pending);
  animateNumber($("statInProgress"), s.inProgress);
  animateNumber($("statDueToday"), s.dueToday);
  animateNumber($("statOverdue"), s.overdue);
  $("statPercent").textContent = s.completionPercent + "%";
  $("progressFill").style.width = s.completionPercent + "%";
}

async function loadCategories() {
  const cats = await fetchCategories();
  $("categoryList").innerHTML = cats.map((c) => `<option value="${esc(c)}">`).join("");
  const sel = $("filterCategory");
  const current = sel.value;
  sel.innerHTML = '<option value="">All categories</option>' +
    cats.map((c) => `<option value="${esc(c)}">${esc(c)}</option>`).join("");
  sel.value = current;
}

function statusLabel(s) {
  return { PENDING: "Pending", IN_PROGRESS: "In Progress", COMPLETED: "Completed" }[s] || s;
}

function recurrenceLabel(r) {
  return { DAILY: "Repeats daily", WEEKLY: "Repeats weekly", MONTHLY: "Repeats monthly" }[r] || "";
}

function taskHtml(t) {
  const today = todayStr();
  let dueHtml = "";
  if (t.dueDate) {
    const cls = t.overdue ? "overdue" : (t.dueDate === today && !t.done ? "today" : "");
    const suffix = t.overdue ? " (overdue)" : (cls === "today" ? " (today)" : "");
    dueHtml = `<span class="due ${cls}">Due: ${esc(t.dueDate)}${suffix}</span>`;
  }
  const tagsHtml = (t.tags || []).map((tag) =>
    `<span class="tag-chip" style="background:${esc(tag.color)}">${esc(tag.name)}</span>`).join("");
  const repeatHtml = t.recurrence && t.recurrence !== "NONE"
    ? `<span class="badge repeat">${esc(recurrenceLabel(t.recurrence))}</span>` : "";
  let reminderHtml = "";
  if (t.reminderAt) {
    const when = String(t.reminderAt).replace("T", " ").slice(0, 16);
    reminderHtml = t.reminderNotified
      ? `<span class="badge reminder fired">Reminder fired: ${esc(when)}</span>`
      : `<span class="badge reminder">Reminder: ${esc(when)}</span>`;
  }
  const steps = sortedSteps(t.steps);
  let stepsHtml = "";
  if (steps.length) {
    const doneCount = steps.filter((s) => s.done).length;
    const pct = Math.round(doneCount * 100 / steps.length);
    stepsHtml = `
      <div class="steps-progress">
        <div class="steps-bar"><div class="steps-fill" style="width:${pct}%"></div></div>
        <span class="steps-count">${doneCount}/${steps.length} steps</span>
      </div>
      <ul class="steps-list">
        ${steps.map((s) => `
          <li class="step ${s.done ? "step-done" : ""}">
            <label>
              <input type="checkbox" class="step-check" data-step-id="${esc(s.id)}" ${s.done ? "checked" : ""}>
              <span class="step-title">${esc(s.title)}</span>
              ${s.time ? `<span class="step-time">${esc(s.time)}</span>` : ""}
            </label>
          </li>`).join("")}
      </ul>`;
  }
  return `
    <input type="checkbox" ${t.done ? "checked" : ""} title="Mark completed/pending">
    <div class="task-body">
      <div class="task-title">${esc(t.title)}</div>
      ${t.description ? `<div class="task-desc">${esc(t.description)}</div>` : ""}
      ${stepsHtml}
      <div class="task-meta">
        <span class="badge ${esc(t.priority)}">${esc(t.priority)}</span>
        <span class="badge status-${esc(t.status)}">${esc(statusLabel(t.status))}</span>
        <span class="badge cat">${esc(t.category)}</span>
        ${tagsHtml}${repeatHtml}${dueHtml}${reminderHtml}
      </div>
    </div>
    <div class="task-actions">
      <button class="btn small edit">Edit</button>
      <button class="btn small danger del">Delete</button>
    </div>`;
}

function taskElement(t, onChange) {
  const div = document.createElement("div");
  div.className = "task" + (t.done ? " done" : "") + (t.overdue ? " overdue-task" : "");
  div.innerHTML = taskHtml(t);
  const checkbox = div.querySelector("input[type=checkbox]");
  checkbox.addEventListener("change", async () => {
    // One click = one day. Disable the checkbox while the request is
    // in flight so rapid/double clicks cannot toggle the task back
    // and forth or create duplicate next occurrences.
    if (checkbox.disabled) return;
    checkbox.disabled = true;
    div.classList.add("completing");
    try {
      await dataToggleTodo(t.id);
      setTimeout(onChange, 240);
    } catch (err) {
      div.classList.remove("completing");
      checkbox.disabled = false;
      checkbox.checked = !!t.done;
      toast(err.message, "err");
    }
  });
  // Step checkboxes: each step is its own click; the control is
  // disabled while its request is in flight (no double-toggle).
  div.querySelectorAll(".step-check").forEach((box) => {
    box.addEventListener("change", async () => {
      if (box.disabled) return;
      box.disabled = true;
      try {
        await dataToggleStep(t.id, box.dataset.stepId);
        setTimeout(onChange, 180);
      } catch (err) {
        box.disabled = false;
        box.checked = !box.checked;
        toast(err.message, "err");
      }
    });
  });
  div.querySelector(".edit").addEventListener("click", () => startEditTodo(t));
  div.querySelector(".del").addEventListener("click", async () => {
    if (confirm("Delete this task?")) {
      try { await dataDeleteTodo(t.id); onChange(); toast("Task deleted.", "ok"); }
      catch (err) { toast(err.message, "err"); }
    }
  });
  return div;
}

function renderTodos() {
  const list = $("todoList");
  list.innerHTML = "";
  $("todoEmpty").classList.toggle("hidden", state.todos.length > 0);
  for (const t of state.todos) {
    list.appendChild(taskElement(t, () => { loadTodos(); loadTags(); }));
  }
}

function startEditTodo(t) {
  state.editingTodoId = t.id;
  $("todoTitle").value = t.title;
  $("todoDesc").value = t.description || "";
  $("todoCategory").value = t.category || "";
  $("todoDue").value = t.dueDate || "";
  $("todoReminder").value = t.reminderAt ? String(t.reminderAt).slice(0, 16) : "";
  $("todoPriority").value = t.priority;
  $("todoStatus").value = t.status;
  $("todoRecurrence").value = t.recurrence || "NONE";
  renderTagPicker((t.tags || []).map((tag) => tag.id));
  renderStepsEditor(t.steps || []);
  $("todoFormTitle").textContent = "Edit task";
  $("todoSubmit").textContent = "Save Changes";
  $("todoCancelEdit").classList.remove("hidden");
  goToTab("todos");
  $("todoTitle").focus();
}

function resetTodoForm() {
  state.editingTodoId = null;
  $("todoForm").reset();
  $("todoPriority").value = "MEDIUM";
  $("todoStatus").value = "PENDING";
  $("todoRecurrence").value = "NONE";
  renderTagPicker([]);
  renderStepsEditor([]);
  $("todoFormTitle").textContent = "Add a task";
  $("todoSubmit").textContent = "Add Task";
  $("todoCancelEdit").classList.add("hidden");
}

/* ---------- Steps editor (task form) ---------- */

function stepRowElement(step) {
  const row = document.createElement("div");
  row.className = "row step-row";
  row.dataset.stepId = step && step.id != null ? String(step.id) : "";
  row.innerHTML = `
    <input class="step-title-input grow" type="text" placeholder="Step title (e.g. Fajr)" maxlength="200">
    <input class="step-time-input" type="time" title="Step time (optional)">
    <button type="button" class="btn small danger step-remove" title="Remove this step">✕</button>`;
  row.querySelector(".step-title-input").value = step ? (step.title || "") : "";
  row.querySelector(".step-time-input").value = step ? (step.time || "") : "";
  row.querySelector(".step-remove").addEventListener("click", () => row.remove());
  // Enter inside a step row adds the next step instead of submitting
  // the whole task form (same protection as the tag quick-create).
  row.querySelector(".step-title-input").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      addStepRow();
    }
  });
  return row;
}

function addStepRow(step) {
  const row = stepRowElement(step);
  $("stepsEditor").appendChild(row);
  row.querySelector(".step-title-input").focus();
  return row;
}

function renderStepsEditor(steps) {
  const box = $("stepsEditor");
  box.innerHTML = "";
  for (const s of sortedSteps(steps)) box.appendChild(stepRowElement(s));
}

/** Reads the editor rows into the payload shape (blank titles skipped). */
function collectSteps() {
  const steps = [];
  document.querySelectorAll("#stepsEditor .step-row").forEach((row) => {
    const title = row.querySelector(".step-title-input").value.trim();
    if (!title) return;
    const rawId = row.dataset.stepId;
    steps.push({
      id: rawId === "" ? null : (/^\d+$/.test(rawId) ? Number(rawId) : rawId),
      title,
      time: row.querySelector(".step-time-input").value || null
    });
  });
  return steps;
}

$("addStepBtn").addEventListener("click", () => addStepRow());

/* One-tap template: the five daily prayers, repeating every day. */
$("namazTemplateBtn").addEventListener("click", () => {
  $("todoTitle").value = "Namaz";
  if (!$("todoDesc").value.trim()) {
    $("todoDesc").value = "Five daily prayers - check each one as you pray";
  }
  $("todoCategory").value = "Personal";
  $("todoDue").value = todayStr();
  $("todoPriority").value = "HIGH";
  $("todoStatus").value = "PENDING";
  $("todoRecurrence").value = "DAILY";
  renderStepsEditor([
    { title: "Fajr", time: "05:00" },
    { title: "Dhuhr", time: "13:00" },
    { title: "Asr", time: "16:30" },
    { title: "Maghrib", time: "18:00" },
    { title: "Isha", time: "20:00" }
  ]);
  toast("Namaz template ready - adjust the times if you like, then Add Task.", "ok");
});

$("todoForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const payload = {
    title: $("todoTitle").value.trim(),
    description: $("todoDesc").value.trim() || null,
    category: $("todoCategory").value.trim() || null,
    dueDate: $("todoDue").value || null,
    reminderAt: $("todoReminder").value || null,
    priority: $("todoPriority").value,
    status: $("todoStatus").value,
    recurrence: $("todoRecurrence").value,
    tagIds: selectedTagIds(),
    steps: collectSteps()
  };
  try {
    if (state.editingTodoId) {
      await dataUpdateTodo(state.editingTodoId, payload);
      toast("Task saved.", "ok");
    } else {
      await dataCreateTodo(payload);
      toast("Task added.", "ok");
    }
    resetTodoForm();
    state.page = 0;
    loadTodos();
    loadTags();
  } catch (err) { toast(err.message, "err"); }
});
$("todoCancelEdit").addEventListener("click", resetTodoForm);

document.querySelectorAll(".chip").forEach((chip) => {
  chip.addEventListener("click", () => {
    document.querySelectorAll(".chip").forEach((c) => c.classList.remove("active"));
    chip.classList.add("active");
    state.status = chip.dataset.status;
    state.page = 0;
    loadTodos();
  });
});
$("filterCategory").addEventListener("change", (e) => { state.category = e.target.value; state.page = 0; loadTodos(); });
$("filterPriority").addEventListener("change", (e) => { state.priority = e.target.value; state.page = 0; loadTodos(); });
$("filterTag").addEventListener("change", (e) => { state.tagId = e.target.value; state.page = 0; loadTodos(); });
$("sortSelect").addEventListener("change", (e) => { state.sort = e.target.value; state.page = 0; loadTodos(); });

let searchTimer = null;
$("todoSearch").addEventListener("input", (e) => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => { state.search = e.target.value.trim(); state.page = 0; loadTodos(); }, 300);
});

/* Pagination */
$("prevPageBtn").addEventListener("click", () => { if (state.page > 0) { state.page--; loadTodos(); } });
$("nextPageBtn").addEventListener("click", () => { if (state.page < state.totalPages - 1) { state.page++; loadTodos(); } });
$("pageSize").addEventListener("change", (e) => { state.pageSize = Number(e.target.value); state.page = 0; loadTodos(); });

/* CSV export */
$("exportCsvBtn").addEventListener("click", async () => {
  try {
    let blob;
    if (isGuest()) {
      const q = (v) => '"' + String(v ?? "").replace(/"/g, '""') + '"';
      const lines = ["ID,Title,Description,Category,Due Date,Priority,Status,Recurrence,Tags,Steps"];
      for (const t of guestLoad().todos) {
        const steps = t.steps || [];
        const progress = steps.length ? steps.filter((s) => s.done).length + "/" + steps.length : "";
        lines.push([t.id, q(t.title), q(t.description || ""), q(t.category || ""), t.dueDate || "",
          t.priority, t.status, t.recurrence || "NONE", q((t.tags || []).map((x) => x.name).join("; ")), progress].join(","));
      }
      blob = new Blob([lines.join("\n")], { type: "text/csv" });
    } else {
      const res = await fetch("/api/todos/export.csv", {
        headers: { "Authorization": "Bearer " + state.token }
      });
      if (!res.ok) throw new Error("Export failed (" + res.status + ")");
      blob = await res.blob();
    }
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = "my-todos.csv";
    a.click();
    URL.revokeObjectURL(url);
    toast("CSV downloaded.", "ok");
  } catch (err) { toast(err.message, "err"); }
});

/* ---------- Reminders ---------- */

async function loadReminders() {
  const r = await fetchReminders();
  fillTodaySteps(r.todaySteps || []);
  fillReminderSection("remOverdue", "remOverdueEmpty", r.overdue.map(decorate));
  fillReminderSection("remToday", "remTodayEmpty", r.dueToday.map(decorate));
  fillReminderSection("remUpcoming", "remUpcomingEmpty", r.upcoming.map(decorate));
}

/** Today's pending steps in time order, each with its own checkbox. */
function fillTodaySteps(todaySteps) {
  const box = $("remTodaySteps");
  box.innerHTML = "";
  $("remTodayStepsEmpty").classList.toggle("hidden", todaySteps.length > 0);
  for (const s of todaySteps) {
    const row = document.createElement("div");
    row.className = "today-step";
    row.innerHTML = `
      <label>
        <input type="checkbox" class="today-step-check">
        ${s.time ? `<span class="step-time">${esc(s.time)}</span>` : ""}
        <span class="step-title">${esc(s.stepTitle)}</span>
        <span class="hint">(${esc(s.taskTitle)})</span>
      </label>`;
    const check = row.querySelector(".today-step-check");
    check.addEventListener("change", async () => {
      if (check.disabled) return;
      check.disabled = true;
      try {
        await dataToggleStep(s.taskId, s.stepId);
        setTimeout(() => { loadReminders(); loadTodos(); }, 180);
      } catch (err) {
        check.disabled = false;
        check.checked = false;
        toast(err.message, "err");
      }
    });
    box.appendChild(row);
  }
}

function fillReminderSection(listId, emptyId, tasks) {
  const box = $(listId);
  box.innerHTML = "";
  $(emptyId).classList.toggle("hidden", tasks.length > 0);
  for (const t of tasks) {
    box.appendChild(taskElement(t, () => { loadReminders(); loadTodos(); }));
  }
}

/* ---------- Calendar (month grid) ---------- */

const MONTH_NAMES = ["January", "February", "March", "April", "May", "June",
  "July", "August", "September", "October", "November", "December"];

async function loadCalendar() {
  state.calTasks = (await fetchAllTodos()).filter((t) => t.dueDate);
  renderCalendar();
}

function tasksOn(dateStr) {
  return state.calTasks.filter((t) => t.dueDate === dateStr);
}

function renderCalendar() {
  const y = state.calYear, m = state.calMonth;
  $("calMonthLabel").textContent = MONTH_NAMES[m] + " " + y;
  const grid = $("calendarGrid");
  grid.innerHTML = "";

  const first = new Date(y, m, 1);
  const startOffset = (first.getDay() + 6) % 7; // Monday = 0
  const start = new Date(y, m, 1 - startOffset);
  const today = todayStr();

  for (let i = 0; i < 42; i++) {
    const d = new Date(start.getFullYear(), start.getMonth(), start.getDate() + i);
    const ds = todayStr(d);
    const dayTasks = tasksOn(ds);
    const cell = document.createElement("div");
    cell.dataset.date = ds;
    cell.className = "cal-cell"
      + (d.getMonth() !== m ? " other-month" : "")
      + (ds === today ? " today" : "")
      + (ds === state.calSelected ? " selected" : "")
      + (dayTasks.some((t) => t.overdue) ? " has-overdue" : "");
    const dots = dayTasks.slice(0, 4).map((t) =>
      `<span class="dot ${t.done ? "dot-done" : t.priority === "HIGH" ? "dot-high" : t.priority === "LOW" ? "dot-low" : "dot-med"}"></span>`).join("");
    cell.innerHTML = `<span class="cal-daynum">${d.getDate()}</span>` +
      (dayTasks.length ? `<span class="cal-count">${dayTasks.length}</span>` : "") +
      `<div class="cal-dots">${dots}</div>`;
    cell.title = dayTasks.length ? dayTasks.length + " task(s) - click to view" : "Click to add a task";
    cell.addEventListener("click", () => {
      state.calSelected = ds;
      if (d.getMonth() !== m) { state.calYear = d.getFullYear(); state.calMonth = d.getMonth(); }
      renderCalendar();
    });
    grid.appendChild(cell);
  }
  renderCalDayPanel();
}

function renderCalDayPanel() {
  const ds = state.calSelected;
  const d = new Date(ds + "T00:00:00");
  $("calDayTitle").textContent = d.toLocaleDateString(undefined,
    { weekday: "long", day: "numeric", month: "long", year: "numeric" });
  const tasks = tasksOn(ds);
  const box = $("calDayTasks");
  box.innerHTML = "";
  $("calDayEmpty").classList.toggle("hidden", tasks.length > 0);
  for (const t of tasks) {
    box.appendChild(taskElement(t, () => { loadCalendar(); loadTodos(); }));
  }
}

$("calPrevBtn").addEventListener("click", () => {
  state.calMonth--;
  if (state.calMonth < 0) { state.calMonth = 11; state.calYear--; }
  renderCalendar();
});
$("calNextBtn").addEventListener("click", () => {
  state.calMonth++;
  if (state.calMonth > 11) { state.calMonth = 0; state.calYear++; }
  renderCalendar();
});
$("calTodayBtn").addEventListener("click", () => {
  const now = new Date();
  state.calYear = now.getFullYear();
  state.calMonth = now.getMonth();
  state.calSelected = todayStr();
  renderCalendar();
});

$("calQuickAdd").addEventListener("submit", async (e) => {
  e.preventDefault();
  const title = $("calQuickTitle").value.trim();
  if (!title) return;
  try {
    await dataCreateTodo({
      title, description: null, category: null, dueDate: state.calSelected,
      priority: $("calQuickPriority").value, status: "PENDING", recurrence: "NONE", tagIds: []
    });
    $("calQuickTitle").value = "";
    toast("Task added for " + state.calSelected + ".", "ok");
    loadCalendar();
    loadTodos();
  } catch (err) { toast(err.message, "err"); }
});

/* ---------- Notes ---------- */

async function loadNotes() {
  const raw = await fetchNotes();
  // Logged in: decrypt locally (locked notes stay placeholders).
  const notes = isGuest()
    ? raw.map((n) => ({ ...n, locked: false }))
    : await Promise.all(raw.map(toDisplayNote));
  state.notesCache = notes;
  const grid = $("noteList");
  grid.innerHTML = "";
  $("noteEmpty").classList.toggle("hidden", notes.length > 0);
  for (const n of notes) {
    const div = document.createElement("div");
    const when = n.createdAt ? String(n.createdAt).replace("T", " ").slice(0, 16) : "";
    if (n.locked) {
      div.className = "note locked-note";
      div.innerHTML = `
        <span class="note-badge locked">🔒 Locked note</span>
        <h4>Encrypted note</h4>
        <p>Enter your recovery code above to unlock this note.</p>
        <div class="note-date">${esc(when)}</div>
        <div class="task-actions">
          <button class="btn small danger del">Delete</button>
        </div>`;
    } else {
      div.className = "note";
      const badge = isGuest() ? "" : n.plain
        ? `<span class="note-badge">Not encrypted yet</span>`
        : `<span class="note-badge">🔒 Encrypted</span>`;
      div.innerHTML = `
        ${badge}
        <h4>${esc(n.title)}</h4>
        <p>${esc(n.content || "")}</p>
        <div class="task-actions">
          <button class="btn small edit">Edit</button>
          <button class="btn small danger del">Delete</button>
        </div>`;
      div.querySelector(".edit").addEventListener("click", () => {
        state.editingNoteId = n.id;
        $("noteTitle").value = n.title;
        $("noteContent").value = n.content || "";
        $("noteFormTitle").textContent = "Edit note";
        $("noteSubmit").textContent = "Save Changes";
        $("noteCancelEdit").classList.remove("hidden");
        goToTab("notes");
        $("noteTitle").focus();
      });
    }
    div.querySelector(".del").addEventListener("click", async () => {
      if (confirm("Delete this note?")) {
        try { await dataDeleteNote(n.id); loadNotes(); toast("Note deleted.", "ok"); }
        catch (err) { toast(err.message, "err"); }
      }
    });
    grid.appendChild(div);
  }
  renderNotesCryptoBanner();
}

function resetNoteForm() {
  state.editingNoteId = null;
  $("noteForm").reset();
  $("noteFormTitle").textContent = "Add a note";
  $("noteSubmit").textContent = "Add Note";
  $("noteCancelEdit").classList.add("hidden");
}

$("noteForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!isGuest() && state.notesKeys && state.notesKeys.hasKeys && !state.dek) {
    toast("Your notes are locked — unlock them above before adding or editing notes.", "err");
    return;
  }
  const payload = {
    title: $("noteTitle").value.trim(),
    content: $("noteContent").value.trim() || null
  };
  try {
    if (state.editingNoteId) {
      await dataUpdateNote(state.editingNoteId, payload);
      toast("Note saved.", "ok");
    } else {
      await dataCreateNote(payload);
      toast("Note added.", "ok");
    }
    resetNoteForm();
    loadNotes();
  } catch (err) { toast(err.message, "err"); }
});
$("noteCancelEdit").addEventListener("click", resetNoteForm);

/* ---------- Activity ---------- */

function activityHtml(a, showUser) {
  const when = a.createdAt ? a.createdAt.replace("T", " ").slice(0, 16) : "";
  return `<div class="activity-item">
    <span class="when">${esc(when)}</span>
    ${showUser ? `<span class="who">${esc(a.username)}</span>` : ""}
    <span class="activity-action">${esc(a.action)}</span>
    <span>${esc(a.details || "")}</span>
  </div>`;
}

async function loadActivity() {
  let items;
  if (isGuest()) {
    items = guestLoad().activity;
  } else {
    items = await api("/api/activity?limit=30");
  }
  $("activityList").innerHTML = items.map((a) => activityHtml(a, false)).join("");
  $("activityEmpty").classList.toggle("hidden", items.length > 0);
}

async function loadAdminActivity() {
  const items = await api("/api/admin/activity?limit=30");
  $("adminActivityList").innerHTML = items.map((a) => activityHtml(a, true)).join("");
}

/* ---------- Profile ---------- */

function renderProfile() {
  const u = state.user;
  const joined = u.createdAt ? u.createdAt.slice(0, 10) : "";
  $("profileInfo").innerHTML = `
    <div><strong>Username:</strong> ${esc(u.username)}</div>
    <div><strong>Full name:</strong> ${esc(u.fullName || "-")}</div>
    <div><strong>Email:</strong> ${esc(u.email || "-")}</div>
    <div><strong>Role:</strong> ${esc(u.role)}</div>
    <div><strong>Account status:</strong> <span class="status-badge ${esc(u.status)}">${esc(u.status)}</span></div>
    <div><strong>Member since:</strong> ${esc(joined)}</div>`;
  $("profileUsername").value = u.username || "";
  $("profileFullName").value = u.fullName || "";
  $("profileEmail").value = u.email || "";
  loadSecurityInfo();
}

async function loadSecurityInfo() {
  try {
    const info = await api("/api/auth/security");
    const notesLine = info.notesKeysReady
      ? (info.notesRecoveryReady
        ? "on (password + recovery-code wraps stored; the server cannot read your notes)"
        : "on, but the recovery-code wrap is missing — finish it in the Notes tab")
      : "not set up yet — turn it on in the Notes tab";
    $("securityInfo").innerHTML = info.securityQuestion
      ? `<div><strong>Security question:</strong> ${esc(info.securityQuestion)}</div>
         <div><strong>Recovery code:</strong> ${info.hasRecoveryCode ? "set (8 digits, hidden — it can never be reset)" : "not set"}</div>
         <div><strong>Trusted contact:</strong> ${info.trustedContactUsername ? esc(info.trustedContactUsername) : "none"}</div>
         <div><strong>Notes encryption:</strong> ${esc(notesLine)}</div>`
      : `<div>No security question set yet. Set one below so you can reset a forgotten password yourself.</div>`;
    $("tcUsername").value = info.trustedContactUsername || "";
    if (info.securityQuestion) {
      const sel = $("secQuestionSelect");
      if (SECURITY_QUESTIONS.includes(info.securityQuestion)) {
        sel.value = info.securityQuestion;
        $("secQuestionCustom").classList.add("hidden");
      } else {
        sel.value = CUSTOM_QUESTION;
        $("secQuestionCustom").value = info.securityQuestion;
        $("secQuestionCustom").classList.remove("hidden");
      }
    }
  } catch (e) { /* profile still works without it */ }
  loadContactInbox();
}

function resetReqHtml(r, opts) {
  const approvals = [];
  approvals.push(r.adminApprovedBy ? "Admin: " + esc(r.adminApprovedBy) + " ✓" : "Admin: pending");
  approvals.push(r.trustedContactUsername
    ? (r.contactApprovedBy ? "Contact (" + esc(r.trustedContactUsername) + "): ✓"
      : "Contact (" + esc(r.trustedContactUsername) + "): pending")
    : "No trusted contact");
  if (r.inPersonVerified) approvals.push("In-person verified ✓");
  if (r.delayEndsAt) approvals.push("Delay ends " + esc(String(r.delayEndsAt).replace("T", " ").slice(0, 16)));
  const created = r.createdAt ? String(r.createdAt).replace("T", " ").slice(0, 16) : "";
  return `
    <div class="reset-req-item" data-req-id="${r.id}">
      <div><strong>${esc(r.fullName || r.username)}</strong> (@${esc(r.username)})
        <span class="req-status ${esc(r.status)}">${esc(r.status)}</span></div>
      <div class="sub">Requested ${esc(created)} · ${approvals.join(" · ")}</div>
      <div class="req-actions">
        ${opts.canApprove ? `<label class="inperson"><input type="checkbox" class="inperson-check"> Identity verified in person</label>
        <button type="button" class="btn small approve-req">Approve</button>` : ""}
        ${opts.canCancel ? `<button type="button" class="btn small danger cancel-req">Cancel reset</button>` : ""}
        ${r.status === "READY" ? `<button type="button" class="btn small primary reveal-req">Reveal completion code</button>` : ""}
      </div>
      <div class="revealed-code hidden">
        <div class="code-label">One-time completion code — hand it to the user in person</div>
        <div class="code-value">00000000</div>
        <button type="button" class="btn small copy-code">Copy code</button>
        <p class="hint">Valid 24 hours, single use. Revealing again creates a fresh code.</p>
      </div>
    </div>`;
}

function wireResetReqItem(div, r, approvePath, onDone) {
  const approveBtn = div.querySelector(".approve-req");
  if (approveBtn) approveBtn.addEventListener("click", async () => {
    try {
      const inPerson = div.querySelector(".inperson-check").checked;
      await api(approvePath(r.id), {
        method: "POST", body: JSON.stringify({ inPersonVerified: inPerson })
      });
      toast("Approval recorded.", "ok");
      onDone();
    } catch (err) { toast(err.message, "err"); }
  });
  const cancelBtn = div.querySelector(".cancel-req");
  if (cancelBtn) cancelBtn.addEventListener("click", async () => {
    if (!confirm(`Cancel the password reset for "${r.username}"?`)) return;
    try {
      await api(`/api/admin/reset-requests/${r.id}/cancel`, { method: "POST" });
      toast("Reset cancelled.", "ok");
      onDone();
    } catch (err) { toast(err.message, "err"); }
  });
  const revealBtn = div.querySelector(".reveal-req");
  if (revealBtn) revealBtn.addEventListener("click", async () => {
    try {
      const data = await api(`/api/auth/reset-requests/${r.id}/reveal-code`, { method: "POST" });
      const box = div.querySelector(".revealed-code");
      box.querySelector(".code-value").textContent = data.completionCode;
      box.classList.remove("hidden");
    } catch (err) { toast(err.message, "err"); }
  });
  const copyBtn = div.querySelector(".copy-code");
  if (copyBtn) copyBtn.addEventListener("click", (e) =>
    copyText(div.querySelector(".code-value").textContent.trim(), e.currentTarget));
}

async function loadContactInbox() {
  if (isGuest()) return;
  try {
    const items = await api("/api/auth/reset-requests/contact-inbox");
    const pending = items.filter((r) => r.status === "PENDING_APPROVALS" && !r.contactApprovedBy);
    $("contactInboxCount").textContent = pending.length;
    const box = $("contactInboxList");
    box.innerHTML = "";
    $("contactInboxEmpty").classList.toggle("hidden", items.length > 0);
    for (const r of items) {
      const div = document.createElement("div");
      div.innerHTML = resetReqHtml(r, {
        canApprove: r.status === "PENDING_APPROVALS" && !r.contactApprovedBy,
        canCancel: false
      });
      wireResetReqItem(div.firstElementChild, r,
        (id) => `/api/auth/reset-requests/${id}/contact-approve`, loadContactInbox);
      box.appendChild(div.firstElementChild);
    }
  } catch (e) { /* inbox is best-effort */ }
}

$("trustedContactForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("tcMsg").textContent = "";
  $("tcError").textContent = "";
  try {
    await api("/api/auth/security/trusted-contact", {
      method: "PUT",
      body: JSON.stringify({
        currentPassword: $("tcCurrentPassword").value,
        trustedContactUsername: $("tcUsername").value.trim() || null
      })
    });
    $("tcCurrentPassword").value = "";
    $("tcMsg").textContent = "Trusted contact saved.";
    toast("Trusted contact saved.", "ok");
    loadSecurityInfo();
    refreshMe();
  } catch (err) {
    $("tcError").textContent = err.message;
    toast(err.message, "err");
  }
});

$("securityForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("securityMsg").textContent = "";
  $("securityError").textContent = "";
  const question = chosenQuestion("secQuestionSelect", "secQuestionCustom");
  if (!question || question.length < 5) {
    $("securityError").textContent = "Please write your security question.";
    return;
  }
  try {
    await api("/api/auth/security", {
      method: "PUT",
      body: JSON.stringify({
        currentPassword: $("secCurrentPassword").value,
        securityQuestion: question,
        securityAnswer: $("secAnswer").value.trim()
      })
    });
    $("securityForm").reset();
    $("secQuestionCustom").classList.add("hidden");
    $("securityMsg").textContent = "Security question and answer updated.";
    toast("Security question updated.", "ok");
    loadSecurityInfo();
  } catch (err) {
    $("securityError").textContent = err.message;
    toast(err.message, "err");
  }
});

// There is deliberately no "regenerate recovery code" here: the
// code is the notes-encryption code, issued once, and can never
// be reset or re-issued by anyone.

$("profileForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("profileMsg").textContent = "";
  $("profileError").textContent = "";
  try {
    const updated = await api("/api/auth/profile", {
      method: "PUT",
      body: JSON.stringify({
        username: $("profileUsername").value.trim(),
        fullName: $("profileFullName").value.trim(),
        email: $("profileEmail").value.trim() || null
      })
    });
    state.user = updated;
    localStorage.setItem("todoUser", JSON.stringify(state.user));
    renderProfile();
    $("whoami").textContent = (updated.fullName || updated.username) + " (" + updated.username + " · " + updated.role + ")";
    $("profileMsg").textContent = "Profile saved. You are still logged in.";
    toast("Profile saved.", "ok");
  } catch (err) {
    $("profileError").textContent = err.message;
    toast(err.message, "err");
  }
});

$("passwordForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("passwordMsg").textContent = "";
  const newPassword = $("newPassword2").value;
  try {
    await api("/api/auth/change-password", {
      method: "POST",
      body: JSON.stringify({
        currentPassword: $("currentPassword").value,
        newPassword
      })
    });
    // Rewrap the notes key with the new password (the recovery
    // code wrap never changes). If this fails, the notes stay
    // locked until the recovery code unlocks them.
    if (state.dek && state.notesKeys && state.notesKeys.hasKeys) {
      try {
        const wrapped = await wrapDek(state.dek, newPassword, state.notesKeys.salt);
        state.notesKeys = await api("/api/auth/notes-keys/rewrap-password", {
          method: "PUT", body: JSON.stringify({ wrappedKey: wrapped })
        });
      } catch (err) {
        toast("Password changed, but the notes-key rewrap failed — unlock your notes with your recovery code in the Notes tab.", "err");
      }
    }
    state.loginPassword = newPassword;
    $("passwordMsg").textContent = "Password changed successfully.";
    $("passwordForm").reset();
    toast("Password changed.", "ok");
  } catch (err) { toast(err.message, "err"); }
});

/* ---------- Admin ---------- */

async function loadAdminStats() {
  const s = await api("/api/admin/stats");
  animateNumber($("aStatUsers"), s.totalUsers);
  animateNumber($("aStatAdmins"), s.adminCount);
  animateNumber($("aStatActive"), s.activeCount);
  animateNumber($("aStatPending"), s.pendingCount);
  animateNumber($("aStatRejected"), s.rejectedCount);
  animateNumber($("aStatDisabled"), s.disabledCount);
  animateNumber($("aStatTodos"), s.totalTodos);
  animateNumber($("aStatDone"), s.completedTodos);
  $("aStatPercent").textContent = s.completionPercent + "%";
  animateNumber($("aStatNotes"), s.totalNotes);
}

async function loadPending() {
  const pending = await api("/api/admin/pending");
  $("pendingCount").textContent = pending.length;
  const box = $("pendingList");
  box.innerHTML = "";
  $("pendingEmpty").classList.toggle("hidden", pending.length > 0);
  for (const u of pending) {
    const div = document.createElement("div");
    div.className = "pending-item";
    const joined = u.createdAt ? u.createdAt.slice(0, 10) : "";
    div.innerHTML = `
      <div class="pending-info">
        <strong>${esc(u.fullName || u.username)}</strong> (@${esc(u.username)})
        <div class="sub">${esc(u.email || "no email")} · registered ${esc(joined)}</div>
      </div>
      <div class="task-actions">
        <button class="btn small approve">Approve</button>
        <button class="btn small danger reject">Reject</button>
      </div>`;
    div.querySelector(".approve").addEventListener("click", async () => {
      try {
        await api(`/api/admin/users/${u.id}/approve`, { method: "POST" });
        $("adminMsg").textContent = `Approved "${u.username}" - they can log in now.`;
        refreshAdmin();
      } catch (err) { toast(err.message, "err"); }
    });
    div.querySelector(".reject").addEventListener("click", async () => {
      if (confirm(`Reject account "${u.username}"? They will not be able to log in.`)) {
        try {
          await api(`/api/admin/users/${u.id}/reject`, { method: "POST" });
          $("adminMsg").textContent = `Rejected "${u.username}".`;
          refreshAdmin();
        } catch (err) { toast(err.message, "err"); }
      }
    });
    box.appendChild(div);
  }
}

function statusActions(u) {
  if (u.id === state.user.id) return `<span class="hint">(you)</span>`;
  let html = "";
  if (u.status === "PENDING") {
    html += `<button class="btn small approve">Approve</button><button class="btn small danger reject">Reject</button>`;
  } else if (u.status === "ACTIVE") {
    html += `<button class="btn small disable">Disable</button>`;
  } else if (u.status === "DISABLED") {
    html += `<button class="btn small enable">Enable</button>`;
  }
  html += `<button class="btn small unlockreset" title="Clear the forgot-password lockout (never touches the password)">Unlock reset tries</button>`;
  html += `<button class="btn small danger del">Remove</button>`;
  return html;
}

async function loadUsers() {
  const users = await api("/api/admin/users");
  const body = $("userTableBody");
  body.innerHTML = "";
  for (const u of users) {
    const tr = document.createElement("tr");
    const joined = u.createdAt ? u.createdAt.slice(0, 10) : "";
    const isSelf = u.id === state.user.id;
    const roleCell = isSelf
      ? `<span class="role-badge ${esc(u.role)}">${esc(u.role)}</span>`
      : `<select class="role-select" title="Change role">
           <option value="USER" ${u.role === "USER" ? "selected" : ""}>USER</option>
           <option value="ADMIN" ${u.role === "ADMIN" ? "selected" : ""}>ADMIN</option>
         </select>`;
    tr.innerHTML = `
      <td>${u.id}</td>
      <td>${esc(u.username)}</td>
      <td>${esc(u.fullName || "")}</td>
      <td>${esc(u.email || "")}</td>
      <td>${roleCell}</td>
      <td><span class="status-badge ${esc(u.status)}">${esc(u.status)}</span></td>
      <td>${u.todoCount}</td>
      <td>${u.noteCount}</td>
      <td>${esc(joined)}</td>
      <td class="task-actions">${statusActions(u)}</td>`;

    const roleSelect = tr.querySelector(".role-select");
    if (roleSelect) roleSelect.addEventListener("change", async () => {
      const newRole = roleSelect.value;
      const verb = newRole === "ADMIN" ? "Make" : "Demote";
      if (!confirm(`${verb} "${u.username}" ${newRole === "ADMIN" ? "an ADMIN" : "a normal USER"}?`)) {
        roleSelect.value = u.role;
        return;
      }
      try {
        await api(`/api/admin/users/${u.id}/role`, { method: "PUT", body: JSON.stringify({ role: newRole }) });
        $("adminMsg").textContent = `"${u.username}" is now ${newRole}.`;
        toast(`"${u.username}" is now ${newRole}.`, "ok");
        refreshAdmin();
      } catch (err) { roleSelect.value = u.role; toast(err.message, "err"); }
    });

    const unlockBtn = tr.querySelector(".unlockreset");
    if (unlockBtn) unlockBtn.addEventListener("click", async () => {
      try {
        const res = await api(`/api/admin/users/${u.id}/unlock-reset`, { method: "POST" });
        $("adminMsg").textContent = res.message + ` (${u.username})`;
        toast("Reset tries unlocked for " + u.username + ".", "ok");
        refreshAdmin();
      } catch (err) { toast(err.message, "err"); }
    });

    const approveBtn = tr.querySelector(".approve");
    if (approveBtn) approveBtn.addEventListener("click", async () => {
      try {
        await api(`/api/admin/users/${u.id}/approve`, { method: "POST" });
        $("adminMsg").textContent = `Approved "${u.username}".`;
        refreshAdmin();
      } catch (err) { toast(err.message, "err"); }
    });
    const rejectBtn = tr.querySelector(".reject");
    if (rejectBtn) rejectBtn.addEventListener("click", async () => {
      if (confirm(`Reject account "${u.username}"?`)) {
        try {
          await api(`/api/admin/users/${u.id}/reject`, { method: "POST" });
          $("adminMsg").textContent = `Rejected "${u.username}".`;
          refreshAdmin();
        } catch (err) { toast(err.message, "err"); }
      }
    });
    const disableBtn = tr.querySelector(".disable");
    if (disableBtn) disableBtn.addEventListener("click", async () => {
      try {
        await api(`/api/admin/users/${u.id}/enabled`, { method: "PUT", body: JSON.stringify({ enabled: false }) });
        $("adminMsg").textContent = `Disabled "${u.username}".`;
        refreshAdmin();
      } catch (err) { toast(err.message, "err"); }
    });
    const enableBtn = tr.querySelector(".enable");
    if (enableBtn) enableBtn.addEventListener("click", async () => {
      try {
        await api(`/api/admin/users/${u.id}/enabled`, { method: "PUT", body: JSON.stringify({ enabled: true }) });
        $("adminMsg").textContent = `Enabled "${u.username}".`;
        refreshAdmin();
      } catch (err) { toast(err.message, "err"); }
    });
    const delBtn = tr.querySelector(".del");
    if (delBtn) delBtn.addEventListener("click", async () => {
      if (confirm(`Remove user "${u.username}" and all their data?`)) {
        try {
          await api(`/api/admin/users/${u.id}`, { method: "DELETE" });
          $("adminMsg").textContent = "User removed.";
          refreshAdmin();
        } catch (err) { toast(err.message, "err"); }
      }
    });
    body.appendChild(tr);
  }
}

async function loadResetQueue() {
  try {
    const items = await api("/api/admin/reset-requests");
    const active = items.filter((r) =>
      ["PENDING_APPROVALS", "DELAY", "READY"].includes(r.status));
    $("resetQueueCount").textContent = active.length;
    const box = $("resetQueueList");
    box.innerHTML = "";
    $("resetQueueEmpty").classList.toggle("hidden", items.length > 0);
    for (const r of items) {
      const div = document.createElement("div");
      div.innerHTML = resetReqHtml(r, {
        canApprove: r.status === "PENDING_APPROVALS" && !r.adminApprovedBy,
        canCancel: ["PENDING_APPROVALS", "DELAY", "READY"].includes(r.status)
      });
      wireResetReqItem(div.firstElementChild, r,
        (id) => `/api/admin/reset-requests/${id}/approve`, loadResetQueue);
      box.appendChild(div.firstElementChild);
    }
  } catch (e) { /* queue is best-effort */ }
}

function refreshAdmin() {
  loadPending();
  loadUsers();
  loadAdminStats();
  loadAdminActivity();
  loadResetQueue();
}

$("userForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("adminMsg").textContent = "";
  try {
    await api("/api/admin/users", {
      method: "POST",
      body: JSON.stringify({
        username: $("newUsername").value.trim(),
        password: $("newPassword").value,
        fullName: $("newFullName").value.trim() || null,
        email: $("newEmail").value.trim() || null,
        role: $("newRole").value
      })
    });
    $("adminMsg").textContent = "User created (active immediately).";
    $("userForm").reset();
    refreshAdmin();
    toast("User created.", "ok");
  } catch (err) { toast(err.message, "err"); }
});

/* ---------- Start: guest-first ---------- */

guestSeedIfFirstVisit();
if (state.token && state.user) {
  api("/api/auth/me")
    .then(async (me) => {
      state.user = me;
      showApp();
      // No password in memory after a page reload: notes stay
      // locked until unlocked in the Notes tab (by design).
      await initNotesCrypto(null);
      await claimGuestData();
      renderResetBanners();
    })
    .catch(() => enterGuestMode(true));
} else {
  showApp();
}
