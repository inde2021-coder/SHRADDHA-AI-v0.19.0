"""Store official provider credentials in the current Windows user's Credential Manager."""
from __future__ import annotations

import getpass
import os
import re
import sys

PROVIDERS = {
    "1": ("WhatsApp Cloud API", "ShraddhaAI-WhatsApp", ("phone_number_id", "access_token")),
    "2": ("Instagram Graph API", "ShraddhaAI-Instagram", ("ig_user_id", "access_token")),
    "3": ("Microsoft Graph email", "ShraddhaAI-MicrosoftGraph",
          ("client_id", "client_secret", "refresh_token", "access_token", "expires_at")),
    "4": ("Gmail API", "ShraddhaAI-Gmail",
          ("client_id", "client_secret", "refresh_token", "access_token", "expires_at")),
}


def main() -> int:
    if os.name != "nt":
        print("Run this helper on Windows to use Windows Credential Manager.")
        return 2
    try:
        import keyring
    except ImportError:
        print("Install dependencies first: py -m pip install -r requirements.txt")
        return 2

    print("Shraddha AI — secure account credential setup")
    print("Secret values are hidden while typing and saved only to Windows Credential Manager.")
    for key, (label, _, _) in PROVIDERS.items():
        print(f"{key}. {label}")
    choice = input("Choose one provider (1-4), or Q to quit: ").strip().upper()
    if choice == "Q":
        return 0
    if choice not in PROVIDERS:
        print("Invalid provider selection.")
        return 2

    label, service, fields = PROVIDERS[choice]
    values: dict[str, str] = {}
    for field in fields:
        if field == "expires_at":
            value = "0"  # Force a refresh before first API use.
        else:
            value = getpass.getpass(f"{field} (hidden): ").strip()
        if field in {"phone_number_id", "ig_user_id"} and not re.fullmatch(r"[0-9]{5,40}", value):
            print(f"Invalid {field}; expected a numeric provider ID.")
            return 2
        if field in {"client_id", "refresh_token"} and not value:
            print(f"{field} is required for OAuth refresh.")
            return 2
        if field == "access_token" and not value:
            value = ""  # The first API call will obtain a fresh token from the refresh token.
        values[field] = value

    for field, value in values.items():
        keyring.set_password(service, field, value)
    print(f"Saved {label} credentials to Windows Credential Manager.")
    print("No message, comment, post or email was sent by this setup helper.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
