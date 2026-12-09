package com.termina.pty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import org.jspecify.annotations.NullUnmarked;

/**
 * The working directory of a running process, read from the OS.
 *
 * <p>This exists because a terminal cannot rely on the shell to tell it where it is. The
 * conventional channel is an escape sequence — OSC 0 for the title, OSC 7 for the directory — but
 * emitting one is the <em>prompt's</em> job, and a prompt that does not bother is entirely normal:
 * Debian's stock {@code ~/.bashrc} adds the title escape to {@code PS1}, and any prompt framework
 * that replaces {@code PS1} wholesale (Oh My Bash, Starship, powerlevel10k) silently drops it.
 * Asking the OS instead works whatever the user's prompt does, and needs no setup from them.
 *
 * <p>Every call is best-effort and non-throwing: the process may have exited between the caller
 * deciding to ask and the read landing, which is ordinary rather than exceptional.
 */
public final class ProcessCwd {

    private ProcessCwd() {}

    private static final boolean LINUX = com.termina.Os.isLinux();
    private static final boolean MAC = com.termina.Os.isMac();

    private static final boolean WINDOWS = com.termina.Os.isWindows();

    /** True where {@link #of(long)} can ever return a value, so callers can skip polling entirely. */
    public static boolean isSupported() {
        return LINUX || MAC || WINDOWS;
    }

    /**
     * Who says where a tab's shell is: the OS, the shell's own report (OSC 7, or ConEmu's OSC 9;9),
     * or the report with the OS behind it. The same on every OS (OS-04, Pauta 6.0.1).
     */
    public enum Witness {
        /**
         * The OS, wherever it has an answer: a prompt cannot get it wrong, and a shell inside
         * {@code ssh} reports the other machine's directories. A report fills in only until the OS
         * has answered. Every shell whose {@code cd} moves its own process.
         */
        OS,
        /**
         * The shell's report, and the OS until there is one. PowerShell's {@code cd} moves the
         * session's location and never the process's, so the OS goes on naming the directory it
         * started in. That is right until the first {@code cd} and wrong after it, and the prompt
         * Termina gives PowerShell ({@link PowerShellPrompt}) reports on every prompt.
         */
        SHELL_FIRST,
        /**
         * The shell's report or nothing. WSL's launchers: the process is a Windows one standing in
         * for a Linux shell, and its directory is wherever it was started, however far the shell
         * inside has moved.
         */
        SHELL
    }

    /**
     * Whether a directory the shell reports is the tab's directory.
     *
     * @param witness who says, for the tab's program ({@link #witnessFor})
     * @param osAnswered whether the OS has given an answer for this tab
     */
    public static boolean reportFillsIn(Witness witness, boolean osAnswered) {
        return witness != Witness.OS || !osAnswered;
    }

    /**
     * Whether the OS's answer, arriving now, is the tab's directory.
     *
     * @param witness who says, for the tab's program
     * @param shellReported whether the shell has reported a directory for this tab
     */
    public static boolean osAnswerCounts(Witness witness, boolean shellReported) {
        return switch (witness) {
            case OS -> true;
            case SHELL_FIRST -> !shellReported;
            case SHELL -> false;
        };
    }

    /**
     * Where a new tab that inherits from this one starts.
     *
     * @param witness who says, for the tab's program
     * @param known the directory the tab shows: the OS's answer or the shell's report, blank if none
     * @param os asks the OS, now
     */
    public static String inheritedDirectory(
            Witness witness, String known, java.util.function.Supplier<Optional<String>> os) {
        return switch (witness) {
            case OS -> os.get().orElse(known);
            case SHELL_FIRST -> known.isBlank() ? os.get().orElse("") : known;
            case SHELL -> known;
        };
    }

    /**
     * Who says where the program a tab starts is.
     *
     * @param executable the program the tab started — a path or a bare name
     */
    public static Witness witnessFor(String executable) {
        if (executable == null || executable.isBlank()) return Witness.OS;
        String name = fileName(executable);
        if (name.equals("wsl.exe") || name.equals("wsl") || name.equals("wslhost.exe") || isWslBash(executable)) {
            return Witness.SHELL;
        }
        return PowerShellPrompt.isPowerShell(executable) ? Witness.SHELL_FIRST : Witness.OS;
    }

    /**
     * Whether {@code executable} is WSL's {@code bash.exe}: Windows' own, in {@code System32}, or a
     * bare name, which the search path finds there first. Git for Windows' and MSYS2's bash are
     * Windows processes whose {@code cd} moves them (the MSYS2 runtime keeps the Windows directory
     * in step), so for them the OS can say.
     */
    static boolean isWslBash(String executable) {
        String path = executable.strip().replace('/', '\\').toLowerCase(Locale.ROOT);
        if (path.length() > 1 && path.startsWith("\"") && path.endsWith("\"")) {
            path = path.substring(1, path.length() - 1);
        }
        if (!fileName(path).equals("bash.exe")) return false;
        if (path.indexOf('\\') < 0) return true;
        return path.contains("\\windows\\system32\\") || path.contains("\\windows\\sysnative\\");
    }

