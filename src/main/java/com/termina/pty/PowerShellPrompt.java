package com.termina.pty;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The prompt Termina gives an interactive PowerShell, so that it says where it is.
 *
 * <p>PowerShell's {@code cd} (Set-Location) moves the session's location and never the process's
 * working directory, so the OS, which Termina asks for every other shell ({@link ProcessCwd}),
 * names the directory PowerShell started in however far it has moved since. A new tab or split from
 * a PowerShell tab opened there, not where the user had gone. The answer has to come from the
 * shell: this wraps whatever prompt the user's profile set with one that first writes ConEmu's
 * {@code OSC 9;9} with the location, the sequence the Windows Terminal recipe for PowerShell uses and
 * that Termina already reads. VS Code's terminal does the same kind of thing for PowerShell.
 *
 * <p>Added as {@code -NoExit -EncodedCommand …}: the profile has loaded by the time it runs, so the
 * prompt it wraps is the user's own (oh-my-posh, Starship, a hand-written one), and nothing is
 * echoed. The prompt it wraps still sees the last command's {@code $?} and {@code $LASTEXITCODE},
 * which a prompt that shows failures reads. Only where the command runs nothing of its own: every
 * argument has to be one of a few switches that start an ordinary interactive session; a command,
 * a file or anything unrecognised leaves the command line as it was.
 */
public final class PowerShellPrompt {

    private PowerShellPrompt() {}

    private static final Set<String> EXECUTABLES =
            Set.of("powershell", "powershell.exe", "pwsh", "pwsh.exe", "pwsh-preview", "pwsh-preview.exe");

    /** Switches that change nothing about whether the session is an interactive prompt. */
    private static final Set<String> HARMLESS = Set.of(
            "nologo", "nol", "noprofile", "nop", "noexit", "noe", "mta", "sta", "login", "l", "interactive", "i");

    /** Switches that take a value and are as harmless; the value is skipped with them. */
    private static final Set<String> HARMLESS_WITH_VALUE =
            Set.of("executionpolicy", "ex", "ep", "windowstyle", "w", "workingdirectory", "wd");

    /**
     * Wraps the prompt once, even if run again; keeps {@code $?} and {@code $LASTEXITCODE} for the
     * prompt it wraps, the way VS Code's integration does; reports only a filesystem location (a
     * registry drive has no directory to open a tab in). BEL ends the sequence.
     */
    static final String SCRIPT = """
            if (-not (Test-Path variable:global:__terminaPrompt)) {
              $global:__terminaPrompt = $function:prompt
              function global:prompt {
                $ok = $global:?
                $exit = $global:LASTEXITCODE
                $here = $executionContext.SessionState.Path.CurrentLocation
                $report = ''
                if ($here.Provider.Name -eq 'FileSystem') {
                  $report = [char]27 + ']9;9;"' + $here.ProviderPath + '"' + [char]7
                }
                $global:LASTEXITCODE = $exit
                if (-not $ok) { Write-Error 'failed' -ErrorAction Ignore }
                $report + (& $global:__terminaPrompt)
              }
            }
            """;

    /** Whether the program is PowerShell, Windows PowerShell or PowerShell 7, by its file name. */
    public static boolean isPowerShell(String executable) {
        return executable != null && !executable.isBlank() && EXECUTABLES.contains(ProcessCwd.fileName(executable));
    }

    /**
     * The command with the prompt added, or the command itself where it is not an interactive
     * PowerShell.
     */
    public static List<String> withDirectoryReport(List<String> command) {
        if (command.isEmpty() || !isPowerShell(command.getFirst())) return command;
        List<String> args = command.subList(1, command.size());
        if (!onlyStartsASession(args)) return command;
        List<String> wrapped = new ArrayList<>(command);
        if (!hasNoExit(args)) wrapped.add("-NoExit");
        wrapped.add("-EncodedCommand");
        wrapped.add(encoded(SCRIPT));
        return List.copyOf(wrapped);
    }

    /** Every argument a switch that leaves the session an interactive prompt, with its value. */
    static boolean onlyStartsASession(List<String> args) {
        for (int i = 0; i < args.size(); i++) {
            String name = switchName(args.get(i));
            if (name == null) return false; // a bare argument is a file or a command
            if (HARMLESS.contains(name)) continue;
            if (HARMLESS_WITH_VALUE.contains(name) && i + 1 < args.size()) {
                i++;
                continue;
            }
            return false;
        }
        return true;
    }

    private static boolean hasNoExit(List<String> args) {
        return args.stream().map(PowerShellPrompt::switchName).anyMatch(n -> "noexit".equals(n) || "noe".equals(n));
    }

    /** The switch an argument names, lower-cased and without its dash or slash, or null. */
    private static @org.jspecify.annotations.Nullable String switchName(String arg) {
        if (arg.length() < 2) return null;
        char first = arg.charAt(0);
        if (first != '-' && first != '/') return null;
        String name = arg.substring(arg.startsWith("--") ? 2 : 1);
        int colon = name.indexOf(':'); // -ExecutionPolicy:Bypass carries its value
        if (colon >= 0) return null;
        return name.toLowerCase(Locale.ROOT);
    }

    /** What {@code -EncodedCommand} takes: the script as UTF-16LE, in Base64. */
    static String encoded(String script) {
        return Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
    }
}
