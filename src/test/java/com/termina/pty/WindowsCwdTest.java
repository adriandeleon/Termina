package com.termina.pty;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import com.termina.pty.ProcessCwd.Witness;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The walk from a PEB to the current directory, against a made-up address space laid out as 64-bit
 * Windows lays out a process. Only the walk: the system calls around it have not been run.
 */
class WindowsCwdTest {

    /** Byte-addressed memory with a few regions written into it; anything else cannot be read. */
    private static final class FakeProcess implements WindowsCwd.AddressSpace {
        final Map<Long, byte[]> regions = new HashMap<>();

        void pointer(long at, long value) {
            regions.put(
                    at,
                    ByteBuffer.allocate(8)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .putLong(value)
                            .array());
        }

        void ushort(long at, int value) {
            regions.put(
                    at,
                    ByteBuffer.allocate(2)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .putShort((short) value)
                            .array());
        }

        void bytes(long at, byte[] value) {
            regions.put(at, value);
        }

        @Override
        public byte[] read(long address, int length) {
            byte[] region = regions.get(address);
            return region != null && region.length >= length ? java.util.Arrays.copyOf(region, length) : null;
        }
    }

    private static final long PEB = 0x7ff6_1000_0000L;
    private static final long PARAMETERS = 0x0000_01a0_0002_0000L;
    private static final long BUFFER = 0x0000_01a0_0003_0000L;

    private static FakeProcess processIn(String directory) {
        FakeProcess process = new FakeProcess();
        byte[] utf16 = directory.getBytes(StandardCharsets.UTF_16LE);
        process.pointer(PEB + WindowsCwd.PEB_PROCESS_PARAMETERS, PARAMETERS);
        process.ushort(PARAMETERS + WindowsCwd.PARAMETERS_CURRENT_DIRECTORY_LENGTH, utf16.length);
        process.pointer(PARAMETERS + WindowsCwd.PARAMETERS_CURRENT_DIRECTORY_BUFFER, BUFFER);
        process.bytes(BUFFER, utf16);
        return process;
    }

    @Test
    void followsThePebToTheDirectoryWithoutItsTrailingBackslash() {
        assertEquals(Optional.of("C:\\Users\\adl\\src"), WindowsCwd.read(PEB, processIn("C:\\Users\\adl\\src\\")));
    }

    @Test
    void theRootKeepsItsBackslash() {
        assertEquals(Optional.of("D:\\"), WindowsCwd.read(PEB, processIn("D:\\")));
    }

    @Test
    void aPathOutsideTheBasicPlaneSurvives() {
        assertEquals(
                Optional.of("C:\\Users\\adl\\\uD83D\uDCC1 notes"),
                WindowsCwd.read(PEB, processIn("C:\\Users\\adl\\\uD83D\uDCC1 notes\\")));
    }

    @Test
    void anUnreadableStepAnswersNothing() {
        FakeProcess process = processIn("C:\\x\\");
        process.regions.remove(BUFFER);
        assertTrue(WindowsCwd.read(PEB, process).isEmpty());
        assertTrue(WindowsCwd.read(0, processIn("C:\\x\\")).isEmpty());
        assertTrue(WindowsCwd.read(PEB, new FakeProcess()).isEmpty());
    }

    @Test
    void aLengthThatCannotBeAPathIsAMisreadNotAPath() {
        FakeProcess odd = processIn("C:\\x\\");
        odd.ushort(PARAMETERS + WindowsCwd.PARAMETERS_CURRENT_DIRECTORY_LENGTH, 7);
        assertTrue(WindowsCwd.read(PEB, odd).isEmpty());
        FakeProcess empty = processIn("C:\\x\\");
        empty.ushort(PARAMETERS + WindowsCwd.PARAMETERS_CURRENT_DIRECTORY_LENGTH, 0);
        assertTrue(WindowsCwd.read(PEB, empty).isEmpty());
    }

