# Roadmap to 1.0

Draft, 2026-12-06, written against `origin/master` at `a62e0ba` (0.18.0-SNAPSHOT; 0.17.0 is the
latest release). The open list of individual items stays in [`TODO.md`](../TODO.md); this page
says which of them stand between Termina and 1.0, in what order, and what 1.0 promises.

## What 1.0 means

1.0 is a promise, not a feature count. Termina is 1.0 when every line below is true:

1. **It has run, by hand, on all three systems** it says it supports: a real desktop, a real
   install from the published download, a real shell, on macOS (Apple Silicon and Intel), Linux
   (x64 and arm64; GNOME and KDE; Wayland and X11) and Windows (x64). Nothing in "Never run" in
   `TODO.md` is left.
2. **Every download is signed** and opens with no warning the user has to click through: notarized
   dmgs (done), OpenPGP-signed Linux packages (done), an Authenticode-signed MSI (not done,
   REL-17). That makes the Pauta conformance **Complete** rather than Core.
3. **What a user keeps is stable.** The settings file (`schemaVersion`, migrated on read), command
   ids and key bindings (already forever, `config.CommandIds`), the command-line options and the
   `-D`/environment options the README documents. After 1.0 these change only with a migration,
   and breaking one is a 2.0.
4. **It upgrades in place.** Installing 1.0 over every 0.x still in use keeps the settings, key
   bindings, profiles and restored tabs; the same for the dmg, the MSI, deb, rpm and the
   AppImage, and for Homebrew and winget.
5. **It is correct as a terminal** for what people run every day: no known rendering or input bug
   in vim/neovim, tmux, htop, less, fzf, ssh, and the shells it discovers on each system.

Versioning follows the changelog's own rule: until 1.0 the minor number moves for anything
user-visible; from 1.0 it is plain Semantic Versioning.

## Where each system stands

| | macOS | Linux | Windows |
|---|---|---|---|
| Built and unit-tested in CI | yes (arm64) | yes (x64) | yes (x64) |
| Release artifacts | dmg, arm64 + Intel | deb, rpm, AppImage, tar.gz; x64 + arm64 | MSI, x64 |
| Signed | Developer ID, notarized, stapled | OpenPGP (rpm, deb origin, `.asc`) | **no** — SmartScreen warns |
| Package manager | Homebrew tap (needs `PACKAGES_TOKEN`) | none; `.deb` window shows no metainfo | winget (needs token, then Microsoft review) |
| Used day to day | yes | yes | **never run** |
| Never seen on a real desktop | notifications, Option+drag, greyed screen-menu rows, Doctor, Settings in the app menu | Doctor and menu reasons (headless only) | everything: ConPTY, `WindowsCwd`, shell discovery (PowerShell, Git Bash, WSL), toast, High Contrast switch, installer |

Windows is the critical path. Everything else is a known quantity; Windows is a list of claims.

## Milestones

Each milestone is a minor release. The order matters more than the dates; the dates assume the
pace of 0.9 → 0.17 (about a release a week, October–November 2026).

### 0.18 — First run on Windows (and finish the device checks)

The release that turns "never run" into "run". Needs a Windows 11 x64 machine or VM.

- Install the 0.17/0.18 MSI from the release page; start, upgrade over itself, uninstall.
- Shells: `-Dtermina.captureProfiles=true` on that machine — PowerShell 7, Windows PowerShell,
  Command Prompt, Git Bash, every WSL distribution, each launched and typed into.
- ConPTY: resize, Ctrl+C, a full-screen program (neovim, htop under WSL), wide characters, a 400 000-line
  burst.
- `pty.WindowsCwd`: new tab and split open in the folder the shell is in, for cmd, PowerShell and
  WSL.
- The PowerShell toast; High Contrast on and off while running; HiDPI at 125/150/200% and a
  window dragged between monitors of different scale; the menu bar in the title bar.
- Single instance: the hand-off is a Unix-domain socket, which Windows 10+ supports but which has
  never been tried there; a second launch, a double click, and the "private folder" fallback.
- Fix what breaks. Every fix gets a test that drives the decision with the Windows inputs, as
  `ShellDiscoveryTest` does today.
- macOS, on a device: the notification and Option+drag blocks, greyed rows of the screen menu
  bar, the Doctor, the Settings item of the application menu. Linux, on a real GNOME and KDE
  session: the Doctor and the menus' reasons.
- Update the README's "Status: early" paragraph with what was actually seen.

**Done when** the "Never run" section of `TODO.md` is empty.

### 0.19 — Signed and installable everywhere

- **Sign the MSI** (REL-17, Pauta 6.2.0). Options, cheapest first: Azure Trusted Signing (a
  monthly fee, no hardware token, works from GitHub Actions; needs an identity-verified account),
  an OV certificate on a cloud HSM, an EV certificate. Sign the exe launchers and the MSI; verify
  with `signtool verify /pa` in the release job, the way the macOS leg checks with `spctl`.
  Removing the `pauta.json` entry makes the conformance Complete.
