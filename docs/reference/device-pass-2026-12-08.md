# Device pass — 2026-12-08

The second pass on the Windows 11 VM of the [first](device-pass-2026-12-06.md), covering what that
one did not reach. `master` at `af25bee`, from CI's MSI. Driven over SSH; what needs a desktop ran
in the signed-in session through a scheduled task, and what needs eyes was watched by hand. What
it did not reach is in [`TODO.md`](../../TODO.md), under "Never run".

| What | How | Result |
|---|---|---|
| 400 000 lines of output | headless, Command Prompt | Through ConPTY in 3.2 s; the screen ends on the last line and a prompt. |
| Ctrl+C | desktop | `ping` stops ("Control-C"), and cmd asks "Terminate batch job (Y/N)?". A program reading keys gets Ctrl+C as character 3. |
| A full-screen program | headless | `edit` draws, box lines included, and redraws to the window after a resize. |
| Single instance | desktop | A second launch from `C:\Windows` exits in about a second, and the first opens a tab there. |
| 200% scaling | desktop, by eye | Sharp, a normal-sized window, tabs and menu bar right. |
| Menu bar in the title bar | desktop, by eye | On by default, and drawn right. |
| Toast (OSC 9) | desktop | Shown, as Windows PowerShell's, from a background tab in Command Prompt and in PowerShell 7, and from the focused tab once Termina is in the background. None while you are looking at the pane, as intended. |
| High Contrast | desktop | Starting Termina with it on draws the high-contrast theme. The switch while running is unseen: this unactivated Windows sets the flag but switches nothing, not even its own windows. |
| Git Bash | headless | Found by discovery (`"C:\Program Files\Git\bin\bash.exe" --login -i`). Draws its prompt and colours. **A split after `cd` opened in the home folder**; fixed in #138, whose MSI opens it in the shell's folder, with Command Prompt and PowerShell unchanged. |
| WSL | | Not installed; not tried. |

**Git Bash and the folder.** Two things stood between a split and Git Bash's folder. Termina took
every `bash.exe` for WSL's (`System32\bash.exe`, whose own folder is not the Linux shell's) and so
waited for a report of the folder, which Git Bash never sends. And `Git\bin\bash.exe` is a launcher:
it starts `Git\usr\bin\bash.exe` and waits, and only that child's folder moves with `cd` (the
MSYS2 runtime keeps the Windows folder in step). `ProcessCwd` now tells WSL's bash from others by
its path, and on Windows reads through a launcher to the one child of its own name.

## What the harness taught

- **A process started over SSH ignores Ctrl+C, and so do its children.** Ctrl+C reached the
  program as character 3 but stopped nothing in a headless run over SSH; the same run on the
  desktop stopped `ping`. Test Ctrl+C on the desktop.
- **The desktop is reachable from SSH through a scheduled task** run as the signed-in user
  (`schtasks /create … /it`, then `/run`). A task stays "Running" while anything it started does,
  and refuses a second run until then, so use one task per run. A window it opens does not come
  to the front.
- **Screenshots from such a task are not to be trusted on this VM.** `CopyFromScreen` returned the
  same frame twice, without Termina's window, which Windows reported as visible and in front.
  `PrintWindow` returns white for a Direct3D window. Termina's own `-Dtermina.capture` picture,
  and a person looking, are what to go by.
- **There is no `-Dtermina.captureProfile`.** To run a profile in a capture, make it the default in
  the run's `settings.json` (`"profiles.default" : "git-bash"`).