    @Test
    void aShellsOwnReportFillsInWhereTheOsIsNotTheWitnessOrHasNoAnswer() {
        // OS-04 (Pauta 6.0.1): no OS in the rule. A WSL tab, whose process is the launcher, a
        // PowerShell tab, whose cd does not move its process, and a tab the OS has not answered for,
        // take the report; any other tab keeps the OS's answer.
        assertTrue(ProcessCwd.reportFillsIn(Witness.SHELL, false), "the launcher's tab");
        assertTrue(ProcessCwd.reportFillsIn(Witness.SHELL, true));
        assertTrue(ProcessCwd.reportFillsIn(Witness.SHELL_FIRST, true), "PowerShell, after the OS answered");
        assertTrue(ProcessCwd.reportFillsIn(Witness.OS, false), "the OS has said nothing yet");
        assertFalse(ProcessCwd.reportFillsIn(Witness.OS, true), "the OS has answered");
    }

    @Test
    void theOsAnswerCountsUntilAShellThatGoesFirstHasReported() {
        assertTrue(ProcessCwd.osAnswerCounts(Witness.OS, true), "a report never displaces the OS");
        assertTrue(ProcessCwd.osAnswerCounts(Witness.SHELL_FIRST, false), "PowerShell before its first prompt");
        assertFalse(ProcessCwd.osAnswerCounts(Witness.SHELL_FIRST, true), "and not after it");
        assertFalse(ProcessCwd.osAnswerCounts(Witness.SHELL, false), "never for the launcher");
    }

    @Test
    void aNewTabInheritsFromWhoeverIsTheWitness() {
        Supplier<Optional<String>> os = () -> Optional.of("C:\\Users\\me");
        Supplier<Optional<String>> silent = Optional::empty;
        assertEquals("C:\\Users\\me", ProcessCwd.inheritedDirectory(Witness.OS, "C:\\elsewhere", os));
        assertEquals("C:\\elsewhere", ProcessCwd.inheritedDirectory(Witness.OS, "C:\\elsewhere", silent));
        // The case this exists for: PowerShell has cd'd to C:\Users, the OS still says the home.
        assertEquals("C:\\Users", ProcessCwd.inheritedDirectory(Witness.SHELL_FIRST, "C:\\Users", os));
        assertEquals("C:\\Users\\me", ProcessCwd.inheritedDirectory(Witness.SHELL_FIRST, "", os), "no report yet");
        assertEquals("", ProcessCwd.inheritedDirectory(Witness.SHELL_FIRST, "", silent));
        assertEquals("/home/me/src", ProcessCwd.inheritedDirectory(Witness.SHELL, "/home/me/src", os));
        assertEquals("", ProcessCwd.inheritedDirectory(Witness.SHELL, "", os), "the launcher's own is never it");
    }

    @Test
    void eachProgramHasItsWitness() {
        assertEquals(Witness.SHELL, ProcessCwd.witnessFor("wsl.exe"));
        assertEquals(Witness.SHELL, ProcessCwd.witnessFor("C:\\Windows\\System32\\wsl.exe"));
        assertEquals(Witness.SHELL, ProcessCwd.witnessFor("C:\\Windows\\System32\\bash.exe"));
        assertEquals(Witness.SHELL_FIRST, ProcessCwd.witnessFor("pwsh.exe"));
        assertEquals(Witness.SHELL_FIRST, ProcessCwd.witnessFor("C:\\Program Files\\PowerShell\\7\\pwsh.exe"));
        assertEquals(
                Witness.SHELL_FIRST,
                ProcessCwd.witnessFor("C:\\WINDOWS\\System32\\WindowsPowerShell\\v1.0\\powershell.exe"));
        assertEquals(Witness.SHELL_FIRST, ProcessCwd.witnessFor("/usr/local/bin/pwsh"), "on every OS");
        assertEquals(Witness.OS, ProcessCwd.witnessFor("C:\\WINDOWS\\system32\\cmd.exe"));
        assertEquals(Witness.OS, ProcessCwd.witnessFor("/bin/bash"));
        assertEquals(Witness.OS, ProcessCwd.witnessFor(""));
    }
}
