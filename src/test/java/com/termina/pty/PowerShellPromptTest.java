package com.termina.pty;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which PowerShell commands get the prompt that reports the directory, and what it is. Whether
 * PowerShell runs it is checked on Windows by hand (docs/testing.md); the decision is checked here.
 */
class PowerShellPromptTest {

    private static final String POWERSHELL = "C:\\WINDOWS\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
    private static final String PWSH = "C:\\Program Files\\PowerShell\\7\\pwsh.exe";

    @Test
    void theDiscoveredProfilesGetThePrompt() {
        // What ShellDiscovery and ShellLauncher start: the executable and -NoLogo.
        for (String exe : List.of(POWERSHELL, PWSH, "pwsh", "/usr/local/bin/pwsh")) {
            List<String> command = PowerShellPrompt.withDirectoryReport(List.of(exe, "-NoLogo"));
            assertEquals(
                    List.of(
                            exe,
                            "-NoLogo",
                            "-NoExit",
                            "-EncodedCommand",
                            PowerShellPrompt.encoded(PowerShellPrompt.SCRIPT)),
                    command,
                    exe);
        }
        assertEquals(
                5,
                PowerShellPrompt.withDirectoryReport(List.of(PWSH, "-NoLogo", "-NoExit"))
                        .size(),
                "one -NoExit");
        assertEquals(4, PowerShellPrompt.withDirectoryReport(List.of(PWSH)).size(), "a bare pwsh is a session too");
    }

    @Test
    void switchesThatOnlyShapeTheSessionKeepIt() {
        for (List<String> args : List.of(
                List.of("-NoProfile"),
                List.of("-nop", "-nol"),
                List.of("-ExecutionPolicy", "Bypass", "-NoLogo"),
                List.of("/NoLogo", "-WorkingDirectory", "C:\\src"),
                List.of("-Login"),
                List.of("-MTA"))) {
            assertTrue(PowerShellPrompt.onlyStartsASession(args), args.toString());
        }
    }

    @Test
    void aCommandAFileOrAnythingUnknownIsLeftAlone() {
        for (List<String> args : List.of(
                List.of("-Command", "Get-Date"),
                List.of("-c", "ls"),
                List.of("-NoLogo", "-File", "build.ps1"),
                List.of("build.ps1"),
                List.of("-EncodedCommand", "ZABpAHIA"),
                List.of("-e", "ZABpAHIA"),
                List.of("-ExecutionPolicy"),
                List.of("-ExecutionPolicy:Bypass"),
                List.of("-NonInteractive"),
                List.of("-Version", "2"),
                List.of("-"))) {
            List<String> command = new java.util.ArrayList<>(List.of(PWSH));
            command.addAll(args);
            assertSame(command, PowerShellPrompt.withDirectoryReport(command), args.toString());
        }
    }

    @Test
    void otherProgramsAreLeftAlone() {
        for (List<String> command : List.of(
                List.of("C:\\WINDOWS\\system32\\cmd.exe"),
                List.of("/bin/bash", "-l"),
                List.of("wsl.exe", "-d", "Debian"),
                List.of("C:\\tools\\powershell-helper.exe"),
                List.<String>of())) {
            assertSame(command, PowerShellPrompt.withDirectoryReport(command), command.toString());
        }
        assertFalse(PowerShellPrompt.isPowerShell(""));
        assertTrue(PowerShellPrompt.isPowerShell("PWSH.EXE"));
    }

    @Test
    void thePromptReportsTheLocationAndKeepsTheUsersOwn() {
        String script = PowerShellPrompt.SCRIPT;
        // ConEmu's OSC 9;9, quoted, ended by BEL: what OscSequences.conEmuDirectory reads.
        assertTrue(script.contains("[char]27 + ']9;9;\"' + $here.ProviderPath + '\"' + [char]7"), script);
        assertTrue(script.contains("$here.Provider.Name -eq 'FileSystem'"), "only a directory, not a registry drive");
        assertTrue(script.contains("$global:__terminaPrompt = $function:prompt"), "wraps the profile's prompt");
        assertTrue(script.contains("& $global:__terminaPrompt"), "and still draws it");
        assertTrue(script.contains("Test-Path variable:global:__terminaPrompt"), "once");
        assertTrue(script.contains("$ok = $global:?") && script.contains("Write-Error"), "keeps $? for the prompt");
        assertTrue(script.contains("$global:LASTEXITCODE = $exit"), "and $LASTEXITCODE");
        assertFalse(script.contains("`e"), "Windows PowerShell 5.1 has no `e escape");
    }

    @Test
    void theScriptIsEncodedAsPowerShellDecodesIt() {
        String encoded = PowerShellPrompt.encoded("dir");
        assertEquals("ZABpAHIA", encoded);
        assertEquals("dir", new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_16LE));
    }
}
