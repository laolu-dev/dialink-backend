#!/usr/bin/env python3
"""End-to-end smoke test of a deployed Dialink API (dev by default).

Walks every live flow as real HTTP calls: invites, MFA, passwords, Google
sign-in, provider setup and search, booking, idempotency, limits, free slots,
rescheduling, the appointment lifecycle and its audit trail, patient profiles,
who-sees-what, and suspending accounts. Prints one PASS/FAIL line per check and
exits non-zero if any check fails.

Usage (from the repo root):
    python3 scripts/smoke-dev.py                       # dialink-backend-dev.vercel.app
    python3 scripts/smoke-dev.py --base-url http://localhost:8080

It asks for an ADMIN email and password in the terminal (the password is not
echoed and never printed), then for the admin's current authenticator code.
The admin must have set up MFA first (scripts/mfa-setup.py). The synthetic
providers it creates are enrolled in MFA by the script itself. Nothing secret is written to the output, so the
results can be shared. Every run creates new synthetic accounts named
smoke-<run>-...@example.com with dummy data. At the end the admin deactivates
them, so they cannot sign in again; they stay in the database (soft delete
only). Never run it where real patients exist: it
refuses production-looking hosts.

Standard library only. On macOS use /usr/bin/python3 if another Python
reports certificate errors.
"""

import argparse
import base64
import datetime
import getpass
import hashlib
import hmac
import json
import os
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zoneinfo

DEFAULT_BASE = "https://dialink-backend-dev.vercel.app"
ALLOWED_HOSTS = {"dialink-backend-dev.vercel.app", "localhost", "127.0.0.1"}
ZONE = "Africa/Lagos"
PASSWORD = "smoke test password " + uuid.uuid4().hex[:8]  # for the synthetic accounts only


class Api:
    def __init__(self, base):
        self.base = base.rstrip("/") + "/api/v1"

    def call(self, method, path, token=None, body=None, headers=None):
        h = {"Content-Type": "application/json", "Accept": "application/json"}
        if token:
            h["Authorization"] = "Bearer " + token
        h.update(headers or {})
        data = json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(self.base + path, method=method, headers=h, data=data)
        try:
            with urllib.request.urlopen(request, timeout=90) as r:
                return Response(r.status, r.headers, r.read())
        except urllib.error.HTTPError as e:
            return Response(e.code, e.headers, e.read())


class Response:
    def __init__(self, status, headers, raw):
        self.status = status
        self.headers = headers
        try:
            self.json = json.loads(raw) if raw else None
        except ValueError:
            self.json = None

    def get(self, *path):
        node = self.json
        for key in path:
            if isinstance(node, dict):
                node = node.get(key)
            elif isinstance(node, list) and isinstance(key, int) and key < len(node):
                node = node[key]
            else:
                return None
        return node

    @property
    def problem(self):
        t = self.get("type") or ""
        return t.rsplit(":", 1)[-1] if t else ""


class Abort(Exception):
    pass


def totp(secret, step):
    """RFC 6238 code, as an authenticator app shows it."""
    key = base64.b32decode(secret + "=" * (-len(secret) % 8))
    digest = hmac.new(key, struct.pack(">Q", step), hashlib.sha1).digest()
    offset = digest[-1] & 15
    return "%06d" % ((struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF) % 1_000_000)


def subject(access_token):
    """The user id inside an access token (read locally, never printed)."""
    payload = access_token.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))["sub"]


class Authenticator:
    """The synthetic providers' authenticator: never reuses a time step, like the server requires."""

    def __init__(self, secret):
        self.secret = secret
        self.last = None

    def code(self):
        step = int(time.time()) // 30
        if self.last is not None and step <= self.last:
            step = self.last + 1
            while step > int(time.time()) // 30 + 1:  # stay inside the server's drift window
                time.sleep(1)
        self.last = step
        return totp(self.secret, step)

    def wrong_code(self):
        now = int(time.time()) // 30
        valid = {totp(self.secret, now + d) for d in range(-2, 3)}
        return next("%06d" % i for i in range(1_000_000) if "%06d" % i not in valid)


