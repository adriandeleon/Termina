package com.termina.ui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HeaderBar;
import javafx.scene.layout.HeaderDragType;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import com.termina.config.Settings;
import com.termina.process.RunningProgram;
import org.jspecify.annotations.Nullable;

import static com.termina.i18n.Messages.tr;

/** One window: a menu bar over a tab strip, each tab a terminal with its own shell. */
public final class TerminalWindow {

    private static final boolean MAC = com.termina.Os.isMac();

    /**
     * Whether the menus go to the screen menu bar rather than into the window.
     *
     * <p>{@code -Dtermina.forceInWindowMenuBar=true} makes a Mac behave like the other platforms.
     * Without it the in-window menu bar — the only place the hide setting does anything — could not
     * be seen or tested on the one machine this is developed on.
     */
    static final boolean SYSTEM_MENU_BAR = MAC && !Boolean.getBoolean("termina.forceInWindowMenuBar");

    private final WindowManager windows;
    private final Settings settings;
    private final Stage stage;
    private final TabPane tabs = new TabPane();
    /**
     * Every command the user can rebind, on its <em>default</em> chord, in registration order — the
     * order the keyboard settings list them in. What the window actually answers to is {@link
     * #bindings}, derived from this and the stored key bindings by {@link #applyKeybindings}.
     */
    private final List<MenuAction> table = new ArrayList<>();

    /** The chords in force: {@link #table} with the user's key bindings applied, unbound commands left out. */
    private final List<MenuAction> bindings = new ArrayList<>();

    /** Command id to the chord it is on now, or to null when it has none. */
    private Map<String, KeyCombination> chords = Map.of();

    /** The menu items showing each command's chord, which follow it when it moves. */
    private final Map<String, List<MenuItem>> itemsById = new java.util.HashMap<>();

    /**
     * Every command by id, with its label and its gate, which the menu bar, the palette and the key
     * bindings all ask (MENU-01, Pauta 2.0.2). Filled by {@link #register}.
     */
    private final CommandRegistry registry = new CommandRegistry();

    private final javafx.beans.property.StringProperty newTabTipText = new javafx.beans.property.SimpleStringProperty();
    private final javafx.beans.property.StringProperty closeTabTipText =
            new javafx.beans.property.SimpleStringProperty();

    /** Everything the palette can run, in menu order. */
    private final List<MenuAction> commands = new ArrayList<>();

    /** Built on first open (PERF-14, Pauta 2.0.2): most windows never show it. See {@link #palette()}. */
    private @Nullable CommandPalette palette;
    /** The Message Log's card over this window, built the first time it is wanted. */
    private @Nullable MessageLogCard messageLog;

    /** The layer over the whole window that a card shows in; empty until one does. */
    private final StackPane overlay;

    /** Shows one card at a time in {@link #overlay}: the palette, the Message Log, a picker. */
    private final OverlayHost overlayHost;

    // The actions below are made here, not in buildMenuBar where they are registered: the palette
    // and the constructor ask after them, and NullAway cannot see an assignment in a builder as
    // initialization.

    /** The palette's own entry: rebound live when the setting changes. Listed in itself, as PAL-02 asks. */
    private final MenuAction paletteAction = item("command.palette.show", this::showPalette);

    /**
     * Reopen Closed Tab, which the palette greys while there is nothing to reopen. Cmd+Z on macOS,
     * which is iTerm2's "Undo Close"; Ctrl+Shift+Z elsewhere, where the browsers' Ctrl+Shift+T is
     * already New Tab.
     */
    private final MenuAction reopenAction = item("command.file.reopenClosedTab", this::reopenClosedTab);

    /**
     * The bulk closes, as commands on the selected tab (TABS-01, Pauta 2.0.2): in the File menu and
     * the palette, and bindable, as well as on a tab's own menu, where they act on the tab that was
     * clicked. No default chords — every free one is one the shell might want. The palette greys
     * each with the reason while it would close nothing.
     */
    private final MenuAction closeOthersAction =
            item("command.file.closeOtherTabs", () -> withActiveTab(this::closeOtherTabs));

    private final MenuAction closeLeftAction =
            item("command.file.closeTabsToTheLeft", () -> withActiveTab(this::closeTabsToTheLeft));

    /**
     * Shows or hides the status bar (WIN-01): the setting, as a command. Off by default; the menu
     * and the palette say which way it will go.
     */
    private final MenuAction statusBarAction = item("command.view.toggleStatusBar", this::toggleStatusBar);

    /** Hide Tab Bar, or Show Tab Bar: named for the way it will go, like the status bar's. */
    private final MenuAction tabBarAction = item("command.view.toggleTabBar", this::toggleTabBar);

    /**
     * The window's modes (WIN-10, Pauta 6.0.1), each a command named for the way it will go. Simple
     * is a setting, and shortens the menu bar in every window; Zen and Expert are this window's
     * own, strip its chrome as {@link Chrome} says, and write no setting.
     */
    private final MenuAction simpleModeAction = item("command.view.toggleSimpleMode", this::toggleSimpleMode);

    private final MenuAction zenAction = item("command.view.toggleZen", this::toggleZen);
    private final MenuAction expertAction = item("command.view.toggleExpert", this::toggleExpert);

    /** Whether this window is in Zen or in Expert mode; neither when it opens. */
    private Chrome.Modes modes = Chrome.Modes.NONE;

    /** The bar's two sets of menus, built once: every command's, and Simple mode's shorter one. */
    private List<Menu> fullMenus = List.of();

    private List<Menu> simpleMenus = List.of();

    /** Which set the bar holds now, and how often it has been swapped: it changes only with the mode. */
    private boolean menusAreSimple;

    private int menuShapeChanges;

    private final MenuAction closeRightAction =
            item("command.file.closeTabsToTheRight", () -> withActiveTab(this::closeTabsToTheRight));

    /** Pins or unpins the selected tab; the menus and the palette say which it will do. */
    private final MenuAction pinAction = item("command.tab.pin", () -> withActiveTab(this::togglePin));

    /**
     * The commands that need the shell's prompt marks, greyed in the palette until there are some.
     * Terminal.app's Cmd+Up and Cmd+Down on macOS.
     */
    private final MenuAction previousPromptAction =
            item("command.view.previousPrompt", () -> withActiveTerminal(terminal -> terminal.jumpToPrompt(true)));

    private final MenuAction nextPromptAction =
            item("command.view.nextPrompt", () -> withActiveTerminal(terminal -> terminal.jumpToPrompt(false)));
    private final MenuAction selectOutputAction =
            item("command.edit.selectLastOutput", () -> withActiveTerminal(TerminalView::selectLastOutput));

    /**
     * Set when a scene binding has just run on KEY_PRESSED, so the KEY_TYPED that follows it is
     * dropped. The palette on an Option chord is the case that shows: on macOS Option+X also
     * composes "≈", which would otherwise land in the query field the chord has just focused.
     * Cleared when the window's focus changes, since the KEY_TYPED then goes elsewhere.
     */
    private boolean swallowNextTyped;

    /** Marks a stage as a terminal's window, whichever manager made it: see {@link #isTerminalWindow}. */
    private static final Object TERMINAL_WINDOW = new Object();

    /**
     * Whether {@code window} is a terminal's window. Quit closes "the windows beside the terminals"
     * first, and a terminal's window is never one of those: its own manager closes it, asking what
     * it has to ask.
     */
    static boolean isTerminalWindow(javafx.stage.Window window) {
        return window.getProperties().containsKey(TERMINAL_WINDOW);
    }

