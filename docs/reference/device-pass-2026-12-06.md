# Device pass — 2026-12-06

The first time Termina was run by hand on Windows, and the first look at the macOS items that had
only been seen headless or in tests. Driven over SSH; screenshots were taken on each machine. What
the pass did not reach is in [`TODO.md`](../../TODO.md), under "Never run".

## Windows 11 (x64, a VMware VM, build 26300)

The released MSIs from GitHub, then CI's MSIs for the two fixes below.

| What | Result |
|---|---|
| MSI 0.17.0: install, uninstall, 0.16.0 → 0.17.0 upgrade | Works. Per-user, no elevation; one entry in Installed apps after the upgrade; nothing left after uninstall. |
| `termina-cli --version`, `--report` | Work. |
| ConPTY: Windows PowerShell and Command Prompt | Start; ANSI colour, bold, background, UTF-8 and double-width CJK draw correctly. |
| Shell discovery | Windows PowerShell and Command Prompt found; WSL's UTF-16 "not installed" answer makes no entry. After installing PowerShell 7.7 from winget, it is found through the `WindowsApps\pwsh.exe` alias and becomes the default. |
| `pty.WindowsCwd`, the PEB walk | Works: in Command Prompt, `cd..` then Split Right opens the new pane in the parent folder. |
| New pane after `cd` in PowerShell | **Was wrong**: opened in the folder PowerShell started in. Fixed in #135. |
| MSI shortcuts | **Were wrong**: `termina-cli` had a Start menu entry and a desktop shortcut. Fixed in #134. |
| Closing a tab | pty4j logs "TerminateProcess … Access is denied" for a shell that has already exited; nothing is left running. Log noise. |

**PowerShell's `cd` does not move its process** ([gotcha](../gotchas.md)), so the OS reports the
folder PowerShell started in. #135 gives an interactive PowerShell a prompt that reports its location
(OSC 9;9) and believes that report first. Checked with Windows PowerShell 5.1, PowerShell 7.7, a
profile prompt that prints `$?` and `$LASTEXITCODE` (unchanged by the wrapper), and oh-my-posh (its
error segment still turns red, and a split after `cd..` opens in the parent).

**The MSI's extra launcher kept its shortcuts** because jpackage 25 drops a launcher's "no shortcut"
on the way through the app image ([gotcha](../gotchas.md)). #134 writes the hints into the image,
and CI now builds the MSI on Windows and reads its Shortcut table. Installing that MSI over 0.17.0
removed both `termina-cli` shortcuts.

## macOS 27 (Apple Silicon)

`master` at `429eee4`, built from a worktree with JDK 26 and run from the `java` command (not the
bundled app), with a config folder of its own.

| What | How | Result |
|---|---|---|
| `--version` | | Works. |
| A split after `cd` in zsh | headless | Opens in the shell's folder (from the OS). |
| Doctor | headless | Every row OK: shell, settings folder, Git, GitHub CLI, notifications (`osascript`), link opener (`open`). Not yet seen on a real desktop. |
| Option+drag | headless, then by hand | A block on the macOS path with synthetic events, and by hand on the real screen over `ls -la /usr`: the same columns on every row, straight over Nerd Font icons. |
| Notification (OSC 9) | real screen | A background tab's request appears as a macOS banner; untitled, it is named after the tab ("printf", the program running in it then); the tab gets its mark. |
| Greyed rows of the screen menu bar | real screen | Correct: with no prompt marks, Previous Prompt, Next Prompt and Select Last Output are greyed. No reason is shown, as [decision 0014](../decisions/0014-no-reason-on-a-greyed-row-of-the-macos-menu-bar.md) records. |
| About and Settings in the application menu | real screen | Both there (not clicked). **Settings was misplaced**: between Hide and Hide Others, with neither of the separators `MacAppMenu` inserts, because Glass appends a separator wherever it is asked to put one ([gotcha](../gotchas.md)). Fixed the same day: About, a separator, Settings, a separator, then Glass's items, seen on the real menu bar. Its chord is in its title by design (`MacAppMenu`). Hide and Quit read "com.termina.App" from the `java` command; the bundle's names were not seen. |

The headless harness draws the menu titles over the terminal's top row on macOS; on the real screen
they are in the system menu bar. That is the harness, not the app.