class Checks:
    def __init__(self):
        self.passed = 0
        self.failed = []
        self.section = ""

    def start(self, title):
        self.section = title
        print(f"\n{title}")

    def check(self, name, ok, got="", required=False):
        mark = "PASS" if ok else "FAIL"
        print(f"  {mark}  {name}" + ("" if ok else f"  (got {got})"))
        if ok:
            self.passed += 1
        else:
            self.failed.append(f"{self.section}: {name}")
            if required:
                raise Abort(name)
        return ok

    def status(self, name, response, expected, problem=None, required=False):
        ok = response.status == expected and (problem is None or response.problem == problem)
        got = f"{response.status} {response.problem}".strip()
        return self.check(f"{name} -> {expected}" + (f" {problem}" if problem else ""), ok, got, required)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--base-url", default=DEFAULT_BASE)
    args = parser.parse_args()
    host = urllib.parse.urlparse(args.base_url).hostname or ""
    if host not in ALLOWED_HOSTS:
        sys.exit(f"Refusing to run against {host!r}: only {', '.join(sorted(ALLOWED_HOSTS))}. "
                 "This script creates test accounts and must never touch production.")

    api = Api(args.base_url)
    admin_email = os.environ.get("DIALINK_ADMIN_EMAIL") or input("Admin email: ").strip()
    admin_password = getpass.getpass("Admin password (not shown): ")
    run = uuid.uuid4().hex[:6]
    print(f"Smoke test {run} against {args.base_url}")

    c = Checks()
    sessions = []  # refresh tokens of sessions this run created, signed out at the end
    try:
        run_checks(api, c, run, admin_email, admin_password, sessions)
    except Abort as e:
        print(f"\nStopped: a required step failed ({e}).")
    finally:
        admin_password = None
        for refresh in sessions:
            api.call("POST", "/auth/logout", body={"refreshToken": refresh})

    print(f"\n{c.passed} passed, {len(c.failed)} failed (run {run})")
    for name in c.failed:
        print(f"  FAILED: {name}")
    sys.exit(1 if c.failed else 0)


