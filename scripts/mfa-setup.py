#!/usr/bin/env python3
"""Set up MFA (an authenticator app) for your own provider or admin account.

Providers and admins must use an authenticator app from their first sign-in.
Until the web app exists, run this once from a terminal to do it:

    /usr/bin/python3 scripts/mfa-setup.py                       # dialink-backend-dev.vercel.app
    /usr/bin/python3 scripts/mfa-setup.py --base-url http://localhost:8080

It asks for your email and password, shows a setup key to add to your
authenticator app (Google Authenticator, Microsoft Authenticator, 1Password,
...), asks for the 6-digit code it then shows, and prints 10 recovery codes.

The setup key and recovery codes are secrets: they appear only in your
terminal. Do not paste this script's output anywhere. Store the recovery
codes somewhere safe (a password manager); each one signs in once if you lose
your phone. The script signs out the session it opened.

Standard library only. On macOS use /usr/bin/python3 if another Python
reports certificate errors.
"""

import argparse
import getpass
import json
import sys
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_BASE = "https://dialink-backend-dev.vercel.app"
ALLOWED_HOSTS = {"dialink-backend-dev.vercel.app", "localhost", "127.0.0.1"}


def call(base, path, body):
    request = urllib.request.Request(base.rstrip("/") + "/api/v1" + path, method="POST",
                                     headers={"Content-Type": "application/json"}, data=json.dumps(body).encode())
    try:
        with urllib.request.urlopen(request, timeout=90) as r:
            raw = r.read()
            return r.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw) if raw else {}
        except ValueError:
            return e.code, {}


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--base-url", default=DEFAULT_BASE)
    args = parser.parse_args()
    host = urllib.parse.urlparse(args.base_url).hostname or ""
    if host not in ALLOWED_HOSTS:
        sys.exit(f"Refusing to run against {host!r}: only {', '.join(sorted(ALLOWED_HOSTS))}. "
                 "Production accounts set up MFA in the web app.")

    email = input("Email: ").strip()
    status, login = call(args.base_url, "/auth/login", {"email": email, "password": getpass.getpass("Password (not shown): ")})
    if status != 200:
        sys.exit(f"Sign-in failed ({status} {login.get('title', '')}).")
    step = login.get("mfaRequired")
    if step is None:
        sys.exit("This account does not use MFA (patients sign in with a password only).")
    if step == "VERIFY":
        sys.exit("MFA is already set up for this account. If you lost your phone, use a recovery code, "
                 "or ask another admin to reset your MFA.")

    mfa_token = login["mfaToken"]
    status, enrollment = call(args.base_url, "/auth/mfa/enroll", {"mfaToken": mfa_token})
    if status != 200:
        sys.exit(f"Could not start setup ({status} {enrollment.get('title', '')}). Run the script again.")

    print("\n" + "=" * 70)
    print("SECRET - do not share or paste this anywhere")
    print("=" * 70)
    print("In your authenticator app choose 'Enter a setup key' (or similar) and enter:")
    print(f"  Account: {enrollment['issuer']} ({enrollment['accountName']})")
    print(f"  Key:     {enrollment['secret']}")
    print("  Type:    time based, 6 digits")
    print(f"\nOr turn this link into a QR code locally (e.g. `qrencode -t ansiutf8 '<link>'`):\n  {enrollment['otpauthUri']}")
    print("=" * 70)

    for attempt in range(3):
        code = input("\n6-digit code now shown in the app: ").strip().replace(" ", "")
        status, tokens = call(args.base_url, "/auth/mfa/confirm", {"mfaToken": mfa_token, "code": code})
        if status == 200:
            break
        if tokens.get("type", "").endswith("mfa-challenge-expired"):
            sys.exit("The setup step expired or had too many wrong codes. Run the script again.")
        print("That code did not work. Check the time on your phone is set automatically, and try the next code.")
    else:
        sys.exit("Setup not finished. Run the script again.")

    print("\n" + "=" * 70)
    print("RECOVERY CODES - store them in a password manager, never share them")
    print("=" * 70)
    for code in tokens.get("recoveryCodes", []):
        print(f"  {code}")
    print("Each signs in once if you lose your authenticator. They are not shown again.")
    print("=" * 70)

    call(args.base_url, "/auth/logout", {"refreshToken": tokens.get("refreshToken")})
    print("\nMFA is set up. From now on, signing in asks for the code from your app.")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
