# Agent rules

Stacks is an Android app (`io.github.therepos.stacks`) for running Portainer from a phone: stacks,
containers, restart, redeploy, logs, what needs attention. It belongs to the same family as Places
and Cues (`io.github.therepos.cues`, formerly Dockby), by therepos. The owner is non-technical and uses a Samsung S25 Ultra on
Android 16. The repo is public but the app is early.

<!-- BEGIN shared: only edit in therepos/.github -->
## Shared rules

Only edit in therepos/.github.
These apply in every therepos repo. This repo's own rules, outside this section, win where they differ.

### Owner

- The owner is non-technical. Discuss first and show a plan or mock; change nothing until the owner says "build".
- Answer with the conclusion in plain words, one to three sentences. Explain only when asked.
- Say what was verified and what was not, and name what the owner should try: most things cannot be tested from here.
- When the owner corrects a name, wording or format, apply it everywhere in the same change and record the rule
  in AGENTS.md, so it is not corrected twice.
- Before adding a rule to a repo, read the shared rules: if it is already there, add nothing; if it holds for
  every repo, add it in therepos/.github.
- When a new technical term comes up, propose a one-line entry for GLOSSARY.md in therepos/.github: it is the owner's
  recall aid for technical words, not for everyday ones.
- On a voice call, do not read results aloud: say they are in the chat, and keep the talk for discussing the approach.

### Documents

- Recall notes are written for the owner: README.md, docs/ and guides. Rules are written for assistants: AGENTS.md.
- History, reasons and plans go in AGENTS.md or log.md, never in recall notes.
- Recall notes start at `## Usage` with no title, use `##` headings only, and end with References, then Resources.
- Usage is one line: what it does and where.
- A tree shows names only, with nothing beside the lines. Notes go under the tree, in its order, as
  `- **label** - text`.
- A note is one line, about 100 characters and 180 at most. It opens with a plain word, never code.
- A note says what the item is for, or the one thing easily forgotten. Leave out what the name already says.
- `ci-readme.yml` checks recall notes with `.github/scripts/lint-readme.py` from therepos/.github.

### Files

- AGENTS.md sits at the repo root. CLAUDE.md holds only `@AGENTS.md`, so every assistant reads the same rules.
- Workflows are named `ci-<name>.yml`. Helpers used only by workflows live in `.github/scripts/`.
- Interface text is for non-technical users: short labels, no jargon, errors that say what to do.

### App icons

- A guide, not a formula: the owner likes an icon that feels subtly raised without trying hard.
- The mark is flat: one bold shape in few colours, with no glow, gradient or depth drawn on it.
- The raised feel comes from the tile: choose one whose edge the phone can show. A dark tile fades softly from
  top to bottom and is never pure black, which hides the edge.
- Draw it at the scale of the other therepos icons, and mock it beside them on a light and a dark wallpaper
  before building.

### Safety

- Never commit tokens, passwords, LAN IPs, serial numbers, MAC addresses or personal data: most repos are public.
  Write `<host-ip>` in examples.
- No AI model names in commits, comments or docs.
- Push to `main` only as this repo's own rules say; with no rule, ask first. In some repos a push to `main`
  publishes a release.
- Run negative tests on a temp copy, never via `git checkout`, which drops uncommitted edits.
- Check each edit landed before reporting it.
- In cloud sessions use `gh api repos/...`: `gh pr` and other GraphQL commands are blocked there.
<!-- END shared -->

## Working with the owner

- Nothing here can be tested on his phone or his Portainer: name what he should try there.
- Interface text: short labels, one or two words for a title. Portainer's own terms (prune,
  redeploy, stack) are fine: the user knows Portainer. No "you" or "your" anywhere. Errors say
  what to do.

## Layout

- `app/src/main/java/io/github/therepos/stacks/`
  - `Model.kt`: what Portainer and Docker report (`Parse`) and every decision made from it (`Rules`):
    stack summaries, what counts as a problem, log splitting, address clean-up. Pure, unit-tested.
  - `Compose.kt`: reads compose files and `.env` files, pairs them, decides which variables are needed,
    optional or prefilled. Pure, unit-tested in `ComposeTest.kt`.
  - `GitHub.kt`: downloads a compose repo as one zip (one call, so no hourly limit problem). Its errors
    carry code 0: a 401 would look like Portainer's sign-in expiring.
  - `Update.kt`: updates Portainer through Portainer. `Updater` makes a copy of its container from the newest
    image, then a helper container (`Swap.SCRIPT`, on `docker:28-cli`) stops the old one, copies `/data` to
    `/data/.stacks-copy`, starts the new one and goes back if it does not answer. `Swap` is pure, unit-tested in
    `SwapTest.kt`. `UpdateScreen.kt` shows it.
  - `Api.kt`: every call to Portainer. Blocking; always called through `Bg` or `Screen.load`.
  - `Vault.kt`: what is remembered. The Portainer key is encrypted with an Android Keystore key.
  - `Ui.kt`: colours (`Th`), background work (`Bg`) and the small view toolkit. No XML layouts:
    every screen is built in Kotlin.
  - `MainActivity.kt`: the one activity, the pile of `Screen`s, Back, light/dark, the unlock rule.
  - `Entry.kt` (address, sign-in, unlock, settings), `Home.kt` (the three lists),
    `Detail.kt` (stack, container, logs, variables, compose file, deploy progress, the sheets),
    `New.kt` (new deploy: choose a file, add a repo, paste, fill variables).
