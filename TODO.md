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

The passes by hand were on 2026-12-06, on Windows 11 (x64, in a VM) and macOS 27 (Apple
Silicon), and on 2026-12-08, on the same Windows machine; what they reached is in
[`docs/reference/device-pass-2026-12-06.md`](docs/reference/device-pass-2026-12-06.md) and
[`docs/reference/device-pass-2026-12-08.md`](docs/reference/device-pass-2026-12-08.md). What they did
not reach:

- [ ] **Windows:** the switch to and from the High Contrast theme while Termina runs (the VM's
  Windows would not switch; starting with it on draws the theme), WSL in the shell discovery (the
  machine has none), scaling other than 200%, and an arm64 machine. The MSI is unsigned.
- [ ] **macOS:** the names `Termina.app` gives the application menu's Hide and Quit (the pass ran
  from the `java` command, where they read "com.termina.App"), and the Doctor on a real desktop
  (seen headless only).
- [ ] **The Doctor and the menus' reasons on a real Linux desktop.** Seen in headless captures and
  tests only.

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
