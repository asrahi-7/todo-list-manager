#!/usr/bin/env python3
"""Generate class diagram + code screenshot images for the web report."""
from PIL import Image, ImageDraw, ImageFont
import os

OUT = os.path.dirname(os.path.abspath(__file__))
SERIF = "/usr/share/fonts/truetype/liberation/LiberationSerif-Regular.ttf"
SERIFB = "/usr/share/fonts/truetype/liberation/LiberationSerif-Bold.ttf"
MONO = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"
MONOB = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf"

def font(p, s):
    return ImageFont.truetype(p, s)

# ---------------- Class / layer diagram ----------------
W, H = 1700, 1240
img = Image.new("RGB", (W, H), "white")
d = ImageDraw.Draw(img)
title_f = font(SERIFB, 30)
head_f = font(SERIFB, 24)
body_f = font(SERIF, 21)
small_f = font(SERIF, 19)

def box(x, y, w, h, title, lines, title_size=24):
    d.rectangle([x, y, x + w, y + h], outline="black", width=2)
    tf = font(SERIFB, title_size)
    tw = d.textlength(title, font=tf)
    d.text((x + (w - tw) / 2, y + 8), title, font=tf, fill="black")
    d.line([x, y + 46, x + w, y + 46], fill="black", width=1)
    yy = y + 54
    for ln in lines:
        d.text((x + 12, yy), ln, font=body_f, fill="black")
        yy += 27

def arrow(x1, y1, x2, y2, label=""):
    d.line([x1, y1, x2, y2], fill="black", width=2)
    d.polygon([(x2, y2), (x2 - 7, y2 - 14), (x2 + 7, y2 - 14)], fill="black")
    if label:
        d.text((x2 + 12, (y1 + y2) / 2 - 12), label, font=small_f, fill="black")

t = "Layered Architecture and Main Classes"
d.text(((W - d.textlength(t, font=title_f)) / 2, 16), t, font=title_f, fill="black")

# Presentation row
box(60, 70, 760, 150, "Browser (Front End)", [
    "index.html - HTML, CSS, JavaScript",
    "WebCrypto: AES-GCM notes encryption",
    "Guest data in localStorage"])
box(880, 70, 760, 150, "Controller Layer (REST API)", [
    "AuthController, TodoController, NoteController",
    "TagController, AdminController, SearchController",
    "ActivityController, GuestController"])
arrow(820, 145, 880, 145)
d.text((806, 118), "JSON", font=small_f, fill="black")

# Service row
box(60, 280, 1580, 210, "Service Layer (interfaces + implementations)", [
    "AuthService, TodoService, NoteService, TagService, SearchService, ActivityService",
    "PasswordResetService, ResetRequestService, NotesKeyService, GuestClaimService, AdminService",
    "SecurityUtil (JWT, BCrypt)        ResetDelayGuard (delay window check)",
    "GlobalExceptionHandler - one place converts exceptions to clean error replies"])
arrow(1260, 220, 1260, 280, "calls")

# Repository + entities row
box(60, 550, 760, 190, "Repository Layer (Spring Data JPA)", [
    "UserRepository, TodoRepository, NoteRepository",
    "TagRepository, ActivityRepository",
    "PasswordResetTokenRepository, ResetRequestRepository"])
box(880, 550, 760, 190, "Entity Classes (inherit BaseEntity)", [
    "AppUser, TodoItem, Note, Tag, Step",
    "ActivityLog, PasswordResetToken, ResetRequest",
    "Enums: Role, AccountStatus, Priority, TaskStatus,",
    "Recurrence, ResetRequestStatus, ActivityAction"])
arrow(440, 490, 440, 550, "queries")
arrow(1260, 490, 1260, 550, "manages")

# Database row
box(460, 800, 780, 130, "Database", [
    "PostgreSQL on Neon (live site)",
    "H2 in-memory database (local run and tests)"])
arrow(440, 740, 700, 800)
arrow(1260, 740, 1000, 800)

# Relationships note
d.rectangle([60, 975, 1640, 1195], outline="black", width=2)
d.text((80, 990), "Main relationships", font=head_f, fill="black")
rels = [
    "AppUser 1 ---- * TodoItem, Note, Tag, ActivityLog   (every record belongs to one user)",
    "TodoItem 1 ---- * Step   (a task can be split into timed steps)      TodoItem * ---- * Tag",
    "AppUser 1 ---- * PasswordResetToken, ResetRequest   (reset flow records)",
    "AppUser * ---- 1 AppUser   (trusted contact for the supervised reset)",
]
yy = 1030
for r in rels:
    d.text((80, yy), r, font=body_f, fill="black")
    yy += 32

img.save(os.path.join(OUT, "class-diagram.png"))
print("class-diagram.png done")

# ---------------- Code screenshot ----------------
src = os.path.expanduser("~/workspace/oop-project/todo-web/src/main/java/com/nova/todomanager/service/ResetRequestServiceImpl.java")
lines = open(src).read().splitlines()[257:301]  # adminApprove method
lines = [ln for ln in lines if not ln.strip().startswith("//")]
header = "ResetRequestServiceImpl.java - adminApprove() (supervised password reset)"
cf = font(MONO, 21)
hf = font(MONOB, 22)
lh = 27
pad = 24
maxw = max(d.textlength(header, font=hf), max(d.textlength(ln, font=cf) for ln in lines))
CW = int(maxw + pad * 2)
CH = int(70 + lh * len(lines) + pad)
cimg = Image.new("RGB", (CW, CH), "white")
cd = ImageDraw.Draw(cimg)
cd.rectangle([2, 2, CW - 3, CH - 3], outline="black", width=2)
cd.text((pad, 16), header, font=hf, fill="black")
cd.line([0, 56, CW, 56], fill="black", width=1)
yy = 68
for ln in lines:
    cd.text((pad, yy), ln, font=cf, fill="black")
    yy += lh
cimg.save(os.path.join(OUT, "code-reset-approve.png"))
print("code-reset-approve.png done", CW, CH)