- **Turn on the package managers:** add `PACKAGES_TOKEN`, publish the Homebrew cask, submit the
  first winget manifest (expect a human review).
- **Linux distribution:** decide whether the shared signed APT repository with AppStream metadata
  (the fix for GNOME Software's "two pages") is in 1.0 or after. A Flatpak is the other route to
  software centres; it would need its own sandbox work for the PTY (`flatpak-spawn --host`), so it
  is a post-1.0 item unless someone asks for it.
- **Windows arm64:** decide in or out. The release matrix has no Windows arm64 leg; JavaFX and
  pty4j support it, but it would also need a runner and the "never run" pass again.
- **Upgrade tests:** a CI job that installs the previous release's package, writes a settings file,
  installs the new one and checks the settings survive — per format where a runner can do it (deb,
  rpm, MSI; the dmg is a drag-copy).

**Done when** every artifact is signed and installs from a package manager on each system, and
Help ▸ Pauta Conformance says Complete.

### 0.20 — Terminal correctness and speed

- The emulator gaps pinned in `EmulatorGapsTest`: REP, DECSLRM, cursor blink (`?12`). Each one
  that is fixed comes out of that test and into a passing one.
- Run `vttest` and `esctest` on all three systems; triage every failure as fix, known gap
  (documented), or JediTerm upstream.
- A conformance script: the everyday programs from "What 1.0 means" (5), driven in a capture run
  where they can be, by hand where they cannot, on each system.
- **Damage tracking** (review of 2026-11-06, §3.1): redraw only the rows that changed. Measure
  before and after with the same 400 000-line burst; keep the number in the review.
- The rest of that review's not-done list (§3.4–3.6, §3.8, §5 stylesheets and fonts) where it
  moves startup or frame time measurably; startup budget written down per system.

**Done when** the everyday-programs list passes on all three systems and nothing in
`EmulatorGapsTest` is a gap a user of those programs would hit.

### 0.21 — Freeze

- **Stability audit** of what 1.0 promises to keep: walk every settings key, command id,
  command-line option and documented `-D` property; remove or rename now what should not be kept,
  with a migration; write the list down as the compatibility contract (a decision record).
- Settings written by every 0.x release since `schemaVersion` began load into this one — a test
  with a fixture file per schema version.
- Crash and error reporting: what a user sends when something goes wrong (the Doctor, `--report`,
  the Message Log) is reviewed on each system, and the issue template asks for it.
- Accessibility pass on each system's screen reader (VoiceOver, Orca, NVDA/Narrator), since the
  terminal's reader support shipped in 0.15 and Windows has never heard it.
- Documentation: the website's user guide covers each system's install, upgrade and signature
  check; screenshots from all three.

### 1.0.0-rc.N, then 1.0.0

- Release candidates on all three systems, at least two weeks with no new
  correctness bug filed against the candidate before 1.0.0.
- Nothing merged in the RC window but fixes for regressions.
- The CHANGELOG's 1.0.0 entry is a summary for someone who has never used Termina, plus "upgrading
  from 0.x".

## Not in 1.0

Deliberately after 1.0, so that 1.0 is about trust and not about features. Each stays in
`TODO.md`.

- Key bindings of more than one chord.
- Images (sixel, kitty, iTerm2) and font ligatures.
- The GraalVM native image ([spike of 2026-11-06](spike-staticfx-2026-11-06.md)): worth having,
  first as an extra Linux artifact; not a 1.0 gate.
- Flatpak/Snap, Windows arm64 (unless 0.19 decides otherwise).

## Risks

- **Windows is unknown.** The 0.18 pass may find enough to be a release of its own, or two. Budget
  for it rather than for features.
- **JediTerm.** The emulator's gaps and its unused or half-shipped parts (type-ahead model,
  `CSI … u`, the hyperlink layer) are upstream. A gap that needs an upstream fix needs a pinned,
  patched fork or a wait.
- **Signing costs and dates.** The Windows certificate is a recurring cost and an identity
  process that can take weeks; start it at the beginning of 0.18, not in 0.19. The Apple Developer
  Program membership expires 2027-10-31 and the Developer ID certificate 2027-11-30.
- **Pauta moves.** A new edition during the run-up can add rules; moving to it is its own change,
  and 1.0 is cut against whichever edition is current at the freeze.
- **Hardware.** Every "run by hand" item needs the machine: a Windows box, an Intel Mac, an arm64
  Linux device. List who has which before 0.18.

## Housekeeping found while writing this

- `TODO.md` lists "Restoring the tabs that were open at the last quit" as not done, while 0.15.0's
  changelog says the tabs come back at the next launch and `ui.SessionStore` exists. Either the item
  means something narrower (scrollback? split layouts? running programs?) and should say so, or it
  should go.
- Issue #11 ("OSC 8 hyperlinks are parsed and discarded") looks fixed: 0.11.0's changelog lists OSC 8
  links as clickable, and the gotchas say JediTerm's OSC 8 path is the one used.
