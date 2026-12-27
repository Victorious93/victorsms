# Agent guidance

Rules for any coding agent (Codex, ChatGPT, Claude, Cursor and others) working in this repo.

## Standing documentation rule

Whenever you add a feature, add new code, or merge a PR that changes behavior in this repo, you MUST:

1. Update this repo's README to mirror the change, so a reader knows what the project does now.
2. Record the change for the Fleet Guide handbook (the offline fleet to-do manual maintained by the Fleet Guide bot), so the handbook stays current.

Shared fleet standard: [victorious-fleet CLAUDE.md](https://github.com/Victorious93/victorious-fleet/blob/main/CLAUDE.md) and [fleet-manifest ROADMAP.md](https://github.com/Victorious93/fleet-manifest/blob/main/ROADMAP.md).

## Open tasks

Concrete work an agent can pick up. Re-check the default branch, open pull requests, and these sources before starting, because another agent may already be on the item.

- P0. Check selected thread excerpts, quoted replies and attachment previews before building a model request. Part 1 built 25 Dec 2026: Draft reply and Shadow Mode thread excerpts go through `DraftFilter` (codes, credentials and payment details left out, numbers and addresses ma... (from `ROADMAP.md`)
- P1. Show a filtered preview and destination (built 25 Dec 2026 for Draft reply: review dialog, Send to PC re-checks the destination; CI-tested only, not on a phone). Respect local-only mode on retries (opt-in Local-only mode built 25 Dec 2026: off by default; while on, every P... (from `ROADMAP.md`)
- Keep bodies and recipient details out of Pilot receipts, logs and Night School. Teach Mode remains a separate owner decision. Audited 25 Dec 2026 (JVM-tested, not on a phone): a refused request could store caller-chosen op text in the audit log, and message.draft.status could... (from `ROADMAP.md`)
- Preview Character Card V2 imports as plain persona data. Show style, examples and unsupported fields before saving. Ignore external links, tool instructions, grants, send rules and provider settings. Verify export and rollback with fictional profiles. (from `ROADMAP.md`)
- Compare two models on the same synthetic reply task. Record constraint adherence, review edits and latency separately. A faster answer cannot change the selected model or send a message. Part 1 added 27 Dec 2026 (Python tests, `pc/persona/test_advisor.py`): a faster model neve... (from `ROADMAP.md`)

## Fleet rules for coding agents

- Attribute every file, commit, pull request, issue, and release note to Victorious <Victorious93@users.noreply.github.com>. Do not put a personal name in any repository file or public artifact.
- Use the dark neon theme: background `#0B0F1A`, cyan `#00E5FF`, magenta `#FF2BD6`. Do not use white backgrounds. Keep user-facing text in English.
- Work on a branch and open a pull request. Squash-merge only when every CI check is green and the pull request is mergeable, not a draft, and has no conflicts. If the repository has no CI checks, a docs-only pull request may merge.
- Whenever a feature is added, new code is added, or a pull request is merged, update this repo's README to mirror the change, and record the change for the Fleet Guide handbook.
- Keep fleet apps standalone. Cross-app integration stays optional.
- Never commit secrets.

## Report-back format

- What changed
- Files touched
- Pull request link
- CI result actually observed
- Merged, or still open and why
- What was tested, and what was not tested
- Claims labeled [Certain], [Likely], or [Guessing]