def run_checks(api, c, run, admin_email, admin_password, sessions):
    authenticators = {}  # email -> Authenticator, for providers this run enrolled

    def keep(r):
        if r.get("refreshToken"):
            sessions.append(r.get("refreshToken"))
        return r

    def enrol(email, mfa_token):
        secret = api.call("POST", "/auth/mfa/enroll", body={"mfaToken": mfa_token}).get("secret")
        authenticators[email] = Authenticator(secret)
        return keep(api.call("POST", "/auth/mfa/confirm", body={"mfaToken": mfa_token, "code": authenticators[email].code()}))

    def login(email, password, name, required=True):
        """Signs in, completing MFA for providers and admins; returns the access token."""
        r = keep(api.call("POST", "/auth/login", body={"email": email, "password": password}))
        step = r.get("mfaRequired")
        if step == "ENROLL" and email not in authenticators and email == admin_email:
            raise Abort("the admin has not set up MFA yet: run scripts/mfa-setup.py first")
        if step == "ENROLL":
            r = enrol(email, r.get("mfaToken"))
        elif step == "VERIFY":
            code = authenticators[email].code() if email in authenticators \
                else input("Admin authenticator code: ").strip()
            r = keep(api.call("POST", "/auth/mfa/verify", body={"mfaToken": r.get("mfaToken"), "code": code}))
        c.status(name, r, 200, required=required)
        return r.get("accessToken")

    def email(role):
        return f"smoke-{run}-{role}@example.com"

    # --- accounts ------------------------------------------------------------------
    c.start("Accounts and invites")
    admin = login(admin_email, admin_password, "admin signs in (password and authenticator code)")
    c.status("admin cannot reset their own MFA", api.call("POST", f"/users/{subject(admin)}/mfa/reset", admin), 403)

    def invite_provider(tag, last_name):
        r = api.call("POST", "/users", admin, {"email": email(tag), "firstName": "Smoke", "lastName": last_name, "role": "PROVIDER"})
        c.status(f"admin invites provider {tag}", r, 201, required=True)
        c.check(f"{tag} starts INVITED, with no password", r.get("user", "status") == "INVITED", r.get("user", "status"))
        token = r.get("invite", "token") or (r.get("invite", "acceptUrl") or "").partition("#token=")[2]
        return r.get("user", "id"), token

    dr_id, dr_invite = invite_provider("dr", "Provider")
    c.status("invited provider cannot sign in yet", api.call("POST", "/auth/login", body={"email": email("dr"), "password": PASSWORD}), 401)
    c.status("provider accepts invite", api.call("POST", "/auth/accept-invite", body={"token": dr_invite, "password": PASSWORD}), 204, required=True)
    c.status("invite cannot be used twice", api.call("POST", "/auth/accept-invite", body={"token": dr_invite, "password": PASSWORD}), 400, "invalid-invite")
    dr2_id, dr2_invite = invite_provider("dr2", "Second")
    api.call("POST", "/auth/accept-invite", body={"token": dr2_invite, "password": PASSWORD})

    # --- MFA -----------------------------------------------------------------------
    c.start("MFA (required for providers and admins)")
    r = api.call("POST", "/auth/login", body={"email": email("dr"), "password": PASSWORD})
    c.check("provider's first sign-in asks to set up an authenticator, with no tokens",
            r.status == 200 and r.get("mfaRequired") == "ENROLL" and r.get("accessToken") is None, r.status)
    mfa_token = r.get("mfaToken")
    r = api.call("POST", "/auth/mfa/enroll", body={"mfaToken": mfa_token})
    c.check("enrolment returns a secret and an otpauth:// link",
            r.status == 200 and (r.get("otpauthUri") or "").startswith("otpauth://totp/"), r.status, required=True)
    authenticators[email("dr")] = Authenticator(r.get("secret"))
    c.status("wrong code", api.call("POST", "/auth/mfa/confirm",
                                    body={"mfaToken": mfa_token, "code": authenticators[email("dr")].wrong_code()}), 401, "invalid-mfa-code")
    r = keep(api.call("POST", "/auth/mfa/confirm", body={"mfaToken": mfa_token, "code": authenticators[email("dr")].code()}))
    recovery = r.get("recoveryCodes") or []
    c.check("right code signs in and returns 10 recovery codes", r.status == 200 and r.get("accessToken") and len(recovery) == 10,
            r.status, required=True)
    r = api.call("POST", "/auth/login", body={"email": email("dr"), "password": PASSWORD})
    c.check("next sign-in asks for the code", r.get("mfaRequired") == "VERIFY", r.get("mfaRequired"))
    r = keep(api.call("POST", "/auth/mfa/verify", body={"mfaToken": r.get("mfaToken"), "code": authenticators[email("dr")].code()}))
    c.status("the code signs in", r, 200)
    dr = r.get("accessToken")
    r = keep(api.call("POST", "/auth/mfa/verify", body={"mfaToken": api.call("POST", "/auth/login", body={
        "email": email("dr"), "password": PASSWORD}).get("mfaToken"), "recoveryCode": recovery[0]}))
    c.check("a recovery code signs in once (9 left)", r.status == 200 and r.get("recoveryCodesRemaining") == 9, r.status)
    r = api.call("POST", "/auth/mfa/verify", body={"mfaToken": api.call("POST", "/auth/login", body={
        "email": email("dr"), "password": PASSWORD}).get("mfaToken"), "recoveryCode": recovery[0]})
    c.status("the same recovery code again", r, 401, "invalid-mfa-code")

    r = api.call("POST", "/auth/signup", body={"email": email("p0"), "password": PASSWORD, "firstName": "Smoke", "lastName": "P0"})
    c.status("patient p0 signs up", r, 201, required=True)
    c.check("a new signup's address is not confirmed yet", r.get("emailVerified") is False, r.get("emailVerified"))
    p0 = login(email("p0"), PASSWORD, "p0 signs in before confirming the address")
    c.status("a confirmation link can be requested again",
             api.call("POST", "/auth/verify-email/resend", p0), 204)
    c.status("an unknown confirmation link is refused",
             api.call("POST", "/auth/verify-email", body={"token": "not-a-real-token"}), 400, "invalid-verification-link")
    # Booking needs a confirmed address. The link only reaches an inbox (or, on dev, the log),
    # so the booking patients are invited by the admin instead: accepting an invite confirms it.
    for tag in ("p1", "p2"):
        r = api.call("POST", "/users", admin, {"email": email(tag), "firstName": "Smoke", "lastName": tag.upper(), "role": "PATIENT"})
        c.status(f"admin invites patient {tag}", r, 201, required=True)
        token = r.get("invite", "token") or (r.get("invite", "acceptUrl") or "").partition("#token=")[2]
        c.status(f"patient {tag} accepts the invite", api.call("POST", "/auth/accept-invite",
                                                                body={"token": token, "password": PASSWORD}), 204, required=True)
    p1 = login(email("p1"), PASSWORD, "p1 signs in (mobile)")
    p2 = login(email("p2"), PASSWORD, "p2 signs in (mobile)")
    r = api.call("POST", "/auth/login", body={"email": email("p2"), "password": PASSWORD}, headers={"X-Dialink-Client": "web"})
    cookie = r.headers.get("Set-Cookie") or ""
    c.check("web sign-in sets an HttpOnly, Secure, SameSite=Strict cookie",
            r.status == 200 and all(a in cookie for a in ("dialink_refresh=", "HttpOnly", "Secure", "SameSite=Strict")), r.status)
    c.check("web sign-in keeps the refresh token out of the body", r.status == 200 and r.get("refreshToken") is None)
    if cookie:
        jar = cookie.split(";", 1)[0]
        out = api.call("POST", "/auth/logout", headers={"X-Dialink-Client": "web", "Cookie": jar})
        c.status("web sign-out with the cookie", out, 204)

    # --- providers -----------------------------------------------------------------
    c.start("Providers and schedules")

    specialty = f"Smoke specialty {run}"  # unique to this run, so search results are predictable

    def provider_profile(user_id, tag, field="General practice"):
        r = api.call("POST", "/providers", admin, {"userId": user_id, "specialty": field,
                                                  "licenseNumber": f"LIC-SMOKE-{run}-{tag}", "timeZone": ZONE})
        c.status(f"admin creates profile for {tag}", r, 201, required=True)
        return r.get("id")

    dr_profile = provider_profile(dr_id, "dr")
    dr2_profile = provider_profile(dr2_id, "dr2", specialty)
    dr2 = login(email("dr2"), PASSWORD, "second provider enrols and signs in")
    days = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"]
    for token, profile, tag in ((dr, dr_profile, "dr"), (dr2, dr2_profile, "dr2")):
        statuses = [api.call("POST", f"/providers/{profile}/schedules", token,
                             {"dayOfWeek": d, "startTime": "09:00", "endTime": "17:00", "slotMinutes": 30}).status for d in days]
        c.check(f"{tag} adds 09:00-17:00 windows for every day", statuses == [201] * 7, statuses, required=True)
    c.status("provider cannot add to another provider's schedule",
             api.call("POST", f"/providers/{dr2_profile}/schedules", dr,
                      {"dayOfWeek": "MONDAY", "startTime": "18:00", "endTime": "19:00", "slotMinutes": 30}), 403)
    c.status("patient cannot create a provider profile",
             api.call("POST", "/providers", p1, {"userId": dr_id, "specialty": "X", "licenseNumber": "X", "timeZone": ZONE}), 403)
    r = api.call("GET", f"/providers/{dr_profile}", p1)
    c.check("patients see the provider without license or account id",
            r.status == 200 and r.get("licenseNumber") is None and r.get("userId") is None and r.get("lastName") == "Provider", r.status)

    c.start("Provider search")

    def search(**query):
        return api.call("GET", "/providers?" + urllib.parse.urlencode(query), p1)

    r = search(specialty=specialty.upper())
    c.check("search by specialty ignores case and finds dr2 only",
            r.status == 200 and [i.get("id") for i in r.get("items") or []] == [dr2_profile], f"{r.status} {r.get('totalElements')}")
    r = search(specialty=run, name="second")
    c.check("specialty and name together", r.get("totalElements") == 1, r.get("totalElements"))
    c.check("a name nobody has finds nothing", search(specialty=run, name="nobody").get("totalElements") == 0)
    c.check("% is taken literally, not as a wildcard", search(specialty=f"%{run}").get("totalElements") == 0)
    r = api.call("GET", "/providers/specialties", p1)
    c.check("the specialty list includes the new specialty", r.status == 200 and specialty in (r.json or []), r.status)

    # --- booking -------------------------------------------------------------------
    day = datetime.datetime.now(zoneinfo.ZoneInfo(ZONE)).date() + datetime.timedelta(days=3)

    def at(hour, minute=0, d=day):
        return f"{d}T{hour:02d}:{minute:02d}:00+01:00"

    def utc(hour, minute=0):
        local = datetime.datetime.combine(day, datetime.time(hour, minute), zoneinfo.ZoneInfo(ZONE))
        return local.astimezone(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    def book(token, profile, start, key=None, reason="Smoke test booking"):
        return api.call("POST", "/appointments", token, {"providerId": profile, "startTime": start, "reason": reason},
                        {"Idempotency-Key": key} if key else None)

    def free(token, profile):
        r = api.call("GET", f"/providers/{profile}/availability?from={day}&to={day}&size=100", token)
        return r, [item["startTime"] for item in (r.get("items") or [])]

    c.start(f"Free slots and booking ({day}, {ZONE})")
    r, starts = free(p1, dr_profile)
    c.check("16 free slots on an empty day", r.status == 200 and r.get("totalElements") == 16, f"{r.status} {r.get('totalElements')}")
    key = str(uuid.uuid4())
    c.status("a patient whose address is not confirmed cannot book", book(p0, dr_profile, at(15)), 403, "email-not-verified")
    r = book(p1, dr_profile, at(10), key)
    c.status("p1 books 10:00 with an Idempotency-Key", r, 201, required=True)
    a1 = r.get("id")
    c.check("end time follows the 30-minute slot", r.get("endTime") == utc(10, 30), r.get("endTime"))
    replay = book(p1, dr_profile, at(10), key)
    c.check("retry with the same key returns the same appointment",
            replay.status == 201 and replay.get("id") == a1 and replay.headers.get("Idempotent-Replayed") == "true", replay.status)
    c.status("same key with a different request", book(p1, dr_profile, at(11), key), 422, "idempotency-key-reused")
    c.status("p2 tries p1's slot", book(p2, dr_profile, at(10)), 409, "slot-unavailable")
    r, starts = free(p2, dr_profile)
    c.check("the taken slot disappears from free slots", r.get("totalElements") == 15 and utc(10) not in starts, r.get("totalElements"))
    c.status("start between slots", book(p1, dr_profile, at(10, 15)), 422, "outside-schedule")
    c.status("start outside the window", book(p1, dr_profile, at(18)), 422, "outside-schedule")
    far = day + datetime.timedelta(days=100)
    c.status("more than 90 days ahead", book(p1, dr_profile, at(10, d=far)), 422, "too-far-ahead")
    c.status("unknown provider", book(p1, str(uuid.uuid4()), at(10)), 422, "unknown-provider")
    c.status("providers cannot book", book(dr, dr_profile, at(12)), 403)

    c.start("Booking limits")
    r = book(p1, dr_profile, at(11))
    c.status("p1 books a second with the same provider", r, 201)
    a2 = r.get("id")
    c.status("a third with the same provider", book(p1, dr_profile, at(12)), 409, "provider-booking-limit")
    c.status("same time with another provider", book(p1, dr2_profile, at(10)), 409, "patient-overlap")

    # --- who sees what -------------------------------------------------------------
    c.start("Who sees what")
    c.status("p1 opens own appointment", api.call("GET", f"/appointments/{a1}", p1), 200)
    c.status("p2 opens p1's appointment", api.call("GET", f"/appointments/{a1}", p2), 404, "not-found")
    c.status("p2 cancels p1's appointment", api.call("PATCH", f"/appointments/{a1}/cancel", p2), 404)
    c.status("other provider opens it", api.call("GET", f"/appointments/{a1}", dr2), 404)
    c.status("its provider opens it", api.call("GET", f"/appointments/{a1}", dr), 200)
    r = api.call("GET", f"/appointments/{a1}", dr)
    p1_id = r.get("patient", "id")
    c.status("p2 lists p1's appointments", api.call("GET", f"/appointments/user/{p1_id}", p2), 404)
    r = api.call("GET", f"/appointments/user/{dr_id}", dr)
    c.check("provider lists their 2 appointments", r.status == 200 and r.get("totalElements") == 2, f"{r.status} {r.get('totalElements')}")
    c.status("patient lists all appointments", api.call("GET", "/appointments", p1), 403)
    c.status("admin lists all appointments", api.call("GET", "/appointments?size=1", admin), 200)
    c.status("p2 reads p1's user record", api.call("GET", f"/users/{p1_id}", p2), 404)

    c.start("Patient profile")
    c.status("p1 saves a profile", api.call("PUT", f"/users/{p1_id}/patient-profile", p1,
                                            {"gender": "female", "address": "1 Smoke Test Street", "dateOfBirth": "1990-01-01"}), 201)
    r = api.call("GET", f"/users/{p1_id}/patient-profile", dr)
    c.check("p1's provider reads it", r.status == 200 and r.get("address") == "1 Smoke Test Street", r.status)
    c.status("another provider cannot", api.call("GET", f"/users/{p1_id}/patient-profile", dr2), 404)
    c.status("p1's provider cannot change it", api.call("PUT", f"/users/{p1_id}/patient-profile", dr, {"gender": "x"}), 403)
    c.status("p2 cannot read it", api.call("GET", f"/users/{p1_id}/patient-profile", p2), 404)

    # --- lifecycle -----------------------------------------------------------------
    c.start("Lifecycle")
    c.status("patient confirms", api.call("PATCH", f"/appointments/{a1}/confirm", p1), 403)
    c.status("other provider confirms", api.call("PATCH", f"/appointments/{a1}/confirm", dr2), 404)
    r = api.call("PATCH", f"/appointments/{a1}/confirm", dr)
    c.check("its provider confirms", r.status == 200 and r.get("status") == "CONFIRMED", r.status)
    c.status("confirm twice", api.call("PATCH", f"/appointments/{a1}/confirm", dr), 409, "invalid-transition")
    c.status("p1 deletes a confirmed appointment", api.call("DELETE", f"/appointments/{a1}", p1), 409, "not-deletable")
    c.status("complete before it starts", api.call("PATCH", f"/appointments/{a1}/complete", dr), 409, "not-started")

    c.start("Rescheduling")
    r = api.call("PATCH", f"/appointments/{a1}/reschedule", p1, {"startTime": at(14)})
    c.check("p1 moves 10:00 to 14:00", r.status == 201 and r.get("rescheduledFrom") == a1 and r.get("status") == "REQUESTED", r.status)
    a3 = r.get("id")
    c.check("the old appointment is cancelled",
            api.call("GET", f"/appointments/{a1}", p1).get("status") == "CANCELLED")
    c.status("provider cannot reschedule", api.call("PATCH", f"/appointments/{a3}/reschedule", dr, {"startTime": at(15)}), 403)
    r = book(p2, dr_profile, at(10))
    c.status("p2 books the freed 10:00", r, 201)
    a4 = r.get("id")
    c.status("p1 tries to move onto p2's slot", api.call("PATCH", f"/appointments/{a3}/reschedule", p1, {"startTime": at(10)}), 409, "slot-unavailable")
    c.check("a refused move changes nothing", api.call("GET", f"/appointments/{a3}", p1).get("status") == "REQUESTED")

    c.start("Appointment audit")
    r = api.call("GET", f"/appointments/{a1}/audit", admin)
    moves = [(e.get("oldStatus"), e.get("newStatus")) for e in (r.json or [])]
    c.check("admin reads the history: requested, confirmed, cancelled by the move",
            r.status == 200 and moves == [(None, "REQUESTED"), ("REQUESTED", "CONFIRMED"), ("CONFIRMED", "CANCELLED")], moves or r.status)
    c.check("each change records who made it", r.status == 200 and all(e.get("changedBy") for e in r.json or []))
    c.status("patients cannot read it", api.call("GET", f"/appointments/{a1}/audit", p1), 403)
    c.status("providers cannot read it", api.call("GET", f"/appointments/{a1}/audit", dr), 403)

    c.start("Cancel and delete")
    c.status("p2 deletes own requested appointment", api.call("DELETE", f"/appointments/{a4}", p2), 204)
    c.status("deleted appointment is gone", api.call("GET", f"/appointments/{a4}", p2), 404)
    r = api.call("PATCH", f"/appointments/{a2}/cancel", p1)
    c.check("p1 cancels 11:00", r.status == 200 and r.get("status") == "CANCELLED", r.status)
    c.status("cancel twice", api.call("PATCH", f"/appointments/{a2}/cancel", p1), 409, "invalid-transition")
    c.status("provider cannot delete", api.call("DELETE", f"/appointments/{a3}", dr), 403)
    c.status("admin deletes the last one", api.call("DELETE", f"/appointments/{a3}", admin), 204)
    c.status("provider's access to p1's profile ends", api.call("GET", f"/users/{p1_id}/patient-profile", dr), 404)
    r, starts = free(p1, dr_profile)
    c.check("all 16 slots are free again", r.get("totalElements") == 16, r.get("totalElements"))

    # --- passwords -----------------------------------------------------------------
    # The reset link itself only reaches an inbox (on dev, the log), so reset is checked
    # up to the link; change-password is checked end to end.
    c.start("Passwords")
    c.status("forgot password for an unknown address answers the same",
             api.call("POST", "/auth/forgot-password", body={"email": f"smoke-{run}-nobody@example.com"}), 202)
    c.status("forgot password for a real account", api.call("POST", "/auth/forgot-password", body={"email": email("p0")}), 202)
    c.status("an unknown reset link is refused",
             api.call("POST", "/auth/reset-password", body={"token": "not-a-real-token", "password": PASSWORD + "x"}), 400, "invalid-reset-link")
    c.status("change password with the wrong current one",
             api.call("POST", "/auth/change-password", p0, {"currentPassword": "wrong " + PASSWORD, "newPassword": PASSWORD + " new"}),
             400, "wrong-password")
    r = keep(api.call("POST", "/auth/change-password", p0, {"currentPassword": PASSWORD, "newPassword": PASSWORD + " new"}))
    c.check("change password returns new tokens for this device", r.status == 200 and r.get("accessToken"), r.status)
    c.status("the old access token stops working", api.call("GET", f"/users/{subject(p0)}", p0), 401)
    if r.get("accessToken"):
        c.status("the new access token works", api.call("GET", f"/users/{subject(p0)}", r.get("accessToken")), 200)
    c.status("the old password no longer signs in",
             api.call("POST", "/auth/login", body={"email": email("p0"), "password": PASSWORD}), 401)
    login(email("p0"), PASSWORD + " new", "the new password signs in", required=False)

    # --- Google --------------------------------------------------------------------
    c.start("Google sign-in")
    r = api.call("POST", "/auth/google", body={"idToken": "not-a-google-token"})
    c.check("a token that is not Google's is refused (or Google sign-in is off)",
            (r.status, r.problem) in ((401, "invalid-google-token"), (404, "google-sign-in-disabled")), f"{r.status} {r.problem}")
    r = api.call("GET", f"/users/{p1_id}", p1)
    c.check("user details say whether a password is set and Google is linked",
            r.status == 200 and r.get("passwordSet") is True and r.get("googleLinked") is False, r.status)
    c.status("unlinking when nothing is linked", api.call("DELETE", "/auth/google", p1), 409, "google-not-linked")

    # --- account status ------------------------------------------------------------
    c.start("Suspending accounts")
    c.status("admin cannot suspend themselves", api.call("POST", f"/users/{subject(admin)}/suspend", admin), 403)
    c.status("a patient cannot suspend anyone", api.call("POST", f"/users/{dr2_id}/suspend", p1), 403)
    r = api.call("POST", f"/users/{dr2_id}/suspend", admin)
    c.check("admin suspends the second provider", r.status == 200 and r.get("status") == "SUSPENDED", r.status)
    c.status("their access token stops working at once", api.call("GET", f"/users/{dr2_id}", dr2), 401)
    c.status("they cannot sign in", api.call("POST", "/auth/login", body={"email": email("dr2"), "password": PASSWORD}), 401)
    c.status("they leave the directory", api.call("GET", f"/providers/{dr2_profile}", p1), 404)
    c.status("suspending twice", api.call("POST", f"/users/{dr2_id}/suspend", admin), 409, "invalid-status-change")
    r = api.call("POST", f"/users/{dr2_id}/reactivate", admin)
    c.check("admin reactivates them", r.status == 200 and r.get("status") == "ACTIVE", r.status)
    c.status("they are back in the directory", api.call("GET", f"/providers/{dr2_profile}", p1), 200)
    r = api.call("GET", f"/users/{dr2_id}/status-history", admin)
    c.check("the status history has both changes, newest first",
            r.status == 200 and [i.get("newStatus") for i in r.get("items") or []] == ["ACTIVE", "SUSPENDED"], r.status)

    # --- clean up ------------------------------------------------------------------
    c.start("Clean up")
    ids = [dr_id, dr2_id, p1_id, subject(p2), subject(p0)]
    statuses = [api.call("POST", f"/users/{i}/deactivate", admin).status for i in ids if i]
    c.check("admin deactivates this run's accounts", statuses == [200] * len(statuses) and len(statuses) == 5, statuses)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
