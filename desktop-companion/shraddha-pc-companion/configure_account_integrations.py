"""Store official API integration values in Windows Credential Manager without echoing secrets."""
from __future__ import annotations

import getpass

try:
    import keyring
except ImportError as exc:
    raise SystemExit("Install core companion dependencies first: py -m pip install -r requirements.txt") from exc

OPTIONS = {
    "1": ("ShraddhaAI-WhatsApp", ("phone_number_id", "access_token")),
    "2": ("ShraddhaAI-Instagram", ("ig_user_id", "access_token")),
    "3": ("ShraddhaAI-MicrosoftGraph", ("access_token", "client_id", "client_secret", "refresh_token")),
    "4": ("ShraddhaAI-Gmail", ("access_token", "client_id", "client_secret", "refresh_token")),
}


def main() -> int:
    print("Shraddha AI • Official account integration setup")
    print("1. WhatsApp Cloud API")
    print("2. Instagram Graph API")
    print("3. Microsoft Graph Mail")
    print("4. Gmail API (OAuth refresh supported)")
    print("For Microsoft Graph/Gmail, enter client_id + refresh_token for automatic token renewal; client_secret is optional for public clients.")
    choice = input("Choose provider (1-4): ").strip()
    selected = OPTIONS.get(choice)
    if selected is None:
        print("No changes made.")
        return 2
    service, accounts = selected
    for account in accounts:
        value = getpass.getpass(f"Enter {account} (input hidden): ").strip()
        if not value:
            print("Blank value rejected; no value saved for this field.")
            continue
        keyring.set_password(service, account, value)
        value = ""
        print(f"Saved {account} in Windows Credential Manager.")
    print("Setup complete. Secret values are not printed or stored in the project.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
