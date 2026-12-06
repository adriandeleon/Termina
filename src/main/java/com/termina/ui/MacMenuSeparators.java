package com.termina.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import org.jspecify.annotations.Nullable;

/**
 * The separators under the items {@link MacAppMenu} adds to the macOS application menu, put into
 * the native menu directly.
 *
 * <p>Glass cannot put a separator anywhere but at the end of a menu on macOS: its native insert
 * ignores the position it is given for one ({@code addItem:} rather than {@code insertItem:atIndex:}
 * in {@code GlassMenu.m}), while its Java side records the separator at that position. The two
 * separators {@code MacAppMenu} used to insert went under Quit, where macOS draws nothing for them,
 * and every index after them was one too far on the native side: Settings came out between Hide
 * and Hide Others (seen on macOS 27, 2026-12-06). So the separators are made here, with
 * {@code [NSMenuItem separatorItem]}, in the application menu itself — the submenu of the main
 * menu's first item — and Glass is only asked for the items.
 *
 * <p>Where they go is decided by the pure methods, from the menu's titles; the rest is the few
 * Objective-C messages that read and change it, run on the FX thread, which on macOS is AppKit's
 * main thread. Every call is best-effort and never throws.
 */
final class MacMenuSeparators {

    private MacMenuSeparators() {}

    /**
     * Where to insert a separator so each of {@code ours} has one under it, in the order to insert
     * them: from the bottom up, so each index is still right when its turn comes.
     *
     * @param titles the menu's items from the top, null for a separator
     * @param ours the titles of the items that want a separator under them
     */
    static List<Integer> insertions(List<@Nullable String> titles, Set<String> ours) {
        List<Integer> at = new ArrayList<>();
        for (int i = titles.size() - 1; i >= 0; i--) {
            String title = titles.get(i);
            if (title == null || !ours.contains(title)) continue;
            boolean separatedAlready = i + 1 < titles.size() && titles.get(i + 1) == null;
            if (!separatedAlready) at.add(i + 1);
        }
        return at;
    }

    /**
     * Where an item goes to sit under {@code above} and the separator under it: after the
     * separator when there is one, right after {@code above} when there is not, and at the top
     * when {@code above} is not in the menu.
     */
    static int under(List<@Nullable String> titles, String above) {
        int i = titles.indexOf(above);
        if (i < 0) return 0;
        return i + 1 < titles.size() && titles.get(i + 1) == null ? i + 2 : i + 1;
    }

    /** The application menu's titles from the top, null for a separator; empty when it cannot be read. */
    static List<@Nullable String> titles() {
        List<@Nullable String> titles = new ArrayList<>();
        try {
            Pointer menu = applicationMenu();
            if (menu == null) return titles;
            long count = sendLong(menu, "numberOfItems");
            for (long i = 0; i < count; i++) {
                Pointer item = send(menu, "itemAtIndex:", i);
                if (item == null) return new ArrayList<>();
                if ((sendLong(item, "isSeparatorItem") & 0xFF) != 0) {
                    titles.add(null);
                    continue;
                }
                Pointer title = send(item, "title");
                Pointer utf8 = title == null ? null : send(title, "UTF8String");
                titles.add(utf8 == null ? "" : utf8.getString(0, "UTF-8"));
            }
            return titles;
        } catch (RuntimeException | LinkageError e) {
            log("could not read the application menu: " + e);
            return new ArrayList<>();
        }
    }

    /** Puts a separator under each of {@code ours} that has none. Returns how many it inserted. */
    static int addUnder(Set<String> ours) {
        try {
            Pointer menu = applicationMenu();
            if (menu == null) return 0;
            List<Integer> at = insertions(titles(), ours);
            for (int index : at) {
                Pointer separator = send(objcClass("NSMenuItem"), "separatorItem");
                if (separator == null) return 0;
                send(menu, "insertItem:atIndex:", separator, (long) index);
            }
            return at.size();
        } catch (RuntimeException | LinkageError e) {
            log("no separators in the application menu: " + e);
            return 0;
        }
    }

    /** {@code [[[NSApp mainMenu] itemAtIndex:0] submenu]}, or null before there is one. */
    private static @Nullable Pointer applicationMenu() {
        Pointer app = send(objcClass("NSApplication"), "sharedApplication");
        Pointer main = app == null ? null : send(app, "mainMenu");
        if (main == null || sendLong(main, "numberOfItems") < 1) return null;
        Pointer first = send(main, "itemAtIndex:", 0L);
        return first == null ? null : send(first, "submenu");
    }

    // --- The Objective-C runtime, through JNA ---------------------------------------------------
    //
    // objc_msgSend is called with the arguments each selector takes, never as a variadic function:
    // on Apple silicon a variadic call passes them on the stack, where the method does not look.

    private static NativeLibrary objc() {
        return NativeLibrary.getInstance("objc");
    }

    private static Pointer objcClass(String name) {
        return objc().getFunction("objc_getClass").invokePointer(new Object[] {name});
    }

    private static Pointer selector(String name) {
        return objc().getFunction("sel_registerName").invokePointer(new Object[] {name});
    }

    private static @Nullable Pointer send(Pointer receiver, String selector, Object... args) {
        return msgSend().invokePointer(arguments(receiver, selector, args));
    }

    private static long sendLong(Pointer receiver, String selector, Object... args) {
        return msgSend().invokeLong(arguments(receiver, selector, args));
    }

    private static Function msgSend() {
        return objc().getFunction("objc_msgSend");
    }

    private static Object[] arguments(Pointer receiver, String selector, Object[] args) {
        Object[] all = new Object[args.length + 2];
        all[0] = receiver;
        all[1] = selector(selector);
        System.arraycopy(args, 0, all, 2, args.length);
        return all;
    }

    private static void log(String message) {
        System.getLogger(MacMenuSeparators.class.getName()).log(System.Logger.Level.INFO, message);
    }
}