    /**
     * The process whose directory is the shell's, from the one the PTY started: a launcher's
     * child when it has one of the launcher's own name. Git for Windows' {@code bin\bash.exe} is
     * such a launcher: it starts {@code usr\bin\bash.exe} and waits, and its own directory never
     * moves. Followed only while the one child, a console host aside, has the launcher's file
     * name, so a program the shell runs ({@code vim}, {@code git}) is never taken for it. Pure.
     *
     * @param pid the process the PTY started
     * @param children a process's children
     * @param executable a process's executable, blank when it cannot be read
     */
    static long shellBehindLaunchers(
            long pid,
            java.util.function.LongFunction<java.util.List<Long>> children,
            java.util.function.LongFunction<String> executable) {
        long at = pid;
        for (int depth = 0; depth < 4; depth++) {
            String own = fileName(executable.apply(at));
            if (own.isEmpty()) return at;
            java.util.List<Long> kids = children.apply(at).stream()
                    .filter(kid -> !fileName(executable.apply(kid)).equals("conhost.exe"))
                    .toList();
            if (kids.size() != 1 || !fileName(executable.apply(kids.get(0))).equals(own)) return at;
            at = kids.get(0);
        }
        return at;
    }

    private static java.util.List<Long> childrenOf(long pid) {
        return ProcessHandle.of(pid)
                .map(p -> p.children().map(ProcessHandle::pid).toList())
                .orElse(java.util.List.of());
    }

    private static String executableOf(long pid) {
        return ProcessHandle.of(pid).flatMap(p -> p.info().command()).orElse("");
    }

    /** The last element of a Windows or POSIX path, lower-cased. */
    static String fileName(String executable) {
        String name = executable.strip();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return name.substring(slash + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * @param pid the process to ask about — for us, the shell attached to the PTY
     * @return its current working directory, or empty if this platform cannot say
     */
    public static Optional<String> of(long pid) {
        if (pid <= 0) return Optional.empty();
        try {
            if (LINUX) return linux(pid);
            if (MAC) return mac(pid);
            if (WINDOWS)
                return WindowsCwd.of(shellBehindLaunchers(pid, ProcessCwd::childrenOf, ProcessCwd::executableOf));
        } catch (Throwable t) {
            // Includes UnsatisfiedLinkError from the macOS path on a system that has moved libproc.
            // A terminal that cannot read a cwd shows a less useful title; it does not fail.
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static Optional<String> linux(long pid) {
        Path link = Path.of("/proc", Long.toString(pid), "cwd");
        if (!Files.isSymbolicLink(link)) return Optional.empty();
        String target;
        try {
            target = Files.readSymbolicLink(link).toString();
        } catch (Exception e) {
            return Optional.empty();
        }
        // The kernel appends this when the directory has been unlinked underneath the process.
        // It is a description, not part of any path, and showing it in a tab reads as corruption.
        if (target.endsWith(DELETED)) target = target.substring(0, target.length() - DELETED.length());
        return target.isBlank() ? Optional.empty() : Optional.of(target);
    }

    private static final String DELETED = " (deleted)";

    // --- macOS ------------------------------------------------------------------------------
    //
    // proc_pidinfo(PROC_PIDVNODEPATHINFO) fills a `struct proc_vnodepathinfo`, whose first member
    // is the current directory. Rather than map the struct in JNA — twenty-odd fields, every one
    // of them a chance to get an offset wrong — the path is read at its fixed offset:
    //
    //   struct proc_vnodepathinfo { struct vnode_info_path pvi_cdir; pvi_rdir; };   // 2 x 1176
    //   struct vnode_info_path    { struct vnode_info vip_vi;  char vip_path[1024]; };
    //   struct vnode_info         { struct vinfo_stat (136); int vi_type; int vi_pad; fsid_t (8); }
    //
    // so vip_path of the current directory begins 152 bytes in. These are ABI-stable public
    // structures in <sys/proc_info.h>; they have not changed since 10.5.

    private static final int PROC_PIDVNODEPATHINFO = 9;
    private static final int VNODE_PATH_INFO_SIZE = 2352;
    private static final int CDIR_PATH_OFFSET = 152;
    private static final int MAX_PATH_LEN = 1024;

    /**
     * Loaded lazily so that the JNA classes are never touched off macOS — a plain static field
     * would run {@code Native.load} at class initialisation on every platform.
     */
    @NullUnmarked // a native binding follows the C API's nullness
    private interface LibProc extends Library {
        LibProc INSTANCE = Native.load("proc", LibProc.class);

        int proc_pidinfo(int pid, int flavor, long arg, Pointer buffer, int buffersize);
    }

    private static Optional<String> mac(long pid) {
        try (Memory buffer = new Memory(VNODE_PATH_INFO_SIZE)) {
            buffer.clear();
            int written =
                    LibProc.INSTANCE.proc_pidinfo((int) pid, PROC_PIDVNODEPATHINFO, 0, buffer, VNODE_PATH_INFO_SIZE);
            // A short write means the struct we were given is not the one we are reading.
            if (written < CDIR_PATH_OFFSET + 1) return Optional.empty();
            String path = buffer.getString(CDIR_PATH_OFFSET);
            return path == null || path.isBlank() || path.length() > MAX_PATH_LEN
                    ? Optional.empty()
                    : Optional.of(path);
        }
    }
}
