# Unfinished: the project skill and CLAUDE.md (parked 5 December 2026, 20:40)

The owner said to leave this for later. Nothing of it is in git yet.

Here: CLAUDE.md (for the repository root) and .claude/skills/amazoo-dev/ (SKILL.md and three references),
checked against the code of main at 2e5f3a5.

Left to do:

1. scripts/preflight.mjs (Node, no packages). Looks at the staged changes, else a range A..B, else the folder
   against HEAD plus new files. Exit 1 on any FAIL.
   - FAIL: files that never belong in git (.env and .env.* except .env.example, *.pem, *.key, *.p12, *.jks,
     .claude/settings.local.json, .local/, *.log); private-key blocks; Razorpay keys (the tests use
     rzp_test_EXAMPLE000001: allow it); a migration that is on main changed or deleted; a migration name not like
     V35__words.sql; two migrations with one number, or a new number not above the base's highest;
     docs/PROGRESS.md changed and `node docs/progress.mjs --check` fails; conflict markers.
   - WARN: password or token literals; real-looking Indian mobile numbers (not the made-up ones the tests use);
     e-mail addresses outside example.com, *.example, *.invalid, users.noreply.github.com; computer paths;
     gaps in migration numbers; openapi.json and api.types.ts not changed together; a newly ticked "(you)" line;
     a new shop POST/PUT/DELETE without a change to platform/Security.java; whitespace errors (git diff --check).
   - NOTE: a controller changed without openapi.json; a new admin change endpoint without a change to
     staff/StaffSecurity.java.
2. Try it on 0934b19..2e5f3a5 and 351c7cf..0934b19; remove false alarms.
3. Check that every path and command the files name still exists; look for personal details once more.
4. Commit on a clean copy of main with the noreply identity, land, push, watch the checks.
