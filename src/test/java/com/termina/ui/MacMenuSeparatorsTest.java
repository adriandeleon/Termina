package com.termina.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where the separators under About and Settings go in the macOS application menu. The native half
 * is checked by hand on a Mac (docs/reference/device-pass-2026-12-06.md); the placement is here.
 */
class MacMenuSeparatorsTest {

    private static final String ABOUT = "About Termina";
    private static final String SETTINGS = "Settings…";

    /** What Glass builds: Hide, Hide Others, Show All, a separator, Quit. */
    private static List<@Nullable String> glass(String... above) {
        List<@Nullable String> menu = new ArrayList<>(Arrays.asList(above));
        menu.addAll(Arrays.asList("Hide Termina", "Hide Others", "Show All", null, "Quit Termina"));
        return menu;
    }

    /** The menu once {@code at} have had a separator inserted, as the native side would. */
    private static List<@Nullable String> applied(List<@Nullable String> menu, List<Integer> at) {
        List<@Nullable String> after = new ArrayList<>(menu);
        for (int index : at) after.add(index, null);
        return after;
    }

    @Test
    void aboutAndSettingsEachGetASeparatorUnderThem() {
        List<@Nullable String> menu = glass(ABOUT, SETTINGS);
        assertEquals(
                Arrays.asList(
                        ABOUT, null, SETTINGS, null, "Hide Termina", "Hide Others", "Show All", null, "Quit Termina"),
                applied(menu, MacMenuSeparators.insertions(menu, Set.of(ABOUT, SETTINGS))));
    }

    @Test
    void insertionsGoFromTheBottomUpSoEachIndexIsStillRight() {
        assertEquals(List.of(2, 1), MacMenuSeparators.insertions(glass(ABOUT, SETTINGS), Set.of(ABOUT, SETTINGS)));
    }

    @Test
    void anItemThatHasItsSeparatorGetsNoSecond() {
        List<@Nullable String> menu = glass(ABOUT, null, SETTINGS, null);
        assertTrue(MacMenuSeparators.insertions(menu, Set.of(ABOUT, SETTINGS)).isEmpty());
        assertEquals(List.of(3), MacMenuSeparators.insertions(glass(ABOUT, null, SETTINGS), Set.of(ABOUT, SETTINGS)));
    }

    @Test
    void glasssOwnItemsAreLeftAsTheyAre() {
        assertTrue(
                MacMenuSeparators.insertions(glass(), Set.of(ABOUT, SETTINGS)).isEmpty());
        assertTrue(MacMenuSeparators.insertions(glass(ABOUT), Set.of()).isEmpty());
    }

    @Test
    void settingsGoesUnderAboutAndItsSeparator() {
        // The case 0.17.0 got wrong: About at 0, and Settings asked for at 2 landed after Hide,
        // because the separator Glass had recorded at 1 was natively under Quit.
        assertEquals(2, MacMenuSeparators.under(glass(ABOUT, null), ABOUT));
        assertEquals(1, MacMenuSeparators.under(glass(ABOUT), ABOUT), "no separator yet: straight under About");
        assertEquals(0, MacMenuSeparators.under(glass(), ABOUT), "no About: at the top");
        assertEquals(0, MacMenuSeparators.under(List.of(), ABOUT), "a menu that could not be read");
    }

    @Test
    void glassIsNoLongerAskedForASeparator() throws IOException {
        // Its native insert appends a separator wherever it is asked to put one.
        String source = Files.readString(Path.of("src/main/java/com/termina/ui/MacAppMenu.java"));
        assertFalse(source.contains("getField(\"Separator\")"), "Glass's separator goes under Quit");
        assertTrue(source.contains("MacMenuSeparators.addUnder("));
        String separators = Files.readString(Path.of("src/main/java/com/termina/ui/MacMenuSeparators.java"));
        assertTrue(separators.contains("\"insertItem:atIndex:\"") && separators.contains("\"separatorItem\""));
    }

    @Test
    void offMacOSReadingTheMenuGivesNothingAndThrowsNothing() {
        if (MacAppMenu.shouldInstall(System.getProperty("os.name", ""))) return;
        assertTrue(MacMenuSeparators.titles().isEmpty());
        assertEquals(0, MacMenuSeparators.addUnder(Set.of(ABOUT)));
    }
}
