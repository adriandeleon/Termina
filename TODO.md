# TODO

The open list: what Termina does not do yet, or has not been checked on. It is kept in the same pull
request as the change, so an item goes when the change that closes it lands and a new one is added
with the change that leaves it open. What has shipped is in [`CHANGELOG.md`](CHANGELOG.md).

## Pauta 6.2.0

The rules of [Pauta](https://pauta-project.dev/6.2.0/) not met yet, as
[`pauta.json`](src/main/resources/com/termina/pauta.json) records them and Help ▸ Pauta Conformance
shows them; tracked in [adriandeleon/Termina#92](https://github.com/adriandeleon/Termina/issues/92).
A test fails when this list and that file disagree.

### MUST

None: every MUST of the edition is met, which makes the conformance Core.

### SHOULD

- [ ] **[REL-17](https://pauta-project.dev/6.2.0/release/#rel-17)** The Windows installer is not signed.

One SHOULD is a recorded deviation and not open work:
[KBD-04](https://pauta-project.dev/6.2.0/keyboard/#kbd-04), on macOS's screen menu bar, in
[decision 0014](docs/decisions/0014-no-reason-on-a-greyed-row-of-the-macos-menu-bar.md).

Every optional rule (MAY) that applies is met.

## Never run

The first pass by hand was on 2026-12-06, on Windows 11 (x64, in a VM) and macOS 27 (Apple
Silicon); what it reached is in [`docs/reference/device-pass-2026-12-06.md`](docs/reference/device-pass-2026-12-06.md).
What it did not reach:

- [ ] **Windows:** the PowerShell toast, the switch to the High Contrast theme when Windows'
  high-contrast mode comes on, Git Bash and WSL in the shell discovery (the machine had neither),
  HiDPI scaling, the menu bar in the title bar, and a second launch handing off to the first.
  The MSI is unsigned.
- [ ] **macOS:** the names `Termina.app` gives the application menu's Hide and Quit (the pass ran
  from the `java` command, where they read "com.termina.App"), and the Doctor on a real desktop
  (seen headless only).
- [ ] **The Doctor and the menus' reasons on a real Linux desktop.** Seen in headless captures and
  tests only.

## Found by hand

- [ ] **macOS 27: Settings is in the wrong place in the application menu.** It sits between Hide
  and Hide Others, and neither separator `MacAppMenu` inserts under About and Settings appears;
  the separator inserts seem to make no native item, so the index Settings goes in at is one too
  far. Seen 2026-12-06.

## Terminal

- [ ] Key bindings of more than one chord.
- [ ] Images (sixel, the kitty and iTerm2 protocols) and font ligatures.
- [ ] The emulator's gaps that nothing repairs yet, pinned in `EmulatorGapsTest`: REP, DECSLRM and
  cursor blink (`?12`).
- [ ] Restoring the tabs that were open at the last quit.

## Performance

- [ ] Damage tracking: a dirty frame redraws every visible row
  ([review of 2026-11-06](docs/reference/review-2026-11-06.md), 3.1, and the items listed as not
  done at its top).