- `ci/`: `portainer_up.py` starts a real Portainer with test stacks on the build machine;
  `emulator-test.sh` walks the app through it; `check-results.py` is the pass/fail gate;
  `fixtures/` holds the test compose files (`envdemo` with its `.env` is what the app deploys).
- The mocks the app follows: https://claude.ai/artifact/Uro6qmrYZE1xfVBXQoCFh6 (owner's account).

## Build and release

- Kotlin, plain Views, no androidx or other libraries (unit tests alone use `org.json`).
  minSdk 31, target and compile SDK 36.
- Cloud sessions cannot compile with Gradle (Google's SDK hosts are unreachable): GitHub Actions
  builds and tests. Every push to any branch runs `ci-build.yml`: build, unit tests, lint, then the
  walkthrough on Android 14 and Android 16 against Portainer CE (`portainer/portainer-ce:lts`).
- Results land on the `ci-build-output` branch: `run.txt`, `build-errors.txt`, `tests/summary.txt`,
  `portainer/*.json` (what Portainer really answered), and `emulator/` and `emulator36/` with
  `verdict.txt`, `results.txt`, screenshots and screen dumps. Look at the screenshots, not only
  the verdict.
- A push to `main` publishes release `v0.1.<build number>` with `Stacks.apk` only when the APK was
  signed in that run and both walkthroughs print `PASS`. Put `[skip ci]` in the commit message when
  the app itself does not change.
- Release means every test passed. Pre-release means a quick look, not fully tested: run `ci-build.yml` by hand
  with `quick_look` on, only when the owner asks for one. On `main` it turns into a release once the tests pass.
- The build number is the workflow's run number plus 22, set at the top of `ci-build.yml`. Renaming that file
  restarts GitHub's count, so raise the 22 to the last build number, or phones will refuse the update.
- Signing key: repo secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` (the alias is read from the
  keystore). Never commit it, never print it. Cloud sessions cannot set secrets.
- In Singapore the owner's phone installs only an app whose ID and signing key are registered in
  his Android Developer Console account (Package names, Register package name).

## Rules

- The app talks only to the Portainer address the person entered and, once a compose repo is added, to
  GitHub: `PRIVACY.md` promises this.
  A change to permissions or to what is stored updates `PRIVACY.md` in the same commit.
- Compose repo standard (the owner's `therepos/docker` follows it): `<app>-compose.yml` with `<app>.env`
  in the same folder. An empty value, `${X}` or `<...>` in the `.env` means "to be typed in"; a comment
  starting "Optional" makes it optional; `# hint: random` offers Generate. Variables the compose file
  does not use are left out, unless it reads `stack.env`.
- The repo's access token is stored encrypted and passed to Portainer when deploying, never logged.
- Never store the password. Never log or show the Portainer key.
- Do not use the name or logo of Portainer in the app's name or icon; say "not connected with
  Portainer" where the app describes itself.
- App icon, chosen by the owner: white background, layers dark grey `#5F6B7A`, blue `#13BEF9`, light grey `#C3CAD4`
  from the top. It is Stacks' own; Cues and Places keep theirs. Amber stays the accent inside the app.
- Show the owner mocks as pictures in the chat, not on a design canvas.
- Redeploy must send the stack's variables back unchanged (walkthrough check
  `redeploy_kept_variables`): Portainer replaces them with whatever the call carries.
- Progress screens show only what the app can observe: sent, Portainer finished, containers still
  up. Portainer does not report steps in between.
- A container that exited with code 0 is not a problem; non-zero, restarting, dead or unhealthy is.
- Plain http is allowed for home-network addresses. A certificate Android does not trust is an
  error with an explanation, never something to bypass.

## Tests

- Every behaviour change gets a line in `ci/emulator-test.sh` (`result "<name>: ..."`) and an
  entry in `ci/check-results.py`; pure logic gets a unit test in `RulesTest.kt`.
- `ci/update-stage.sh` sets up the update test: an older Portainer, and a registry on the build machine
  that first offers a broken image and then the real one.
- `dockerd` runs in a cloud session, so `Updater` can be tried here on the JVM against a real Portainer
  (compile with the Kotlin compiler from Maven and Robolectric's `android-all` jar).
- An update must always end with a Portainer running: the new one, or the old one with its data put back.
- Tap by text with `tap_exact`; `tap_on` matches the first text that contains the words.

## Status

- Phase 1 built: address, sign in (password or access token), unlock, stacks, containers,
  attention, stack and container pages, restart, stop/start, redeploy (Git and pasted stacks),
  logs, read-only variables and compose file, settings, light and dark.
- New deployments built: compose repos (GitHub only), prefilled variables, pasted compose files.
- Not built: editing variables of a running stack, alerts (phases 2 and 3 in the mocks).
- Both walkthroughs pass (80 checks each, Portainer CE 2.45.6). Checked only in the emulator, never on
  the owner's phone or his Portainer.
- Latest release: `v0.1.25` (31 Dec 2026), the first with the white icon. `v0.1.18` was the first with Deploy.
- First release: `v0.1.13`, signed with the Stacks key (its own, not the Cues one; SHA-256 starts `F0:88:A5:3A`).
  `io.github.therepos.stacks` is registered with that key in the owner's Android Developer Console (in review on
  28 Dec 2026). The owner has yet to install it on his phone and try it against his Portainer.
- Updating Portainer from Settings built, for a single Portainer on its own server (not Swarm, not a fixed image).