    TerminalWindow(WindowManager windows, Settings settings, Stage stage) {
        this.windows = windows;
        this.settings = settings;
        this.stage = stage;
        stage.getProperties().put(TERMINAL_WINDOW, Boolean.TRUE);

        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        // The scene hands initial focus to the first focus-traversable node it can find, and a
        // TabPane is one by default. That is a race against the requestFocus below, and on a cold
        // first launch — where the JVM has classes to load and a shell to start before the tab
        // exists — the TabPane wins it and every keystroke goes to the tab strip, in a window that
        // looks completely ready. Opening a second tab appeared to "fix" it only because by then
        // the tab strip already had focus to give away.
        //
        // Nothing in the chrome should be a traversal target anyway: Tab belongs to the shell (the
        // view consumes it), switching tabs has its own chords, and the new-tab button is already
        // excluded above. That leaves the terminal as the only candidate, which removes the race
        // rather than trying to win it. A click on a tab header still focuses the TabPane —
        // requestFocus ignores this flag — and the selection listener hands it straight back.
        tabs.setFocusTraversable(false);
        // Disposal is driven off the list rather than off the close button, so that every removal
        // path is covered — the button, Close Tab, the shell exiting, and closing the window. A
        // missed one leaks a PTY process, two pump threads and the emulator thread, per tab.
        tabs.getTabs().addListener((ListChangeListener<Tab>) change -> {
            while (change.next()) {
                for (Tab removed : change.getRemoved()) {
                    // A reorder is a remove followed by an add. Without this guard, dragging a tab
                    // would dispose the session being dragged — killing the shell and leaving an
                    // empty tab behind, for a gesture that is supposed to change nothing but order.
                    if (reordering) continue;
                    // A tab going that the last deliberate close did not name: that close is no
                    // longer what emptied the window, if it empties.
                    if (!lastCloseTabs.contains(removed)) clearLastClose();
                    for (TerminalView pane : groupOf(removed).panes()) pane.close();
                }
            }
            // Same reason: mid-reorder the list is briefly one short, and for a single-tab window
            // briefly empty, which would close the window out from under the drag. And not when
            // the last tab failed to start with nothing to fall back to: see keepEmptyWindow.
            if (!reordering && !keepEmptyWindow && tabs.getTabs().isEmpty() && stage.isShowing()) stage.close();
            applyTabBarVisibility();
            // A tab arriving ends the empty state a failed start left; the next empty closes again.
            // On an addition only: a failed fallback is added, then removed, then its own failed
            // tab goes, and the window must still be kept at the end of that.
            change.reset();
            while (change.next()) {
                if (change.wasAdded() && !reordering) keepEmptyWindow = false;
            }
            emptyPlaceholder.setVisible(keepEmptyWindow && tabs.getTabs().isEmpty());
            // The skin builds a header for every tab it is handed — a reordered tab's is new — and
            // whatever was attached to the old one went with it. After this pulse, once it has.
            if (!reordering) decorateHeadersLater();
        });

        // A pane dropped on the strip's empty part becomes a tab of its own. On the TabPane, so it
        // hears only what the headers' own handlers did not take.
        tabs.addEventHandler(javafx.scene.input.DragEvent.DRAG_OVER, e -> {
            if (!paneOverEmptyStrip(e)) return;
            e.acceptTransferModes(TransferMode.MOVE);
            e.consume();
        });
        tabs.addEventHandler(javafx.scene.input.DragEvent.DRAG_DROPPED, e -> {
            TerminalView pane = paneDraggedBy(e);
            if (pane == null || !paneOverEmptyStrip(e)) return;
            draggedPane = null;
            movePaneToNewTab(pane);
            e.setDropCompleted(true);
            e.consume();
        });

        // The new-tab button floats over the right end of the tab strip rather than being a tab of
        // its own. A sentinel "+" tab would pollute every count and index in this class — tab
        // disposal, reordering, the hide-when-single rule, next/previous — each of which would then
        // need to know it is not a real tab. This keeps the model honest.
        newTabButton.setFocusTraversable(false);
        newTabButton.getStyleClass().add("new-tab-button");
        // A shaped Region, not a "+" character. The tab's close button is a shape JavaFX draws from
        // CSS, and a font glyph beside it never matches: different size, different weight, and a
        // baseline rather than a centre to align to.
        javafx.scene.layout.Region plus = new javafx.scene.layout.Region();
        plus.getStyleClass().add("tab-strip-glyph");
        newTabButton.setGraphic(plus);
        newTabButton.setOnAction(e -> openTab());
        IconNames.name(newTabButton, newTabTipText);

        // The chevron beside it, which is how every terminal with more than one kind of shell offers
        // the others. Separate from the + rather than a long-press or a right-click on it: the whole
        // point is that the other shells are discoverable, and a gesture nobody performs is not.
        profileButton.setFocusTraversable(false);
        profileButton.getStyleClass().addAll("new-tab-button", "profile-button");
        javafx.scene.layout.Region chevron = new javafx.scene.layout.Region();
        chevron.getStyleClass().add("tab-strip-chevron");
        profileButton.setGraphic(chevron);
        profileButton.setOnAction(e -> showProfileMenu());
        // Dismissed without a choice, nothing moves focus back from the button: ask the guard.
        profileMenu.setOnHidden(e -> reclaimFocusIfUnclaimed());
        IconNames.name(profileButton, tr("tooltip.profiles"));

        tabStripButtons.getStyleClass().add("tab-strip-buttons");
        tabStripButtons.setPickOnBounds(false);
        // Pinned to its preferred size, or the alignment below does nothing: a StackPane resizes a
        // child up to its maximum and an HBox reports an unbounded one, so the box stretched the
        // full width of the strip and packed both buttons against its left edge, on top of the
        // first tab. The lone + never showed this — a Button's maximum is its preferred width.
        // Width only. Constraining the height too left the box at the buttons' unbound preferred
        // height and the glyphs eight pixels above the close buttons they are meant to line up
        // with — the buttons take the strip's height from a binding installed after the first
        // layout, which a pinned box never grows to.
        tabStripButtons.setMaxWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        StackPane.setAlignment(tabStripButtons, Pos.TOP_RIGHT);
        emptyPlaceholder.getStyleClass().add("empty-window-placeholder");
        emptyPlaceholder.setWrapText(true);
        emptyPlaceholder.setMouseTransparent(true);
        emptyPlaceholder.setVisible(false);
        StackPane tabHost = new StackPane(tabs, emptyPlaceholder, tabStripButtons);

        tabs.widthProperty().addListener((o, was, now) -> applyTabWidths());
        tabs.getTabs().addListener((ListChangeListener<Tab>) c -> applyTabWidths());

        BorderPane root = new BorderPane(tabHost);
        windowRoot = root;
        // A click in the bar runs the command, through the registry like a menu row (MLOG-02,
        // Pauta 6.0.1); the registry is filled by buildMenuBar, long before anything can click.
        statusBar = new StatusBar(windows.messages(), () -> registry.run("view.messageLog"));
        menuBar = buildMenuBar();
        // Decided here and never again: a stage's style is fixed before it is first shown, so the
        // setting reaches this window only if it was on when the window was made. Settings says so
        // on its row rather than appearing to do nothing.
        boolean extendedWindows = Platform.isSupported(ConditionalFeature.EXTENDED_WINDOW);
        headerBar = WindowRules.usesHeaderBar(SYSTEM_MENU_BAR, settings.menuBarInTitleBar(), extendedWindows)
                ? buildHeaderBar()
                : null;
        if (headerBar != null && !stage.isShowing()) stage.initStyle(StageStyle.EXTENDED);
        root.setTop(headerBar != null ? headerBar : menuBar);
        // Full screen has no title bar, and the header bar is one: left in place it kept the title
        // and the window buttons over the terminal. The menus stay, as an ordinary row.
        if (headerBar != null) stage.fullScreenProperty().addListener((o, was, full) -> placeHeaderBar(root, full));
        applyMenuBarVisibility();
        applyStatusBarVisibility();

        // A StackPane over the whole window so the palette has somewhere to be. It is empty until
        // the palette opens, so it costs a node and nothing else.
        overlay = new StackPane(root);
        overlayHost = new OverlayHost(overlay, this::focusActiveTerminal);

        javafx.geometry.Rectangle2D screen = javafx.stage.Screen.getPrimary().getVisualBounds();
        double width = WindowGeometry.fit(settings.windowWidth(), DEFAULT_WIDTH, screen.getWidth());
        double height = WindowGeometry.fit(settings.windowHeight(), DEFAULT_HEIGHT, screen.getHeight());
        restoredWidth = width;
        restoredHeight = height;
        Scene scene = new Scene(overlay, width, height);
        // A press anywhere in the window closes an open right-click menu (MENU-07, Pauta 6.0.1).
        OneMenu.closeOnOutsidePress(scene);
        // The last position too, pulled back onto a screen that still exists — a monitor that has
        // gone leaves coordinates that would put the window where nobody can reach its title bar.
        // Another window cascading from this one overrides it afterwards (WindowManager).
        settings.windowX()
                .ifPresent(x -> settings.windowY().ifPresent(y -> {
                    // Against the screen the window was on, not the primary one: clamping a second
                    // monitor's coordinates to the primary drags every window back to it at launch.
                    var screens = javafx.stage.Screen.getScreensForRectangle(x, y, width, height);
                    javafx.geometry.Rectangle2D bounds =
                            screens.isEmpty() ? screen : screens.get(0).getVisualBounds();
                    double[] at = WindowPlacement.offsetWithin(x, y, 0, width, height, SecondaryWindows.bounds(bounds));
                    stage.setX(at[0]);
                    stage.setY(at[1]);
                }));
        ThemeEntry theme = Themes.drawn(settings.themeId());
        scene.setFill(theme.palette().background());
        // Before the first frame, so the title bar is never drawn in the desktop's scheme first.
        scene.getPreferences().setColorScheme(theme.colorScheme());
        scene.getStylesheets().add(UiZoom.sheet("app.css"));
        Fonts.installUiFont(scene);

        // A scene FILTER, not the menu's accelerators: filters run in the capturing phase, before
        // TerminalView's own filter turns Ctrl+<letter> into a control byte for the shell.
        // Accelerators fire only after an unconsumed bubble, which for those chords never happens.
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::onKeyPressed);
        // One route for one table. The menu items carry their chords so the menus can show them,
        // and JavaFX would run every one of them as well — on any press that bubbled to the scene
        // unconsumed, which is exactly what the filter lets through while the palette is open or a
        // text field is entitled to the key. Ctrl+Shift+W typed into the palette closed the tab
        // behind it. So the scene keeps no accelerators: the filter is the only thing that runs a
        // binding, and the items' chords are labels.
        keepAcceleratorsDisplayOnly(scene);
        // And a bound chord that comes back up unclaimed stops here, so nothing past the scene —
        // the screen menu bar's own key equivalents on macOS — gets a second go at it.
        scene.addEventHandler(KeyEvent.KEY_PRESSED, this::onUnclaimedKeyPressed);
        scene.addEventFilter(KeyEvent.KEY_TYPED, e -> {
            if (swallowNextTyped) e.consume();
            swallowNextTyped = false;
        });
        // A chord that produces no KEY_TYPED at all must not leave the flag set for the next character.
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> swallowNextTyped = false);
        // Nor one whose action took the window's focus away — a close prompt or the paste dialog,
        // answered with the mouse. The chord's KEY_TYPED went to the dialog, and the flag was left
        // waiting for the next character the user typed here.
        stage.focusedProperty().addListener((o, was, now) -> swallowNextTyped = false);

        stage.setScene(scene);
        // JavaFX's default full-screen exit key is Escape, handled before the scene sees the key,
        // and it paints a "Press ESC to exit full screen" banner over the terminal. Escape belongs
        // to the shell — vim, less and fzf all live on it — so the toggle is the only way out, both
        // ways. Verified by driving it: F11 then an OS-level Escape left full screen until this.
        stage.setFullScreenExitKeyCombination(KeyCombination.NO_MATCH);
        stage.setFullScreenExitHint("");
        Icons.applyTo(stage);
        if (settings.windowMaximized()) stage.setMaximized(true);
        stage.setOpacity(WindowOpacity.clamp(settings.windowOpacity()));
        stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_SHOWN, e -> resendOpacity());
        trackGeometry();
        // Always taken over: whether to ask is known only once the shells' children are read, off
        // the FX thread, and the window then closes itself if it may.
        // Through the manager, which tells one window's close button from the system's Quit: that
        // arrives as a close request on every window at once (WIN-13).
        stage.setOnCloseRequest(e -> {
            e.consume();
            windows.closeRequested(this);
        });
        // However the window went — its close button, Close Window, quitting — its tabs go through
        // the tab list, which is where disposal is. Closing the stage alone took nothing out of the
        // list, so a window closed with others still open left every one of its shells running,
        // with their pump threads, emulator threads and directory polls, until the app quit.
        stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDING, e -> {
            // Before anything forgets them: the last window's tabs are the next launch's (WIN-08).
            windows.windowClosing(this);
            rememberClosedWindow();
        });
        stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, e -> {
            tabs.getTabs().clear();
            dispose();
        });
        tabs.getSelectionModel().selectedItemProperty().addListener((o, old, tab) -> {
            bindTitleTo(tab);
            applyWindowTheme();
            TabMarkState marks = tab == null ? null : marksOf(tab);
            if (marks != null) marks.apply(TabMarks.onSelected());
            // A hidden tab defers its repaint until it is shown, and being selected makes it
            // visible without laying it out — so it has to be told. Every pane of it, not only the
            // active one: they were all hidden together.
            if (tab != null) groupOf(tab).panes().forEach(TerminalView::wake);
            // Focus has to follow the tab or the newly shown terminal silently swallows typing.
            if (tab != null) {
                Platform.runLater(() -> {
                    TerminalView shown = terminalOf(tab);
                    if (shown != null) shown.requestFocus();
                });
            }
        });
        bindTitleTo(null);
        installFocusGuard(scene);
    }

    /** True while a reclaim is already queued, so a failed one cannot spin. */
    private boolean reclaimPending;

    /**
     * Hands focus back to the terminal whenever nothing else has a claim on it.
     *
     * <p>The one-path-at-a-time approach does not converge here. The tab strip was the path that
     * shipped, but a click on the *already selected* tab header takes focus without changing the
     * selection, so the listener above never runs; the same is true of the strip's empty space, a
     * drag that reorders nothing, and anything else in the chrome that calls {@code requestFocus}.
     * They are indistinguishable to the user — a window that looks ready and swallows typing — and
     * the report that prompted this could not be reproduced, which is exactly the shape of a set of
     * rare paths rather than one common one.
     */
    private void installFocusGuard(Scene scene) {
        scene.focusOwnerProperty().addListener((o, was, now) -> {
            // First, which pane the keyboard went to — a pane itself, or its find bar. Ahead of
            // the guard, so a click into another pane makes that pane the one it guards.
            TerminalView into = paneContaining(now);
            Tab selected = tabs.getSelectionModel().getSelectedItem();
            if (into != null && selected != null) groupOf(selected).setActive(into);
            reclaimFocusIfUnclaimed();
        });
    }

    /**
     * Gives the terminal the keyboard back, on the next pulse, if nothing is entitled to it then.
     *
     * <p>Deferred, because it runs inside the focus change that provoked it, and queued at most
     * once: if the terminal cannot take focus, retrying on our own signal would spin. Asked again
     * when it runs, not only now: a right-click on a tab header takes focus on the press and opens
     * its menu after, so the menu is often not yet showing when the press is seen — reclaiming then
     * would be under a menu that is by the time it happens. And asked as a menu closes, which moves
     * no focus and so would otherwise leave it on the tab strip the right-click put it on.
     */
    private void reclaimFocusIfUnclaimed() {
        if (!wantsReclaim()) return;
        if (reclaimPending) return;
        reclaimPending = true;
        Platform.runLater(() -> {
            reclaimPending = false;
            if (wantsReclaim()) focusActiveTerminal();
        });
    }

    private boolean wantsReclaim() {
        Scene scene = stage.getScene();
        javafx.scene.Node owner = scene == null ? null : scene.getFocusOwner();
        TerminalView terminal = activeTerminal();
        boolean ownerIsTerminal = terminal != null && owner == terminal;
        return FocusGuard.shouldReclaim(terminal != null, ownerIsTerminal, overlayWantsKeys(terminal));
    }

    /** The pane a node is in — the pane itself, or something inside it — or null. */
    private static @Nullable TerminalView paneContaining(javafx.scene.Node node) {
        for (javafx.scene.Node n = node; n != null; n = n.getParent()) {
            if (n instanceof TerminalView view) return view;
        }
        return null;
    }

    /** Whether something on screen is entitled to the keyboard instead of the terminal. */
    private boolean overlayWantsKeys(@Nullable TerminalView terminal) {
        // Any card in the overlay host: the palette, the Message Log, a picker.
        if (overlayHost.isShowing()) return true;
        // The find bar's field. Only while it has the keyboard: with the bar open and the terminal
        // clicked, the terminal is entitled to focus back like any other time.
        if (terminal != null && terminal.searchHasFocus()) return true;
        if (terminal != null && terminal.isContextMenuShowing()) return true;
        for (Menu menu : menuBar.getMenus()) {
            if (menu.isShowing()) return true;
        }
        // A context menu is a popup that dismisses when focus moves, so reclaiming under it would
        // make right-click unusable rather than merely rude. Every one this window owns, rather than
        // a list of them: the terminal's and the profile dropdown were on the list and the tab
        // headers' were not, which is how a list of popups goes.
        return FocusGuard.anyMenuShowing(ownedPopups());
    }

    /** The popups that belong to this window, as FocusGuard needs to see them. */
    private List<FocusGuard.Popup> ownedPopups() {
        List<FocusGuard.Popup> out = new ArrayList<>();
        for (javafx.stage.Window open : javafx.stage.Window.getWindows()) {
            if (!(open instanceof javafx.stage.PopupWindow popup)) continue;
            out.add(new FocusGuard.Popup(popup instanceof ContextMenu, popup.isShowing(), rootOwnerOf(popup) == stage));
        }
        return out;
    }

    /** The window a popup ultimately hangs off: a submenu's owner is the menu it opened from. */
    private static javafx.stage.@Nullable Window rootOwnerOf(javafx.stage.PopupWindow popup) {
        javafx.stage.Window owner = popup.getOwnerWindow();
        while (owner instanceof javafx.stage.PopupWindow parent) owner = parent.getOwnerWindow();
        return owner;
    }

    /**
     * Follows the selected tab's title, as macOS Terminal does.
     *
     * <p>Bound to the terminal's own title property rather than to the tab, so it tracks the shell
     * live rather than only at the moment of selection. It cannot read {@code Tab.getText()} at
     * all: the title moved onto a Label graphic when tabs became draggable — a Tab is not a Node
     * and has nowhere to attach drag handlers — which left {@code getText()} null and the window
     * title empty.
     */
    private void bindTitleTo(@Nullable Tab tab) {
        stage.titleProperty().unbind();
        if (tab == null) {
            stage.setTitle(com.termina.AppInfo.NAME);
            return;
        }
        TerminalView terminal = terminalOf(tab);
        if (terminal == null) {
            stage.setTitle(com.termina.AppInfo.NAME);
            return;
        }
        stage.titleProperty().bind(terminal.getDisplay().windowTitleProperty());
    }

    /**
     * Whether JavaFX will really hand these menus to the screen bar, rather than what we asked for.
     *
     * <p>{@code MenuBarSkin} silently declines {@code useSystemMenuBar} — a warning on stderr, no
     * API — when any menu in the bar holds a {@link javafx.scene.control.CustomMenuItem}, because
     * AppKit draws those menus and cannot render a JavaFX node. Asked rather than assumed because
     * the answer decides whether the in-window bar is collapsed: collapsing it after JavaFX has
     * declined leaves the window with no menus at all, which is the bug this came from. A rogue
     * custom item should cost a Mac its screen menus, not all of them.
     *
     * <p>Separators are the one custom item JavaFX itself allows, and {@link
     * javafx.scene.control.SeparatorMenuItem} extends CustomMenuItem, so it has to be excluded here
     * too — every menu below has one.
     */
    static boolean menusFitASystemMenuBar(List<? extends MenuItem> items) {
        for (MenuItem item : items) {
            if (item instanceof Menu submenu) {
                if (!menusFitASystemMenuBar(submenu.getItems())) return false;
            } else if (item instanceof javafx.scene.control.CustomMenuItem && !(item instanceof SeparatorMenuItem)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Applies the menu bar's visibility. The two platforms need different mechanisms.
     *
     * <p>Under a <b>system menu bar</b> the node has to stay live — that is what JavaFX forwards to
     * the screen bar — so it is only collapsed to zero height, and nothing paints in the window
     * because the menus are not there.
     *
     * <p><b>Everywhere else</b> the bar really is in the window, and hiding it has to remove it
     * from painting as well as layout. CSS is not enough for that, and relying on it was a bug:
     * {@code visibility: hidden} never applied (the node still reported {@code isVisible() == true})
     * and a zero-height Region does not clip its children, so the menu buttons carried on painting
     * over the terminal's first rows while occupying no space of their own.
     */
    private void applyMenuBarVisibility() {
        if (menuBar == null) return;
        boolean systemBar = SYSTEM_MENU_BAR && menusFitASystemMenuBar(menuBar.getMenus());
        boolean occupies = WindowRules.menuBarOccupiesSpace(systemBar, Chrome.menuBar(settings.showMenuBar(), modes));
        // The style class is touched only when it changes: this runs on every settings write, and
        // a remove-then-add of the same class restyles the bar for nothing.
        boolean collapsed = menuBar.getStyleClass().contains(COLLAPSED_MENU_BAR);
        if (systemBar) {
            if (!collapsed) menuBar.getStyleClass().add(COLLAPSED_MENU_BAR);
            menuBar.setVisible(true);
            menuBar.setManaged(true);
            return;
        }
        if (collapsed) menuBar.getStyleClass().remove(COLLAPSED_MENU_BAR);
        menuBar.setVisible(occupies);
        menuBar.setManaged(occupies);
    }

    private static final String COLLAPSED_MENU_BAR = "collapsed-menu-bar";

    /** Whether the tab strip shows: the settings and the number of tabs say so, and no mode hides it. */
    private boolean tabStripShown() {
        return Chrome.tabBar(
                WindowRules.shouldShowTabBar(
                        tabs.getTabs().size(), settings.hideTabBarWhenSingle(), settings.showTabBar()),
                modes);
    }

    /** Whether the status bar shows: the setting has it and Zen is not on. */
    private boolean statusBarShown() {
        return Chrome.statusBar(settings.showStatusBar(), modes);
    }

    /**
     * Enters or leaves Zen or Expert (WIN-10, Pauta 6.0.1): this window's chrome follows, and no
     * setting is written, so leaving brings back exactly what was there. With the menu bar gone
     * the palette is the way back, and the Message Log says so.
     */
    private void setModes(Chrome.Modes next) {
        if (next.equals(modes)) return;
        modes = next;
        applyTabBarVisibility();
        applyMenuBarVisibility();
        applyStatusBarVisibility();
        if (next.focus()) {
            windows.messages()
                    .add(MessageLog.Severity.INFO, tr(next.zen() ? "mode.zen.entered" : "mode.expert.entered"));
        }
        focusActiveTerminal();
    }

    private void toggleSimpleMode() {
        settings.setSimpleMode(!settings.simpleMode());
    }

    private void toggleZen() {
        setModes(modes.toggleZen());
    }

    private void toggleExpert() {
        setModes(modes.toggleExpert());
    }

    /**
     * Puts the bar in the shape the mode asks for, every command's menus or Simple mode's shorter
     * ones, and only when that is not the shape it is in (MENU-04, Pauta 6.0.1): this runs on
     * every settings write, and swapping a bar's menus closes one that is open.
     */
    private void applyMenuShape() {
        if (menuBar == null) return;
        boolean simple = settings.simpleMode();
        if (simple == menusAreSimple) return;
        menusAreSimple = simple;
        menuShapeChanges++;
        menuBar.getMenus().setAll(simple ? simpleMenus : fullMenus);
        // Named as the registry names them now, the mode's own command included: a set that has
        // been out of the bar has not been opened since, and opening is what refreshes a menu.
        for (Menu menu : menuBar.getMenus()) refreshItems(menu);
    }

    /** The modes, the chrome showing and how often the bar's menus were swapped: for tests. */
    String chromeForTest() {
        return (modes.zen() ? "zen" : modes.expert() ? "expert" : "none")
                + (settings.simpleMode() ? "+simple" : "")
                + " menuBar=" + (menuBar != null && menuBar.isVisible())
                + " tabs=" + !tabs.getStyleClass().contains(HIDE_TAB_BAR)
                + " status=" + (windowRoot.getBottom() == statusBar)
                + " swaps=" + menuShapeChanges;
    }

    /**
     * Takes the header bar out for full screen and puts it back after. The menu bar moves rather
     * than going with it, so a full-screen window looks like a decorated one in full screen: the
     * menus if they are on, and nothing above them.
     */
    private void placeHeaderBar(BorderPane root, boolean fullScreen) {
        HeaderBar header = headerBar;
        if (header == null) return;
        if (fullScreen) {
            header.setLeft(null);
            root.setTop(menuBar);
        } else {
            root.setTop(header);
            header.setLeft(menuBar);
        }
        HeaderBar.setSystemButtonHeight(stage, fullScreen ? 0 : HeaderBar.USE_DEFAULT_SIZE);
    }

    /**
     * Shows or collapses the tab strip.
     *
     * <p>Collapsing changes how many rows the terminal has, so the layout pass that follows resizes
     * the PTY — the shell learns about it the same way it learns about a window resize.
     */
    private void applyTabBarVisibility() {
        boolean show = tabStripShown();
        boolean hidden = tabs.getStyleClass().contains(HIDE_TAB_BAR);
        if (show && hidden) tabs.getStyleClass().remove(HIDE_TAB_BAR);
        if (!show && !hidden) tabs.getStyleClass().add(HIDE_TAB_BAR);
        // The buttons live in the strip, so they go with it — and unmanaged as well as invisible,
        // for the same reason the menu bar had to be: a hidden-but-managed node still paints.
        tabStripButtons.setVisible(show);
        tabStripButtons.setManaged(show);
        // The strip appearing is what creates the headers, so this is where to catch them.
        if (show) decorateHeadersLater();
    }

    private static final String HIDE_TAB_BAR = "hide-tab-bar";

    /** Marks a close button whose tooltip is already on, so a retry cannot install a second. */
    private static final String CLOSE_TIP_INSTALLED = "termina.closeTooltip";

    /** Attempts to wait for the skin to build the headers before giving up on them. */
    private static final int DECORATE_ATTEMPTS = 20;

    /** True while a decoration pass is queued, so a burst of list changes queues one. */
    private boolean decoratePending;

    /**
     * Re-decorates every tab header once the skin has caught up with the list.
     *
     * <p>Everything this window attaches to a header — the reorder gesture, double-click rename, the
     * pane drop, the close button's tooltip — is attached to a node the skin owns and rebuilds. A
     * reordered tab is removed and added again, and the skin builds it a new header with none of
     * it: a moved tab could no longer be dragged, renamed by double-click, or dropped onto. So the
     * decoration is one step, run after every change to the list rather than from the one path
     * that adds a tab. Deferred, because the skin hears of the change after this window does.
     */
    private void decorateHeadersLater() {
        if (decoratePending) return;
        decoratePending = true;
        Platform.runLater(() -> {
            decoratePending = false;
            decorateHeaders(0);
        });
    }

    private void decorateHeaders(int attempt) {
        int found = 0;
        for (Tab tab : tabs.getTabs()) {
            javafx.scene.Node header = headerOf(tab);
            if (header == null) continue;
            found++;
            decorate(tab, header);
        }
        // A missing header means the skin is still building it — but only while the strip is
        // shown. Hidden for a single tab, no header exists and none is coming, so retrying to the
        // budget every time would be twenty passes spent on a header nobody can see.
        boolean stripShown = tabStripShown();
        if (stripShown && found < tabs.getTabs().size() && attempt < DECORATE_ATTEMPTS) {
            Platform.runLater(() -> decorateHeaders(attempt + 1));
        }
    }

    /**
     * Decorates one header, once.
     *
     * <p>The close button belongs to the skin, not to us — there is no {@code Tab} API for it, and
     * {@code tab.getStyleableNode()} returns null here — so it is looked up inside the header. It is
     * a {@code StackPane} rather than a control, so the tooltip is installed on the node.
     */
    private void decorate(Tab tab, javafx.scene.Node header) {
        // Keyed by the tab, not a flag: the gesture closes over the tab it acts on, and a header
        // that came to stand for another tab must not keep acting on the old one.
        if (header.getProperties().get(TAB_DRAG_INSTALLED) != tab) {
            header.getProperties().put(TAB_DRAG_INSTALLED, tab);
            installTabDrag(tab, header);
        }
        javafx.scene.Node close = header.lookup(".tab-close-button");
        if (close != null && close.getProperties().putIfAbsent(CLOSE_TIP_INSTALLED, Boolean.TRUE) == null) {
            IconNames.name(close, closeTabTipText);
        }
    }

    /**
     * Shows a tab's directory on hover, and stops showing it when there is none.
     *
     * <p>Attached and detached rather than left in place with empty text: a Tooltip bound to "" is
     * still a tooltip, and hovering produces a small empty box — which reads as something broken
     * rather than as nothing to say. A WSL tab whose shell reports no directory is in that state
     * for good, so it is not an edge case.
     */
    private void installDirectoryTooltip(Label label, javafx.beans.property.StringProperty directory) {
        Tooltip tip = IconNames.tooltip();
        tip.textProperty().bind(directory);
        directory.addListener((o, was, now) -> applyDirectoryTooltip(label, tip, now));
        applyDirectoryTooltip(label, tip, directory.get());
    }

    private static void applyDirectoryTooltip(Label label, Tooltip tip, String directory) {
        label.setTooltip(directory == null || directory.isBlank() ? null : tip);
    }

    /** The active tab's hover text, or "" — for the capture hook. */
    public String tabTooltipReport() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab == null || !(tab.getGraphic() instanceof Label label)) return "";
        Tooltip tip = label.getTooltip();
        return tip == null ? "" : tip.getText();
    }

    /** How many close buttons carry the tooltip — for the capture hook. */
    public String closeTooltipReport() {
        int withTip = 0;
        for (javafx.scene.Node close : tabs.lookupAll(".tab-close-button")) {
            if (close.getProperties().containsKey(CLOSE_TIP_INSTALLED)) withTip++;
        }
        return "closeTooltips=" + withTip + "/" + tabs.getTabs().size();
    }

    // ---------------------------------------------------------------- tabs

    /** Opens a tab and starts the default profile's shell in it. */
    public void openTab() {
        openTab(windows.profiles().defaultProfile());
    }

    /**
     * Opens a tab running one profile.
     *
     * <p>The directory is inherited from the current tab unless the profile names one of its own —
     * the same rule a plain new tab has always followed, and the reason a profile's directory is
     * blank by default rather than set to home.
     */
    public void openTab(com.termina.shell.@Nullable Profile profile) {
        com.termina.pty.LaunchOptions options =
                profile == null ? com.termina.pty.LaunchOptions.ofShell(settings.shell()) : profile.toLaunchOptions("");
        // The inherited directory, read as the shell starts: only when the profile names none.
        openTab(options, tabs.getTabs().size(), "", options.workingDirectory().isBlank() ? currentDirectory() : null);
    }

    /**
     * Opens the profile whose place in the list is {@code number}, if there is one.
     *
     * <p>Bound to a chord for 1 through 9 and silently nothing beyond the end of the list, which is
     * the same thing the tab chords do — a chord that reports an error for a profile the user has
     * not created is noise.
     */
    private void openProfileByNumber(int number) {
        List<com.termina.shell.Profile> all = windows.profiles().all();
        if (number >= 1 && number <= all.size()) openTab(all.get(number - 1));
    }

    /**
     * The profile entries, rebuilt each time a menu is about to show.
     *
     * <p>Never cached. The list changes underneath a window in three ordinary ways — discovery
     * finishing after the menus were built, a profile added in the settings window, and a shell
     * installed while the application is running and found at the next launch — and a menu built
     * once would show the list as it was at construction in the first two of those.
     */
    private List<MenuItem> profileMenuItems() {
        List<MenuItem> items = new ArrayList<>();
        List<com.termina.shell.Profile> all = windows.profiles().all();
        String defaultId = windows.profiles().defaultProfileId();
        int number = 1;
        for (com.termina.shell.Profile profile : all) {
            MenuItem item = new MenuItem(profile.name());
            // The command as a tooltip has nowhere to live on a MenuItem, so the accelerator column
            // carries the chord and the name carries the rest. Nine of them get a chord; the tenth
            // profile onwards is menu-only, which is where every terminal draws this line too.
            if (number <= TAB_CHORD_COUNT) item.setAccelerator(chordOf(PROFILE_CHORD_ID + number));
            com.termina.shell.Profile opened = profile;
            item.setOnAction(e -> openTab(opened));
            // The default is marked rather than reordered: moving it to the top would change the
            // numbering of everything else, and the numbers are bound to chords.
            boolean isDefault = profile.id().equals(defaultId) || (defaultId.isBlank() && number == 1);
            item.setGraphic(profileGraphic(profile, isDefault));
            if (isDefault) item.getProperties().put(DEFAULT_PROFILE_ITEM, Boolean.TRUE);
            items.add(item);
            number++;
        }
        return items;
    }

    private static KeyCode digitKey(int number) {
        return KeyCode.valueOf("DIGIT" + number);
    }

    /**
     * A profile's mark, with a fixed slot in front of it for the default's tick.
     *
     * <p>The slot is there whether or not it holds anything, so every mark in the menu lines up.
     * Sizing it only on the one row that has a tick would step the other rows left by the width of
     * a checkmark, which reads as the list being misaligned rather than as one row being special.
     */
    private static javafx.scene.Node profileGraphic(com.termina.shell.Profile profile, boolean isDefault) {
        StackPane tick = new StackPane();
        // Bound to the UI zoom here: a menu's rows are in a popup, which nothing adopts.
        UiZoom.bind(tick.minWidthProperty(), TICK_SLOT_WIDTH);
        UiZoom.bind(tick.prefWidthProperty(), TICK_SLOT_WIDTH);
        UiZoom.bind(tick.maxWidthProperty(), TICK_SLOT_WIDTH);
        if (isDefault) tick.getChildren().add(MenuIcons.check());
        javafx.scene.layout.HBox graphic = new javafx.scene.layout.HBox(tick, ProfileIcons.forProfile(profile));
        UiZoom.bind(graphic.spacingProperty(), 6);
        graphic.setAlignment(Pos.CENTER_LEFT);
        return graphic;
    }

    private static final double TICK_SLOT_WIDTH = 14;

    /** Drops the profile list under the chevron beside the {@code +}. */
    private void showProfileMenu() {
        if (profileMenu.isShowing()) {
            profileMenu.hide();
            return;
        }
        profileMenu.getItems().setAll(profileMenuItems());
        profileMenu.getItems().add(new SeparatorMenuItem());
        // The command's own glyph, the one its File menu row wears (ICON-20, Pauta 6.0.1): the gear
        // is Settings'.
        MenuItem configure = new MenuItem(
                tr("command.settings.configureProfiles"), MenuIcons.forCommand("settings.configureProfiles"));
        configure.setOnAction(e -> windows.showProfileSettings(stage));
        // Its chord cell, like the profile rows' above it (MENU-15); empty while it has none.
        configure.setAccelerator(chordOf("settings.configureProfiles"));
        profileMenu.getItems().add(configure);
        profileMenu.show(profileButton, javafx.geometry.Side.BOTTOM, 0, 0);
    }

    /** Reused rather than rebuilt, so that clicking the chevron a second time closes it. */
    private final ContextMenu profileMenu = OneMenu.install(new ContextMenu());

    /** Marks the item standing for the default profile, so a capture run can say which it is. */
    private static final String DEFAULT_PROFILE_ITEM = "termina.defaultProfile";

    /**
     * Opens the profile dropdown and reports what is in it, for the capture hook.
     *
     * <p>The only way to see this list. It is assembled at show time from discovery, which on
     * Windows means whichever PowerShells and WSL distributions that machine has — so the entries
     * this feature exists for can only be checked on a machine that has them, by asking it.
     */
    public String profileMenuForCapture() {
        showProfileMenu();
        StringBuilder out = new StringBuilder();
        for (MenuItem item : profileMenu.getItems()) {
            if (item instanceof SeparatorMenuItem) {
                out.append("| ");
                continue;
            }
            out.append(item.getText());
            if (item.getProperties().containsKey(DEFAULT_PROFILE_ITEM)) out.append("*");
            if (item.getAccelerator() != null) {
                out.append(" [").append(item.getAccelerator().getDisplayText()).append(']');
            }
            out.append("  ");
        }
        StringBuilder commands = new StringBuilder();
        for (com.termina.shell.Profile profile : windows.profiles().all()) {
            commands.append("\n[capture]   ")
                    .append(profile.id())
                    .append(" (")
                    .append(profile.source())
                    .append(") ")
                    .append(profile.commandLine());
        }
        return out.toString().trim()
                + "\n[capture]   discovery finished=" + windows.profiles().discoveryFinished()
                + commands;
    }

    /**
     * Where a new tab should start: wherever the current one is.
     *
     * <p>Starting every tab in the home directory means retyping the `cd` that got you here, which
     * is why every other terminal inherits instead. Read from the shell process rather than from a
     * shell that would have to be asked — the same read the tab titles use.
     *
     * <p>Blank when there is no tab to inherit from, or on a platform that cannot say, and
     * {@link com.termina.pty.ShellLauncher#workingDirectory} falls back to home.
     */
    private java.util.function.@Nullable Supplier<String> currentDirectory() {
        TerminalView terminal = activeTerminal();
        if (terminal == null || !terminal.isStarted()) return null;
        String known = terminal.getDisplay().getCwd();
        long pid = terminal.getSession().pid();
        com.termina.pty.ProcessCwd.Witness witness = terminal.directoryWitness();
        return () -> directoryOf(pid, known, witness);
    }

    /**
     * The directory of the shell {@code pid}, on the worker that starts the new one, on every OS
     * alike (OS-04, Pauta 6.0.1): the OS, asked now, for most shells; the directory the tab knows
     * from the shell's own report for PowerShell, whose cd does not move its process, and for WSL's
     * launcher, whose directory is not the shell's. Git Bash is asked of the OS, through its
     * launcher (ProcessCwd.shellBehindLaunchers). See ProcessCwd.inheritedDirectory.
     */
    static String directoryOf(long pid, @Nullable String known, com.termina.pty.ProcessCwd.Witness witness) {
        return com.termina.pty.ProcessCwd.inheritedDirectory(
                witness, known == null ? "" : known, () -> com.termina.pty.ProcessCwd.of(pid));
    }

    /**
     * Opens a tab with explicit launch options.
     *
     * <p>Used for the first tab of the first window, which is the only one the command line applies
     * to. A second tab running `-e vim` again — or reopening in a directory the user has since
     * navigated away from — is not what anybody means by it.
     */
    public void openTab(com.termina.pty.LaunchOptions options) {
        openTab(options, "");
    }

    /** As {@link #openTab(com.termina.pty.LaunchOptions)}, named as a rename would name it ({@code -T}). */
    public void openTab(com.termina.pty.LaunchOptions options, String userTitle) {
        openTab(options, tabs.getTabs().size(), userTitle);
    }

    /**
     * @param index where in the strip the tab goes — the end for a new tab, its old place for a
     *     reopened one, right after its original for a duplicate
     * @param userTitle the name the user gave the tab this one stands in for, or ""
     */
    private void openTab(com.termina.pty.LaunchOptions options, int index, String userTitle) {
        openTab(options, index, userTitle, null);
    }

    /** @param directory where to start, worked out as the shell starts; null for the options' own */
    private void openTab(
            com.termina.pty.LaunchOptions options,
            int index,
            String userTitle,
            java.util.function.@Nullable Supplier<String> directory) {
        Tab tab = new Tab();
        TerminalView terminal = createPane(options, tab);
        terminal.setDirectoryFrom(directory);
        terminal.getDisplay().setUserTitle(userTitle);
        addTab(tab, new PaneGroup(terminal), index);

        endPaneWithItsShell(tab, terminal);
        Platform.runLater(terminal::requestFocus);
        if (simulatedStartFailures > 0) {
            simulatedStartFailures--;
            shellFailed(tab, options, new IOException("simulated by -Dtermina.captureFailShellStarts"));
            return;
        }
        terminal.start(() -> {}, e -> shellFailed(tab, options, e));
    }

    /** A new tab's shell would not start: say so, fall back to the default shell, or keep the window. */
    private void shellFailed(Tab tab, com.termina.pty.LaunchOptions options, IOException e) {
        if (!tabs.getTabs().contains(tab)) return; // closed while it was starting
        // Report first and remove last. Removing first fired the list listener: an empty
        // window closed itself, the last window closing exited the toolkit, and the dialog then
        // opened on a dead owner — so a default profile whose command had gone away left nobody
        // a window to fix it from, and the only way back was editing the settings file.
        failingTabs.add(tab);
        int remaining = tabs.getTabs().size() - failingTabs.size();
        boolean fallBack = WindowRules.shouldFallBackToDefaultShell(remaining + 1, !options.hasCommand());
        reportShellFailure(options, e, fallBack);
        if (fallBack) {
            openTab(com.termina.pty.LaunchOptions.ofShell(settings.shell())
                    .withWorkingDirectory(options.workingDirectory()));
        } else if (WindowRules.keepsWindowOpenEmpty(remaining, fallBack)) {
            // Nothing left to fall back to: the default shell itself would not start. Closing
            // the window took the dialog with it — owned by the window — and, for the last
            // window, the application: it exited with nothing on screen to say why. The window
            // stays, empty, saying so, with its menus and chords to reach Settings and New Tab.
            keepEmptyWindow = true;
            emptyPlaceholder.setText(tr("dialog.shellFailed") + "\n\n"
                    + tr("dialog.shellFailedDetail", commandLineOf(options), String.valueOf(e.getMessage())));
        }
        tabs.getTabs().remove(tab);
        failingTabs.remove(tab);
    }

    /**
     * Puts a tab holding {@code group} into the strip at {@code index} and selects it: its title,
     * marks, menu, close handling and drag. The panes' shells are not started here — a new tab's
     * are, a moved pane's already run.
     */
    private void addTab(Tab tab, PaneGroup group, int index) {
        tab.setContent(group);
        tab.setUserData(group);
        // The title goes on a Label graphic rather than on the Tab: a Tab is not a Node, so it has
        // nowhere to attach drag handlers. It binds to the *tab* title, which is the shell's own
        // title if it set one and otherwise just the directory's name — a path would not fit, and
        // JavaFX ellipsises from the end, keeping exactly the leading part every tab has in common.
        // Of the active pane, in a split tab, and rebound as the keyboard moves between panes.
        Label title = new Label();
        title.getStyleClass().add("tab-title");
        // What the label had to leave out. The tab shows a name; the hover shows the path it is a
        // name for — and when a program has set a title, the path is the only place left to say
        // where that program is running.
        javafx.beans.property.StringProperty directory = new javafx.beans.property.SimpleStringProperty("");
        installDirectoryTooltip(title, directory);
        followActivePane(tab, group, title, directory);
        // A dot after the title when something happened here while another tab was selected:
        // a bell, or output after a quiet spell. See TabMarks for the rule.
        TabMarkState marks = new TabMarkState(title);
        marks.setColours(Themes.drawn(settings.themeId()).palette());
        tab.getProperties().put(TAB_MARKS, marks);
        tab.setGraphic(title);
        tab.setContextMenu(buildTabMenu(tab));
        // The close button is JavaFX's own and does not come through closeTab(); consuming the
        // request is the only way to stop it.
        // Taken over, for the same reason as the window's: the tab goes through closeTab once it may.
        tab.setOnCloseRequest(e -> {
            e.consume();
            closeTab(tab);
        });
        // The header's gestures are attached by the list listener, once the skin has built it.
        tabs.getTabs().add(Math.max(0, Math.min(index, tabs.getTabs().size())), tab);
        tabs.getSelectionModel().select(tab);
    }

    /**
     * A terminal wired to this window, for a new tab or a new pane in {@code tab}: the settings,
     * the menus' actions, the link opener, and the tab's marks — any pane's bell or output marks
     * the tab it is in.
     */
    private TerminalView createPane(com.termina.pty.LaunchOptions options, Tab tab) {
        TerminalView terminal = new TerminalView(settings.fontSize());
        // Options first: they name the profile, and the profile's font and theme are part of the
        // settings applied next.
        terminal.setSessionOptions(settings.scrollbackLines(), options);
        applySettingsTo(terminal);
        wirePane(terminal, tab);
        return terminal;
    }

    /**
     * Everything a pane is told about the tab and window it is in. Separate from {@link
     * #createPane} because a pane moved to another tab keeps its shell and needs only this again:
     * its bell and output must mark the tab it is in now, not the one it came from.
     */
    private void wirePane(TerminalView terminal, Tab tab) {
        terminal.setOnPaneDragStarted(pane -> draggedPane = pane);
        // However the drag ended — dropped, dropped nowhere, cancelled — it is over. A moved pane is
        // wired again, so the handler goes on once per pane.
        if (terminal.getProperties().putIfAbsent(PANE_DRAG_DONE_INSTALLED, Boolean.TRUE) == null) {
            terminal.addEventHandler(javafx.scene.input.DragEvent.DRAG_DONE, e -> {
                if (draggedPane == terminal) draggedPane = null;
            });
        }
        terminal.setCommandRunner(registry::run);
        terminal.setChordLookup(this::chordOf);
        terminal.setPasteConfirmer(this::confirmPaste);
        terminal.setOnPasteRefused(length -> report(MessageLog.Severity.ERROR, tr("paste.refused", length)));
        // The same three actions the View menu runs, not copies of them: zoom lives in the settings,
        // which every tab and window shares, so a view cannot do this for itself.
        terminal.setZoomActions(zoomActions());
        // The command is read at each click rather than captured, so changing it in the settings
        // applies to the next link without every open tab having to be re-wired.
        terminal.setLinkActions(new LinkOpener(windows::openLink, settings::linkOpenCommand, this::reportOpenFailed));
        // Wired on every OS; under a system menu bar the row is there and disabled (OS-01).
        terminal.setMenuBarToggle(
                settings::showMenuBar,
                () -> settings.setShowMenuBar(!settings.showMenuBar()),
                WindowRules.offersMenuBarToggle(SYSTEM_MENU_BAR));
        terminal.setOnBellRung(() -> {
            TabMarkState marks = marksOf(tab);
            if (marks != null) marks.apply(TabMarks.onBell(isSelected(tab), marks.mark));
        });
        terminal.setOnNotify((notification, post) -> {
            TabMarkState marks = marksOf(tab);
            if (marks != null) marks.apply(TabMarks.onNotify(isSelected(tab)));
            if (!post || !settings.notifications()) return;
            PaneGroup group = groupOf(tab);
            if (!TabMarks.postsToDesktop(stage.isFocused(), isSelected(tab), group.active() == terminal)) return;
            // Untitled, it is named after the tab, which is how the user knows which one spoke.
            String title = notification.title().isEmpty() ? label(tab) : notification.title();
            DesktopNotifier.post(title.isBlank() ? com.termina.AppInfo.NAME : title, notification.body());
        });
        terminal.setOnOutput(() -> {
            TabMarkState marks = marksOf(tab);
            if (marks == null) return;
            long now = System.currentTimeMillis();
            marks.apply(TabMarks.onOutput(isSelected(tab), marks.mark, now, marks.lastOutputMs, TabMarks.QUIET_MS));
            marks.lastOutputMs = now;
        });
    }

    /**
     * Keeps the tab's label, its hover and — while the tab is selected — the window title on the
     * active pane. A split tab is named after the pane being typed in, as iTerm2's are.
     */
    private void followActivePane(
            Tab tab, PaneGroup group, Label title, javafx.beans.property.StringProperty directory) {
        java.util.function.Consumer<TerminalView> follow = pane -> {
            if (pane == null) return;
            title.textProperty().bind(pane.getDisplay().tabTitleProperty());
            directory.bind(pane.getDisplay().tabTooltipProperty());
            if (isSelected(tab)) bindTitleTo(tab);
        };
        group.activeProperty().addListener((o, was, now) -> {
            follow.accept(now);
            if (isSelected(tab)) applyWindowTheme();
        });
        follow.accept(group.active());
    }

    /**
     * A shell exiting closes its own pane — the tab, if it was the last one. The other panes and
     * tabs are still alive. Not a deliberate close, so nothing is asked and nothing is remembered
     * for Reopen Closed Tab.
     */
    private void endPaneWithItsShell(Tab tab, TerminalView terminal) {
        terminal.setOnSessionEnded(() -> Platform.runLater(() -> removePane(tab, terminal)));
    }

    /** Takes a pane out and disposes of it; the last pane takes its tab with it. */
    private void removePane(Tab tab, TerminalView pane) {
        if (!tabs.getTabs().contains(tab)) return;
        PaneGroup group = groupOf(tab);
        if (!group.contains(pane)) return;
        if (!group.isSplit()) {
            tabs.getTabs().remove(tab);
            return;
        }
        TerminalView next = group.remove(pane);
        pane.close();
        if (next != null && isSelected(tab)) next.requestFocus();
    }

    // ---------------------------------------------------------------- panes

    /**
     * Splits the active pane, starting the new one like Duplicate Tab does: the same shell or
     * profile, in the directory the active pane is in now.
     *
     * @param orientation {@link javafx.geometry.Orientation#HORIZONTAL} for side by side
     */
    private void splitActivePane(javafx.geometry.Orientation orientation) {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab == null) return;
        PaneGroup group = groupOf(tab);
        TerminalView from = group.active();
        if (from == null) return;
        com.termina.pty.LaunchOptions options =
                ClosedTabs.inDirectory(from.launchOptions(), from.getDisplay().getCwd());
        TerminalView added = createPane(options, tab);
        group.split(from, orientation, added);
        // A new split has no skin until the next CSS pass, and without one its items are not in
        // the scene: the shell would start at a guessed 80x24 and the focus request would be
        // dropped. Styled and laid out now, so the pane starts at its real size and takes focus.
        group.applyCss();
        group.layout();
        endPaneWithItsShell(tab, added);
        added.start(() -> {}, e -> {
            reportShellFailure(options, e, false);
            if (group.contains(added)) group.remove(added);
            added.close();
        });
        group.setActive(added);
        // At once, not on a later pulse as a new tab's is: the pane is already in a showing scene,
        // and a deferred request could land after the user — or a second chord — moved on.
        added.requestFocus();
    }

    /** Moves the keyboard to the pane beside the active one, if there is one that way. */
    private void focusPane(PaneGroup.Direction direction) {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab == null) return;
        PaneGroup group = groupOf(tab);
        // The neighbours are measured on screen, and while one pane fills the tab the rest are not
        // on it: put them back first, laid out, then move.
        if (group.isMaximized()) {
            group.restore();
            group.applyCss();
            group.layout();
        }
        TerminalView current = group.active();
        TerminalView next = current == null ? null : group.neighbour(current, direction);
        if (next == null) return;
        group.setActive(next);
        next.requestFocus();
    }

    /** Whether the selected tab is split — Close Tab then closes the active pane instead. */
    private boolean activeTabIsSplit() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        return tab != null && groupOf(tab).isSplit();
    }

    /** The active pane, closed as Close Tab closes a tab: asking first if something is running. */
    private void closeActivePane() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab == null) return;
        TerminalView pane = groupOf(tab).active();
        if (pane == null) return;
        confirmCloseTerminalsThen(List.of(pane), 1, () -> {
            // Gone already, by another route, while the question was asked.
            if (!tabs.getTabs().contains(tab) || !groupOf(tab).panes().contains(pane)) return;
            // Remembered like a tab, so Reopen brings it back — as a tab of its own, right after
            // this one: the split it came from may not be there to go back into. See ClosedTabs.
            closedTabs.remember(new ClosedTabs.Entry(
                    new PaneLayout.Tab(leafOf(pane), 0), tabs.getTabs().indexOf(tab) + 1, windows.nextCloseStamp()));
            clearLastClose();
            removePane(tab, pane);
        });
    }

    /**
     * Shows the active pane on its own, filling the tab, or puts it back among the others. The
     * others keep running; see {@link PaneGroup#maximize}.
     */
    private void toggleMaximizePane() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab == null) return;
        PaneGroup group = groupOf(tab);
        TerminalView current = group.active();
        if (group.isMaximized()) group.restore();
        else if (current == null || !group.maximize(current)) return;
        group.applyCss();
        group.layout();
        TerminalView active = group.active();
        if (active != null) active.requestFocus();
    }

    /** The tab a pane is in, or null when it is in none of this window's. */
    private @Nullable Tab tabOf(TerminalView pane) {
        for (Tab tab : tabs.getTabs()) {
            if (groupOf(tab).contains(pane)) return tab;
        }
        return null;
    }

    /**
     * Takes a pane out of its tab <em>without</em> disposing of it — it is moving, not closing. A tab
     * left with no panes goes, and disposes nothing doing so: the list listener closes the panes the
     * group still has, and it has none.
     */
    private void detachPane(Tab tab, TerminalView pane) {
        PaneGroup group = groupOf(tab);
        TerminalView next = group.remove(pane);
        if (group.panes().isEmpty()) tabs.getTabs().remove(tab);
        else if (next != null && isSelected(tab)) next.requestFocus();
    }

    /** Moves a pane of a split tab into a tab of its own, right after the one it was in. */
    private void movePaneToNewTab(TerminalView pane) {
        Tab from = tabOf(pane);
        // A pane alone in its tab already is one.
        if (from == null || !groupOf(from).isSplit()) return;
        int index = tabs.getTabs().indexOf(from) + 1;
        detachPane(from, pane);
        Tab tab = new Tab();
        wirePane(pane, tab);
        addTab(tab, new PaneGroup(pane), index);
        endPaneWithItsShell(tab, pane);
        Platform.runLater(pane::requestFocus);
    }

    /** Moves a pane into another tab, to the right of that tab's active pane. */
    private void movePaneToTab(TerminalView pane, Tab target) {
        Tab from = tabOf(pane);
        if (from == null || from == target || !tabs.getTabs().contains(target)) return;
        PaneGroup group = groupOf(target);
        TerminalView beside = group.active();
        if (beside == null) return;
        detachPane(from, pane);
        wirePane(pane, target);
        group.split(beside, javafx.geometry.Orientation.HORIZONTAL, pane);
        endPaneWithItsShell(target, pane);
        tabs.getSelectionModel().select(target);
        group.setActive(pane);
        group.applyCss();
        group.layout();
        pane.requestFocus();
    }

    /** The pane being dragged, which the Dragboard cannot carry: a node is not serialisable. */
    private @Nullable TerminalView draggedPane;

    /** Marks a pane whose drag-done handler is on, so wiring it again does not add a second. */
    private static final String PANE_DRAG_DONE_INSTALLED = "termina.paneDragDone";

    /**
     * The pane this drag is carrying, or null when it carries none of this window's.
     *
     * <p>Checked against the gesture's own source as well as the field. A drag that was cancelled
     * — dropped outside, or Escape — never reached a drop handler to clear the field, and the
     * next pane drag into this window from another one found it still set and moved the stale
     * pane instead of the one being dragged. The field is also cleared when the drag is done
     * ({@link #wirePane}); this is the check that does not depend on that having run.
     */
    private @Nullable TerminalView paneDraggedBy(javafx.scene.input.DragEvent e) {
        TerminalView pane = draggedPane;
        if (pane == null || !e.getDragboard().hasContent(PaneDrag.FORMAT)) return null;
        Object source = e.getGestureSource();
        return source instanceof javafx.scene.Node node && paneContaining(node) == pane ? pane : null;
    }

    /** Whether a drag over the strip carries a pane, and is over the strip's empty part. */
    private boolean paneOverEmptyStrip(javafx.scene.input.DragEvent e) {
        TerminalView pane = paneDraggedBy(e);
        if (pane == null) return false;
        Tab from = tabOf(pane);
        if (from == null || !groupOf(from).isSplit()) return false;
        javafx.scene.Node strip = tabs.lookup(".tab-header-area");
        if (strip == null || !strip.isVisible()) return false;
        return strip.localToScene(strip.getLayoutBounds()).contains(e.getSceneX(), e.getSceneY());
    }

    /** The selected tab's panes as a tree, for the capture hook. */
    public String paneReport() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        return tab == null ? "panes=none" : "panes=" + groupOf(tab).describe();
    }

    /** Splits the active pane — for the capture hook. */
    public void splitForCapture(boolean right) {
        splitActivePane(right ? javafx.geometry.Orientation.HORIZONTAL : javafx.geometry.Orientation.VERTICAL);
    }

    /** Moves to a neighbouring pane, by direction name — for the capture hook. */
    public void focusPaneForCapture(String direction) {
        focusPane(PaneGroup.Direction.valueOf(direction));
    }

    /** Opens the Nth profile in a new tab, as its chord would — for the capture hook. */
    public void openProfileForCapture(int number) {
        openProfileByNumber(number);
    }

    /** Each pane's profile, font and background, tab by tab — for the capture hook. */
    public String paneStyleReport() {
        List<String> out = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) {
            for (TerminalView pane : groupOf(tab).panes()) {
                out.add(pane.launchOptions().profileId() + ":" + themeOf(pane).id() + ":"
                        + pane.fontReportForCapture());
            }
        }
        Object fill = stage.getScene() == null ? null : stage.getScene().getFill();
        return out + " sceneFill=" + fill;
    }

    /** Maximizes or restores the active pane — for the capture hook. */
    public void toggleMaximizePaneForCapture() {
        toggleMaximizePane();
    }

    /** Moves the active pane to a new tab, or to the tab at {@code index} — for the capture hook. */
    public void moveActivePaneForCapture(int index) {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab == null) return;
        TerminalView pane = groupOf(tab).active();
        if (pane == null) return;
        if (index < 0) movePaneToNewTab(pane);
        else if (index < tabs.getTabs().size())
            movePaneToTab(pane, tabs.getTabs().get(index));
    }

    /** Closes the whole selected tab, split or not, as its close button would — for the capture hook. */
    public void closeSelectedTabForCapture() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab != null) closeTab(tab);
    }

    /** Every tab's panes, for the capture hook: {@code [H[0*, 1], 0*]}. */
    public String allPanesReport() {
        List<String> out = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) out.add(groupOf(tab).describe());
        return out.toString();
    }

    /** Closes the active pane as the chord would — for the capture hook. */
    public void closeActivePaneForCapture() {
        closeCurrentTab();
    }

    /** Identifies our own drags, so a drop from another application is not mistaken for one. */
    private static final DataFormat TAB_DRAG = new DataFormat("application/x-termina-tab");

    /** The tab being dragged. The Dragboard can only carry serialisable data, and a Tab is not. */
    private @Nullable Tab draggedTab;

    /**
     * Opens the current tab's menu under its header, or under the window's top-left corner while
     * the strip is hidden for a single tab — the keyboard's way to it (MENU-09, Pauta 2.0.2).
     */
    private void showTabMenu() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        ContextMenu menu = tab == null ? null : tab.getContextMenu();
        if (tab == null || menu == null) return;
        javafx.scene.Node header = headerOf(tab);
        double[] at = tabMenuAnchor(header);
        javafx.scene.Node owner = header != null && header.getScene() != null ? header : tabs;
        menu.show(owner, at[0], at[1]);
    }

    /** Screen coordinates under {@code header}'s left edge, or the tab pane's when it has no place. */
    private double[] tabMenuAnchor(javafx.scene.@Nullable Node header) {
        // The header keeps its own height while the strip is collapsed, so ask the strip.
        boolean stripShown = !tabs.getStyleClass().contains(HIDE_TAB_BAR);
        if (stripShown && header != null && header.isVisible() && header.getScene() != null) {
            javafx.geometry.Bounds b = header.localToScreen(header.getBoundsInLocal());
            if (b != null && b.getHeight() > 0) return new double[] {b.getMinX(), b.getMaxY()};
        }
        // The strip is hidden for a single tab: the top-left of the terminal, where the strip would be.
        javafx.scene.Node terminal = activeTerminal();
        javafx.geometry.Bounds b = terminal == null ? null : terminal.localToScreen(terminal.getBoundsInLocal());
        return b == null ? new double[] {stage.getX(), stage.getY()} : new double[] {b.getMinX(), b.getMinY()};
    }

    /**
     * The header node JavaFX built for a tab, found from our own title graphic upwards, or null
     * while the skin has not built it.
     *
     * <p>Not by position in {@code lookupAll(".tab")}: that returns an unordered set, so pairing by
     * index would sometimes hand the gesture the wrong tab and reorder something the user was not
     * dragging — rarely enough to look random.
     */
    private static javafx.scene.@Nullable Node headerOf(Tab tab) {
        javafx.scene.Node node = tab.getGraphic();
        while (node != null && !node.getStyleClass().contains("tab")) {
            node = node.getParent();
        }
        return node;
    }

    /**
     * Drag-to-reorder, double-click rename and the pane drop, on a tab's whole header.
     *
     * <p>JavaFX has no tab reordering of its own, so this is the whole gesture: the header is the
     * drag source, the drop side is decided by which half of the target it lands on, and an accent
     * edge shows where it would go.
     *
     * <p><b>Not on the title label</b>, which is where this started and why the feature was
     * effectively missing: measured on a three-tab window, each header was 286px wide and the label
     * 13px. The gesture was there, and you had to catch two characters of text to find it — which
     * from the outside is indistinguishable from a terminal that cannot reorder tabs at all.
     *
     * <p>The header is JavaFX's own node rather than one of ours, so it is looked up from the skin
     * once the skin exists — by {@link #decorateHeaders}, after every change to the tab list.
     */
    private void installTabDrag(Tab tab, javafx.scene.Node header) {
        // Double-click renames, which is what every tabbed application teaches the hand. On the
        // header rather than the label, for the reason the drag gesture moved there.
        header.setOnMouseClicked(e -> {
            if (e.getButton() == javafx.scene.input.MouseButton.PRIMARY && e.getClickCount() == 2) renameTab(tab);
        });
        header.setOnDragDetected(e -> {
            if (tabs.getTabs().size() < 2) return;
            draggedTab = tab;
            var board = header.startDragAndDrop(TransferMode.MOVE);
            ClipboardContent content = new ClipboardContent();
            // The payload is a marker, not the data: identifying our drag is all it is for.
            content.put(TAB_DRAG, "tab");
            board.setContent(content);
            // The whole tab, not just its text — what is being moved is what should follow the
            // pointer.
            board.setDragView(header.snapshot(null, null));
            header.getStyleClass().add("tab-dragging");
            e.consume();
        });

        header.setOnDragOver(e -> {
            // A pane dropped on a tab joins it; dropped on its own tab it is already there.
            TerminalView pane = paneDraggedBy(e);
            if (pane != null) {
                if (!groupOf(tab).contains(pane)) {
                    e.acceptTransferModes(TransferMode.MOVE);
                    if (!header.getStyleClass().contains("tab-drop-into"))
                        header.getStyleClass().add("tab-drop-into");
                }
                e.consume();
                return;
            }
            if (draggedTab == null || e.getGestureSource() == header) return;
            if (!e.getDragboard().hasContent(TAB_DRAG)) return;
            e.acceptTransferModes(TransferMode.MOVE);
            markDropSide(header, e.getX() > header.getBoundsInLocal().getWidth() / 2);
            e.consume();
        });

        header.setOnDragExited(e -> clearDropMarks(header));

        header.setOnDragDropped(e -> {
            clearDropMarks(header);
            TerminalView pane = paneDraggedBy(e);
            if (pane != null) {
                draggedPane = null;
                movePaneToTab(pane, tab);
                e.setDropCompleted(true);
                e.consume();
                return;
            }
            if (draggedTab == null || !e.getDragboard().hasContent(TAB_DRAG)) return;
            int from = tabs.getTabs().indexOf(draggedTab);
            int over = tabs.getTabs().indexOf(tab);
            // Either can have closed mid-drag; a negative index would move the wrong tab.
            if (from < 0 || over < 0) return;
            boolean after = e.getX() > header.getBoundsInLocal().getWidth() / 2;
            moveTab(
                    from,
                    TabReorder.insertIndex(from, over, after, tabs.getTabs().size()));
            e.setDropCompleted(true);
            e.consume();
        });

        header.setOnDragDone(e -> {
            header.getStyleClass().remove("tab-dragging");
            draggedTab = null;
            for (javafx.scene.Node other : tabs.lookupAll(".tab")) clearDropMarks(other);
        });
    }

    private static void markDropSide(javafx.scene.Node header, boolean after) {
        header.getStyleClass().removeAll("tab-drop-before", "tab-drop-after");
        header.getStyleClass().add(after ? "tab-drop-after" : "tab-drop-before");
    }

    private static void clearDropMarks(javafx.scene.Node header) {
        header.getStyleClass().removeAll("tab-drop-before", "tab-drop-after", "tab-drop-into");
    }

    /** Marks a header as already carrying the gesture, so a retry does not install it twice. */
    private static final String TAB_DRAG_INSTALLED = "termina.tabDragInstalled";

    /** True while a drag is rewriting the tab list, so removals are not treated as closes. */
    private boolean reordering;

    /**
     * Moves a tab, keeping it selected.
     *
     * <p>Public because the drop handler and the development capture hook both drive it, and
     * because "does reordering preserve the session?" is worth being able to ask directly.
     */
    public void moveTab(int from, int to) {
        if (!TabReorder.isMove(from, to)) return;
        if (from < 0 || from >= tabs.getTabs().size()) return;

        reordering = true;
        try {
            Tab tab = tabs.getTabs().remove(from);
            tabs.getTabs().add(Math.min(to, tabs.getTabs().size()), tab);
            tabs.getSelectionModel().select(tab);
        } finally {
            reordering = false;
        }
        applyTabBarVisibility();
    }

    /** Tab titles in order — for the capture hook, to check a reorder did what was asked. */
    public List<String> tabTitles() {
        List<String> titles = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) titles.add(tab.getText() == null ? label(tab) : tab.getText());
        return titles;
    }

    private static String label(Tab tab) {
        return tab.getGraphic() instanceof Label l ? l.getText() : "";
    }

    /**
     * The menu for right-clicking a tab header, attached with {@code Tab.setContextMenu}, which is
     * JavaFX's own hook for this — so it appears on the header rather than on the terminal, and the
     * tab it acts on is the one that was clicked rather than whichever happens to be selected.
     *
     * <p>Not built with the tab (MENU-11, Pauta 6.0.1): an empty shell until it is first asked for,
     * when {@link #fillTabMenu} makes its rows and takes over the showing. Fifty tabs are then
     * fifty shells and no rows. The one placeholder row is there because JavaFX does not show a
     * menu that has no items, so an empty one could never be asked.
     */
    private ContextMenu buildTabMenu(Tab tab) {
        ContextMenu menu = new ContextMenu(new MenuItem(""));
        OneMenu.installRightClick(menu);
        menu.setOnShowing(e -> {
            fillTabMenu(menu, tab);
            // fillTabMenu installed the handler that sets each showing up; this first one too.
            var perShow = menu.getOnShowing();
            if (perShow != null) perShow.handle(e);
        });
        // The right-click that opened it focused the tab strip, and the guard left that alone while
        // the menu was up. Closing a menu moves no focus, so the guard is asked again here.
        menu.setOnHidden(e -> reclaimFocusIfUnclaimed());
        return menu;
    }

    /** The rows of {@code tab}'s menu, made on its first showing, and what each showing sets. */
    private void fillTabMenu(ContextMenu menu, Tab tab) {
        MenuItem closeOthers = tabItem("file.closeOtherTabs", MenuIcons.closeOthers(), () -> closeOtherTabs(tab));
        MenuItem closeLeft = tabItem("file.closeTabsToTheLeft", MenuIcons.closeLeft(), () -> closeTabsToTheLeft(tab));
        MenuItem closeRight =
                tabItem("file.closeTabsToTheRight", MenuIcons.closeRight(), () -> closeTabsToTheRight(tab));
        MenuItem pin = tabItem("tab.pin", MenuIcons.pin(), () -> togglePin(tab));
        MenuItem moveLeft = tabItem("tab.moveLeft", MenuIcons.arrowLeft(), () -> moveTabBy(tab, -1));
        MenuItem moveRight = tabItem("tab.moveRight", MenuIcons.arrowRight(), () -> moveTabBy(tab, 1));

        Menu newTabAs = new Menu(tr("menu.newTabProfile"), MenuIcons.newTab());
        newTabAs.getItems().add(new MenuItem(""));
        newTabAs.setOnShowing(e -> newTabAs.getItems().setAll(profileMenuItems()));

        menu.getItems()
                .setAll(
                        tabItem("file.newTab", MenuIcons.newTab(), this::openTab),
                        newTabAs,
                        tabItem("tab.duplicate", MenuIcons.duplicate(), () -> duplicateTab(tab)),
                        new SeparatorMenuItem(),
                        tabItem("tab.rename", MenuIcons.rename(), () -> renameTab(tab)),
                        pin,
                        new SeparatorMenuItem(),
                        tabItem("file.closeTab", MenuIcons.close(), () -> closeTab(tab)),
                        closeOthers,
                        closeLeft,
                        closeRight,
                        new SeparatorMenuItem(),
                        moveLeft,
                        moveRight);
        // Recomputed per show: how many tabs there are, and where this one sits, both change long
        // after the menu was built.
        menu.setOnShowing(e -> {
            // Each row's chord, from the bindings in force now (MENU-15, Pauta 6.0.1).
            MenuChords.fill(menu.getItems(), this::chordOf);
            int index = tabs.getTabs().indexOf(tab);
            int count = tabs.getTabs().size();
            pin.setText(pinLabel(tab));
            // Greyed with the reason the palette gives for the same command (KBD-04), which is
            // also the same rule: a bulk close that would close only pinned tabs closes nothing.
            List<Boolean> pinned = pinnedFlags();
            MenuReasons.set(closeOthers, reason(TabRanges.unavailable(TabRanges.CLOSE_OTHERS, index, pinned)));
            MenuReasons.set(closeLeft, reason(TabRanges.unavailable(TabRanges.CLOSE_LEFT, index, pinned)));
            MenuReasons.set(closeRight, reason(TabRanges.unavailable(TabRanges.CLOSE_RIGHT, index, pinned)));
            MenuReasons.set(moveLeft, reason(TabRanges.moveUnavailable(-1, index, count)));
            MenuReasons.set(moveRight, reason(TabRanges.moveUnavailable(1, index, count)));
        });
        menu.setOnShown(e -> MenuReasons.attach(menu.getItems()));
    }

    /** A row of a tab's menu: titled as command {@code id} is, and showing that command's chord. */
    private static MenuItem tabItem(String id, javafx.scene.Node icon, Runnable action) {
        MenuItem item = new MenuItem(tr(COMMAND_KEY + id), icon);
        item.setOnAction(e -> action.run());
        return MenuChords.command(item, id);
    }

    private void closeOtherTabs(Tab keep) {
        closeTabs(bulk(TabRanges.CLOSE_OTHERS, keep));
    }

    private void closeTabsToTheLeft(Tab from) {
        closeTabs(bulk(TabRanges.CLOSE_LEFT, from));
    }

    private void closeTabsToTheRight(Tab from) {
        closeTabs(bulk(TabRanges.CLOSE_RIGHT, from));
    }

    /** The tabs bulk close {@code id} takes, run on {@code from}: never a pinned one. */
    private List<Tab> bulk(String id, Tab from) {
        List<Tab> all = List.copyOf(tabs.getTabs());
        List<Tab> doomed = new ArrayList<>();
        for (int i : TabRanges.closing(id, all.indexOf(from), pinnedFlags())) doomed.add(all.get(i));
        return doomed;
    }

    private List<Boolean> pinnedFlags() {
        return tabs.getTabs().stream().map(TerminalWindow::isPinned).toList();
    }

    /** A reason's words for its catalogue key; null stays null. */
    private static @Nullable String reason(@Nullable String key) {
        return key == null ? null : tr(key);
    }

    /**
     * Why a bulk close would close nothing for the selected tab, or null when it would close
     * something. One answer for the menu's greying and the palette's reason.
     */
    private @Nullable String bulkCloseUnavailable(MenuAction bulk) {
        Tab selected = tabs.getSelectionModel().getSelectedItem();
        int index = selected == null ? -1 : tabs.getTabs().indexOf(selected);
        String reason = TabRanges.unavailable(bulk.requireId(), index, pinnedFlags());
        return reason == null ? null : tr(reason);
    }

    // ---------------------------------------------------------------- pinned tabs

    /** Marks a pinned tab in its properties: the strip's order is the only other place it shows. */
    private static final String PINNED = "termina.pinned";

    static boolean isPinned(Tab tab) {
        return Boolean.TRUE.equals(tab.getProperties().get(PINNED));
    }

    /**
     * Pins or unpins a tab (TABS-01, TABS-05, Pauta 2.0.2). A pinned tab moves to the end of the
     * pinned group at the left, an unpinned one to just after it, so the pinned tabs stay together;
     * bulk closes pass over them, and the header says so with a pin and a bold title.
     */
    private void togglePin(Tab tab) {
        boolean pin = !isPinned(tab);
        int pinnedOthers = 0;
        for (Tab other : tabs.getTabs()) {
            if (other != tab && isPinned(other)) pinnedOthers++;
        }
        setPinned(tab, pin);
        int from = tabs.getTabs().indexOf(tab);
        // Both ends land on the boundary: as the last pinned tab, or as the first one after them.
        if (from >= 0 && from != pinnedOthers) moveTab(from, pinnedOthers);
    }

    /** A reopened tab of one pane is pinned again if it was, in the place it came back to. */
    private void restorePin(ClosedTabs.Entry entry, int index) {
        if (entry.pinned() && index >= 0 && index < tabs.getTabs().size())
            setPinned(tabs.getTabs().get(index), true);
    }

    /** Pins or unpins tab {@code index} as the command would — for the capture hook. */
    public void togglePinForCapture(int index) {
        if (index >= 0 && index < tabs.getTabs().size())
            togglePin(tabs.getTabs().get(index));
    }

    /** Close Other Tabs, run on the last tab — for the capture hook. */
    public void closeOthersFromLastForCapture() {
        if (!tabs.getTabs().isEmpty()) closeOtherTabs(tabs.getTabs().getLast());
    }

    /** Each tab's title in strip order, a pinned one starred — for the capture hook. */
    public String pinReportForCapture() {
        List<String> out = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) out.add((isPinned(tab) ? "*" : "") + label(tab));
        return out.toString();
    }

    /** "Pin Tab" or "Unpin Tab", for what the command would do to {@code tab}. */
    private static String pinLabel(@Nullable Tab tab) {
        return tab != null && isPinned(tab) ? tr("menu.unpinTab") : tr("command.tab.pin");
    }

    /** Sets the mark without moving the tab: for a tab coming back where it was. */
    private void setPinned(Tab tab, boolean pinned) {
        if (pinned) tab.getProperties().put(PINNED, Boolean.TRUE);
        else tab.getProperties().remove(PINNED);
        if (tab.getProperties().get(TAB_MARKS) instanceof TabMarkState marks) marks.setPinned(pinned);
    }

    /**
     * Closes a tab, having asked first if something is running in it.
     *
     * <p>Every deliberate close goes through here — the X, the menu item, the chord, both bulk
     * items — because a guard on one of them is a guard the other four walk around. The two
     * removals that do <em>not</em> are the ones where nothing is being ended: a reorder, which is
     * a remove and an add, and a shell that exited on its own.
     */
    private void closeTab(Tab tab) {
        closeTabs(List.of(tab));
    }

    /** One question for the whole set: closing eight tabs should not ask eight times. */
    private void closeTabs(List<Tab> doomed) {
        if (doomed.isEmpty()) return;
        confirmCloseThen(doomed, () -> {
            // Whatever went while the question was being asked is not closed twice.
            List<Tab> still = new ArrayList<>(doomed);
            still.retainAll(tabs.getTabs());
            if (still.isEmpty()) return;
            // Remembered so that reopening brings them back leftmost first, each into a strip that
            // already holds the ones to its left: see ClosedTabs.rememberAll.
            rememberClosedTabs(still);
            for (Tab tab : still) tabs.getTabs().remove(tab);
        });
    }

    // ---------------------------------------------------------------- tab marks

    private static final String TAB_MARKS = "termina.tabMarks";

    /**
     * A tab's mark: the dot after its title, and what it currently means.
     *
     * <p>Attached to the label when there is something to say and detached otherwise, never merely
     * hidden: {@code LabeledSkinBase} ignores a graphic that is unmanaged when it is set and does
     * not revisit it, so a dot created hidden and shown later was laid out by nothing, joined no
     * scene, and painted nowhere — measured as a mark the report called visible and the screenshot
     * did not show. Coloured in code from the terminal palette for the same reason: a stylesheet
     * never reaches a node that is not in the scene at the moment it is styled.
     */
    private static final class TabMarkState {
        final Label title;
        /** Activity's filled dot. */
        final javafx.scene.shape.Circle dot = new javafx.scene.shape.Circle(3);

        /** The bell's hollow ring, and a notification's diamond: a shape each, not a color alone (ACC-05). */
        final javafx.scene.shape.Circle ring = new javafx.scene.shape.Circle(2.6);

        final javafx.scene.shape.Polygon diamond = new javafx.scene.shape.Polygon(0, -3.8, 3.8, 0, 0, 3.8, -3.8, 0);
        TabMarks.Mark mark = TabMarks.Mark.NONE;
        javafx.scene.paint.Color activity = javafx.scene.paint.Color.GRAY;
        javafx.scene.paint.Color bell = javafx.scene.paint.Color.GRAY;
        javafx.scene.paint.Color notify = javafx.scene.paint.Color.GRAY;

        /** Opening the tab counts as output: its first prompt is not news. */
        long lastOutputMs = System.currentTimeMillis();

        TabMarkState(Label title) {
            this.title = title;
            title.setContentDisplay(javafx.scene.control.ContentDisplay.RIGHT);
            title.setGraphicTextGap(6);
            ring.setFill(javafx.scene.paint.Color.TRANSPARENT);
            ring.setStrokeWidth(1.6);
        }

        /** The node that draws the mark there is now. */
        javafx.scene.shape.Shape shape() {
            return switch (TabMarks.shapeOf(mark)) {
                case RING -> ring;
                case DIAMOND -> diamond;
                case DOT -> dot;
            };
        }

        /** The mark's color, whichever shape carries it. */
        javafx.scene.paint.Paint colour() {
            return switch (mark) {
                case NOTIFY -> notify;
                case BELL -> bell;
                default -> activity;
            };
        }

        /** Magenta for a notification, yellow for a bell, cyan for activity, in the theme's own rendering of each. */
        void setColours(TerminalPalette palette) {
            activity = palette.ansi(6);
            bell = palette.ansi(3);
            notify = palette.ansi(5);
            paint();
        }

        /** The pin, beside the dot when there is one; made on first pin. */
        javafx.scene.@Nullable Node pin;

        boolean pinned;

        void apply(TabMarks.Mark next) {
            if (next == mark) return;
            mark = next;
            paint();
            attach();
        }

        void setPinned(boolean next) {
            if (next == pinned) return;
            pinned = next;
            if (next) title.getStyleClass().add("pinned");
            else title.getStyleClass().remove("pinned");
            attach();
        }

        /**
         * Attaches what the header shows after the title, as a new graphic rather than by toggling
         * visibility: a Labeled ignores a graphic that was unmanaged when it was set (see gotchas).
         */
        private void attach() {
            boolean marked = mark != TabMarks.Mark.NONE;
            javafx.scene.Node pinNode = null;
            if (pinned) {
                if (pin == null) pin = MenuIcons.tabPin();
                pinNode = pin;
            }
            if (pinNode != null && marked) {
                javafx.scene.layout.HBox both = new javafx.scene.layout.HBox(4, pinNode, shape());
                both.setAlignment(javafx.geometry.Pos.CENTER);
                title.setGraphic(both);
            } else {
                title.setGraphic(pinNode != null ? pinNode : marked ? shape() : null);
            }
        }

        private void paint() {
            dot.setFill(activity);
            ring.setStroke(bell);
            diamond.setFill(notify);
        }
    }

    private static @Nullable TabMarkState marksOf(Tab tab) {
        return (TabMarkState) tab.getProperties().get(TAB_MARKS);
    }

    private boolean isSelected(Tab tab) {
        return tabs.getSelectionModel().getSelectedItem() == tab;
    }

    /** Each tab's mark, in strip order — for the capture hook. */
    public String tabMarkReport() {
        List<String> marks = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) {
            TabMarkState state = marksOf(tab);
            marks.add(
                    state == null
                            ? "?"
                            : state.mark.name().toLowerCase(java.util.Locale.ROOT)
                                    + (state.mark != TabMarks.Mark.NONE
                                            ? "("
                                                    + TabMarks.shapeOf(state.mark)
                                                            .name()
                                                            .toLowerCase(java.util.Locale.ROOT)
                                                    + " " + state.colour() + ")"
                                            : "")
                                    + (state.pinned ? "[pinned]" : ""));
        }
        return "marks=" + marks;
    }

    /** Rings the bell in a tab by index, as a program would — for the capture hook. */
    public void ringBellInTabForCapture(int index) {
        if (index < 0 || index >= tabs.getTabs().size()) return;
        TerminalView terminal = terminalOf(tabs.getTabs().get(index));
        if (terminal != null && terminal.isStarted()) terminal.getSession().send(new byte[] {7});
    }

    /** Runs a command in a tab by index, without selecting it — for the capture hook. */
    public void typeInTabForCapture(int index, String text) {
        if (index < 0 || index >= tabs.getTabs().size()) return;
        TerminalView terminal = terminalOf(tabs.getTabs().get(index));
        if (terminal != null && terminal.isStarted()) terminal.getSession().sendString(text);
    }

    // ---------------------------------------------------------------- shortcut reference

    /**
     * The menu each command is listed under, by id: its own menu, or for one with no item — the
     * zoom row's, the tab and profile chords — the menu it belongs to. The reference and the
     * keyboard settings both group by it.
     */
    private final Map<String, String> bindingGroups = new java.util.HashMap<>();

    private @Nullable ShortcutsWindow shortcutsWindow;

    private void showShortcuts() {
        shortcutsWindow().show(stage, shortcuts());
    }

    /** The shortcut reference, made on first use. */
    private ShortcutsWindow shortcutsWindow() {
        ShortcutsWindow window = shortcutsWindow;
        if (window == null) shortcutsWindow = window = new ShortcutsWindow();
        return window;
    }

    /** Opens the reference, filters it, prints its rows and returns its scene — for the capture hook. */
    public javafx.scene.Scene showShortcutsForCapture(String query) {
        showShortcuts();
        ShortcutsWindow window = shortcutsWindow();
        if (query != null && !query.isBlank()) window.setQueryForCapture(query);
        System.out.println("[capture] shortcuts " + String.join(" | ", window.rows()));
        return window.scene();
    }

    /**
     * Every shortcut this window answers to, built from what it actually has.
     *
     * <p>The menus first, so the list reads in menu order and says what the menus say; then the
     * bindings that have no item of their own — the zoom row's, the tab and profile chords — under
     * the menu they belong to; then the keys the terminal view handles by itself, which no menu
     * lists because they are not commands.
     */
    List<ShortcutReference.Shortcut> shortcuts() {
        List<ShortcutReference.Shortcut> out = new ArrayList<>();
        java.util.Set<KeyCombination> listed = new java.util.HashSet<>();
        // Every command's menus, whichever set the bar holds: a chord works in Simple mode too.
        for (Menu menu : fullMenus) {
            for (MenuItem item : menu.getItems()) {
                KeyCombination chord = item.getUserData() instanceof String id ? chordOf(id) : null;
                if (chord == null) continue;
                out.add(new ShortcutReference.Shortcut(menu.getText(), MenuRows.titleOf(item), chord.getDisplayText()));
                listed.add(chord);
            }
        }
        int profiles = windows.profiles().all().size();
        for (MenuAction binding : bindings) {
            KeyCombination chord = binding.accelerator();
            if (!WindowRules.listsProfileChord(binding.id(), profiles)) continue;
            if (chord == null || !listed.add(chord)) continue;
            out.add(new ShortcutReference.Shortcut(
                    bindingGroups.getOrDefault(binding.id(), tr("menu.window")),
                    binding.label(),
                    chord.getDisplayText()));
        }
        String terminal = tr("shortcuts.group.terminal");
        out.add(new ShortcutReference.Shortcut(terminal, tr("shortcuts.pageUp"), shifted(KeyCode.PAGE_UP)));
        out.add(new ShortcutReference.Shortcut(terminal, tr("shortcuts.pageDown"), shifted(KeyCode.PAGE_DOWN)));
        out.add(new ShortcutReference.Shortcut(terminal, tr("shortcuts.top"), shifted(KeyCode.HOME)));
        out.add(new ShortcutReference.Shortcut(terminal, tr("shortcuts.bottom"), shifted(KeyCode.END)));
        out.add(new ShortcutReference.Shortcut(terminal, tr("shortcuts.pasteInsert"), shifted(KeyCode.INSERT)));
        out.add(new ShortcutReference.Shortcut(
                terminal,
                tr("shortcuts.copyInsert"),
                new KeyCodeCombination(KeyCode.INSERT, KeyCombination.CONTROL_DOWN).getDisplayText()));
        out.add(new ShortcutReference.Shortcut(
                terminal,
                tr(PrimarySelection.exists() ? "shortcuts.pasteSelection" : "shortcuts.pasteClipboard"),
                tr("shortcuts.middleClick")));
        out.add(new ShortcutReference.Shortcut(
                terminal, tr("shortcuts.openLink"), tr("shortcuts.modifierClick", MAC ? "Cmd" : "Ctrl")));
        out.add(new ShortcutReference.Shortcut(terminal, tr("shortcuts.selectionBypass"), tr("shortcuts.shiftDrag")));
        out.add(new ShortcutReference.Shortcut(terminal, tr("shortcuts.renameTab"), tr("shortcuts.doubleClick")));
        return out;
    }

    private static String shifted(KeyCode code) {
        return new KeyCodeCombination(code, KeyCombination.SHIFT_DOWN).getDisplayText();
    }

    // ---------------------------------------------------------------- rename, reopen, duplicate

    /**
     * The tabs this window has closed on purpose. A shell that exited on its own is not here: the
     * user ended it from inside, and bringing it back unasked would be a tab nobody closed.
     */
    private final ClosedTabs closedTabs = new ClosedTabs();

    /**
     * Remembers tabs about to be closed on purpose, together, before any of them goes: their
     * indices are read from the strip as it is now.
     */
    private void rememberClosedTabs(List<Tab> doomed) {
        long stamp = windows.nextCloseStamp();
        List<ClosedTabs.Entry> entries = new ArrayList<>();
        for (Tab tab : doomed) {
            ClosedTabs.Entry entry = entryOf(tab, stamp);
            if (entry != null) entries.add(entry);
        }
        closedTabs.rememberAll(entries);
        // Should these be the last tabs, the window closes with them, and what it closed with is
        // what Reopen in another window has to bring back: see rememberClosedWindow.
        lastClose = entries;
        lastCloseTabs = List.copyOf(doomed);
    }

    /**
     * The tabs open now, as the next launch will bring them back (WIN-08, Pauta 6.0.1): what
     * closing the window would remember, without closing it.
     */
    ClosedTabs.Window sessionSnapshot() {
        List<ClosedTabs.Entry> open = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) {
            ClosedTabs.Entry entry = entryOf(tab, 0);
            if (entry != null) open.add(entry);
        }
        return new ClosedTabs.Window(open, tabs.getSelectionModel().getSelectedIndex(), 0);
    }

    /** A tab as Reopen will bring it back, or null for one with no panes left. */
    private ClosedTabs.@Nullable Entry entryOf(Tab tab, long stamp) {
        PaneGroup group = groupOf(tab);
        if (group.panes().isEmpty()) return null;
        return new ClosedTabs.Entry(group.layout(this::leafOf), tabs.getTabs().indexOf(tab), stamp, isPinned(tab));
    }

    /**
     * The entries the last deliberate close remembered, while it is still the thing that would have
     * emptied the window; cleared as soon as any other tab goes.
     */
    private List<ClosedTabs.Entry> lastClose = List.of();

    private List<Tab> lastCloseTabs = List.of();

    private void clearLastClose() {
        lastClose = List.of();
        lastCloseTabs = List.of();
    }

    /** True once the window is being torn down for the application quitting, not closed by the user. */
    private boolean shuttingDown;

    /**
     * Hands the window's tabs to the window manager as it closes, so Reopen Closed Tab in another
     * window can bring them back.
     *
     * <p>Only for a close the user asked for. Quitting is not a close to undo, and the windows a
     * quit takes down are not "the most recently closed" of anything. The tabs are those still open
     * — Close Window, the close button — or, for a window that closed because its last tab did,
     * that tab: it was remembered in this window's own list, which goes with the window.
     */
    private void rememberClosedWindow() {
        if (shuttingDown) return;
        long stamp = windows.nextCloseStamp();
        List<ClosedTabs.Entry> open = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) {
            ClosedTabs.Entry entry = entryOf(tab, stamp);
            if (entry != null) open.add(entry);
        }
        if (!open.isEmpty()) {
            windows.rememberClosedWindow(
                    new ClosedTabs.Window(open, tabs.getSelectionModel().getSelectedIndex(), stamp));
        } else if (!lastClose.isEmpty()) {
            List<ClosedTabs.Entry> order = ClosedTabs.reopenOrder(lastClose);
            windows.rememberClosedWindow(new ClosedTabs.Window(order, order.size() - 1, stamp));
        }
    }

    /** Opens a closed window's tabs here, leftmost first, and selects the one that was selected. */
    void reopenTabs(ClosedTabs.Window closed) {
        for (ClosedTabs.Entry entry : ClosedTabs.reopenOrder(closed.tabs())) reopen(entry);
        if (closed.selected() >= 0 && closed.selected() < tabs.getTabs().size()) {
            tabs.getSelectionModel().select(closed.selected());
        }
    }

    /**
     * Runs as the window goes, whichever way it went: every registration this window made on
     * something that outlives it, undone. Each one left in place keeps the whole window reachable
     * for the life of the application.
     */
    private final List<Runnable> onDispose = new ArrayList<>();

    /** The window's layout, whose bottom the status bar takes when it is on. */
    private final BorderPane windowRoot;

    /** Off by default (a row the terminal would otherwise have); Settings and View turn it on. */
    private final StatusBar statusBar;

    private void dispose() {
        for (Runnable undo : List.copyOf(onDispose)) undo.run();
        onDispose.clear();
    }

    /** A pane as Reopen Closed Tab will start it again: its shell, where it is now, its name. */
    private PaneLayout.Leaf leafOf(TerminalView pane) {
        FxTerminalDisplay display = pane.getDisplay();
        return new PaneLayout.Leaf(
                ClosedTabs.inDirectory(pane.launchOptions(), display.getCwd()), display.getUserTitle());
    }

    /**
     * Brings back the most recently closed tab: each pane's shell in its last directory, the panes
     * arranged as they were with the same one active, and the tab in its old place.
     */
    public void reopenClosedTab() {
        long tabStamp = closedTabs.peek().map(ClosedTabs.Entry::stamp).orElse(-1L);
        if (ClosedTabs.reopensWindow(tabStamp, windows.newestClosedWindowStamp())) {
            windows.reopenClosedWindow(this);
            return;
        }
        closedTabs.pop().ifPresent(this::reopen);
    }

    /** Whether Reopen Closed Tab has anything to bring back: a tab, a pane, or a whole window. */
    private boolean canReopen() {
        return !closedTabs.isEmpty() || windows.newestClosedWindowStamp() >= 0;
    }

    private void reopen(ClosedTabs.Entry entry) {
        int index = ClosedTabs.reopenIndex(entry.index(), tabs.getTabs().size());
        if (entry.layout().root() instanceof PaneLayout.Leaf leaf) {
            openTab(leaf.options(), index, leaf.userTitle());
            restorePin(entry, index);
            return;
        }
        Tab tab = new Tab();
        PaneGroup group = PaneGroup.of(entry.layout(), leaf -> {
            TerminalView pane = createPane(leaf.options(), tab);
            pane.getDisplay().setUserTitle(leaf.userTitle());
            return pane;
        });
        addTab(tab, group, index);
        if (entry.pinned()) setPinned(tab, true);
        // Splits made in this pulse have no skin and their panes are not in the scene yet; laid out
        // first, every shell starts at its real size. See splitActivePane. Styled where it is new,
        // the tab's own content and the strip that gained a header, not the whole tab pane and
        // every other tab's panes with it (PERF-10, Pauta 6.0.1).
        javafx.scene.Node strip = tabs.lookup(".tab-header-area");
        if (strip != null) strip.applyCss();
        group.applyCss();
        tabs.layout();
        for (TerminalView pane : new ArrayList<>(group.panes())) {
            endPaneWithItsShell(tab, pane);
            pane.start(() -> {}, e -> {
                reportShellFailure(pane.launchOptions(), e, false);
                if (!group.contains(pane)) return;
                if (group.panes().size() == 1) {
                    tabs.getTabs().remove(tab);
                    return;
                }
                group.remove(pane);
                pane.close();
            });
        }
        TerminalView active = group.active();
        if (active != null) Platform.runLater(active::requestFocus);
    }

    /** Opens a second tab like this one — same shell, where it is now — right after it. */
    private void duplicateTab(Tab tab) {
        TerminalView terminal = terminalOf(tab);
        if (terminal == null) return;
        FxTerminalDisplay display = terminal.getDisplay();
        openTab(
                ClosedTabs.inDirectory(terminal.launchOptions(), display.getCwd()),
                tabs.getTabs().indexOf(tab) + 1,
                display.getUserTitle());
    }

    /** Asks for a name and sets it; an empty answer clears the name, cancelling changes nothing. */
    private void renameTab(Tab tab) {
        TerminalView terminal = terminalOf(tab);
        if (terminal == null) return;
        FxTerminalDisplay display = terminal.getDisplay();
        renamer.apply(display.getUserTitle(), display.automaticTabTitle()).ifPresent(display::setUserTitle);
    }

    /** Supplies the name. Replaced by the capture hook, which cannot type into a modal dialog. */
    private java.util.function.BiFunction<String, String, java.util.Optional<String>> renamer = this::askForTabName;

    private java.util.Optional<String> askForTabName(String current, String automatic) {
        javafx.scene.control.TextInputDialog dialog = new javafx.scene.control.TextInputDialog(current);
        dialog.initOwner(stage);
        dialog.setTitle(com.termina.AppInfo.NAME);
        dialog.setHeaderText(tr("dialog.renameTab"));
        dialog.setContentText(tr("dialog.renameTabDetail"));
        dialog.setGraphic(null);
        // The automatic title as the placeholder, so an empty field shows what clearing gives.
        dialog.getEditor().setPromptText(automatic);
        Confirm.prompt(dialog, tr("dialog.rename"));
        return dialog.showAndWait().map(String::trim);
    }

    private void withActiveTab(java.util.function.Consumer<Tab> action) {
        Tab selected = tabs.getSelectionModel().getSelectedItem();
        if (selected != null) action.accept(selected);
    }

    /** Names the active tab without the dialog — for the capture hook. */
    public void renameActiveTabForCapture(String name) {
        renamer = (current, automatic) -> java.util.Optional.ofNullable(name);
        withActiveTab(this::renameTab);
    }

    /** Duplicates the active tab — for the capture hook. */
    public void duplicateActiveTabForCapture() {
        withActiveTab(this::duplicateTab);
    }

    /** How many closed tabs could be reopened — for the capture hook. */
    public int closedTabCount() {
        return closedTabs.size();
    }

    /**
     * Asks before ending programs, and only then.
     *
     * <p>A tab always has a shell, so the question is whether the shell has children — an idle
     * prompt has none. Asking on every close regardless would be the kind of confirmation people
     * learn to dismiss without reading, which is worse than not asking.
     */
    private void confirmCloseThen(List<Tab> doomed, Runnable close) {
        List<TerminalView> panes = new ArrayList<>();
        for (Tab tab : doomed) panes.addAll(groupOf(tab).panes());
        confirmCloseTerminalsThen(panes, doomed.size(), close);
    }

    /**
     * The same question for a set of panes, which is what closing one pane of a split asks. The
     * shells' children are read on a worker — a process table is the operating system's to answer
     * (PERF-01) — and {@code close} runs on the FX thread when nothing is running or the answer is
     * to close.
     */
    private void confirmCloseTerminalsThen(List<TerminalView> doomed, int tabCount, Runnable close) {
        confirmEndingThen(doomed, tabCount, closeConfirmer, close);
    }

    /**
     * Quit's question (WIN-13, Pauta 6.0.1): asked once, of this window, for every pane of every
     * window, where closing the windows one by one would ask once each.
     */
    void confirmQuitThen(List<TerminalView> everyPane, Runnable quit) {
        confirmEndingThen(everyPane, everyPane.size(), quitConfirmer, quit);
    }

    private void confirmEndingThen(
            List<TerminalView> doomed,
            int tabCount,
            java.util.function.BiPredicate<List<String>, Integer> confirmer,
            Runnable close) {
        if (!settings.confirmClose()) {
            close.run();
            return;
        }
        List<Long> pids = new ArrayList<>();
        for (TerminalView terminal : doomed) {
            if (terminal != null && terminal.isStarted())
                pids.add(terminal.getSession().pid());
        }
        if (pids.isEmpty()) {
            close.run();
            return;
        }
        CLOSE_CHECKS.execute(() -> {
            List<String> running = new ArrayList<>();
            for (long pid : pids) running.addAll(RunningProgram.in(pid));
            Platform.runLater(() -> {
                if (running.isEmpty() || confirmer.test(running, tabCount)) close.run();
            });
        });
    }

    /** Where the close prompt reads the process table: a virtual thread each. */
    private static final java.util.concurrent.Executor CLOSE_CHECKS =
            com.termina.term.TerminalExecutors.virtual("termina-close-check");

    /**
     * Answers the close prompt. Replaced by the capture hook, which cannot click a modal dialog —
     * and a run that opened one would block the FX thread until the harness timed out, which is
     * indistinguishable from a hang.
     */
    private java.util.function.BiPredicate<List<String>, Integer> closeConfirmer = this::askBeforeClosing;

    /** Answers Quit's question; replaced with the close prompt's, by the capture hook. */
    private java.util.function.BiPredicate<List<String>, Integer> quitConfirmer =
            (running, panes) -> askBeforeQuitting(running);

    /** @param answer what the prompt should return, for the capture hook */
    public void setCloseAnswerForCapture(boolean answer) {
        closeConfirmer = (running, tabCount) -> {
            System.out.println("[capture] close prompt for " + running + " -> " + (answer ? "close" : "cancel"));
            return answer;
        };
        quitConfirmer = (running, panes) -> {
            System.out.println("[capture] quit prompt for " + running + " -> " + (answer ? "quit" : "cancel"));
            return answer;
        };
    }

    /** A large paste asks whatever the setting says (PERF-12); the setting is about line breaks. */
    private boolean confirmPaste(String text) {
        boolean large = text.length() > PasteSafety.LARGE_CHARS;
        if (!large && !settings.confirmPaste()) return true;
        return pasteConfirmer.test(text);
    }

    private java.util.function.Predicate<String> pasteConfirmer = this::askBeforePasting;

    /** @param answer what the paste prompt should return, for the capture hook */
    public void setPasteAnswerForCapture(boolean answer) {
        pasteConfirmer = text -> {
            System.out.println("[capture] paste prompt for " + WindowRules.lineCount(text) + " lines -> " + answer);
            return answer;
        };
    }

    /**
     * Asks before a paste that contains a line break, when the setting says to.
     *
     * <p>At a prompt every line of a paste runs the moment it lands, which is how a copied snippet
     * with a stray newline becomes an executed command. Paste is the default button all the same:
     * most multi-line pastes are meant, and the dialog's job is to show the text, not to stall it.
     * Replaced by the capture hook, which cannot click a modal dialog.
     */
    private boolean askBeforePasting(String text) {
        boolean large = text.length() > PasteSafety.LARGE_CHARS;
        // The text itself, so the decision is made on what will actually be sent rather than on
        // a count. Monospace and bounded: a thousand-line paste must not become a screen-high box.
        javafx.scene.control.TextArea preview = new javafx.scene.control.TextArea(PasteSafety.preview(text));
        preview.setEditable(false);
        preview.setWrapText(false);
        preview.getStyleClass().add("paste-preview");
        preview.setAccessibleText(tr("dialog.pastePreview"));
        preview.setPrefRowCount(Math.min(12, Math.max(3, WindowRules.lineCount(text))));
        // Not the danger style: it sends text, it removes nothing.
        return Confirm.ask(stage, Questions.paste(text.length(), WindowRules.lineCount(text), large), preview);
    }

    private boolean askBeforeClosing(List<String> running, int tabCount) {
        // It ends a running program: the danger style (CONF-03), and Cancel is the default, so
        // dismissing the dialog by any route — Enter included — keeps the program alive.
        return Confirm.ask(stage, Questions.closeRunning(running, tabCount));
    }

    /** The same question for the whole application: the button names the action, Quit (CONF-01). */
    private boolean askBeforeQuitting(List<String> running) {
        return Confirm.ask(stage, Questions.quitRunning(running));
    }

    private void moveTabBy(Tab tab, int delta) {
        int from = tabs.getTabs().indexOf(tab);
        int to = from + delta;
        if (from < 0 || to < 0 || to >= tabs.getTabs().size()) return;
        moveTab(from, to);
    }

    /**
     * Opens the bar's menu titled {@code title} and returns its popup's scene, or null when there is
     * no such menu or it did not open. For the capture hook: a menu is a popup, so the window's own
     * snapshot does not show it.
     */
    public javafx.scene.@Nullable Scene showBarMenuForCapture(String title) {
        for (Menu menu : menuBar.getMenus()) {
            if (!title.equals(menu.getText())) continue;
            menu.show();
            javafx.stage.Window shown = null;
            for (javafx.stage.Window open : javafx.stage.Window.getWindows()) {
                if (open instanceof javafx.stage.PopupWindow && open.isShowing()) shown = open;
            }
            return shown == null ? null : shown.getScene();
        }
        return null;
    }

    /** The clicked tab's menu, for the development capture hook. */
    public javafx.scene.@Nullable Scene showTabMenuForCapture(int index, double screenX, double screenY) {
        if (index < 0 || index >= tabs.getTabs().size()) return null;
        ContextMenu menu = tabs.getTabs().get(index).getContextMenu();
        if (menu == null) return null;
        menu.show(stage, screenX, screenY);
        return menu.getScene();
    }

    /**
     * Whether tab {@code index}'s menu is up, and who has the keyboard — for the capture hook. With
     * {@code escape}, presses Escape at the menu first, as a hand dismissing it would.
     */
    public String tabMenuStateForCapture(int index, boolean escape) {
        if (index < 0 || index >= tabs.getTabs().size()) return "tabMenu=none";
        ContextMenu menu = tabs.getTabs().get(index).getContextMenu();
        if (menu == null) return "tabMenu=none";
        // At the window's focus owner, where a keyboard's Escape arrives: the popup hears it through
        // the redirect it installs on the window it hangs off.
        Scene scene = stage.getScene();
        javafx.scene.Node owner = scene == null ? null : scene.getFocusOwner();
        if (escape && owner != null) {
            javafx.event.Event.fireEvent(
                    owner, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
        }
        return "tabMenu showing=" + menu.isShowing() + " " + focusReport();
    }

    /**
     * Fires chords at whatever has the keyboard, by {@link KeyChord} token — for the capture hook.
     * Through the whole scene, filters and handlers both, as a keyboard's would arrive: this is how
     * a chord typed into the find bar is checked for leaking past it to the terminal behind.
     */
    public String fireChordsAtFocusForCapture(String tokens) {
        Scene scene = stage.getScene();
        StringBuilder out = new StringBuilder();
        for (String token : tokens.split(",")) {
            KeyCombination combination = KeyChord.toCombination(token.trim());
            javafx.scene.Node target = scene == null ? null : scene.getFocusOwner();
            if (!(combination instanceof KeyCodeCombination chord) || target == null) {
                out.append(token.trim()).append("->? ");
                continue;
            }
            boolean shift = chord.getShift() == KeyCombination.ModifierValue.DOWN;
            boolean control = chord.getControl() == KeyCombination.ModifierValue.DOWN;
            boolean alt = chord.getAlt() == KeyCombination.ModifierValue.DOWN;
            boolean meta = chord.getMeta() == KeyCombination.ModifierValue.DOWN;
            KeyEvent press = new KeyEvent(KeyEvent.KEY_PRESSED, "", "", chord.getCode(), shift, control, alt, meta);
            javafx.event.Event.fireEvent(target, press);
            javafx.event.Event.fireEvent(
                    target, new KeyEvent(KeyEvent.KEY_RELEASED, "", "", chord.getCode(), shift, control, alt, meta));
            out.append(token.trim())
                    .append("->")
                    .append(target.getClass().getSimpleName())
                    .append(' ');
        }
        return out.toString().trim();
    }

    /** Selects a tab by index. For the development capture hook. */
    public void selectTab(int index) {
        if (index >= 0 && index < tabs.getTabs().size())
            tabs.getSelectionModel().select(index);
    }

    /**
     * Close Tab's chord. In a split tab it closes the active pane, as iTerm2's and Windows
     * Terminal's do — the pane is what the user is in, and the menu item says so (see the File
     * menu's showing handler). The tab's own close button and menu still close every pane.
     */
    public void closeCurrentTab() {
        Tab selected = tabs.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        if (groupOf(selected).isSplit()) closeActivePane();
        else closeTab(selected);
    }

    /** Shifts the selected tab one place, stopping at the ends rather than wrapping. */
    private void moveSelectedTab(int delta) {
        int from = tabs.getSelectionModel().getSelectedIndex();
        int to = from + delta;
        // Deliberately not wrapping: dragging cannot wrap either, and a tab that jumps from one end
        // to the other reads as a mistake.
        if (from < 0 || to < 0 || to >= tabs.getTabs().size()) return;
        moveTab(from, to);
    }

    private void selectRelativeTab(int delta) {
        int count = tabs.getTabs().size();
        if (count < 2) return;
        int index = tabs.getSelectionModel().getSelectedIndex();
        // Wraps, as every tabbed terminal does.
        tabs.getSelectionModel().select(Math.floorMod(index + delta, count));
    }

    /**
     * A menu item as the report names it.
     *
     * <p>A {@link javafx.scene.control.CustomMenuItem} is a row of controls with no text of its
     * own, and printing its null was a report that said less the more the menu did.
     */
    private static String labelOf(MenuItem item) {
        if (item instanceof SeparatorMenuItem) return "-";
        if (MenuRows.isRow(item)) return MenuRows.titleOf(item);
        if (item.getText() != null) return item.getText();
        if (item instanceof javafx.scene.control.CustomMenuItem custom && custom.getContent() != null) {
            return "<" + String.join(" ", custom.getContent().getStyleClass()) + ">";
        }
        return "<custom>";
    }

    /**
     * A tab's active pane: what its title, Copy, Find and a new tab's directory all go by. Null only
     * for a tab on its way out whose last pane has already left (see {@link PaneGroup#active}).
     */
    private static @Nullable TerminalView terminalOf(Tab tab) {
        return groupOf(tab).active();
    }

    private static PaneGroup groupOf(Tab tab) {
        return (PaneGroup) tab.getUserData();
    }

    /** The terminal of the selected tab, or null when there is none. */
    public @Nullable TerminalView selectedTerminal() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        return tab == null ? null : terminalOf(tab);
    }

    /** Every pane of every tab — what a settings change reaches, and what the window owns. */
    public List<TerminalView> terminals() {
        List<TerminalView> views = new ArrayList<>();
        for (Tab tab : tabs.getTabs()) views.addAll(groupOf(tab).panes());
        return views;
    }

    public @Nullable TerminalView activeTerminal() {
        Tab selected = tabs.getSelectionModel().getSelectedItem();
        return selected == null ? null : terminalOf(selected);
    }

    public Stage stage() {
        return stage;
    }

    /**
     * Who owns keyboard focus, and whether that is the terminal.
     *
     * <p>Worth reporting because nothing else in the capture harness can see it: input is driven
     * either straight into the PTY or as events fired at the view, both of which bypass focus
     * routing entirely. A window where every keystroke goes somewhere else looks identical to a
     * working one in a screenshot and in every other line of this report.
     */
    public String focusReport() {
        javafx.scene.Scene scene = stage.getScene();
        javafx.scene.Node owner = scene == null ? null : scene.getFocusOwner();
        TerminalView active = activeTerminal();
        return "focusOwner=" + (owner == null ? "none" : owner.getClass().getSimpleName())
                + " isTerminal=" + (owner != null && owner == active)
                + " terminalFocused=" + (active != null && active.isFocused())
                + " stageFocused=" + stage.isFocused();
    }

    /** The menu bar as text, so a capture run can assert on what is in it. */
    public String menuReport() {
        StringBuilder out = new StringBuilder();
        for (Menu m : menuBar.getMenus()) {
            out.append(m.getText()).append('[');
            for (MenuItem item : m.getItems()) {
                out.append(labelOf(item)).append('|');
            }
            out.append("] ");
        }
        return out.toString().trim();
    }

    /**
     * How much of each tab header the drag source actually covers.
     *
     * <p>Reports the header's width and whether the gesture is armed on it. The two failure modes —
     * no gesture at all, and a gesture on something far smaller than the tab — look identical from
     * the outside, and the second is what this feature shipped as.
     */
    public String tabDragReport() {
        StringBuilder out = new StringBuilder("tabDrag ");
        for (javafx.scene.Node header : tabs.lookupAll(".tab")) {
            out.append(String.format(
                    "[header=%.0f armed=%s] ",
                    header.getBoundsInLocal().getWidth(), header.getOnDragDetected() != null));
        }
        return out.toString().trim();
    }

    /** The space the platform reserves for its window buttons, which the header bar pads for. */
    private String insetReport() {
        javafx.geometry.Dimension2D left = HeaderBar.getLeftSystemInset(stage);
        javafx.geometry.Dimension2D right = HeaderBar.getRightSystemInset(stage);
        return Math.round(left.getWidth()) + "x" + Math.round(left.getHeight())
                + "/" + Math.round(right.getWidth()) + "x" + Math.round(right.getHeight())
                + " minH=" + Math.round(HeaderBar.getSystemMinHeight(stage));
    }

    public String layoutReport() {
        javafx.scene.Node header = tabs.lookup(".tab-header-area");
        javafx.geometry.Rectangle2D screenBounds =
                javafx.stage.Screen.getPrimary().getBounds();
        return "fullScreen=" + stage.isFullScreen()
                + " style=" + stage.getStyle()
                + " headerBar h=" + (headerBar == null ? "absent" : headerBar.getHeight())
                + " systemInsets=" + (headerBar == null ? "-" : insetReport())
                + " stage=" + Math.round(stage.getX()) + "," + Math.round(stage.getY())
                + " " + Math.round(stage.getWidth()) + "x" + Math.round(stage.getHeight())
                + " screen=" + Math.round(screenBounds.getWidth()) + "x" + Math.round(screenBounds.getHeight())
                + " scene=" + Math.round(stage.getScene().getWidth()) + "x"
                + Math.round(stage.getScene().getHeight())
                + " screens=" + javafx.stage.Screen.getScreens().size()
                + " menuBar h=" + (menuBar == null ? "?" : menuBar.getHeight())
                + " boundsH="
                + (menuBar == null ? "?" : menuBar.getBoundsInParent().getHeight())
                + " managed=" + (menuBar != null && menuBar.isManaged())
                + " visible=" + (menuBar != null && menuBar.isVisible())
                + " | tabHeader h="
                + (header == null ? "absent" : header.getBoundsInParent().getHeight())
                + " | tabs styleClass=" + tabs.getStyleClass()
                + " | tabPane y=" + tabs.getBoundsInParent().getMinY()
                + " | tabWidths=" + tabHeaderWidths()
                + " | glyphs " + glyphBoxes()
                + " | scrollBar "
                + (selectedTerminal() == null ? "none" : selectedTerminal().scrollBarReport());
    }

    /**
     * Where the tab-strip glyphs actually sit, in scene coordinates.
     *
     * <p>Reported rather than eyeballed: two icons being a couple of pixels out of line is exactly
     * the kind of thing that looks like nothing in a screenshot and wrong on a real screen.
     */
    private String glyphBoxes() {
        StringBuilder out = new StringBuilder();
        javafx.scene.Node close = tabs.lookup(".tab-close-button");
        javafx.scene.Node plus = newTabButton.lookup(".tab-strip-glyph");
        out.append("close=").append(box(close)).append(" plus=").append(box(plus));
        Tooltip tip = newTabButton.getTooltip();
        out.append(" plusTip=\"").append(tip == null ? "" : tip.getText()).append('"');
        out.append(" opacity=").append(stage.getOpacity());
        return out.toString();
    }

    private static String box(javafx.scene.Node n) {
        if (n == null) return "absent";
        javafx.geometry.Bounds b = n.localToScene(n.getBoundsInLocal());
        return "%dx%d@cy%.1f".formatted(Math.round(b.getWidth()), Math.round(b.getHeight()), b.getCenterY());
    }

    /** Actual rendered width of each tab header, to check the sizing rather than assume it. */
    private String tabHeaderWidths() {
        var headers = tabs.lookupAll(".tab");
        StringBuilder out = new StringBuilder("[");
        for (javafx.scene.Node n : headers) {
            out.append(Math.round(n.getBoundsInParent().getWidth())).append(' ');
        }
        out.append("] stripW=").append(Math.round(tabs.getWidth()));
        // Whether the selected tab is whole inside the part of the strip the headers may use, and
        // what JavaFX's overflow control occupies — the two things a narrow window got wrong.
        javafx.scene.Node area = tabs.lookup(".tab-header-area");
        Tab selected = tabs.getSelectionModel().getSelectedItem();
        javafx.scene.Node header = selected == null ? null : headerOf(selected);
        if (area instanceof javafx.scene.layout.Region region && header != null) {
            javafx.geometry.Bounds strip = region.localToScene(region.getLayoutBounds());
            javafx.geometry.Bounds tab = header.localToScene(header.getLayoutBounds());
            boolean whole =
                    tab.getMinX() >= strip.getMinX() - 0.5 && tab.getMaxX() <= strip.getMaxX() - NEW_TAB_RESERVED + 0.5;
            out.append(" selectedWhole=").append(whole);
        }
        javafx.scene.Node control = tabs.lookup(".control-buttons-tab");
        out.append(" overflowControl=")
                .append(
                        control == null
                                ? "absent"
                                : Math.round(control.getLayoutBounds().getWidth()) + "px");
        return out.toString();
    }

    private MenuBar menuBar;

    /**
     * Puts the keyboard in the menu bar and opens its first menu, as F10 does in an app whose F10
     * is its own: the arrows then walk the bar, and Escape gives the keyboard back.
     */
    private void focusMenuBar() {
        if (WindowRules.focusMenuBarUnavailableKey(SYSTEM_MENU_BAR, settings.showMenuBar()) != null) return;
        if (menuBar.getMenus().isEmpty()) return;
        menuBar.requestFocus();
        menuBar.getMenus().getFirst().show();
    }

    /** What the open palette shows as command {@code id}'s chord, and as its own opener: for tests. */
    String paletteChordForTest(String id) {
        return palette == null ? "" : palette.chordForTest(id);
    }

    /** The palette's help key, as a token: for tests. */
    @Nullable
    String paletteHelpKeyForTest() {
        return palette == null ? null : palette.helpKeyForTest();
    }

    /** The open palette's key legend: for tests. */
    String paletteLegendForTest() {
        return palette == null ? "" : palette.legendForTest();
    }

    /** Whether the window's key filter would run a command for {@code e}: for tests. */
    boolean keyFilterTakesForTest(KeyEvent e) {
        for (MenuAction binding : bindings) {
            if (binding.matches(e)) return true;
        }
        return false;
    }

    String paletteOpenerForTest() {
        return palette == null ? "" : palette.openerForTest();
    }

    /** A tab's menu as it would open now: built if this is its first asking, and set up for the showing. */
    List<MenuItem> tabMenuItemsForTest(Tab tab) {
        ContextMenu menu = tab.getContextMenu();
        if (menu == null) return List.of();
        javafx.event.Event.fireEvent(menu, new javafx.stage.WindowEvent(menu, javafx.stage.WindowEvent.WINDOW_SHOWING));
        return List.copyOf(menu.getItems());
    }

    /** Whether a tab's menu has been built: not before it was first asked for (MENU-11). */
    static boolean tabMenuBuilt(Tab tab) {
        ContextMenu menu = tab.getContextMenu();
        return menu != null && menu.getItems().size() > 1;
    }

    /** The tab strip's profile drop-down, as it would open now. */
    List<MenuItem> profileMenuItemsForTest() {
        showProfileMenu();
        List<MenuItem> items = List.copyOf(profileMenu.getItems());
        profileMenu.hide();
        return items;
    }

    /** The window's tabs, for the test that fires each one's menu. */
    List<Tab> tabsForTest() {
        return tabs.getTabs();
    }

    /** The tab in front, or null with none open: for tests. */
    @Nullable
    Tab selectedTabForTest() {
        return tabs.getSelectionModel().getSelectedItem();
    }

    /** The menu bar as built, for the test that fires its items. */
    MenuBar menuBarForTest() {
        return menuBar;
    }

    /** The window's own title bar, holding the menu bar; null when the platform draws one. */
    private final @Nullable HeaderBar headerBar;

    private final Button newTabButton = new Button();

    /** Opens the profile menu — the other shells this machine has. */
    private final Button profileButton = new Button();

    /**
     * The two strip buttons as one node.
     *
     * <p>Boxed rather than positioned individually because they are shown, hidden and height-bound
     * together, and because the width the tab arithmetic has to keep clear is the width of both.
     */
    private final javafx.scene.layout.HBox tabStripButtons = new javafx.scene.layout.HBox(newTabButton, profileButton);

    /** Size a window opens at before one has ever been recorded. */
    private static final double DEFAULT_WIDTH = 900;

    private static final double DEFAULT_HEIGHT = 560;

    /** The window's size ignoring maximization, tracked live and written out on close. */
    private double restoredWidth;

    private double restoredHeight;

    /** The window's position ignoring maximization; NaN until the stage has reported one. */
    private double restoredX = Double.NaN;

    private double restoredY = Double.NaN;

    /**
     * Width kept clear at the right end of the strip for the two buttons that float over it.
     *
     * <p>Raised from 40 when the profile chevron joined the {@code +}. It is a reservation rather
     * than a measurement: the tabs are sized before the buttons are laid out, so reading their
     * width here would be reading it a frame late, on the frame that matters.
     */
    private static final double NEW_TAB_RESERVED = 62;

    /**
     * Measured, not guessed: JavaFX renders a tab at the width set here plus about 17px of its own
     * padding. At 38 the strip left a visible gap at seven tabs — the arithmetic tiled correctly
     * against the wrong constant.
     */
    private static final double TAB_CHROME = 17;

    /**
     * Gives the new-tab button the height of the tab strip, so its glyph centres on the same line as
     * every tab's close button.
     *
     * <p>The button floats in a StackPane over the strip and anchors to the top, which left it eight
     * pixels high of the close buttons. Bound to the header rather than set to a number because the
     * strip's height follows the font size and the theme.
     */
    private void syncNewTabButtonHeight() {
        if (newTabButton.prefHeightProperty().isBound()) return;
        if (tabs.lookup(".tab-header-area") instanceof javafx.scene.layout.Region header) {
            newTabButton.prefHeightProperty().bind(header.heightProperty());
            profileButton.prefHeightProperty().bind(header.heightProperty());
        }
    }

    private void applyTabWidths() {
        syncNewTabButtonHeight();
        double width = TabLayout.tabWidth(tabs.getWidth(), tabs.getTabs().size(), NEW_TAB_RESERVED, TAB_CHROME);
        // Both bounds, or JavaFX sizes each tab to its label and they no longer tile.
        tabs.setTabMinWidth(width);
        tabs.setTabMaxWidth(width);
    }

    /**
     * Remembers the window's size so the next launch opens at it.
     *
     * <p>Only the un-maximized size is recorded. A maximized window reports the screen's size, and
     * storing that would mean un-maximizing next time restores to full screen — the restore button
     * would appear to do nothing. Whether it *was* maximized is stored separately.
     *
     * <p>Saved when the window closes rather than as it is dragged: a write per resize event would
     * be hundreds of writes for one drag.
     */
    private void trackGeometry() {
        // The SCENE's size, not the stage's. The stage's height includes the title bar while the
        // scene's does not, and the size is restored by constructing a Scene — so saving the outer
        // height and restoring it as the inner one grows the window by a title bar on every single
        // launch. Measured: set to 700, saved as 728.
        Scene scene = stage.getScene();
        scene.widthProperty().addListener((o, was, now) -> {
            if (WindowRules.isRestoredGeometry(stage.isMaximized(), stage.isFullScreen()))
                restoredWidth = now.doubleValue();
        });
        scene.heightProperty().addListener((o, was, now) -> {
            if (WindowRules.isRestoredGeometry(stage.isMaximized(), stage.isFullScreen()))
                restoredHeight = now.doubleValue();
        });
        // The position as well, on the same terms: a maximized window reports the screen's corner.
        stage.xProperty().addListener((o, was, now) -> {
            if (WindowRules.isRestoredGeometry(stage.isMaximized(), stage.isFullScreen()))
                restoredX = now.doubleValue();
        });
        stage.yProperty().addListener((o, was, now) -> {
            if (WindowRules.isRestoredGeometry(stage.isMaximized(), stage.isFullScreen()))
                restoredY = now.doubleValue();
        });
        // Hiding, not hidden: WindowManager's own onHidden handler ends the app when the last
        // window goes, and the write has to have happened by then.
        stage.setOnHiding(e ->
                settings.setWindowGeometry(restoredX, restoredY, restoredWidth, restoredHeight, stage.isMaximized()));
    }

    public void show() {
        stage.show();
    }

    /**
     * Closes the window at the user's request, asking first if anything is running.
     *
     * <p>Not {@link #closeForShutdown()}: that runs from {@code App.stop()}, after the decision to
     * quit has already been taken and while the toolkit is stopping. A modal dialog there is asking
     * a question nobody can act on, in a place where {@code showAndWait} may never return.
     */
    public void close() {
        confirmCloseThen(new ArrayList<>(tabs.getTabs()), stage::close);
    }

    /** Teardown. Ends everything without asking, because the answer is no longer available. */
    public void closeForShutdown() {
        shuttingDown = true;
        stage.close();
    }

    // ---------------------------------------------------------------- actions

    /**
     * Actions on the active terminal are looked up at invocation, never captured — the menu is
     * built once and the active tab changes underneath it.
     */
    private void withActiveTerminal(java.util.function.Consumer<TerminalView> action) {
        TerminalView terminal = activeTerminal();
        if (terminal != null) action.accept(terminal);
    }

    /**
     * The row that replaces the native title bar: menus at the left, the title in the middle, and
     * the window buttons wherever the platform puts them — the bar pads for them itself.
     *
     * <p>The bar's own background is the drag handle and its content is not, which is what makes
     * the menus clickable. The title is the exception: a title bar you cannot drag by its title is
     * a trap, so that one label is marked draggable.
     */
    private HeaderBar buildHeaderBar() {
        HeaderBar bar = new HeaderBar();
        // The control ships with no style class of its own; without this the CSS below matches
        // nothing and the menu bar's own background paints as a lighter block inside the row.
        bar.getStyleClass().add("header-bar");
        bar.setLeft(menuBar);
        Label title = new Label();
        title.getStyleClass().add("header-title");
        title.textProperty().bind(stage.titleProperty());
        HeaderBar.setDragType(title, HeaderDragType.DRAGGABLE);
        bar.setCenter(title);
        return bar;
    }

    private MenuBar buildMenuBar() {
        MenuBar bar = new MenuBar();
        // On macOS the menu belongs to the screen, not the window; the focused window's bar wins.
        bar.setUseSystemMenuBar(SYSTEM_MENU_BAR);
        // ...but the node stays in the scene graph and keeps its own padding, which shows up as a
        // band of empty chrome above the terminal. Collapsed in CSS rather than hidden, so the
        // system-menu registration that depends on it being live is untouched.

        // The commands, by id; then the bar, assembled from MenuBarModel's ids (MENU-01). Nothing
        // below decides what a row does, is called or whether it can run: that is the registry's.
        Map<String, MenuAction> defined = menuCommands();
        menuBarToggle = defined.get("view.toggleMenuBar");
        List<Menu> full = new ArrayList<>();
        for (MenuBarModel.Menu spec : MenuBarModel.menus(false)) {
            String title = tr(spec.titleKey());
            Menu menu = new Menu(title);
            for (String row : spec.rows()) {
                switch (row) {
                    case MenuBarModel.SEPARATOR -> menu.getItems().add(new SeparatorMenuItem());
                    case MenuBarModel.PROFILE_SUBMENU -> {
                        List<MenuAction> rows = new ArrayList<>();
                        for (String id : MenuBarModel.submenuRows(row)) {
                            MenuAction action = defined(defined, id);
                            rows.add(action);
                            enlist(action, title);
                        }
                        menu.getItems().add(profileSubmenu(tr(MenuBarModel.submenuTitleKey(row)), rows));
                    }
                    default -> {
                        MenuAction action = defined(defined, row);
                        menu.getItems().add(menuItem(action));
                        enlist(action, title);
                    }
                }
            }
            for (String id : spec.unlisted()) enlist(defined(defined, id), title);
            full.add(menu);
        }
        fullMenus = List.copyOf(full);
        // Simple mode's bar (MENU-04): rows for commands the full bar has already entered, so
        // nothing is registered here. Built once; the mode swaps which set the bar holds.
        List<Menu> simple = new ArrayList<>();
        for (MenuBarModel.Menu spec : MenuBarModel.menus(true)) {
            Menu menu = new Menu(tr(spec.titleKey()));
            for (String row : spec.rows()) {
                menu.getItems()
                        .add(
                                row.equals(MenuBarModel.SEPARATOR)
                                        ? new SeparatorMenuItem()
                                        : menuItem(defined(defined, row)));
            }
            simple.add(menu);
        }
        simpleMenus = List.copyOf(simple);
        menusAreSimple = settings.simpleMode();
        bar.getMenus().setAll(menusAreSimple ? simpleMenus : fullMenus);
        // Loud, like a chord bound twice: a command the model leaves out has no group, no palette
        // row and no way to be reached but its chord.
        List<String> stray = new ArrayList<>(defined.keySet());
        stray.removeIf(id -> table.stream().anyMatch(a -> id.equals(a.id())));
        if (!stray.isEmpty()) throw new IllegalStateException("commands in no menu of MenuBarModel: " + stray);

        // The Help menu is where an available update shows up, the status bar being off by
        // default; with it on, the notice is in its echo area as well.
        Runnable onUpdate = this::refreshUpdateItem;
        windows.addUpdateListener(onUpdate);
        onDispose.add(() -> windows.removeUpdateListener(onUpdate));
        onDispose.add(statusBar::detach);
        refreshUpdateItem();

        // Last, once every command is in the table: a stored chord is placed against all of them.
        applyKeybindings();

        // Every menu, as it opens, names and greys its items as the registry says (MENU-01): the
        // bar holds no rule of its own about what can run. A handler, not setOnShowing, which the
        // View menu's zoom row and the File menu's profile submenu use.
        List<Menu> both = new ArrayList<>(fullMenus);
        both.addAll(simpleMenus);
        for (Menu menu : both) {
            menu.addEventHandler(Menu.ON_SHOWING, e -> refreshItems(menu));
            menu.addEventHandler(Menu.ON_SHOWN, e -> MenuReasons.attach(menu.getItems()));
        }
        return bar;
    }

    private static MenuAction defined(Map<String, MenuAction> defined, String id) {
        MenuAction action = defined.get(id);
        if (action == null) throw new IllegalStateException("MenuBarModel names " + id + ", which is not a command");
        return action;
    }

    /**
     * Enters a command in the table under the menu it belongs to, and in the palette's list — the
     * numbered chords excepted, which the palette lists by what they reach.
     */
    private void enlist(MenuAction action, String menuTitle) {
        bindingGroups.putIfAbsent(action.id(), menuTitle);
        register(action);
        // Findable by the menu's name too: "file new" reaches New Tab.
        if (!MenuBarModel.isNumbered(action.requireId())) commands.add(action.withKeywords(menuTitle));
    }

    /**
     * File's New Tab With Profile: a submenu that groups the nine numbered profile commands
     * (MENU-01, Pauta 6.0.1). Each row is its command's, run through the registry like any other
     * row of the bar; as the submenu opens it takes the name of the profile it opens from the
     * registry, wears that profile's mark, and is shown only while there is such a profile. A
     * tenth profile onwards has no command and so no row here: the tab strip's drop-down lists
     * every profile, and the palette finds each by name.
     */
    private Menu profileSubmenu(String title, List<MenuAction> numbered) {
        Menu newTabAs = MenuRows.submenu(title, MenuIcons.newTab(), SYSTEM_MENU_BAR);
        for (MenuAction action : numbered) newTabAs.getItems().add(menuItem(action));
        newTabAs.addEventHandler(Menu.ON_SHOWING, e -> refreshProfileRows(newTabAs));
        newTabAs.addEventHandler(Menu.ON_SHOWN, e -> MenuReasons.attach(newTabAs.getItems()));
        return newTabAs;
    }

    /** The submenu's rows as the profiles are now: named, marked, and hidden past the last one. */
    private void refreshProfileRows(Menu newTabAs) {
        List<com.termina.shell.Profile> all = windows.profiles().all();
        String defaultId = windows.profiles().defaultProfileId();
        for (int index = 0; index < newTabAs.getItems().size(); index++) {
            MenuItem row = newTabAs.getItems().get(index);
            boolean exists = index < all.size();
            row.setVisible(exists);
            row.getProperties().remove(DEFAULT_PROFILE_ITEM);
            if (!exists) continue;
            com.termina.shell.Profile profile = all.get(index);
            boolean isDefault = profile.id().equals(defaultId) || (defaultId.isBlank() && index == 0);
            MenuRows.setIcon(row, profileGraphic(profile, isDefault));
            if (isDefault) row.getProperties().put(DEFAULT_PROFILE_ITEM, Boolean.TRUE);
        }
        // The names, from the registry, and the chords' column after them.
        refreshItems(newTabAs);
    }

    /**
     * Every command the window has, by id: what each runs and its default chord. Where it is shown
     * is {@link MenuBarModel}'s; what it is called and whether it can run now, the registry's.
     */
    private Map<String, MenuAction> menuCommands() {
        List<MenuAction> all = new ArrayList<>(List.of(
                // File.
                item("command.file.newTab", this::openTab),
                item("command.file.newWindow", () -> windows.openWindow(this)),
                item("command.file.closeTab", this::closeCurrentTab),
                closeOthersAction,
                closeLeftAction,
                closeRightAction,
                item("command.file.closeWindow", this::close),
                // Every window, asking once (WIN-13, WIN-14, Pauta 6.0.1). No chord of its own:
                // on macOS Cmd+Q is the system's and arrives as close requests, and elsewhere
                // every chord left is one a shell might want.
                item("command.app.quit", () -> windows.quit(this)),
                reopenAction,
                // Ctrl+, off macOS, Windows Terminal's: no shell binding can receive it, since Ctrl+,
                // has no control byte in the legacy encoding and arrives as a plain comma.
                item("command.settings.show", () -> windows.showSettings(stage)),
                // No chord by default: an occasional command, and every free chord is one the shell
                // might want. The Keyboard page can give it one.
                item("command.sync.now", () -> windows.syncSettingsNow(this::report)),
                item("command.settings.configureProfiles", () -> windows.showProfileSettings(stage)),
                // Palette and Settings ▸ Advanced only (SET-12, Pauta 2.0.2): occasional, and a File
                // menu row each would crowd the commands people use daily.
                item("command.settings.exportConfiguration", () -> windows.exportConfiguration(this::report)),
                item("command.settings.importConfiguration", () -> windows.importConfiguration(stage, this::report)),
                // Edit.
                item("command.edit.copy", () -> withActiveTerminal(TerminalView::copySelection)),
                item("command.edit.paste", () -> withActiveTerminal(TerminalView::paste)),
                item("command.edit.selectAll", () -> withActiveTerminal(TerminalView::selectAll)),
                item("command.edit.clearScrollback", () -> withActiveTerminal(TerminalView::clearScrollback)),
                item("command.find.show", () -> withActiveTerminal(TerminalView::showSearchOrStep)),
                // GNOME Terminal's pair off macOS, Ctrl+Shift+G and H; the system's Cmd+G and
                // Cmd+Shift+G on it, where Cmd+H would hide the application.
                item("command.find.next", () -> withActiveTerminal(terminal -> terminal.findNext(true))),
                item("command.find.previous", () -> withActiveTerminal(terminal -> terminal.findNext(false))),
                // No chord by default, and no menu row: the find bar's switch is the row. It is here
                // so the keyboard can reach a switch that is out of the Tab order (FIND-16).
                item("command.find.regex", () -> withActiveTerminal(TerminalView::toggleSearchRegex)),
                previousPromptAction,
                nextPromptAction,
                selectOutputAction,
                // The right-click menu's link rows, for the link under the pointer (KBD-01).
                item("command.link.open", () -> withLinkUnderPointer(TerminalView::openLinkUnderPointer)),
                item("command.link.copyAddress", () -> withLinkUnderPointer(TerminalView::copyLinkUnderPointer)),
                // View. EQUALS, not PLUS: on every common layout + is Shift+=, so the key JavaFX
                // reports for Ctrl and that key is EQUALS, and a menu saying "Ctrl++" named a chord
                // no keyboard produces. PLUS and the numeric keypad's ADD stay accepted in onKeyPressed.
                item("command.view.zoomIn", () -> zoom(1)),
                item("command.view.zoomOut", () -> zoom(-1)),
                item("command.view.actualSize", this::resetZoom),
                item("command.view.fullScreen", this::toggleFullScreen),
                // The keyboard's way into the in-window bar (MENU-17, Pauta 6.0.1): a plain F10 and a
                // lone Alt belong to the program in the terminal.
                item("command.view.focusMenuBar", this::focusMenuBar),
                // The UI zoom (WIN-12, Pauta 6.0.1): the chrome, not the terminal's text, which
                // keeps Ctrl+=, Ctrl+- and Ctrl+0. No chord of their own by default.
                item("command.view.uiZoomIn", () -> UiZoom.change(settings, UiZoom.in(settings.uiZoom()))),
                item("command.view.uiZoomOut", () -> UiZoom.change(settings, UiZoom.out(settings.uiZoom()))),
                item("command.view.uiZoomReset", () -> UiZoom.change(settings, Settings.DEFAULT_UI_ZOOM)),
                // "Hide", not a checkbox: the in-window bar's menu can only be opened while the bar
                // is showing. The way back is the right-click menu, which carries a checkbox.
                // Defined everywhere and in a menu only where there is a bar to hide: under a system
                // menu bar it is in none, and Shift+Cmd+M stays free rather than bound to a no-op.
                // Registered on every OS and unavailable, with its reason, under a system menu
                // bar (OS-01, Pauta 6.0.1); a chord runs a command whatever the registry says of
                // it, so the action checks too.
                item("command.view.toggleMenuBar", () -> {
                    if (WindowRules.offersMenuBarToggle(SYSTEM_MENU_BAR)) {
                        settings.setShowMenuBar(!settings.showMenuBar());
                    }
                }),
                tabBarAction,
                statusBarAction,
                simpleModeAction,
                zenAction,
                expertAction,
                // Listed in the palette like any other command (PAL-02, Pauta 2.0.2).
                paletteAction,
                // Window.
                item("command.tab.next", () -> selectRelativeTab(1)),
                item("command.tab.previous", () -> selectRelativeTab(-1)),
                // Dragging is the usual way, but a tab strip that can only be reordered by mouse is
                // unreachable from the keyboard entirely.
                item("command.tab.moveLeft", () -> moveSelectedTab(-1)),
                item("command.tab.moveRight", () -> moveSelectedTab(1)),
                // No chords: neither has one anywhere else, and a tab's own menu is where the hand
                // goes. They are here for the palette, and so the keyboard can reach them at all.
                item("command.tab.rename", () -> withActiveTab(this::renameTab)),
                item("command.tab.duplicate", () -> withActiveTab(this::duplicateTab)),
                pinAction,
                // iTerm2's Cmd+D and Cmd+Shift+D on macOS; Terminator's Ctrl+Shift+E and O
                // elsewhere, where Ctrl+Shift+D would be the pair's odd one out.
                item("command.pane.splitRight", () -> splitActivePane(javafx.geometry.Orientation.HORIZONTAL)),
                item("command.pane.splitDown", () -> splitActivePane(javafx.geometry.Orientation.VERTICAL)),
                // iTerm2's Cmd+Shift+Enter, and the same with Ctrl elsewhere — Ctrl+Shift+Z, tmux's
                // idea, is too close to an editor's redo to take from a program.
                item("command.pane.maximize", this::toggleMaximizePane),
                item("command.pane.moveToNewTab", () -> {
                    Tab tab = tabs.getSelectionModel().getSelectedItem();
                    TerminalView pane = tab == null ? null : groupOf(tab).active();
                    if (pane != null) movePaneToNewTab(pane);
                }),
                // MENU-09 (Pauta 2.0.2): the current tab's own menu, from the keyboard. Palette and
                // Keyboard page only; every item on it is also a command of its own.
                item("command.tab.menu", this::showTabMenu),
                // Help. Documentation first (DOCS-06).
                item("command.help.documentation", () -> windows.openLink(com.termina.AppInfo.DOCUMENTATION)),
                item("command.help.whatsNew", () -> windows.openLink(com.termina.AppInfo.releaseNotesUrl())),
                // Cmd+/ on macOS (Cmd+Shift+/ is the system's own Help search); Ctrl+Shift+/
                // elsewhere, which is the "?" key under the usual modifier: keymap.json.
                item("command.help.keyboardShortcuts", this::showShortcuts),
                // The update check, or the release page once there is an update: one command whose
                // label says which (currentLabel).
                item("command.help.checkForUpdates", this::checkOrOpenUpdate),
                item("command.view.messageLog", this::showMessageLog),
                item("command.help.debugLog", () -> windows.showDebugLog(stage)),
                // What the two log windows' buttons and right-click rows do, as commands (KBD-01,
                // Pauta 6.0.1): no rows of their own, the windows being where they are used.
                item("command.debugLog.find", () -> windows.debugLog(stage).find()),
                item("command.debugLog.refresh", () -> windows.debugLog(stage).show()),
                item("command.debugLog.copy", () -> windows.debugLog(stage).copy()),
                item("command.debugLog.export", () -> windows.debugLog(stage).export()),
                item("command.debugLog.clear", () -> windows.debugLog(stage).clear()),
                item("command.messageLog.copy", () -> messageLog().copy()),
                item("command.messageLog.clear", () -> messageLog().clear()),
                // The pickers (QOPEN-01, Pauta 6.0.1): one card, a list to type into, for a choice
                // from a list. Palette and chord only; the Settings rows are where the menus lead.
                item("command.view.selectTheme", this::selectTheme),
                item("command.view.selectFont", this::selectFont),
                item("command.view.selectCursorShape", this::selectCursorShape),
                item("command.file.newTabFromProfile", this::newTabFromProfile),
                // Report a Problem's and About's buttons and links, as commands.
                item("command.report.copy", () -> windows.reportProblemAction(stage, false)),
                item("command.report.open", () -> windows.reportProblemAction(stage, true)),
                item("command.help.copyDetails", AboutWindow::copyDetails),
                item("command.help.website", () -> windows.openLink(com.termina.AppInfo.HOMEPAGE)),
                item("command.help.sourceCode", () -> windows.openLink(com.termina.AppInfo.RELEASES_PAGE)),
                // The edition's own page, never latest/ (PWIN-04 names the id).
                item("command.help.pautaRules", () -> windows.openLink(com.termina.AppInfo.pautaUrl())),
                // The Pauta window, the docs page it links and its Copy as text (PWIN-01, PWIN-06,
                // PWIN-07, Pauta 6.0.1).
                item("command.help.pauta", () -> windows.showPauta(stage)),
                item("command.help.pautaDocs", () -> windows.openLink(PautaWindow.DOCS_PAGE)),
                item("command.help.copyPauta", PautaWindow::copyMarkdown),
                item("command.help.reportProblem", () -> windows.showReportProblem(stage)),
                // The Doctor and its Copy as text (DIAG-07, Pauta 6.0.1).
                item("command.help.doctor", () -> windows.showDoctor(stage)),
                item("command.help.copyDoctor", windows::copyDoctor),
                MenuAction.of(tr("command.help.about", com.termina.AppInfo.NAME), () -> windows.showAbout(stage))
                        .describedAs(description("command.help.about"))
                        .withId("help.about")));
        // Moving between panes: chords and palette entries, no menu items — four of them would be
        // most of the Window menu. iTerm2's Cmd+Option+arrows on macOS; the same with Shift added
        // elsewhere, where Ctrl+Alt+arrows switch workspaces in GNOME and Ctrl+Shift+arrows are
        // already Move Tab and the prompt jumps.
        // Moving a line and a page (PAL-06, Pauta 6.0.1). Their chords act in a list, the palette's
        // and a picker's, and are passed over by this window's key filter, so with the terminal in
        // front those keys stay the shell's. Run as commands they scroll the terminal's history.
        all.add(item("command.nav.lineDown", () -> scrollHistory(1, false)));
        all.add(item("command.nav.lineUp", () -> scrollHistory(-1, false)));
        all.add(item("command.nav.pageDown", () -> scrollHistory(1, true)));
        all.add(item("command.nav.pageUp", () -> scrollHistory(-1, true)));
        // Cancelling a list (PAL-07, QOPEN-07, MLOG-03): the palette, a picker and the Message
        // Log read this command's chord, Ctrl+G by default. Run as a command it closes the card
        // that is up; Escape always does.
        all.add(item("command.nav.cancel", () -> overlayHost.hide()));
        for (PaneGroup.Direction direction : PaneGroup.Direction.values()) {
            String key = "command.pane.focus" + direction.name().charAt(0)
                    + direction.name().substring(1).toLowerCase(java.util.Locale.ROOT);
            all.add(item(key, () -> focusPane(direction)));
        }
        // The Settings window's buttons, as commands (KBD-01, Pauta 6.0.1): each brings the window
        // up on its page and runs what the button runs.
        for (SettingsActions.Action action : SettingsActions.Action.values()) {
            all.add(item(COMMAND_KEY + action.id(), () -> windows.runSettingsAction(stage, action)));
        }
        // The nine profile and tab chords. Registered because a menu's own accelerators never fire
        // in this window — TerminalView consumes Ctrl+<key> first, which is the whole reason
        // bindings are a scene filter. No rows: nine would be most of a menu, and all but the first
        // few dead whenever fewer tabs are open. The palette lists the profiles and tabs that exist,
        // by name, when it opens (paletteRows).
        for (int number = 1; number <= TAB_CHORD_COUNT; number++) {
            int chosen = number;
            // Each has its own title and description in the catalogue, like any command
            // (KBD-03, Pauta 6.0.1): the ninth tab chord is Go to Last Tab there.
            all.add(item("command." + PROFILE_CHORD_ID + number, () -> openProfileByNumber(chosen)));
            all.add(item("command." + TAB_CHORD_ID + number, () -> selectTabByNumber(chosen)));
        }
        Map<String, MenuAction> byId = new java.util.LinkedHashMap<>();
        for (MenuAction action : all) {
            if (byId.put(action.requireId(), action) != null) {
                throw new IllegalStateException("two commands with id " + action.id());
            }
        }
        return byId;
    }

    /**
     * A menu action whose label and one-line description both come from the catalogue, as
     * {@code key} and {@code key.desc}. The description is what the palette shows under the list
     * for the highlighted row.
     */
    private static MenuAction item(String key, Runnable action) {
        return MenuAction.of(tr(key), Keymap.defaultFor(idOf(key)), action)
                .describedAs(description(key))
                .withId(idOf(key));
    }

    /**
     * A command's id is its catalogue key without the prefix: {@code command.newTab} is
     * {@code newTab}, and {@code command.help.about} is {@code help.about} (KBD-03, Pauta 6.0.1).
     */
    static String idOf(String key) {
        return key.startsWith(COMMAND_KEY) ? key.substring(COMMAND_KEY.length()) : key;
    }

    /** What a command's title is filed under in the catalogue, before its id. */
    static final String COMMAND_KEY = "command.";

    /** The catalogue's description for a menu key, or empty when it has none. */
    static String description(String key) {
        String desc = tr(key + ".desc");
        return desc.equals(key + ".desc") ? "" : desc;
    }

    /** The id prefix of the nine profile chords: {@code newTabProfile1} opens the first profile. */
    static final String PROFILE_CHORD_ID = WindowRules.PROFILE_CHORD_ID;

    /** The id prefix of the nine tab chords: {@code goToTab9} is the last tab. */
    static final String TAB_CHORD_ID = WindowRules.TAB_CHORD_ID;

    /**
     * Puts every command on the chord the user's key bindings give it: the filter's table, each
     * menu item's accelerator, the palette's chip and the tab strip's tooltips. Live, from {@link
     * #applySettings}, so a rebind in the settings window is the next keystroke's behaviour.
     */
    private void applyKeybindings() {
        chords = Keybindings.resolve(defaultChords(), settings.keyBindings(), MAC);
        bindings.clear();
        for (MenuAction action : table) {
            KeyCombination chord = chords.get(action.id());
            // Not the chords that act only in a list (PAL-06): with the terminal in front, Ctrl+N
            // and Ctrl+P are the shell's.
            if (chord != null && !WindowRules.actsOnlyInLists(action.id())) {
                bindings.add(action.withAccelerator(chord));
            }
        }
        itemsById.forEach((id, items) -> {
            KeyCombination chord = chords.get(id);
            for (MenuItem item : items) MenuRows.setChord(item, chord);
        });
        if (palette != null) {
            palette.setMoves(listMoves());
            palette.setHelp(paletteHelpKey(), this::openCommandHelp);
            // The whole palette, not only its opener (PAL-09): an open one re-renders its rows.
            palette.rebind(
                    chordOf(paletteAction.id()),
                    palette.isShowing() ? paletteRows(new java.util.IdentityHashMap<>()) : List.of());
        }
        // The macOS application menu's Settings item carries its chord in its title (WIN-15).
        MacAppMenu.retitleSettings(MacAppMenu.settingsTitle(tr("command.settings.show"), chordOf("settings.show")));
        newTabTipText.set(withChord("command.file.newTab", "tooltip.newTab", chordOf("file.newTab")));
        closeTabTipText.set(withChord("command.file.closeTab", "tooltip.closeTab", chordOf("file.closeTab")));
    }

    /** "New Tab (Ctrl+Shift+T)", or "New Tab" once the user has taken its chord away. */
    private static String withChord(String labelKey, String withChordKey, @Nullable KeyCombination chord) {
        return chord == null ? tr(labelKey) : tr(withChordKey, chord.getDisplayText());
    }

    /** Every command's default chord, by id, in table order. */
    private Map<String, KeyCombination> defaultChords() {
        Map<String, KeyCombination> defaults = new java.util.LinkedHashMap<>();
        for (MenuAction action : table) defaults.put(action.id(), action.accelerator());
        return defaults;
    }

    /** The chord command {@code id} is on now, or null when it has none. */
    @Nullable
    KeyCombination chordOf(@Nullable String id) {
        return id == null ? null : chords.get(id);
    }

    /**
     * This window's Message Log (MLOG-08, Pauta 6.0.1): a card in the overlay host, just above
     * the status bar, and what the log's commands act on.
     */
    MessageLogCard messageLog() {
        MessageLogCard built = messageLog;
        if (built == null) {
            messageLog = built = new MessageLogCard(
                    windows.messages(),
                    overlayHost,
                    () -> windowRoot.getBottom() == statusBar ? statusBar.getHeight() : 0);
            built.setChords(this::chordOf);
            built.setMoves(this::listMoves);
        }
        return built;
    }

    /** Opens the Message Log over this window, or closes it; one card over the terminal at a time. */
    void showMessageLog() {
        messageLog().show();
    }

    /** Scrolls the active terminal's history a line or a page: what the four {@code nav} commands run. */
    private void scrollHistory(int direction, boolean page) {
        TerminalView terminal = activeTerminal();
        if (terminal != null) terminal.scrollHistory(direction, page);
    }

    /** The palette's help key for the bindings in force (PAL-08): a key no command is on. */
    private @Nullable String paletteHelpKey() {
        java.util.Set<String> bound = new java.util.HashSet<>();
        for (KeyCombination chord : chords.values()) {
            String token = KeyChord.of(chord, MAC);
            if (token != null) bound.add(token);
        }
        return PaletteKeys.helpKey(bound);
    }

    /** Opens a command's page of the guide for this version, or the list of commands for no id. */
    private void openCommandHelp(@Nullable String id) {
        windows.openLink(id == null ? com.termina.AppInfo.commandsPage() : com.termina.AppInfo.commandPage(id));
    }

    /** The chords in force for moving a list's selection a row and a page (PAL-06). */
    private Map<String, PaletteKeys.Action> listMoves() {
        return PaletteKeys.moves(id -> KeyChord.of(chordOf(id), MAC));
    }

    // ---- the pickers (QOPEN-01, Pauta 6.0.1): each an instance of the one QuickPick ----

    private @Nullable QuickPick<ThemeEntry> themePicker;
    private @Nullable QuickPick<String> fontPicker;
    private @Nullable QuickPick<Settings.CursorShape> cursorShapePicker;
    private @Nullable QuickPick<com.termina.shell.Profile> profilePicker;

    /** A picker in this window's overlay host, titled by its command and moving on the bindings in force. */
    private <T> QuickPick<T> picker(
            String command,
            String prompt,
            java.util.function.Supplier<List<T>> items,
            java.util.function.Function<T, String> label,
            java.util.function.Function<T, String> detail,
            java.util.function.Consumer<T> choose) {
        return new QuickPick<>(
                overlayHost,
                WindowRules.pickerTitle(tr(command)),
                tr(prompt),
                items,
                label,
                detail,
                choose,
                this::listMoves);
    }

    /**
     * Select Color Theme: every theme, the one in force selected. The row the selection moves to
     * is shown at once, in every window, and a dismissal puts back the theme there was (QOPEN-08).
     * Setting it is enough: {@code Settings.onChange} re-applies to every window.
     */
    private void selectTheme() {
        QuickPick<ThemeEntry> built = themePicker;
        if (built == null) {
            themePicker = built = picker(
                    "command.view.selectTheme",
                    "picker.theme.prompt",
                    () -> List.copyOf(Themes.byDisplayName().values()),
                    ThemeEntry::displayName,
                    theme -> Themes.followsSystem(theme.id())
                            ? ""
                            : tr(theme.isDark() ? "picker.theme.dark" : "picker.theme.light"),
                    theme -> settings.setThemeId(theme.id()));
            built.setCurrent(theme -> theme.id().equals(settings.themeId()));
        }
        String before = settings.themeId();
        built.setPreview(theme -> settings.setThemeId(theme.id()), () -> settings.setThemeId(before));
        built.show();
    }

    /**
     * Select Font: the monospace families installed. The bundled ones are registered off the FX
     * thread after the first frame; a picker opened before they all are reads the list again when
     * they arrive, and keeps what was typed (QOPEN-03).
     */
    private void selectFont() {
        QuickPick<String> built = fontPicker;
        if (built == null) {
            fontPicker = built = picker(
                    "command.view.selectFont",
                    "picker.font.prompt",
                    MonospaceFonts::available,
                    family -> family,
                    family -> "",
                    settings::setFontFamily);
            built.setCurrent(family -> family.equals(MonospaceFonts.resolve(settings.fontFamily())));
        }
        QuickPick<String> shown = built;
        if (!Fonts.restLoaded()) Fonts.loadRestInBackground(() -> Platform.runLater(shown::reload));
        built.show();
    }

    /** Select Cursor Shape: the three shapes, the one in force selected. */
    private void selectCursorShape() {
        QuickPick<Settings.CursorShape> built = cursorShapePicker;
        if (built == null) {
            cursorShapePicker = built = picker(
                    "command.view.selectCursorShape",
                    "picker.cursorShape.prompt",
                    () -> List.of(Settings.CursorShape.values()),
                    shape -> tr("cursor." + shape.name().toLowerCase(java.util.Locale.ROOT)),
                    shape -> "",
                    settings::setCursorShape);
            built.setCurrent(shape -> shape == settings.cursorShape());
        }
        built.show();
    }

    /** New Tab from Profile: every profile by name, with the command it runs; the default one selected. */
    private void newTabFromProfile() {
        QuickPick<com.termina.shell.Profile> built = profilePicker;
        if (built == null) {
            profilePicker = built = picker(
                    "command.file.newTabFromProfile",
                    "picker.profile.prompt",
                    () -> windows.profiles().all(),
                    com.termina.shell.Profile::name,
                    profile -> String.join(" ", profile.command()),
                    this::openTab);
            built.setCurrent(profile -> profile.id().equals(windows.profiles().defaultProfileId()));
            built.setPlaceholder(tr("picker.profile.none"));
        }
        built.show();
    }

    /** The picker showing in this window, by its command id, or null: for tests and capture runs. */
    @Nullable
    QuickPick<?> pickerForTest(String id) {
        return switch (id) {
            case "view.selectTheme" -> themePicker;
            case "view.selectFont" -> fontPicker;
            case "view.selectCursorShape" -> cursorShapePicker;
            case "file.newTabFromProfile" -> profilePicker;
            default -> null;
        };
    }

    /** The palette, built the first time it is wanted. */
    private CommandPalette palette() {
        CommandPalette built = palette;
        if (built == null) {
            palette = built = new CommandPalette(overlayHost);
            built.setOpener(chordOf(paletteAction.id()));
            built.setMoves(listMoves());
            built.setHelp(paletteHelpKey(), this::openCommandHelp);
        }
        return built;
    }

    /**
     * Registered commands the palette does not list, by id (PAL-02): anything registered but not in
     * {@link #paletteRows} is out of the palette's reach. Empty when the rule holds.
     */
    List<String> commandsNotInPalette() {
        java.util.Set<String> listed = new java.util.HashSet<>();
        for (MenuAction row : paletteRows(new java.util.IdentityHashMap<>())) {
            if (row.id() != null) listed.add(row.id());
        }
        List<String> missing = new ArrayList<>();
        for (MenuAction action : table) {
            if (action.id() != null && !listed.contains(action.id())) missing.add(action.id());
        }
        return missing;
    }

    /** Every palette row that can run now, for the test that runs them all. */
    List<MenuAction> runnablePaletteRowsForTest() {
        java.util.Map<MenuAction, String> unavailable = new java.util.IdentityHashMap<>();
        List<MenuAction> rows = paletteRows(unavailable);
        rows.removeIf(unavailable::containsKey);
        return rows;
    }

    /** Whether the palette has been built yet: for the test that the first frame does not pay for it. */
    boolean paletteBuilt() {
        return palette != null;
    }

    /** {@code action} on the chord it is on now, for a list that shows it — the palette's. */
    private MenuAction bound(MenuAction action) {
        return action.id() != null && chords.containsKey(action.id())
                ? action.withAccelerator(chordOf(action.id()))
                : action;
    }

    /**
     * The commands the keyboard settings list, in table order, each under its menu. The same in
     * every window — the table is built from constants — so the first window answers for all.
     */
    List<Keybindings.Command> keyboardCommands() {
        List<Keybindings.Command> out = new ArrayList<>();
        for (MenuAction action : table) {
            out.add(new Keybindings.Command(
                    action.requireId(),
                    bindingGroups.getOrDefault(action.id(), tr("menu.window")),
                    action.label(),
                    action.accelerator()));
        }
        return out;
    }

    /**
     * Relabels the update rows as soon as the check answers, without waiting for a menu to open:
     * a screen menu bar may draw its items before any ON_SHOWING reaches them.
     */
    private void refreshUpdateItem() {
        for (MenuItem item : itemsFor("help.checkForUpdates"))
            MenuRows.setTitle(item, registry.label("help.checkForUpdates"));
        // The status bar's link to the release (DIAG-09, Pauta 6.0.1), the same action as the row.
        var update = windows.availableUpdate();
        statusBar.showUpdate(update == null ? null : update.version(), windows::openReleasePage);
    }

    /** The status bar's update link, or an empty string: for tests. */
    String statusBarUpdateLinkForTest() {
        return statusBar.updateLinkForTest();
    }

    /** Follows the status bar's update link: for tests. */
    void followStatusBarUpdateLinkForTest() {
        statusBar.followUpdateLinkForTest();
    }

    /** Check for Updates, or once one is known, its release page. */
    private void checkOrOpenUpdate() {
        if (windows.availableUpdate() == null) windows.checkForUpdatesNow(this::report);
        else windows.openReleasePage();
    }

    /** Runs {@code action} on the pane the pointer is over in the current tab, if it is over a link. */
    private void withLinkUnderPointer(java.util.function.Consumer<TerminalView> action) {
        TerminalView pane = paneWithLinkUnderPointer();
        if (pane != null) action.accept(pane);
    }

    /** The current tab's pane with a link under the pointer, or null. */
    private @Nullable TerminalView paneWithLinkUnderPointer() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab == null) return null;
        for (TerminalView pane : groupOf(tab).panes()) {
            if (pane.hasLinkUnderPointer()) return pane;
        }
        return null;
    }

    /**
     * Says how something went: into the Message Log always, and where the user will see it — the
     * status bar's echo area when the bar is on, otherwise the dialog this always used to be, since
     * a message nobody can see is no message (WIN-16, DIAG-01, Pauta 6.2.0).
     */
    private void report(MessageLog.Severity severity, String message) {
        windows.messages().add(severity, message);
        if (statusBarShown()) return;
        showReportDialog(message);
    }

    private void toggleTabBar() {
        settings.setShowTabBar(!settings.showTabBar());
    }

    private void toggleStatusBar() {
        settings.setShowStatusBar(!settings.showStatusBar());
    }

    private String statusBarLabel() {
        return settings.showStatusBar() ? tr("menu.hideStatusBar") : tr("command.view.toggleStatusBar");
    }

    /** Places or removes the status bar, as the setting and the window's mode say. */
    private void applyStatusBarVisibility() {
        boolean show = statusBarShown();
        if (show == (windowRoot.getBottom() == statusBar)) return;
        if (show) {
            statusBar.attach();
            windowRoot.setBottom(statusBar);
        } else {
            statusBar.detach();
            windowRoot.setBottom(null);
        }
    }

    /** What the status bar says, or "off" — for the capture hook. */
    public String statusBarForCapture() {
        return windowRoot.getBottom() == statusBar ? statusBar.echoForCapture() : "off";
    }

    /**
     * Shows a transient message. With no status bar, an information-only alert is the honest
     * option — it is the only surface that cannot be missed, and this only ever runs in response to
     * the user picking the menu item.
     */
    private void showReportDialog(String message) {
        // One dialog, reused, because reporting is a sequence rather than an event: the update
        // check says "checking…" and then says how it went. Opening a second alert for the second
        // message left the first sitting underneath it — the user dismissed the result and was
        // handed a stale "Checking for updates…" to dismiss as well, in the wrong order, looking
        // like the check had started over.
        if (reportAlert != null && reportAlert.isShowing()) {
            reportAlert.setContentText(message);
            // The replacement text is a different length, and a DialogPane sized for the old one
            // clips or strands it.
            reportAlert.getDialogPane().getScene().getWindow().sizeToScene();
            return;
        }
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.initOwner(stage);
        alert.setTitle(com.termina.AppInfo.NAME);
        alert.setHeaderText(null);
        alert.setContentText(message);
        Confirm.style(alert.getDialogPane());
        // Dismissing it mid-sequence is allowed: the next message opens a fresh one rather than
        // updating a dialog that is no longer on screen.
        alert.setOnHidden(e -> {
            if (reportAlert == alert) reportAlert = null;
        });
        reportAlert = alert;
        alert.show();
    }

    /**
     * Says that opening a link failed, and what to do about it.
     *
     * <p>Naming only the command was not enough to act on: the overwhelmingly common cause is a
     * command that names nothing on this machine — an application's display name typed into a field
     * that wants a program — and "could not run Editora" reads as the app being broken rather than
     * as the setting being wrong. The two messages differ because the fixes do.
     */
    private void reportOpenFailed(String command, boolean missing) {
        String message = missing ? tr("status.openNotFound", command) : tr("status.openFailed", command);
        javafx.application.Platform.runLater(() -> report(MessageLog.Severity.ERROR, message));
    }

    /** The live {@link #report} dialog, so a follow-up message replaces it instead of stacking. */
    private @Nullable Alert reportAlert;

    /** Drives {@link #report} from the development capture hook. */
    public void reportForCapture(MessageLog.Severity severity, String message) {
        report(severity, message);
    }

    /** 1 through 9, the range every terminal binds. */
    static final int TAB_CHORD_COUNT = WindowRules.TAB_CHORD_COUNT;

    /** The View menu's hide/show entry, relabelled for the palette to say which one it is. */
    private @Nullable MenuAction menuBarToggle;

    private @Nullable KeyCombination tabChordFor(int index, int tabCount) {
        int number = WindowRules.tabNumberFor(index, tabCount);
        return number == 0 ? null : chordOf(TAB_CHORD_ID + number);
    }

    private void selectTabByNumber(int number) {
        int index = WindowRules.tabIndexFor(number, tabs.getTabs().size());
        if (index >= 0) tabs.getSelectionModel().select(index);
    }

    /**
     * What command {@code id} is called right now: the ones whose name says which way they will go,
     * and Close Tab, which in a split tab closes the active pane. One answer for the menu and the
     * palette.
     */
    private String currentLabel(String id, String standing) {
        if (id.equals(pinAction.id())) return pinLabel(tabs.getSelectionModel().getSelectedItem());
        if (id.equals(statusBarAction.id())) return statusBarLabel();
        if (id.equals(simpleModeAction.id())) {
            return tr(settings.simpleMode() ? "menu.leaveSimpleMode" : "command.view.toggleSimpleMode");
        }
        if (id.equals(zenAction.id())) return tr(modes.zen() ? "menu.leaveZen" : "command.view.toggleZen");
        if (id.equals(expertAction.id())) {
            return tr(modes.expert() ? "menu.leaveExpert" : "command.view.toggleExpert");
        }
        if (id.equals(tabBarAction.id()))
            return tr(settings.showTabBar() ? "menu.hideTabBar" : "command.view.toggleTabBar");
        MenuAction toggle = menuBarToggle;
        if (toggle != null && id.equals(toggle.id())) {
            return tr(settings.showMenuBar() ? "command.view.toggleMenuBar" : "menu.showMenuBar");
        }
        if ("file.closeTab".equals(id) && activeTabIsSplit()) return tr("menu.closePane");
        // One command, named for the way it will go, as the button in Settings is.
        if (SettingsActions.Action.SYNC_CONNECT.id().equals(id) && settings.syncEnabled()) {
            return tr("menu.syncDisconnect");
        }
        if ("help.checkForUpdates".equals(id)) {
            var update = windows.availableUpdate();
            if (update != null) return tr("menu.updateAvailable", update.version());
        }
        // A numbered profile command is called what it opens, while there is such a profile.
        com.termina.shell.Profile opens = profileNumbered(id);
        if (opens != null) return opens.name();
        return standing;
    }

    /**
     * Why command {@code id} cannot run now, or null when it can: one answer for the menu's greying
     * and the palette's reason.
     */
    private @Nullable String unavailableNow(String id) {
        if (id.equals(reopenAction.id()) && !canReopen()) return tr("palette.disabled.nothingToReopen");
        SettingsActions.Action settingsAction = SettingsActions.Action.byId(id);
        if (settingsAction != null) return windows.settingsActionUnavailable(settingsAction);
        String noMenuBarToHide = WindowRules.menuBarToggleUnavailableKey(SYSTEM_MENU_BAR);
        if ("view.toggleMenuBar".equals(id) && noMenuBarToHide != null) return tr(noMenuBarToHide);
        for (MenuAction marked : List.of(previousPromptAction, nextPromptAction, selectOutputAction)) {
            if (id.equals(marked.id()) && !promptMarksAvailable()) return tr("palette.disabled.noPromptMarks");
        }
        for (MenuAction bulk : List.of(closeOthersAction, closeLeftAction, closeRightAction)) {
            if (id.equals(bulk.id())) return bulkCloseUnavailable(bulk);
        }
        if ("tab.moveLeft".equals(id) || "tab.moveRight".equals(id)) {
            String atTheEdge = TabRanges.moveUnavailable(
                    "tab.moveLeft".equals(id) ? -1 : 1,
                    tabs.getSelectionModel().getSelectedIndex(),
                    tabs.getTabs().size());
            if (atTheEdge != null) return tr(atTheEdge);
        }
        if (("link.open".equals(id) || "link.copyAddress".equals(id)) && paneWithLinkUnderPointer() == null) {
            return tr("palette.disabled.noLinkUnderPointer");
        }
        if ("help.copyDoctor".equals(id)) {
            String notRun = windows.copyDoctorUnavailableKey();
            if (notRun != null) return tr(notRun);
        }
        if ("view.focusMenuBar".equals(id)) {
            String noBar = WindowRules.focusMenuBarUnavailableKey(SYSTEM_MENU_BAR, settings.showMenuBar());
            if (noBar != null) return tr(noBar);
        }
        String zoomLimit = WindowRules.uiZoomUnavailableKey(id, settings.uiZoom());
        if (zoomLimit != null) return tr(zoomLimit);
        int profileNumber = WindowRules.profileNumber(id);
        if (profileNumber > 0 && profileNumbered(id) == null) {
            return tr("palette.disabled.noSuchProfile", profileNumber);
        }
        return null;
    }

    /** The profile a numbered profile command opens now, or null: no such profile, or another command. */
    private com.termina.shell.@Nullable Profile profileNumbered(String id) {
        int number = WindowRules.profileNumber(id);
        List<com.termina.shell.Profile> all = windows.profiles().all();
        return number >= 1 && number <= all.size() ? all.get(number - 1) : null;
    }

    /** Every menu item of {@code menu} named and greyed as the registry says now. */
    private void refreshItems(Menu menu) {
        for (MenuItem item : menu.getItems()) {
            if (!(item.getUserData() instanceof String id) || !registry.contains(id)) continue;
            MenuRows.setTitle(item, registry.label(id));
            // Greyed with the palette's reason, which the row shows under the pointer (KBD-04).
            MenuReasons.set(item, registry.unavailable(id));
        }
        // After the titles: a relabelled row (Pin Tab, Unpin Tab) can be the menu's widest.
        MenuRows.alignChords(menu.getItems());
    }

    /** A bar row's glyph, or null for an empty column. Never drawn on the macOS screen menu bar. */
    private static javafx.scene.@Nullable Node barIcon(@Nullable String id) {
        return MenuIcons.forCommand(id);
    }

    /**
     * Enters a command in the table, on its default chord. Idempotent by id, because a menu's
     * actions arrive here twice — once as they are built, once from {@link #menu}.
     */
    private MenuAction register(MenuAction action) {
        String id = action.requireId();
        if (table.stream().anyMatch(a -> id.equals(a.id()))) return action;
        table.add(action);
        registry.register(id, action.action(), () -> currentLabel(id, action.label()), () -> unavailableNow(id));
        // Loud, because the quiet form already shipped: a second binding on a chord is never
        // reached, while its menu item and palette row go on advertising it. The user's own
        // bindings cannot do this — Keybindings.resolve places them — but two defaults can.
        List<KeyCombination> defaults = table.stream()
                .map(MenuAction::accelerator)
                .map(chord -> chord == null ? null : Keybindings.normalize(chord, MAC))
                .toList();
        List<KeyCombination> duplicates = MenuAction.duplicateAccelerators(defaults);
        if (!duplicates.isEmpty()) {
            throw new IllegalStateException("chord bound twice: " + duplicates + " (" + action.label() + ")");
        }
        return action;
    }

    /** The menu items showing command {@code id}, in every menu that has one. */
    private List<MenuItem> itemsFor(@Nullable String id) {
        return id == null ? List.of() : itemsById.getOrDefault(id, List.of());
    }

    /**
     * The bar's row for {@code action}, remembered so its chord and title can follow the command. No
     * accelerator (MENU-02): the row draws its chord, and the window's key filter runs it.
     */
    private MenuItem menuItem(MenuAction action) {
        MenuItem item = MenuRows.row(action.label(), barIcon(action.id()), SYSTEM_MENU_BAR);
        String id = action.id();
        if (WindowRules.isDestructive(id)) item.getStyleClass().add("danger");
        if (id == null) {
            item.setOnAction(e -> action.action().run());
        } else {
            itemsById.computeIfAbsent(id, key -> new ArrayList<>()).add(item);
            item.setUserData(id);
            // Through the registry by id, as every row of the bar (MENU-01).
            item.setOnAction(e -> {
                if (registry.contains(id)) registry.run(id);
                else action.action().run();
            });
        }
        return item;
    }

    private void onKeyPressed(KeyEvent e) {
        // While a card is up it owns the keyboard: the palette, a picker, the Message Log. This
        // filter is on the scene, so without this it would still be matching chords against
        // keystrokes meant for the card's field. Not consumed: the card's own filter is
        // downstream and still needs them, and nothing else bound runs behind it.
        if (overlayHost.isShowing()) return;

        boolean inTextField = stage.getScene() != null
                && stage.getScene().getFocusOwner() instanceof javafx.scene.control.TextInputControl;
        for (MenuAction binding : bindings) {
            if (binding.matches(e)) {
                // Not consumed, so the field gets it: Cmd+C in the find bar copies the query. And if
                // the field has no use for it, onUnclaimedKeyPressed stops it at the scene.
                if (inTextField && WindowRules.yieldsToTextField(binding.id())) return;
                e.consume();
                // Before the action, not after it: an action that shows a modal returns once the
                // modal is gone, and the KEY_TYPED this is for went to the modal meanwhile. Set
                // afterwards, it waited for the next character typed here and ate that instead.
                // The focus listener in the constructor clears it if the action took the focus.
                swallowNextTyped = true;
                // By id through the registry, as the menu items run (MENU-01).
                String id = binding.id();
                if (id != null && registry.contains(id)) registry.run(id);
                else binding.action().run();
                return;
            }
        }
        // The bound chord is Ctrl+=; a layout with a real + key, and the keypad's +, zoom too —
        // while Zoom In is still there, since a user who moved it did not ask for a second chord.
        if (e.isShortcutDown()
                && (e.getCode() == KeyCode.PLUS || e.getCode() == KeyCode.ADD)
                && Keybindings.same(chordOf("view.zoomIn"), defaultChords().get("view.zoomIn"), MAC)) {
            zoom(1);
            e.consume();
        }
    }

    /**
     * Stops a bound chord that came back up through the scene unconsumed.
     *
     * <p>The filter lets two kinds through on purpose: everything while the palette is open, which
     * has its own keys, and the editing chords while a text field has the keyboard. Either may have
     * no use for it — Ctrl+Shift+W in the palette's query, Ctrl+Shift+V in the find bar — and an
     * unconsumed press is what JavaFX hands to menu accelerators and macOS to the screen menu bar's
     * key equivalents. That ran the command behind the field's back: the tab closed under the
     * palette, the clipboard went into the shell from the find bar. Here it ends instead.
     */
    private void onUnclaimedKeyPressed(KeyEvent e) {
        if (e.isConsumed()) return;
        for (MenuAction binding : bindings) {
            if (binding.matches(e)) {
                e.consume();
                return;
            }
        }
    }

    /**
     * Keeps a scene's accelerator table empty, so a menu item's chord is only ever a label.
     *
     * <p>JavaFX copies every menu item's accelerator into its scene — the menu bar's, each tab's
     * context menu, the terminal's own — and runs it for any key press that reaches the scene
     * unconsumed. This window already runs every binding from its scene filter, so that was a
     * second route to the same commands, taken exactly when the filter had decided not to: while
     * the palette or a text field was entitled to the key. Emptied as JavaFX fills it, because
     * items are added, rebound and re-shown for the life of the window.
     */
    static void keepAcceleratorsDisplayOnly(Scene scene) {
        javafx.collections.ObservableMap<KeyCombination, Runnable> accelerators = scene.getAccelerators();
        accelerators.clear();
        accelerators.addListener((javafx.collections.MapChangeListener<KeyCombination, Runnable>) change -> {
            if (change.wasAdded()) accelerators.remove(change.getKey());
        });
    }

    /**
     * Steps the zoom, which is no longer the font size. It writes through the settings so it
     * persists and shows up in the settings window.
     *
     * <p>It used to add a pixel to the configured size, which meant zooming quietly rewrote the
     * preference and there was no level to show in the zoom row — and no meaning for resetting one.
     */
    private void zoom(double delta) {
        double current = settings.fontZoom();
        settings.setFontZoom(delta > 0 ? ZoomLevels.in(current) : ZoomLevels.out(current));
    }

    private void resetZoom() {
        settings.setFontZoom(ZoomLevels.DEFAULT);
    }

    private void toggleFullScreen() {
        stage.setFullScreen(!stage.isFullScreen());
    }

    /** Shared by the View menu's row and every tab's right-click row. */
    private ZoomMenuRow.Actions zoomActions() {
        return new ZoomMenuRow.Actions() {
            @Override
            public void zoomIn() {
                zoom(1);
            }

            @Override
            public void zoomOut() {
                zoom(-1);
            }

            @Override
            public void reset() {
                resetZoom();
            }

            @Override
            public void toggleFullScreen() {
                TerminalWindow.this.toggleFullScreen();
            }

            @Override
            public int percent() {
                return ZoomLevels.percent(settings.fontZoom());
            }

            @Override
            public @Nullable KeyCombination chordOf(String id) {
                return TerminalWindow.this.chordOf(id);
            }
        };
    }

    // ---------------------------------------------------------------- settings

    /**
     * Sends the window's opacity to the window system again, once the window exists there.
     *
     * <p>On Linux an opacity set before the window is shown never arrives. JavaFX hands it to
     * {@code gtk_widget_set_opacity}, which records it and writes {@code _NET_WM_WINDOW_OPACITY}
     * only on a realized window; realizing then re-derives the same value, finds it unchanged and
     * writes nothing. The window came up opaque, with {@code stage.getOpacity()} reporting the
     * setting, until anything that changed the value — or a trip through full screen — sent it.
     * {@code Stage.setOpacity} with the value it already holds is not a change and reaches nothing,
     * hence the step through opaque.
     */
    private void resendOpacity() {
        double opacity = stage.getOpacity();
        if (opacity >= WindowOpacity.MAX) return;
        stage.setOpacity(WindowOpacity.MAX);
        stage.setOpacity(opacity);
    }

    /** Re-applies everything that can change while a session is running, to every tab. */
    public void applySettings() {
        applyTabBarVisibility();
        applyMenuShape();
        applyMenuBarVisibility();
        applyStatusBarVisibility();
        // Live, and on the stage rather than the scene: a decorated window's native background is
        // opaque, so scene-level transparency needs StageStyle.TRANSPARENT — which takes the title
        // bar with it and can only be chosen before the window is shown. Stage opacity keeps both
        // the decorations and the ability to change your mind without a restart. The cost is that
        // it fades the glyphs along with the background, which the floor in WindowOpacity accounts
        // for.
        stage.setOpacity(WindowOpacity.clamp(settings.windowOpacity()));
        applyKeybindings();
        for (TerminalView terminal : terminals()) applySettingsTo(terminal);
        applyWindowTheme();
    }

    /**
     * The colours the window itself takes from a theme — the scene behind the panes, the window
     * buttons, each tab's marks — from the theme of the pane being worked in, since with per-profile
     * themes a window can hold several. Re-applied as the active pane or tab changes. The control
     * stylesheet is the application's and stays with the global theme.
     */
    private void applyWindowTheme() {
        TerminalView active = activeTerminal();
        ThemeEntry theme = active == null ? Themes.drawn(settings.themeId()) : themeOf(active);
        Scene scene = stage.getScene();
        if (scene != null) {
            scene.setFill(theme.palette().background());
            // The window buttons JavaFX draws in a header bar, and the native frame's variant
            // otherwise, follow this. Unset it is the desktop's, not the theme's. Per window rather
            // than WindowManager's app-wide one, because it follows the pane being worked in.
            scene.getPreferences().setColorScheme(theme.colorScheme());
        }
        for (Tab tab : tabs.getTabs()) {
            TabMarkState marks = marksOf(tab);
            TerminalView pane = terminalOf(tab);
            if (marks != null) marks.setColours((pane == null ? theme : themeOf(pane)).palette());
        }
    }

    /**
     * The theme a pane draws in: its profile's, if it names one that exists, else the global one;
     * and the high-contrast one whatever they say while the system's mode is on (ACC-09).
     */
    private ThemeEntry themeOf(TerminalView terminal) {
        return Themes.drawn(
                themeFor(settings.profileStyle(terminal.launchOptions().profileId()), settings.themeId())
                        .id());
    }

    /** Pure: a profile's theme id if it names a theme, otherwise the global one. */
    static ThemeEntry themeFor(com.termina.config.Settings.ProfileStyle style, String globalThemeId) {
        if (!style.themeId().isEmpty()) {
            ThemeEntry own = Themes.byId(style.themeId());
            if (own.id().equals(style.themeId())) return own;
        }
        return Themes.byId(globalThemeId);
    }

    private void applySettingsTo(TerminalView terminal) {
        com.termina.config.Settings.ProfileStyle style =
                settings.profileStyle(terminal.launchOptions().profileId());
        terminal.refreshChordTooltips();
        terminal.setPalette(themeOf(terminal).palette());
        terminal.setFontFamily(style.fontFamily().isEmpty() ? settings.fontFamily() : style.fontFamily());
        terminal.setFontSize(settings.effectiveFontSize(style));
        terminal.setPreferredCursor(settings.cursorShape());
        terminal.setAltIsMeta(settings.altIsMeta());
        terminal.setBellEnabled(settings.bell());
        terminal.setClipboardWrites(settings.clipboardWrite());
        terminal.setCopyOnSelect(settings.copyOnSelect());
        terminal.setTypeAheadAllowed(settings.typeAhead());
        terminal.setScrollBarEnabled(settings.showScrollBar());
        terminal.setTextPadding(settings.padding());
    }

    /**
     * Opens the palette over this window.
     *
     * <p>The theme entries are appended rather than living in a menu: a menu listing every theme is
     * a submenu nobody opens, while a palette is exactly where "make this one darker" belongs.
     */
    private void showPalette() {
        java.util.Map<MenuAction, String> unavailable = new java.util.IdentityHashMap<>();
        List<MenuAction> all = paletteRows(unavailable);
        // A command that cannot run is listed greyed with its reason, not dropped: a missing command
        // reads as the palette not knowing it. The reasons are the registry's, the menus' own.
        palette().show(all, action -> !unavailable.containsKey(action), unavailable::get);
    }

    /**
     * Every row the palette lists (PAL-02, Pauta 2.0.2): every registered command, the palette's own
     * included, plus the tabs, profiles and themes by name. A numbered command with nothing behind
     * it — Go to Tab 6 with three tabs open — is listed, and put in {@code unavailable} with the
     * reason it is greyed.
     */
    private List<MenuAction> paletteRows(java.util.Map<MenuAction, String> unavailable) {
        List<MenuAction> all = new ArrayList<>();
        // Every registered command, named and gated as the registry says — the same answer the menus
        // give (MENU-01). Close Tab in a split and the menu-bar switch also change their description.
        for (MenuAction command : commands) {
            MenuAction row = bound(command);
            String id = row.id();
            if (id != null && registry.contains(id)) {
                String description = row.description();
                MenuAction toggle = menuBarToggle;
                if ("file.closeTab".equals(id) && activeTabIsSplit()) description = description("menu.closePane");
                if (toggle != null && id.equals(toggle.id())) {
                    description =
                            description(settings.showMenuBar() ? "command.view.toggleMenuBar" : "menu.showMenuBar");
                }
                row = new MenuAction(
                        registry.label(id), row.accelerator(), row.action(), description, row.keywords(), id);
                String reason = registry.unavailable(id);
                if (reason != null) unavailable.put(row, reason);
            }
            all.add(row);
        }
        // The tabs that exist, by title, each with the chord that reaches it; each is its numbered
        // command, Go to Tab N, under a name worth searching for. The numbers with no tab behind
        // them are listed greyed. Nine is Go to Last Tab, registered and listed on its own.
        List<Tab> open = tabs.getTabs();
        for (int index = 0; index < open.size(); index++) {
            int selected = index;
            MenuAction row = MenuAction.of(
                            tr("palette.goToTab", index + 1, label(open.get(index))),
                            tabChordFor(index, open.size()),
                            () -> tabs.getSelectionModel().select(selected))
                    .describedAs(tr("palette.goToTab.desc"))
                    .withKeywords(tr("palette.group.tabs"));
            all.add(index < TAB_CHORD_COUNT - 1 ? row.withId(TAB_CHORD_ID + (index + 1)) : row);
        }
        for (int number = open.size() + 1; number < TAB_CHORD_COUNT; number++) {
            MenuAction row = bound(numbered(TAB_CHORD_ID + number));
            all.add(row);
            unavailable.put(row, tr("palette.disabled.noSuchTab", number));
        }
        all.add(bound(numbered(TAB_CHORD_ID + TAB_CHORD_COUNT)));
        // A split tab's active pane can go to any other tab, by name, for the reason the tab rows
        // are by name.
        Tab current = tabs.getSelectionModel().getSelectedItem();
        TerminalView splitPane =
                current != null && groupOf(current).isSplit() ? groupOf(current).active() : null;
        if (splitPane != null) {
            TerminalView pane = splitPane;
            for (int index = 0; index < open.size(); index++) {
                Tab target = open.get(index);
                if (target == current) continue;
                all.add(MenuAction.of(
                                tr("palette.movePaneToTab", index + 1, label(target)),
                                () -> movePaneToTab(pane, target))
                        .describedAs(tr("palette.movePaneToTab.desc"))
                        .withKeywords(tr("palette.group.tabs")));
            }
        }
        // By name rather than by number. The submenu's chords are "profile 3"; here there is room to
        // say "Ubuntu (WSL)", which is the only form anybody would search for.
        // Each is its numbered command too, New Tab With Profile N, counted in the menu's order.
        List<com.termina.shell.Profile> profileList = windows.profiles().all();
        for (int index = 0; index < profileList.size(); index++) {
            com.termina.shell.Profile profile = profileList.get(index);
            MenuAction row = MenuAction.of(tr("palette.newTabProfile", profile.name()), () -> openTab(profile))
                    .describedAs(tr("palette.newTabProfile.desc"))
                    .withKeywords(tr("palette.group.profiles"));
            all.add(index < TAB_CHORD_COUNT ? bound(row.withId(PROFILE_CHORD_ID + (index + 1))) : row);
        }
        for (int number = profileList.size() + 1; number <= TAB_CHORD_COUNT; number++) {
            MenuAction row = bound(numbered(PROFILE_CHORD_ID + number));
            all.add(row);
            unavailable.put(row, tr("palette.disabled.noSuchProfile", number));
        }
        // Every setting, from its Settings row (SET-06, Pauta 2.0.2).
        for (SettingCommands.Entry entry : SettingCommands.all(settings, settingHost)) {
            all.add(entry.action());
            String reason = entry.unavailable();
            if (reason != null) unavailable.put(entry.action(), reason);
        }
        for (ThemeEntry theme : Themes.byDisplayName().values()) {
            // Setting it is enough: Settings.onChange re-applies to every window already.
            all.add(MenuAction.of(tr("palette.theme", theme.displayName()), () -> settings.setThemeId(theme.id()))
                    .describedAs(tr("palette.theme.desc"))
                    .withKeywords(tr("palette.group.themes")));
        }
        return all;
    }

    /** What the setting commands ask the window for: a value, a report, the profiles, sync. */
    private final SettingCommands.Host settingHost = new SettingCommands.Host() {
        @Override
        public @Nullable String ask(String title, String detail, String current) {
            javafx.scene.control.TextInputDialog dialog = new javafx.scene.control.TextInputDialog(current);
            dialog.initOwner(stage);
            dialog.setTitle(title);
            dialog.setHeaderText(title);
            dialog.setContentText(detail.isBlank() ? null : detail);
            Confirm.prompt(dialog, tr("dialog.set"));
            return dialog.showAndWait().orElse(null);
        }

        @Override
        public void report(MessageLog.Severity severity, String message) {
            TerminalWindow.this.report(severity, message);
        }

        @Override
        public com.termina.shell.ShellProfiles profiles() {
            return windows.profiles();
        }

        @Override
        public @Nullable SettingsSync sync() {
            return windows.settingsSync();
        }

        @Override
        public boolean offersMenuBarInTitleBar() {
            return WindowRules.offersHeaderBarOption(
                    SYSTEM_MENU_BAR, Platform.isSupported(ConditionalFeature.EXTENDED_WINDOW));
        }
    };

    /** The registered command {@code id}; it exists for every id this is asked about. */
    private MenuAction numbered(String id) {
        for (MenuAction action : table) {
            if (id.equals(action.id())) return action;
        }
        throw new IllegalStateException("no command " + id);
    }

    private boolean promptMarksAvailable() {
        TerminalView terminal = activeTerminal();
        return terminal != null && terminal.hasPromptMarks();
    }

    private void focusActiveTerminal() {
        TerminalView terminal = activeTerminal();
        if (terminal != null) terminal.requestFocus();
    }

    /**
     * Gives focus to a named piece of chrome, for the capture hook.
     *
     * <p>This is how the focus guard is tested at all: the paths that take focus in the wild are
     * clicks on chrome that are awkward to synthesise and, in the case that prompted the guard,
     * could not be reproduced by hand. Taking focus directly is the same end state by a route that
     * can be asked for on the command line.
     */
    public boolean stealFocusForCapture(String what) {
        javafx.scene.Node target = switch (what) {
            case "tabs" -> tabs;
            case "newtab" -> newTabButton;
            case "menubar" -> menuBar;
            default -> null;
        };
        if (target == null) return false;
        target.requestFocus();
        return true;
    }

    /** Public so a capture run can open the palette without a keystroke. */
    public String showPaletteForCapture(String query) {
        showPalette();
        if (query != null && !query.isEmpty()) palette().setQueryForCapture(query);
        return String.join(" | ", palette().visibleCommands());
    }

    /**
     * Fires chords at the open palette by {@link KeyChord} token ({@code C-n,C-n,C-p}), reporting
     * the highlighted row after each with its matched characters bracketed. This is how the Emacs
     * navigation is verified: reasoning about which filter sees Ctrl+N first is not evidence.
     */
    public String firePaletteKeysForCapture(String tokens) {
        StringBuilder out = new StringBuilder();
        for (String token : tokens.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            // Laid out first, as it would be by the time a hand reaches the next key: the capture
            // opens the palette and fires at it within one pulse, and a ListView asked to scroll
            // before it has a size scrolls to the wrong place.
            stage.getScene().getRoot().applyCss();
            stage.getScene().getRoot().layout();
            boolean fired = palette().fireKeyForCapture(t);
            if (!out.isEmpty()) out.append(" | ");
            out.append(t).append(" -> ").append(fired ? palette().selectedForCapture() : "?");
        }
        return out.toString();
    }

    /**
     * Shell starts still to fail on purpose, in any window — for the capture hook. A start that
     * fails outright is hard to arrange on demand: the shell setting is checked for an executable
     * before it is used, and one that is executable but cannot run starts and exits instead.
     */
    private static int simulatedStartFailures;

    /** Makes the next {@code count} tab starts fail as an unstartable shell would — for the capture hook. */
    public static void failNextShellStartsForCapture(int count) {
        simulatedStartFailures = Math.max(0, count);
    }

    /** Whether this window is open with no tabs, showing why — for the capture hook. */
    public String emptyWindowReport() {
        return "emptyWindow kept=" + keepEmptyWindow + " placeholder=" + emptyPlaceholder.isVisible() + " \""
                + emptyPlaceholder.getText().replace("\n", " / ") + "\"";
    }

    /** Tabs whose shells failed to start and are on their way out, so they are not counted as left. */
    private final java.util.Set<Tab> failingTabs = new java.util.HashSet<>();

    /** Set when the last tab failed to start: the window stays, empty, instead of closing. */
    private boolean keepEmptyWindow;

    /** What an empty window kept open says: which shell would not start, and why. */
    private final Label emptyPlaceholder = new Label();

    /** The command a launch would run, for the message: the profile's own, or the shell's. */
    private static String commandLineOf(com.termina.pty.LaunchOptions options) {
        List<String> command =
                options.hasCommand() ? options.command() : com.termina.pty.ShellLauncher.shellCommand(options.shell());
        return com.termina.cli.Argv.join(command);
    }

    private void reportShellFailure(com.termina.pty.LaunchOptions options, IOException e, boolean fellBack) {
        // Logged as well as shown. The dialog says one sentence and is then gone; this is the part
        // that survives to be pasted into a bug report, and it carries the stack trace.
        System.getLogger(TerminalWindow.class.getName())
                .log(System.Logger.Level.ERROR, "could not start " + commandLineOf(options), e);
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.initOwner(stage);
        alert.setTitle(com.termina.AppInfo.NAME);
        alert.setHeaderText(tr("dialog.shellFailed"));
        Confirm.style(alert.getDialogPane());
        // The command, not only pty4j's "Exec_tty error:Unknown reason": the overwhelmingly common
        // cause is a path that names nothing, and the message has to show the path to be acted on.
        String detail = tr("dialog.shellFailedDetail", commandLineOf(options), String.valueOf(e.getMessage()));
        if (fellBack) detail = detail + "\n\n" + tr("dialog.shellFailedFallback");
        alert.setContentText(detail);
        // Shown, not waited for: the fallback tab opens underneath it, so the window is usable the
        // moment it appears and the dialog is an explanation rather than a gate.
        alert.show();
    }
}
