# Shraddha AI sandbox virtual-device lab

This lab provides repeatable CI-hosted virtual test environments; it does not replace physical-device acceptance testing.

## Virtual targets

- Android API 35 (Android 15), x86_64 Google APIs emulator.
- Android API 34 (Android 14), x86_64 Google APIs emulator.
- Windows Server runner smoke environment (`windows-latest`) for Windows-specific scripts and compatibility checks.

The Android jobs boot a clean emulator, wait for Android's boot-complete property, record OS/API details, and run the repository-root Gradle unit-test task. Test reports and XML results are retained as workflow artifacts even when a test fails.

## Run

1. Open **Actions → Sandbox virtual devices**.
2. Choose **Run workflow** on the branch to test.
3. Inspect both Android matrix jobs and the Windows runner job.
4. Download the Android diagnostics artifacts when a job fails.

The workflow also runs for relevant pull-request and `main` changes.

## Important boundaries

- GitHub-hosted runners are temporary and are destroyed after each job. The Windows runner here is not a persistent Windows VM and does not retain installed apps or state between runs.
- Android emulators run in CI; they cannot prove real camera, microphone, GPS, SIM/cellular calling, Bluetooth, OEM battery-management, or physical notification behavior. Those remain separate physical-device tests.
- No production accounts, customer records, or live external services should be used by these tests.
- The workflow intentionally uses the existing root Gradle wrapper and `testDebugUnitTest` task. If the repository's Android Gradle project is nested or uses a different test task, adjust the path/task after confirming the actual project layout rather than silently skipping tests.
