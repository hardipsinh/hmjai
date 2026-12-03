# Configurable port verification — 12 November 2026

Current source implementation accepts `-Port` on normal and portable launchers, defaults to 8080, rejects invalid/occupied ports, saves the selected port with process ownership and forwards it during administration restart. JVM `-Dserver.port` precedes `-jar` so Windows JAR ownership validation remains compatible. Optional Vite proxy uses the launcher-selected backend port. Stop no longer issues an unauthenticated request to a hardcoded 8080 admin endpoint.

Executed on Windows x64:

- New isolated `scripts/start-port.test.ps1` first failed on missing JVM port propagation, then passed default/custom port, property ordering, readiness URL, saved port, range validation, occupied port and running-instance mismatch checks. Fixtures do not bind or stop real services.
- Vite production build passed into `.local/tests/port-ui-build`; normal UI was served from the existing built application JAR.
- Started `scripts/start.ps1 -SkipDatabase -Port 8091`, PID 41132. Spring reported Tomcat on 8091 and PostgreSQL 18.1 connection successful, with all seven migrations validated and schema current.
- Chat `/` and `/admin` returned HTTP 200. Authenticated configuration reported runtime `READY`.
- Restart helper ownership dry run passed for the live process; no live restart was performed. Restart port forwarding is implemented in the helper.
- The unrelated 8080 listener was PID 15508 during initial/startup checks and PID 44112 at the final check; this task issued no stop or restart action against either process. HMJ AI remained PID 41132 on 8091, including repeat-start reuse. Port 8090 was also occupied by another application and was left untouched.

Limitations: existing packaging regression `scripts/package-portable.test.ps1` failed at its missing-UI-assets rejection assertion; packaging code was not changed by this task. No new archives were produced, and previously sealed distributions were not modified. No inference latency or model accuracy benchmark was rerun for this launcher change. The runtime readiness check does not constitute an answer-quality benchmark.

Use the [operations commands](operations.md#select-the-application-port) for repeatable startup. Installed UI needs no separate Node/Vite process.

## Browser verification follow-up

The earlier HTTP 200 checks did not verify rendered React. The actual in-app browser showed a blank page: module assets with `Origin: http://127.0.0.1:8091` received 403 because `LocalAccessFilter` hardcoded 8080. Added regressions reproduced rejection of the selected same-origin port and unwanted acceptance of another local application's 8080 origin. The filter now validates the actual request scheme/host/port, retaining the explicit developer preview origins on 5173 and rejecting malformed or other-port origins. A backend rebuild and restart are required for this Java change.

Completed follow-up checks:

- Maven `-Dtest=LocalAccessFilterTest,UiControllerTest package` passed six tests with zero failures, errors or skips, and rebuilt the Spring Boot JAR.
- Restarted only the owned HMJ AI backend on 8091, now PID 58496. The 8080 listener remained PID 44112.
- The previously rejected same-origin JavaScript asset returned HTTP 200 with JavaScript content type.
- In-app browser at `http://127.0.0.1:8091/` rendered chat, guest setup, sign-in dialog and conversation storage. Administrator login succeeded; API Logs and full-page Configuration rendered. Configuration displayed Ready and Embedded in Java. Signed out after administrator checks.
- Guest offline chat submitted the synthetic question “What is 2 plus 2?” and displayed “2 plus 2 is 4.” Response details showed 1.4 seconds, and the completed conversation appeared in guest history. This is a smoke test, not a general latency target.
- Browser console checks returned no warnings or errors. Screenshot at 878 × 690 showed the complete chat layout without a blank page or framework overlay. Mobile layouts, other browsers and all administration mutations were not tested.
- The UI currently labels offline answers with a generic insufficient-web-evidence notice; no web retrieval was performed by this smoke test. Screenshot saved outside the repository in the operator's temporary directory.
