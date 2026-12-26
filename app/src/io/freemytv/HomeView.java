package io.freemytv;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Matrix;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.hardware.usb.UsbManager;
import android.media.tv.TvContract;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.animation.AnimationUtils;
import android.widget.EditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The home screen, styled after the Apple TV app with the macOS 27 glass:
 *  - at the top left, the "For You" title and the tabs (Explore, Movies, Shows); at the top right, icon-only glass
 *    buttons (Live TV, HDMI Inputs, Settings), with the focused one's name below it, and the small crypto quotes
 *    (logo + price) at the right end of the tab row;
 *  - three cards with the titles recommended for right now in the selected tab (Recs, from TMDB); the background is
 *    the focused card's photo, heavily blurred and almost white (Backdrop); without picks, one of your own photos
 *    (Photos) the same way, or else a light gradient;
 *  - at the bottom, the glass shelf with the apps (icons in each brand's color, like the tvOS Dock; the focused one
 *    grows);
 *  - ↓ on the shelf: everything moves up and the bottom drawer appears (inputs, shortcuts, weather for the next hours or days
 *    and quotes with the 24 h change); the background lightens (darkens at night). ↑ or Back closes it;
 *  - from sunset to sunrise, a night look: dark background, smoked glass and white text.
 * Measurements are in a 1920×1080 space (k = width / 1920). The screen is split into layers so the TV's weak GPU only
 * redraws what changed.
 */
final class HomeView extends ViewGroup implements Choreographer.FrameCallback, HomeData.Listener, Recs.Listener,
        GenreRows.Listener {   // [custom] GenreRows.Listener
    // tvOS grid (Human Interface Guidelines): content inside the safe area, 80 px from the sides and 60 from top and
    // bottom; 40 px between items; 7 columns of 217 px (the apps). The shelf glass extends 36 px past the tiles (the
    // same padding on all four sides) and the tile corners are concentric with it (glass radius = radius + padding).
    private static final float MARGIN = 80, CONTENT_R = 1840;
    // Hero, anchored at the bottom (a two-line title grows upward).
    // Shelf: tiles with corners concentric with the glass (glass radius = tile radius + padding).
    // Shelf like the tvOS 27 Dock: icons in each brand's color, 48 apart, and the glass bar hugging them with 40 of
    // padding (the focused icon grows 20% without touching its edge). The icons are 16:9, the shape of the apps' TV
    // banners, so those are never stretched: up to 224 × 126, 178 × 100 with eight apps, 133 × 75 with ten
    // (HomeApps.shelfVisible; past that the shelf scrolls).
    private static final float SHELF_PAD = 40, TILE_GAP = 48;
    private static final float TILE_RADIUS = 22;
    // Tile focus (Apple TV style): it grows from the center and its shadow drops (it "rises" toward the viewer).
    private static final float FOCUS_GROW = 0.2f;
    // Corner capsule.
    // Corner capsule: the height and top offset of the tvOS tab bar (68 and 46).
    private static final float CAPSULE_TOP = 46, CAPSULE_H = 68, BUTTON = 56;
    // Bottom drawer (measured with it open; everything moves up by SHIFT).
    private static final float SHIFT = 560, ROW_TITLE = 518, ROW_TOP = 540, ROW_H = 126, CARDS_TOP = 708, CARDS_H = 300;
    // "All Apps" sheet.
    private static final int COLUMNS = 5, VISIBLE_ROWS = 3;
    private static final float GRID_W = 300, GRID_H = 169, GRID_GAP = 40, GRID_ROW = 239, GRID_TOP = 196, GRID_RADIUS = 22;
    private static final int SMOKE = 0xFF111113, INK = 0xFF1C1C1E, WHITE = 0xFFF5F5F7;
    private static final int UP_COLOR = 0xFF30D158, DOWN_COLOR = 0xFFFF453A;
    private static final long TOAST_MS = 6000, FADE_MS = 800;
    /** Blur radii of the shadow and shadowDeep paints (Shadows needs them to draw the same blur on older TVs). */
    private static final float SHADOW_BLUR = 26, DEEP_BLUR = 30;
    private static final int SKY = 0, HERO = 1, STATUS = 2, PLATTER = 3, TILES = 4, DRAWER = 5, SHEET = 6, TOAST = 7, MENU = 8, RECENT = 9;
    /**
     * [custom] Continue Watching as its own row under the shelf (Prefs.cwRow, ENHANCED.md phase 3): its layer (ROWS) sits
     * below the screen at ROWS_AT and comes up with everything else, ROWS_LIFT for the row, then SHIFT more for the
     * drawer. Hidden (not drawn at all) while the home screen rests.
     */
    private static final int ROWS = 10;
    private static final float ROWS_AT = 1060, ROWS_LIFT = 460, ROWS_H = 470;
    /**
     * With the row and the drawer both up, the row rises ROWS_UP more and the drawer sits ROWS_DOWN lower: the same gap
     * between the row's text and "Inputs" as between the inputs and the weather card (about 45 px).
     */
    private static final float ROWS_UP = 20, ROWS_DOWN = 24;
    /**
     * [custom] Genre rows (GenreRows, phase 5): stacked after Continue Watching (the owner's order), GENRE_H each: the name,
     * the picks' own cards (L_TALL_W × L_CARD_H, five across), their title and a gap. A focused row's top is at GENRE_FOCUS,
     * GENRE_GAP more under Continue Watching, so the rows stand evenly; higher than its place (ROWS_FOCUS): the cards are taller and must fit on the screen.
     */
    private static final float GENRE_H = 620, GENRE_GAP = 36, GENRE_CARDS = 70, GENRE_FOCUS = 470, ROWS_FOCUS = 600;
    private static final int Z_STATUS = 0, Z_HERO = 1, Z_SHELF = 2, Z_DRAWER = 3;
    // [custom] The loader runs at background priority: after an install the list rebuild competed with drawing on slow TVs (jitter).
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "home-loader"));
    // Light design (the L_ constants): title, tab bar, three recommendation cards and the shelf.
    // The tab bar is a 68 px capsule; the cards sit on the 5-column grid (the wide one spans 3).
    private static final float L_TITLE_BASE = 130, L_TABBAR_TOP = 158, L_TABBAR_H = 68, L_CARDS_TOP = 262, L_CARD_H = 442;
    private static final float WATCH_GAP = 40;
    private static final float L_UNIT_W = 1120, L_WORDS_X = 626, L_WORDS_W = 450, L_TALL_W = 320, L_CARD_GAP = 40, L_BUTTON = 68, L_BUTTON_GAP = 20, L_BUTTON_CY = 103;
    private static final float L_STATUS = 25, L_STATUS_GAP = 22;
    private static final String[] STATUS_SYMBOLS = {"wifi", "ethernet", "bluetooth", "usb"};
    private static final float L_PLATTER_TOP = 814, L_TILE_H = 126;
    private static final float L_DATE_BASE = 330, L_CLOCK_BASE = 540, L_WEATHER_BASE = 626, L_QUOTES_BASE = 694;
    private static final int L_INK = 0xFF1D1D1F, L_DIM = 0xFF5A5A5F, L_FAINT = 0xFF77777C;   // [custom] darker: Backdrop.DAY lets more of the photo through
    private static String[] tabs;
    private static int tabsGeneration = -1;
    private static final String[] TAB_KIND = {null, "movie", "tv"};
    private static final int Z_TOP = 4, Z_CARDS = 5, Z_WATCH = 6;
    private static final int Z_GENRE = 12;   // [custom] a genre row under the shelf (phase 5; 7–11 are taken)

    private final Activity activity;
    private final Scene scene = new Scene();
    private final HomeData data;
    private final Recs recs;
    private final NowPlaying.Watch playing;
    private final Click click;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** The background follows the focused pick once it has been there this long (see bgFollow). */
    private static final long BG_FOLLOW_MS = 500;
    private final SharedPreferences ui;
    private final TvInputManager tvInputs;
    private final ConnectivityManager connectivity;
    private final BluetoothAdapter bluetooth;
    private boolean networkRegistered, devicesRegistered, mediaRegistered;
    private int network;   // 0 = not connected, 1 = Wi-Fi, 2 = Ethernet
    private boolean bluetoothConnected, usbConnected;
    /** The status layer spans the screen while the icons are on (they sit at the left); off, it keeps its old width. */
    private boolean statusWide;
    private final Spoken spoken = new Spoken(this, new Spoken.Source() {
        @Override public void items(List<Integer> out) { a11yItems(out); }
        @Override public String text(int id) { return a11yText(id); }
        @Override public boolean bounds(int id, Rect out) { return a11yBounds(id, out); }
        @Override public int focused() { return a11yFocused(); }
        @Override public void focus(int id) { a11yFocus(id); }
        @Override public void click(int id) { if (recentsOpen()) recents.openFocused(); else activate(); }
        @Override public boolean clickable(int id) { int g = (id - 1) / 1000; return g != WIDGETS && g != WATCH_NOTE; }
        @Override public boolean holdable(int id) { return a11yHolds(id); }
        @Override public void hold(int id) {
            if (recentsOpen()) recents.closeFocused();
            else if (sheetOpen) a11yHold();
            else if (canShelfMenu()) showShelfMenu();   // [custom]
            else if (canReorder()) startReorder();
            else showMenu();
        }
    });
    private final RectF a11yRect = new RectF();
    private final Layer sky, heroLayer, status, platter, tiles, drawerLayer, sheetLayer, toastLayer, menuLayer, recentLayer;
    private final Layer rowsLayer;   // [custom]
    private final Spring rows = new Spring(0.46f, 0.92f, 0);   // [custom] 0: resting, 1: the Continue Watching row is up
    private boolean cwRow = true;   // [custom] Prefs.cwRow(), read with the cards
    private GenreRows genreRows;   // [custom] phase 5
    /** [custom] The genre rows shown (those with titles for this tab), their titles, the focused row and each one's focus. */
    private final List<String> genreShown = new ArrayList<>();
    private final List<List<Recs.Pick>> genreItems = new ArrayList<>();
    private int genreSection;
    private final int[] genreItem = new int[GenreRows.MAX_ROWS];
    private final CardRow[] genreRow = new CardRow[GenreRows.MAX_ROWS];

    /** A genre row's cards: the picks' own (drawLightCard), with their springs and places. */
    private static final class CardRow {
        final Spring at = new Spring(0.3f, 1, 0), open = new Spring(0.3f, 1, 0), scroll = new Spring(0.28f, 1, 0);
        final Spring[] focus = new Spring[GenreRows.PER_ROW];
        final RectF[] rects = new RectF[GenreRows.PER_ROW];

        CardRow() {
            for (int i = 0; i < GenreRows.PER_ROW; i++) {
                focus[i] = new Spring(0.26f, 1, 0);
                rects[i] = new RectF();
            }
        }
    }
    private RecentApps recents;
    private int zone = Z_SHELF;

    // Burn-in: where the drawn content rests this minute (BurnIn), in pixels.
    private int burnX, burnY;
    private int burnStep = -1;
    // How far past the screen's sides the top layer reaches (BurnIn.reach): a row of cards that runs off the edge is
    // drawn that much further, so a step away from that edge opens no gap there. 0 with the protection off.
    private int bleed;

    // Night look (like Apple's "Automatic" appearance): darker from sunset to sunrise, with a 2 s transition.
    private static final long NIGHT_MS = 2000;
    private boolean nightTarget;
    private float night, nightFrom;     // 0 = day, 1 = night
    private long nightAt;
    private final int[] glassNight = new int[Backdrop.GW * Backdrop.GH], frostNight = new int[Backdrop.FW * Backdrop.FH];
    private final int[] neutralGlassPx = new int[Backdrop.GW * Backdrop.GH], neutralFrostPx = new int[Backdrop.FW * Backdrop.FH];
    private boolean nightPair;          // the glass holds both photos (day and night), blended by `night`
    private Shader nightGradient;

    // At the top: tabs (0 to 2) and icon-only buttons (3 to 5); the three cards
    private int tab, topIndex, cardIndex;
    private int widgetIndex;    // with TalkBack on, the drawer's weather (0) or quotes (1) card can take the focus
    private List<Recs.Pick> cards = new ArrayList<>();
    // The three tabs, then the round buttons at the top right (up to HomeApps.MAX_TOP).
    private final Spring[] topFocus = new Spring[TABS + HomeApps.MAX_TOP];
    private final RectF[] topRects = new RectF[TABS + HomeApps.MAX_TOP];
    /** [custom] The top row's tabs and, last of them, Search, which opens its page on OK and is never the chosen tab. */
    private static final int TABS = 4, SEARCH = 3;
    /** [custom] The tabs and the corner buttons are icons; the selected one opens to its name (topRest: where each ends up). */
    private final Unfold unfold = new Unfold(TABS + HomeApps.MAX_TOP, TABS);
    private final RectF[] topRest = new RectF[TABS + HomeApps.MAX_TOP];
    private final float[] topNames = new float[TABS + HomeApps.MAX_TOP];   // how wide each name is
    private final String[] topLabels = new String[TABS + HomeApps.MAX_TOP];   // the names, cut when an input's is very long
    private int lastTab, lastButton = TABS;   // where each row's pill was last
    private boolean topRides;   // the pill came with the focus from elsewhere: it opens with its button
    private final Spring[] cardFocus = new Spring[Recs.MAX_CARDS];
    /** How open (wide) each card is: 1 for the one at cardIndex, 0 for the others; the widths always add up to the same. */
    /**
     * [custom] Card focus: Grow, as Stremio Origin's: where the open card is, in cards (1.4: going from the second to the
     * third). Two neighbours share one card's worth of width between them, and the row scrolls by the same number, so the
     * edges hold still while the width passes from one to the other.
     */
    private final Spring unitAt = new Spring(0.3f, 1, 0);
    /** 1 while the focus is on the cards: elsewhere the row is plain posters, none open. */
    private final Spring unitOpen = new Spring(0.3f, 1, 0);
    /** Picks per tab (Prefs.cards()), read when the cards update, not on every frame. */
    private int cardSlots = 3;
    /** [custom] Prefs.cardHighlight(), read with cardSlots: the focused card keeps its size and gets a ring. */
    private boolean cardHighlight = true;
    /** The row scrolls in whole cards: the focused one stays among the first three. */
    // [custom] One white pill for the tabs, one for the corner buttons, one for the drawer: it travels with the focus.
    private final Glide tabPill = new Glide(Unfold.OUT, Unfold.MS), buttonPill = new Glide(Unfold.OUT, Unfold.MS), drawerPill = new Glide();
    private final Glide.Pace pace = new Glide.Pace();
    private final Spring cardsIn = new Spring(0.3f, 1, 0);   // a new tab's cards slide in from its side (1: just switched)
    private int cardsFrom;
    private final Spring cardScroll = new Spring(0.28f, 1, 0);
    // Settings > Top of the screen: the picks (above), what you were watching in your apps (a row of 16:9 cards that
    // scrolls, Z_WATCH) or nothing. Its texts are measured once per list and its pictures decoded once (WatchArt), so
    // drawing the row costs no more than the picks.
    private String topMode = Prefs.TOP_PICKS;
    private List<WatchNext.Item> watching = new ArrayList<>();
    private final Spring[] watchFocus = new Spring[WatchNext.MAX];
    private final Spring watchScroll = new Spring(0.28f, 1, 0);
    private int watchIndex;
    private boolean watchAllowed = true;
    private boolean watchLoaded;   // read at least once: before that, no "nothing half-watched"
    private String[] watchTitles, watchMetas, watchLeft, watchRight, watchYear;   // [custom] the last three: the card's badges
    private float watchTextsK;
    private int watchTextsGen = -1;
    private LinearGradient watchSheen, watchRim;   // focus sheen and rim, made once per card size (not per frame)
    private float watchShaderW;
    private WatchArt watchArt;
    // Holding OK on a card: a small menu (hide it, open the app, cancel) on its own layer, drawn only while it shows.
    private static final float MENU_W = 720, MENU_PAD = 44, MENU_INSET = 16, MENU_ROW = 76, MENU_STEP = 80, MENU_R = 36;
    private final Spring menu = new Spring(0.26f, 0.86f, 0), menuPick = new Spring(0.24f, 1, 0);
    private final String[] menuOptions = new String[12];   // [custom] was 3: the Open with chooser, the app and folder menus
    /** [custom] Options in use (Continue Watching's menu has 3; the Open with chooser, its apps and Cancel). */
    private int menuCount = 3;
    /** [custom] The pick the Open with chooser is for (null for Continue Watching's menu), and the apps it lists. */
    private Recs.Pick menuOpenPick;
    /** [custom] A Continue Watching card's Open with chooser: the card (option 0 is its own app, then menuApps), else null. */
    private WatchNext.Item menuWatchSource;
    /** [custom] The All Apps app whose menu is open (Move, shelf, App info), or null. */
    private HomeApps.Item menuAppItem;
    /** [custom] Folders (phase 6): which of the app menus is open, and the open folder's state. */
    private static final int M_APP = 0, M_FOLDER_PICK = 1, M_FOLDER = 2, M_IN_FOLDER = 3, M_BULK = 4, M_FOLDER_BULK = 5,
            M_OPTIONS = 6, M_SHELF = 7;   // App options, and a held shelf app's menu
    // [custom] Select several: in All Apps (selecting) or in an open folder (folderSelecting), OK ticks apps and a
    // held OK opens what to do with them all. bulkPkgs: the apps a folder pick acts on (empty: the menu's one app).
    private boolean selecting, folderSelecting;
    private final java.util.Set<String> selected = new java.util.LinkedHashSet<>();
    private final List<String> bulkPkgs = new ArrayList<>();
    private final Paint checkFill = new Paint(Paint.ANTI_ALIAS_FLAG), checkLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int menuMode = M_APP;
    private final List<Folders.Folder> menuFolders = new ArrayList<>();
    private boolean folderOpen, folderHeld;
    /** [custom] Move inside a folder: the lifted app trades places with its neighbors; the order before, for Back. */
    private boolean folderAppMoving;
    private List<HomeApps.Item> folderMoveOrigin;
    private boolean folderPlain;   // [custom] Folder animation off: the folder's apps as their own page, nothing moves
    private HomeApps.Item folderItem;
    private final List<HomeApps.Item> folderApps = new ArrayList<>();
    private int folderIndex;
    private final RectF folderFrom = new RectF(), folderPanel = new RectF();
    private final Spring folderAnim = new Spring(0.42f, 0.84f, 0);   // [custom] unhurried, with a barely there overshoot
    private final Runnable folderHold = () -> { folderHeld = true; showInFolderMenu(); };
    /** [custom] The pick whose Love it / Not for me menu is open (Your taste), or null. */
    private Recs.Pick menuRatePick;
    /** [custom] All Apps: the focused app is lifted and the arrows move it; its order before, for Back. */
    private boolean appMoving;
    private List<HomeApps.Item> gridMoveOrigin;
    private final List<String[]> menuApps = new ArrayList<>();
    private final RectF menuPanel = new RectF();
    private final Set<String> hiddenNow = new HashSet<>();   // hidden this session (a reload already under way may not know)
    private boolean menuOpen;
    private Bitmap menuFrost;   // [custom] the screen behind the dialog, blurred (ScreenBlur), taken as it opens
    private BitmapShader menuFrostShader;
    private final Paint menuFrostPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private boolean menuFrostWait;
    // [custom] All Apps' background is the screen it was opened from, blurred and tinted as the panels' glass; an open
    // folder's panel is All Apps blurred. Both are kept for a return from an app, when there's nothing to copy.
    private boolean sheetFrosted, folderFrosted;
    private String folderFrostKey;
    private final Paint sheetFrostPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint folderFrostPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private Paint menuSheen, menuRim;   // [custom] the dialog panel's top sheen and rim (TV Status's look)
    private int menuIndex;
    private WatchNext.Item menuItem;
    private String menuTitle = "", menuSub = "";
    private float menuOptionsTop;
    private Paint menuTitlePaint, menuSubPaint, menuOptionPaint;
    private final RectF[] cardRects = new RectF[Recs.MAX_CARDS];
    private final List<HomeApps.Item> lightButtons = new ArrayList<>();
    private Paint lTitle, lTab, lTabOn, lCardTitle, lCardMeta, lQuote, lTip, lDate, lClock, lWeather, lClockQuote;
    /** [custom] Prefs.titleClock: the time as the top title and the weather after it; its line, made per weather update. */
    private boolean titleClock = true;
    private Paint lBadge;   // [custom] the rating badge's text
    private long titleWeatherAt = -1;
    private int titleWeatherPrefs = -1;
    private Shader lightGradient;
    // Continue Watching: the background takes the focused card's colour (worked out once per picture, WatchArt), easing
    // from one to the next. Drawn as a plain fill under a fixed shade, so a colour change creates nothing per frame.
    // Until the first picture's colour is in (a cold start reads the list and the pictures), the tint is a cool grey,
    // so the background and the glass already look as they will and only ease to the card's colour.
    private static final int TINT_WAIT = 0xFF8C93A0;
    private Shader tintShade;
    private int tintFrom = TINT_WAIT, tintTo = TINT_WAIT;
    private boolean tinted;   // a card's colour is in (else TINT_WAIT)
    private final Spring tintMix = new Spring(0.7f, 1f, 1);
    // The glass (shelf, drawer) reads that same colour: two flat images blended while it eases (Android 13+, where the
    // glass reads images), so nothing is made per frame. On older TVs the glass is a flat fill of glassLight().
    private int[] tintGlassPx;
    private boolean glassEasing;

    // Shelf
    private List<HomeApps.Item> shelf = new ArrayList<>();
    private Spring[] tileFocus = new Spring[0];
    private RectF[] tileRects = new RectF[0];
    private final Map<String, Bitmap> crispLogos = new HashMap<>();   // logos already sized for the focused tile
    /** Each app's tile like its Apple TV icon: brand colors (top, bottom) and logo (0 = as is, 1 = white, 2 = dark). */
    private static final Map<String, int[]> TILE_STYLE = new HashMap<>();
    static {
        TILE_STYLE.put("netflix", new int[] {0xFF0A0A0A, 0xFF000000, 0});
        TILE_STYLE.put("youtube", new int[] {0xFF1C1C1E, 0xFF09090A, 0});
        TILE_STYLE.put("globoplay", new int[] {0xFFFF8A1F, 0xFFFF2D5A, 1});
        TILE_STYLE.put("prime", new int[] {0xFF2AA8FF, 0xFF0A68D4, 1});
        TILE_STYLE.put("disney", new int[] {0xFF173584, 0xFF08143F, 0});
        TILE_STYLE.put("max", new int[] {0xFF5C30E8, 0xFF221684, 0});
        TILE_STYLE.put("appletv", new int[] {0xFF1C1C1E, 0xFF000000, 0});
    }
    private final android.graphics.PorterDuffColorFilter whiteLogo =
            new android.graphics.PorterDuffColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN);
    private final RectF platterRect = new RectF();
    private int shelfIndex;
    /** The first app the shelf shows: with more apps than fit, it scrolls with the focus. */
    private int shelfFirst;
    private int recentVersion;   // Recent.version when the shelf was last put in "Last opened first" order
    private final int shelfVisible;

    // Moving shelf apps or top buttons: hold OK, then ← → move it, OK drops it, Back cancels. The
    // lifted tile wiggles; the others slide to their new places (each slot's x offset is a spring that returns to 0).
    private static final long HOLD_MS = 500, WIGGLE_MS = 300;
    private static final float LIFT_GROW = 0.08f, WIGGLE_DEG = 1.5f;
    private boolean reordering, reorderTop, reorderAnim, okHeld, holdArmed;
    private int orderRevision, pendingOrderSaves;
    private int liftIndex = -1;
    private long reorderAt;
    private float wiggle;
    private Spring[] tileSlide = new Spring[0];
    private final Spring[] topSlide = new Spring[HomeApps.MAX_TOP];
    private final Spring moveLift = new Spring(0.3f, 0.72f, 0);
    private List<HomeApps.Item> reorderOrigin;
    private final Runnable holdStart = () -> { if (this.okDown && this.holdArmed) hold(); };

    // Corner capsule
    private List<HomeApps.Item> statusItems = new ArrayList<>();
    private Spring[] statusFocus = new Spring[0];
    private RectF[] statusRects = new RectF[0];
    private final RectF capsuleRect = new RectF();
    private float capsuleInfoW;
    private int statusIndex;

    // Hero and background
    private List<Recs.Pick> picks = new ArrayList<>();
    private int pickIndex, heroSlide = 1;
    private Hero hero, heroFrom;
    private long heroFadeAt, bgFadeAt;
    private final Spring heroFocus = new Spring(0.28f, 0.85f, 0);
    private final RectF heroButton = new RectF();
    private Backdrop bgFrom, bgTo;     // null = gradient (no photo)
    private final int[] frostMix = new int[Backdrop.FW * Backdrop.FH];

    // Bottom drawer
    private List<HomeApps.Item> drawerItems = new ArrayList<>();
    private int drawerInputs;          // how many leading items are inputs (the rest are shortcuts)
    private int drawerHome;            // where the Home Assistant tiles start (the list's size without them)
    private int drawerBt;              // where the Bluetooth audio tiles start (drawerHome when there are none)
    private Spring[] drawerFocus = new Spring[0];
    private RectF[] drawerRects = new RectF[0];
    private final RectF weatherCard = new RectF(), quotesCard = new RectF();
    private final Spring drawer = new Spring(0.46f, 0.92f, 0);
    private boolean drawerOpen;
    private int drawerIndex;

    // "All Apps" sheet
    private List<HomeApps.Item> others = new ArrayList<>();
    private Spring[] gridFocus = new Spring[0];
    // [custom] All Apps' Move: the moved app and the ones it passes slide into their places, as on the shelf.
    private Spring[] gridSlideX = new Spring[0], gridSlideY = new Spring[0];
    /** [custom] The shelf's wiggle, for a lifted app in All Apps or a folder and for ticked apps (0 otherwise). */
    private float liftWiggle;

    private float wiggleAngle(boolean lifted) {
        return lifted ? liftWiggle : 0;
    }
    // [custom] An open folder's focus glides from app to app, and a moved app and its neighbor slide into their places.
    private final Spring[] folderFocus = new Spring[3 * F_COLUMNS], folderSlideX = new Spring[3 * F_COLUMNS],
            folderSlideY = new Spring[3 * F_COLUMNS];
    {
        for (int i = 0; i < folderFocus.length; i++) {
            folderFocus[i] = new Spring(0.26f, 1, 0);
            folderSlideX[i] = new Spring(0.3f, 0.82f, 0);
            folderSlideY[i] = new Spring(0.3f, 0.82f, 0);
        }
    }

    /** [custom] Points the folder's focus springs at folderIndex. */
    private void folderRetarget(boolean snap) {
        for (int i = 0; i < folderFocus.length; i++) {
            folderFocus[i].target = folderOpen && i == folderIndex ? 1 : 0;
            if (snap) folderFocus[i].snap(folderFocus[i].target);
        }
    }

    /** [custom] The app at `from` went to `to` and the ones between moved one place: each slides from where it was. */
    private void folderShift(int from, int to) {
        int step = to > from ? 1 : -1;
        for (int j = from; j != to; j += step) slideFrom(j, j + step);   // the app now at j was at j + step
        slideFrom(to, from);
    }

    private void slideFrom(int now, int was) {
        folderCell(was, gridCell);
        float wx = gridCell.left, wy = gridCell.top;
        folderCell(now, gridCell);
        folderSlideX[now].snap(wx - gridCell.left);
        folderSlideY[now].snap(wy - gridCell.top);
        folderSlideX[now].target = folderSlideY[now].target = 0;
    }

    private String[] gridLabels;
    private final Spring sheet = new Spring(0.38f, 0.9f, 0);
    private final Spring scroll = new Spring(0.34f, 1f, 0);
    private final RectF focusedCell = new RectF();
    private boolean sheetOpen, shelfEdited;
    private int gridIndex;
    private long toggledAt;

    // Toasts
    private final ArrayDeque<String> toasts = new ArrayDeque<>();
    private StaticLayout toast;
    private String toastText;   // [custom] what `toast` says
    private long toastAt;

    // Frames
    private boolean running, tilesDirty, statusDirty, heroDirty, drawerDirty, gridDirty, motionDirty = true;
    private boolean drawerWasMoving, idle;
    private long lastNanos, resumedAt, lastStep;
    private static final long BURST_MS = 1500;
    private int w, h;
    private float k = 1;
    private String clockText = "", dateText = "", weatherLine = "";
    /** "Off in 42 min" next to the round buttons while the sleep timer runs (Settings > Sleep Timer); "" otherwise. */
    private String sleepText = "";
    private float smallClockW, smallClockCap;   // the small clock's width as the top buttons were laid out; 0 while it doesn't show
    // The weather beside the small clock ("☾ 19°  23:55"): measured with it, drawn without measuring. "" without weather.
    private String smallTemp = "", smallSymbol = "";
    private float smallSymbolW, smallTempW;
    private long weatherLineAt = -1;
    private int weatherLinePrefs = -1;
    private String weatherLineLanguage = "";
    private long clockMinute = -1;
    private boolean okDown, backDown;
    private float touchX, touchY;
    private final RectF hitBox = new RectF();   // the mouse's hit tests (menu rows, Continue Watching cards)

    private Paint labelPaint, metaPaint, clockPaint, buttonPaint, capsuleText, tipPaint, quotePaint, staleQuote;
    private Paint lSmallClock;
    private Paint rowTitle, drawerLabel, cardTitle, cardText, cardDim, cardDimRight, rainPaint, bigTemp, hourPaint, hourTemp, dayLow;
    private Paint pricePaint, changePaint, sheetTitle;
    private TextPaint titlePaint, gridLabel, toastPaint;
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowSoft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowDeep = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Shadows shadows = new Shadows();
    private final Matrix imageMatrix = new Matrix();
    private final Paint imageFill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint freshDot = new Paint(Paint.ANTI_ALIAS_FLAG);   // [custom] All Apps: installed today
    private int gridDim = 0x99FFFFFF;   // [custom] an app's name in All Apps when not focused (High contrast: brighter)
    { freshDot.setColor(0xFF5AA9FF); }
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tileFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmp = new RectF(), cell = new RectF(), screen = new RectF();
    private final TextPaint fitPaint = new TextPaint();
    private final RectF gridCell = new RectF();
    private LinearGradient[] tileShaders = new LinearGradient[0];
    private LinearGradient tileGlow, cardSheen;
    private float tileShaderH, cardSheenH;
    private LinearGradient[] lightSheens = new LinearGradient[0], lightRims = new LinearGradient[0];
    private android.graphics.ColorFilter veilFilter;
    private float veilAmount = -1;
    private int veilColor;
    private HomeData.Weather textWeather;
    private long textPricesAt = -1, textMinute = -1, textRainMinute = -1;
    private int textPrefs = -1;
    private boolean clock24;
    private String textLanguage;
    private String weatherTitle, nowTemp, highLow, rainText, sunriseText, sunsetText, staleText;
    private final String[] hourText = new String[6], hourTempText = new String[6];
    private final String[] dayText = new String[5], dayMaxText = new String[5], dayMinText = new String[5];
    private boolean textDays;   // the weather card shows the next days (Home Settings → Forecast) and has them
    private final String[] priceText = new String[HomeData.COINS.length], changeText = new String[HomeData.COINS.length];

    /** What the hero shows: a recommendation or, without any, the date, the time and the weather. */
    private static final class Hero {
        String label = "", title = "", meta = "";
        boolean clock, button;
        int dots, dot;

        boolean sameText(Hero o) {
            return o != null && clock == o.clock && label.equals(o.label) && title.equals(o.title) && meta.equals(o.meta);
        }
    }

    /** One layer of the screen. It draws in full-screen coordinates: the glass needs each pixel's real position. */
    private final class Layer extends View {
        private final int kind;
        final AccentPaint.Sweep sweep = new AccentPaint.Sweep();   // [custom] the streak over this layer's selected item

        Layer(Context c, int kind) {
            super(c);
            this.kind = kind;
        }

        @Override protected void onDraw(Canvas c) {
            if (labelPaint == null) return;
            c.translate(-getLeft(), -getTop());
            // The layer may be shifted (bottom drawer): the glass reads the background from where it really is. The
            // drawer and the top buttons are always drawn as if resting in place (they are only visible there and are
            // not redrawn while they move).
            scene.setOffset(0, kind == DRAWER || kind == STATUS ? 0 : getTranslationY());
            shadows.dither = dark() > 0.5f;
            accent.sweep = sweep;   // [custom]
            sweep.begin();
            switch (kind) {
                case SKY: drawSky(c); break;
                case HERO: drawLightTop(c); break;
                case ROWS: drawRows(c); break;   // [custom]
                case STATUS: drawLightButtons(c); break;
                case PLATTER: drawPlatter(c); break;
                case TILES: drawTiles(c); break;
                case DRAWER: drawDrawer(c); break;
                case SHEET: drawSheet(c); break;
                case MENU: drawFolder(c); drawMenu(c); break;   // [custom] drawFolder: the open folder, under its menu
                case RECENT: if (recents != null) recents.draw(c, w, h); break;
                default: drawToast(c); break;
            }
            sweep.end();   // [custom]
            if (sweep.moving) wake();
            scene.setOffset(0, 0);
        }
    }

    private final Runnable reloadSoon = this::reload;
    /** The debounced reload as one stable instance: the field above runs reload() straight away, which is not what
     *  a caller on the CVTE read thread may do. */
    private final Runnable askReload = this::reloadSoon;
    /** The generation of the CVTE rows (#577) the drawer and the top buttons were built from, compared with the
     *  firmware's on resume and at each reload: rows that arrived while the screen was away still get drawn.
     *  Written and read on the main thread only. */
    private int cvteGenDrawn;
    private static final long APPS_MAX_AGE_MS = 15 * 60_000;
    private final LauncherApps launcherApps;
    private boolean appsStale = true;
    private int appsVersion, appsGeneration;
    private long appsAt;

    private final TvInputManager.TvInputCallback inputCallback = new TvInputManager.TvInputCallback() {
        @Override public void onInputStateChanged(String inputId, int state) { reloadSoon(); }
        @Override public void onInputAdded(String inputId) { reloadSoon(); }
        @Override public void onInputRemoved(String inputId) { reloadSoon(); }
    };

    private void reloadSoon() {
        handler.removeCallbacks(reloadSoon);
        handler.postDelayed(reloadSoon, 500);
    }

    // Apps write Watch Next as they go to the background, often a second after Home brought us back (#579): while
    // Continue Watching shows, a change there reads the row again, once per burst.
    private final ContentObserver watchObserver = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) {
            if (!running || watchPending) return;
            watchPending = true;
            handler.postDelayed(watchSoon, 1000);
        }
    };
    private final Runnable watchSoon = this::reloadWatching;
    private boolean watchObserved, watchPending;

    private void observeWatch(boolean on) {
        if (on == watchObserved) return;
        ContentResolver cr = getContext().getContentResolver();
        try {
            if (on) cr.registerContentObserver(TvContract.WatchNextPrograms.CONTENT_URI, true, watchObserver);
            else cr.unregisterContentObserver(watchObserver);
            watchObserved = on;
        } catch (RuntimeException e) {   // the row is still read at every Home, as before
            AppLog.w("continue watching observer: " + e.getMessage());
        }
    }

    private void reloadWatching() {
        watchPending = false;
        if (!running) return;
        final Context c = getContext().getApplicationContext();
        LOADER.execute(() -> {
            final boolean allowed = WatchNext.allowed(c);
            final List<WatchNext.Item> w = WatchNext.load(c);
            handler.post(() -> {
                if (running && topMode.equals(Prefs.TOP_CONTINUE)) setTopContent(Prefs.TOP_CONTINUE, w, allowed);
            });
        });
    }

    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
            setNetwork(caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? 2
                    : caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? 1 : 0);
        }

        @Override public void onLost(Network network) {
            setNetwork(0);
        }
    };

    /** Wi-Fi or Ethernet, for the icon at the top; none when the TV has no network. */
    private void setNetwork(int type) {
        if (type == network) return;
        network = type;
        status.invalidate();
    }

    /** [custom] perf-panels.sh opens and closes All Apps, a folder and the panels without sending a key (adb's shell only: DUMP). */
    static final String PERF = "io.freemytv.PERF";
    private final BroadcastReceiver perf = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String step = String.valueOf(intent.getStringExtra("do"));
            if (step.startsWith("title ")) return;   // TitleActivity's
            String result = perfStep(step);
            if (isOrderedBroadcast()) setResultData(result);
        }
    };

    private String perfStep(String step) {
        if (step.equals("hold")) {   // hold OK on a pick
            if (zone != Z_GENRE) zone = Z_CARDS;
            if (Prefs.titlePage() && canRate()) hold();
            return menuOpen ? "menu open" : "no menu";
        }
        if (step.equals("title")) {   // OK on a pick, or on a Continue Watching card after "next row"
            if (zone != Z_CARDS && zone != Z_GENRE && zone != Z_WATCH) zone = Z_CARDS;
            activate();
            return "title";
        }
        if (step.equals("next row") || step.equals("previous row")) {   // the rows under the shelf, as an arrow would
            if (!rowsActive() || sheetOpen || drawerOpen) return "no row";
            boolean down = step.equals("next row");
            if (currentSection() < 0) zone = Z_SHELF;
            if (down ? currentSection() < sections() - 1 : currentSection() >= 0) moveRows(down ? 1 : -1);
            return "row " + currentSection();
        }
        if (zone == Z_GENRE && step.endsWith(" card")) {
            moveGenre(step.equals("next card") ? 1 : -1);
            return "card " + genreItem[genreSection];
        }
        if (step.equals("next card") || step.equals("previous card")) {   // the picks, as an arrow would
            int to = cardIndex + (step.equals("next card") ? 1 : -1);
            if (!picksMode() || to < 0 || to >= cards.size()) return "no card";
            zone = Z_CARDS;
            cardIndex = to;
            retarget(false);
            return "card " + to;
        }
        if (step.startsWith("accent:")) {   // "accent:magma:2": Home Settings' Accent color and Accent tint, to look at them
            String[] at = step.split(":");
            if (at.length != 3 || !java.util.Arrays.asList(Gradients.CHOICES).contains(at[1]) || !at[2].matches("[0-3]")) return "accent:" + Prefs.accent() + ":" + Prefs.accentTint();   // what it is now
            Prefs.setAccent(at[1]);
            Prefs.setAccentTint(Integer.parseInt(at[2]));
            readAccent();
            heroDirty = statusDirty = tilesDirty = drawerDirty = true;
            platter.invalidate();
            rowsLayer.invalidate();
            wake();
            return step + " " + Prefs.accentDealt();
        }
        if (step.equals("drawer")) {
            if (drawerOpen) reset(false); else openDrawer();
            return drawerOpen ? "drawer open" : "drawer closed";
        }
        if (step.startsWith("top:")) {   // "top:3": the focus on a tab (0 to 3) or a corner button, to see it open
            int i = step.matches("top:[0-9]{1,2}") ? Integer.parseInt(step.substring(4)) : -1;
            if (i < 0 || i >= TABS + lightButtons.size() || i < TABS && !picksMode()) return "no such button";
            zone = Z_TOP;
            topIndex = i;
            if (i < SEARCH) focusTab(i);
            retarget(false);
            return "top " + topLabels[i];
        }
        if (step.equals("search")) {
            openSearch(topRects[SEARCH]);
            return "search opening";
        }
        if (step.equals("all")) {
            showAllApps();
            return sheetOpen ? "all open" : "all closed";
        }
        if (step.equals("folder")) {
            if (folderOpen) {
                closeFolder();
                return "folder closed";
            }
            if (!sheetOpen) return "all apps not open";
            for (int i = 0; i < others.size(); i++) {
                if (others.get(i).kind != HomeApps.FOLDER) continue;
                if (gridIndex != i) {   // the tile has to be drawn with the focus first: ask again
                    gridIndex = i;
                    retargetGrid(false);
                    return "folder focused";
                }
                openFolder(others.get(i), focusedCell);
                return "folder open";
            }
            return "no folder";
        }
        if (step.startsWith("page:")) {   // "page:<group, -1 for the top>:<row>": a Home Settings page, to look at it
            String[] at = step.split(":");
            if (at.length != 3) return "page:group:row";
            try {
                SettingsActivity.perfPage = new int[] {Integer.parseInt(at[1]), Integer.parseInt(at[2])};
            } catch (NumberFormatException e) {
                return "page:group:row";
            }
            step = "settings";
        }
        if (step.equals("settings") || step.equals("status")) {
            final boolean status = step.equals("status"), dark = night >= 0.5f;
            ScreenBlur.capture(activity, handler, b -> {
                if (status) TvStatusActivity.setBackdrop(b, dark); else SettingsActivity.setBackdrop(b, dark);
                activity.startActivity(new Intent(activity, status ? TvStatusActivity.class : SettingsActivity.class));
            });
            return step + " opening";
        }
        return "unknown step";
    }

    private final BroadcastReceiver deviceCallback = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            updateDevices();
        }
    };

    /** The drive broadcasts, in a filter of their own (see startStatus). */
    private final BroadcastReceiver mediaCallback = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            updateDevices();
        }
    };

    /**
     * Bluetooth (when something is connected) and a USB drive, for the icons at the top. Only the audio profiles count:
     * a Bluetooth remote is always connected, and its HID connection would keep the icon on for good. The queries go to
     * LOADER: a Bluetooth remote that reconnects on the first key press after a while would otherwise pay for the
     * profile states, the storage volumes and the binder calls on that very press.
     */
    private void updateDevices() {
        LOADER.execute(() -> {
            boolean bt = false;
            try {
                if (bluetooth != null && bluetooth.isEnabled()) {
                    bt = bluetooth.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
                            || bluetooth.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED;
                }
            } catch (RuntimeException ignored) {
            }
            boolean drive = false;
            try {
                StorageManager sm = (StorageManager) getContext().getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    for (StorageVolume v : sm.getStorageVolumes()) {
                        // Only a mounted one: #192's unmounted drive doesn't show.
                        if (v.isRemovable() && Environment.MEDIA_MOUNTED.equals(v.getState())) {
                            drive = true;
                            break;
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }
            boolean btOn = bt, driveOn = drive;
            handler.post(() -> setDevices(btOn, driveOn));
        });
    }

    private void setDevices(boolean bt, boolean drive) {
        if (bt == bluetoothConnected && drive == usbConnected) return;
        bluetoothConnected = bt;
        usbConnected = drive;
        status.invalidate();
    }

    /** Reads the icons' state and listens for changes only while the setting is on (nothing runs with it off). */
    private void startStatus() {
        if (!Prefs.statusIcons()) return;
        updateDevices();
        // The registration hands the current network over at once, so the first read is this callback. With no
        // network at all it hands nothing, and the icon would keep the one from before the pause (Wi-Fi turned off).
        if (connectivity != null && !networkRegistered) {
            try {
                if (connectivity.getActiveNetwork() == null) setNetwork(0);
                connectivity.registerDefaultNetworkCallback(networkCallback, handler);
                networkRegistered = true;
            } catch (RuntimeException ignored) {
            }
        }
        if (!devicesRegistered) {
            IntentFilter f = new IntentFilter();
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            f.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
            f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
            // Headphones connect their link first and the audio a moment later; with a Bluetooth remote already
            // connected the adapter's own state doesn't change then, so the profiles' broadcasts say it.
            f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
            f.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
            f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
            f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
            try {
                if (Build.VERSION.SDK_INT >= 33) getContext().registerReceiver(deviceCallback, f, Context.RECEIVER_NOT_EXPORTED);
                else getContext().registerReceiver(deviceCallback, f);
                devicesRegistered = true;
            } catch (RuntimeException ignored) {
            }
        }
        // A mounted drive's broadcast carries a file:// URI: in the same filter as the Bluetooth actions it would make
        // those never match (they have no data), so it gets a filter of its own.
        if (!mediaRegistered) {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_MEDIA_MOUNTED);
            f.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
            f.addAction(Intent.ACTION_MEDIA_EJECT);
            f.addAction(Intent.ACTION_MEDIA_REMOVED);
            f.addDataScheme("file");
            try {
                if (Build.VERSION.SDK_INT >= 33) getContext().registerReceiver(mediaCallback, f, Context.RECEIVER_NOT_EXPORTED);
                else getContext().registerReceiver(mediaCallback, f);
                mediaRegistered = true;
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void stopStatus() {
        if (connectivity != null && networkRegistered) {
            try {
                connectivity.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
            }
            networkRegistered = false;
        }
        if (devicesRegistered || mediaRegistered) {
            // Registered once per filter, so unregistered once per filter.
            if (devicesRegistered) {
                try {
                    getContext().unregisterReceiver(deviceCallback);
                } catch (RuntimeException ignored) {
                }
                devicesRegistered = false;
            }
            if (mediaRegistered) {
                try {
                    getContext().unregisterReceiver(mediaCallback);
                } catch (RuntimeException ignored) {
                }
                mediaRegistered = false;
            }
        }
    }

    /** What an empty Continue Watching row says, painted and spoken: nothing there, or the permission is missing. */
    private String emptyWatchText() {
        return watchAllowed ? Ui.tr("Nothing half-watched in your apps.")
                : Ui.tr("Missing permission: pick Continue Watching again in Home Settings.");
    }

    /** The line under a row with cards: the missing permission (the other apps' titles are hidden while Plex's show). */
    private String watchNote() {
        return watchAllowed ? null : emptyWatchText();
    }

    /** What TalkBack reads below the cards (WATCH_NOTE): the empty row's text, or watchNote. */
    private String spokenWatchNote() {
        if (!watching.isEmpty()) return watchNote();
        return watchLoaded ? emptyWatchText() : null;
    }

    /** Plex brought a new list (on its own thread): Continue Watching is read again. */
    private final Runnable plexChanged = () -> handler.post(() -> { if (running) reload(); });

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            updateBurn();
            wake();
            playing.start();   // the listener allowed after the screen showed (a no-op once watching)
            data.refreshIfStale();
            recs.refreshIfStale();
            genreRows.refreshIfStale();   // [custom]
            if (Prefs.topContent().equals(Prefs.TOP_CONTINUE)) Plex.refreshIfStale(getContext());   // a minute at most
            checkNotices();
            checkNews();   // [custom]
            updatePalette();
            checkNight(true);
            updatePicks();      // new ones every hour
            updateSleep();
            handler.postDelayed(this, 15_000);
        }
    };

    HomeView(Activity a) {
        super(a);
        activity = a;
        Ui.lite = Prefs.performance();   // [custom] Performance mode (settings restart the home screen)
        Ui.contrast = Prefs.highContrast();   // [custom] High contrast
        ringW = Prefs.thickFocus() ? 9 : 4;   // [custom] Thick focus frame
        gridDim = Ui.contrast ? 0xE6FFFFFF : 0x99FFFFFF;
        data = HomeData.get(a);
        recs = Recs.get(a);
        genreRows = new GenreRows(a, recs, this);   // [custom]
        for (int r = 0; r < GenreRows.MAX_ROWS; r++) {
            genreRow[r] = new CardRow();
        }
        playing = new NowPlaying.Watch(a, this::onPlaying);
        click = new Click(a);
        shelfVisible = HomeApps.shelfVisible(a);
        ui = a.getSharedPreferences("home-ui", Context.MODE_PRIVATE);
        tvInputs = (TvInputManager) a.getSystemService(Context.TV_INPUT_SERVICE);
        connectivity = (ConnectivityManager) a.getSystemService(Context.CONNECTIVITY_SERVICE);
        BluetoothManager bm = (BluetoothManager) a.getSystemService(Context.BLUETOOTH_SERVICE);
        bluetooth = bm == null ? null : bm.getAdapter();
        launcherApps = (LauncherApps) a.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        try {
            if (launcherApps != null) launcherApps.registerCallback(packages, handler);
        } catch (RuntimeException e) {   // some projectors (Rockchip rk3566 HY300) ship without the launcherapps service
            AppLog.w("no app-change callback: " + e.getMessage());
        }
        setFocusable(true);
        sky = new Layer(a, SKY);
        heroLayer = new Layer(a, HERO);
        status = new Layer(a, STATUS);
        platter = new Layer(a, PLATTER);
        tiles = new Layer(a, TILES);
        drawerLayer = new Layer(a, DRAWER);
        sheetLayer = new Layer(a, SHEET);
        toastLayer = new Layer(a, TOAST);
        menuLayer = new Layer(a, MENU);
        recentLayer = new Layer(a, RECENT);
        rowsLayer = new Layer(a, ROWS);   // [custom]
        // Hardware layers on the GPU: only the one that changed is redrawn; moving, fading and scaling stay cheap.
        // Not on Android 8 to 11: on older GPUs (a Mi Box 3's Mali-450) redrawing and compositing a big layer on every
        // frame cost more than drawing straight to the screen (measured: focus on the picks 33 → 12 ms a frame, the
        // drawer 19 → 17 ms).
        for (View v : new View[] {heroLayer, status, platter, tiles, drawerLayer, sheetLayer}) v.setLayerType(Ui.LEGACY ? LAYER_TYPE_NONE : LAYER_TYPE_HARDWARE, null);
        for (View v : new View[] {sky, heroLayer, status, platter, tiles, rowsLayer, drawerLayer, sheetLayer, menuLayer, toastLayer, recentLayer}) {   // [custom] rowsLayer
            v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   // TalkBack reads the items (Spoken)
            addView(v);
        }
        glowLayers = new Layer[] {heroLayer, status, tiles, rowsLayer, drawerLayer, sheetLayer, menuLayer, recentLayer};   // [custom]
        setContentDescription("Free My TV Enhanced");
        recentLayer.setVisibility(INVISIBLE);
        drawerLayer.setVisibility(INVISIBLE);
        rowsLayer.setVisibility(INVISIBLE);   // [custom]
        menuLayer.setVisibility(INVISIBLE);
        for (int i = 0; i < topFocus.length; i++) {
            topFocus[i] = new Spring(0.24f, 1, 0);   // [custom] no bounce, as the pill
            topRects[i] = new RectF();
            topRest[i] = new RectF();
        }
        for (int i = 0; i < topSlide.length; i++) topSlide[i] = new Spring(0.32f, 0.86f, 0);
        for (int i = 0; i < Recs.MAX_CARDS; i++) {
            cardFocus[i] = new Spring(0.26f, 1, 0);   // [custom] no bounce
            cardRects[i] = new RectF();
        }
        for (int i = 0; i < watchFocus.length; i++) watchFocus[i] = new Spring(0.26f, 1, 0);
        topMode = Prefs.topContent();
        watchArt = new WatchArt(a, () -> {
            heroDirty = true;
            updateTint();
            heroLayer.invalidate();
            wake();
        });
        setLightButtons(HomeApps.topButtons(null));
        AccentPaint.listen(a);   // [custom] Accent color
        scene.accent = accent;
        recs.setLight(true);
        recs.setBlur(Prefs.shownBlur(), !Prefs.cardHighlight());   // before anything asks for a backdrop
        checkNight(false);
        sheetLayer.setVisibility(INVISIBLE);
        scene.setMotion(0.6f, 0f);
        updatePalette();
        // First time: right away (a cold start opens with the apps already there); missing logos come from reload().
        setShelf(HomeApps.shelf(a, false));
        setStatusItems(statusList(a));
        HomeApps.whenCvteArrives(askReload);   // #577: the CVTE sources arrive after this first draw
        setDrawerItems(drawerList(a));
        cvteGenDrawn = HomeApps.cvteGeneration();
        readAccent();   // [custom]
    }

    // MARK: - [custom] Accent color (AccentPaint)

    private final AccentPaint accent = new AccentPaint();
    private boolean accentPoster;   // From the poster: it follows the pick on screen, and stays with the last one elsewhere
    private int posterFrom, posterTo = AccentPaint.poster;
    private long posterAt;          // when it started to change, 0: at rest

    /** Home Settings may have changed it, or the TV was off (Random). */
    private void readAccent() {
        accentPoster = Prefs.accent().equals(Gradients.POSTER);
        accent.setNight(night);
        accent.read();
        if (accentPoster && bgTo != null) followPoster(posterColour(bgTo));
        else if (accentPoster && tinted) followPoster(Accent.of(new int[] {tintTo}));
    }

    /** The accent among a photo's pixels: one in four is plenty. */
    private static int posterColour(Backdrop b) {
        int[] px = new int[b.frost.length / 4];
        for (int i = 0; i < px.length; i++) px[i] = b.frost[4 * i];
        return Accent.of(px);
    }

    private void followPoster(int colour) {
        if (colour == posterTo) return;
        posterFrom = AccentPaint.poster;
        posterTo = colour;
        posterAt = SystemClock.uptimeMillis();
        wake();
    }

    private boolean tickPoster(long up) {
        if (posterAt == 0) return false;
        float e = fadeEase(posterAt, up);
        AccentPaint.poster = Accent.mix(posterFrom, posterTo, e);
        accent.read();
        if (e >= 1) posterAt = 0;
        heroDirty = statusDirty = tilesDirty = drawerDirty = true;
        platter.invalidate();
        return true;
    }

    /** The streak over what's selected (`key`: which one on this layer, not 0). */
    private void glow(Canvas c, RectF r, float radius, int key, boolean selected) {
        if (selected) accent.glow(c, r, radius, key);
    }

    // MARK: - Lifecycle (called by HomeActivity)

    void resume() {
        if (running) return;
        running = true;
        HomeApps.whenCvteArrives(askReload);   // told again after a pause
        // Only a reload's own build advances the marker: burning it here would leave a pause inside the debounce
        // with the reload cancelled and nothing left to ask for. The generation rises once per process, so asking
        // again on every resume cannot loop.
        if (HomeApps.cvteGeneration() != cvteGenDrawn) askReload.run();
        checkNight(false);
        boolean h24 = Ui.h24();
        if (h24 != clock24) {   // 12/24 hours changed (the TV's or the Clock row's): the clock and the drawer's times again
            clock24 = h24;
            clockMinute = -1;
            textPrefs = -1;
        }
        long now = SystemClock.uptimeMillis();
        // Some remotes (Xiaomi's) send one Home press as a burst of 5 to 8, and each one pauses and resumes the home
        // screen: those after the first change nothing, so the lists are read only once.
        boolean again = resumedAt != 0 && now - resumedAt < BURST_MS;
        resumedAt = now;
        lastNanos = 0;
        lastStep = 0;
        data.addListener(this);
        recs.addListener(this);
        Plex.setListener(plexChanged);
        readAccent();   // [custom]
        recs.setBlur(Prefs.shownBlur(), !Prefs.cardHighlight());   // Home Settings may have changed it: the backdrops are built again
        data.refreshIfStale();
        recs.refreshIfStale();
        genreRows.refreshIfStale();   // [custom]
        Photos.importInbox(getContext(), ownReady);   // photos a computer just sent
        ImmichPhotos.syncIfDue(getContext(), ownReady);   // or a new choice from the Immich server, every 6 hours
        if (tvInputs != null) tvInputs.registerCallback(inputCallback, handler);
        observeWatch(Prefs.topContent().equals(Prefs.TOP_CONTINUE) && WatchNext.allowed(getContext()));
        startStatus();
        checkNews();   // [custom]
        getContext().registerReceiver(perf, new IntentFilter(PERF), android.Manifest.permission.DUMP, handler);   // [custom]
        handler.postDelayed(tick, 15_000);
        playing.start();
        checkNotices();
        hiddenNow.retainAll(Prefs.watchHidden());   // Home Settings may have shown the hidden ones again
        if (Prefs.shelfRecent()) reorderRecent();
        if (!again) reload();
        updatePalette();
        updatePicks();
        updateSleep();      // a timer just set in Settings shows at once, not at the next tick
        if (allAppsOnResume) {
            allAppsOnResume = false;
            if (!sheetOpen) frostSheet();   // [custom] the remote's Apps button comes this way too (a new intent pauses us)
            reset(false);
            openSheet();
        } else if (inputsOnResume) {
            inputsOnResume = false;
            reset(false);
            openInputs();
        } else if (sheetOpen && returnToSheet) {   // [custom] Back from an app opened in All Apps or a folder
            returnToSheet = false;
            restoreFolder();
        } else if (sheetOpen) {
            closeSheet();
        }
        sheet.snap(sheet.target);
        motionDirty = true;
        updateBurn();
        invalidateAll();
        idle = false;
        Choreographer.getInstance().postFrameCallback(this);
        spoken.readAgain();
    }

    void pause() {
        HomeApps.forgetCvteArrives(askReload);   // even a screen destroyed without ever running
        if (!running) return;
        running = false;
        Plex.setListener(null);
        handler.removeCallbacks(bgFollow);
        cancelReorder(true);
        if (recents != null) recents.closeNow();
        handler.removeCallbacks(holdStart);
        okHeld = holdArmed = false;
        closeFolder();        // [custom] never left open: closeMenu(true) hides the layer the folder is drawn on, and a
        folderAnim.snap(0);   // hidden folder still took every key, so the home screen looked frozen until Back
        closeMenu(true);
        Choreographer.getInstance().removeFrameCallback(this);
        handler.removeCallbacks(tick);
        handler.removeCallbacks(homeTick);
        handler.removeCallbacks(bluetoothTick);
        handler.removeCallbacks(reloadSoon);
        handler.removeCallbacks(watchSoon);
        watchPending = false;
        observeWatch(false);
        handler.removeCallbacks(bars);
        playing.stop();
        data.removeListener(this);
        recs.removeListener(this);
        if (tvInputs != null) tvInputs.unregisterCallback(inputCallback);
        stopStatus();
        getContext().unregisterReceiver(perf);   // [custom]
    }

    /** [custom] Memory is short and the home screen is hidden: drop what reloads by itself (the genre rows' images). */
    void trimHidden() {
        if (!running) genreRows.trimImages();
    }

    void destroy() {
        pause();
        try {
            if (launcherApps != null) launcherApps.unregisterCallback(packages);
        } catch (RuntimeException ignored) {
        }
        click.release();
        watchArt.close();   // its thread is shared: nothing is left running for this view
        genreRows.close();   // [custom] likewise: its loads publish nothing into this view
    }

    /**
     * Starting state (Home pressed while the home screen is showing): first app focused, the first tab at its first
     * pick, drawer and sheet closed.
     */
    void reset(boolean animated) {
        returnToSheet = false;   // [custom] Home (or any reset) starts from the top again
        returnFolderKey = null;
        wake();
        cancelReorder(!animated);
        closeMenu(!animated);
        if (recents != null) recents.close();   // Home closes Recent Apps too (twice opens it: HomeActivity)
        zone = Z_SHELF;
        shelfIndex = usualIndex();   // [custom] Usual app first (0 while it's off)
        cardIndex = 0;
        sheetOpen = false;
        drawerOpen = false;
        if (animated) {
            sheet.target = 0;
            drawer.target = 0;
            rows.target = 0;   // [custom]
        } else {
            sheet.snap(0);
            drawer.snap(0);
            rows.snap(0);      // [custom]
        }
        if (pickIndex != 0 && !picks.isEmpty()) {
            pickIndex = 0;
            updatePicks();
        }
        if (tab != 0) selectTab(0);
        retarget(!animated);
        motionDirty = true;
    }

    /** [custom] The shelf place of the app opened most at this time of day (UsualApp), else the first. */
    private int usualIndex() {
        String pkg = UsualApp.now(getContext());
        if (pkg != null) for (int i = 0; i < shelf.size(); i++) if (pkg.equals(shelf.get(i).pkg)) return i;
        return 0;
    }

    /** The round buttons at the top right (Settings > Top Buttons), with their names in the current language. */
    private void setLightButtons(List<HomeApps.Item> list) {
        if (reorderTop) cancelReorder(true);
        lightButtons.clear();
        lightButtons.addAll(list);
        if (zone == Z_TOP && topIndex >= TABS + lightButtons.size()) {
            topIndex = TABS - 1 + lightButtons.size();
            if (topIndex < TABS && !picksOn()) zone = Z_SHELF;   // without the picks the tabs can't hold focus
            retarget(true);
        }
        layoutLight();
        statusDirty = true;
    }

    /** The tab names, made again only when the language changes (they are drawn on every frame). */
    private static String[] tabs() {
        if (tabsGeneration != Ui.generation) {
            tabs = new String[] {Ui.tr("Explore"), Ui.tr("Movies"), Ui.tr("Shows"), Ui.tr("Search")};
            tabsGeneration = Ui.generation;
        }
        return tabs;
    }

    @Override public void onData() {
        wake();
        updatePalette();
        checkNight(true);
        layoutStatus();
        heroDirty = statusDirty = drawerDirty = true;
        platter.invalidate();
    }

    @Override public void onRecs() {
        wake();
        updatePicks();
        genreRows.refreshIfStale();   // [custom] the rows use the list's filter, known once it's made
    }

    /** [custom] New genre rows, or an image of theirs came: the rows shown, and their layer redrawn if it shows. */
    @Override public void onGenreRows() {
        updateGenreRows();
        if (rowsLayer.getVisibility() == VISIBLE) rowsLayer.invalidate();
    }

    @Override public void onGenreImage() {
        if (rowsLayer.getVisibility() != VISIBLE) return;
        rowsLayer.invalidate();
        wake();   // a photo that came late fades in
    }

    private void invalidateAll() {
        for (View v : new View[] {sky, heroLayer, status, platter, tiles, drawerLayer}) v.invalidate();
    }

    // MARK: - Size and layers

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        float kk = width / 1920f;
        measure(sky, width, height);
        bleed = BurnIn.reach(kk);
        measure(heroLayer, width + 2 * bleed, Math.round(790 * kk));
        // The icons at the top left need the whole width; with them off the layer keeps its old size (the corner buttons
        // only), so the GPU still composites a small layer.
        statusWide = Prefs.statusIcons() || Prefs.titleClock();   // [custom] the weather after the time is drawn there too
        measure(status, statusWide ? width : Math.round(1160 * kk), Math.round(240 * kk));
        // Sized to what they draw (the glass and its shadow; the grown tiles and their shadows): smaller layers are
        // cheaper for the GPU to composite on every frame of the drawer animation.
        measure(platter, width, Math.round(320 * kk));
        measure(tiles, width, Math.round(270 * kk));
        measure(drawerLayer, width, Math.round(600 * kk));
        measure(rowsLayer, width, Math.round((ROWS_H + GENRE_GAP + GenreRows.MAX_ROWS * GENRE_H) * kk));   // [custom] genre rows + Continue Watching
        measure(sheetLayer, width, height);
        measure(menuLayer, width, height);
        measure(toastLayer, width, Math.round(220 * kk));   // full width: a toast may sit right of a long title
        measure(recentLayer, width, height);
        setMeasuredDimension(width, height);
    }

    private static void measure(View v, int width, int height) {
        v.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l, height = b - t;
        float kk = width / 1920f;
        sky.layout(0, 0, width, height);
        place(heroLayer, -bleed, 0);
        place(status, statusWide ? 0 : width - status.getMeasuredWidth(), 0);
        place(platter, 0, Math.round(750 * kk));
        place(tiles, 0, Math.round(790 * kk));
        place(drawerLayer, 0, Math.round(470 * kk));
        place(rowsLayer, 0, Math.round(ROWS_AT * kk));   // [custom] below the screen until it comes up
        sheetLayer.layout(0, 0, width, height);
        menuLayer.layout(0, 0, width, height);
        sheetLayer.setPivotX(width / 2f);
        sheetLayer.setPivotY(height / 2f);
        place(toastLayer, 0, 0);
        recentLayer.layout(0, 0, width, height);
    }

    private static void place(View v, int x, int y) {
        v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
    }

    /**
     * Burn-in: what stays on screen (the clock, the tabs and cards, the shelf and the corner buttons) is drawn a few
     * pixels off its resting place, while the background stays. The layers cache their pixels, so moving them costs one
     * translation, not a redraw. The overlays (the drawer, All Apps, the menu, Recents) are not moved: they are open for
     * a moment and would leave an edge of the screen uncovered. Here and not in dispatchDraw, which only calls this for
     * the layers that are visible (a faded-out layer, and all of them under Recent Apps, are not drawn at all).
     */
    @Override protected boolean drawChild(Canvas c, View v, long time) {
        boolean still = (burnX != 0 || burnY != 0) && (v == heroLayer || v == status || v == platter || v == tiles
                || v == rowsLayer);   // [custom] Continue Watching's and the genre rows
        if (!still) return super.drawChild(c, v, time);
        int save = c.save();
        c.translate(burnX, burnY);
        boolean more = super.drawChild(c, v, time);
        c.restoreToCount(save);
        return more;
    }

    private void updateBurn() {
        int step = BurnIn.step();
        if (step == burnStep) return;
        burnStep = step;
        burnX = BurnIn.x(step, k);
        burnY = BurnIn.y(step, k);
        invalidate();   // the parent draws the layers: moving them changes its display list, not theirs
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        w = width;
        h = height;
        k = w / 1920f;
        burnStep = -1;
        updateBurn();
        screen.set(0, 0, w, h);
        scene.setSize(w, h);
        watchArt.setScale(k);
        watchArt.setTall(tallWatch());   // [custom]
        makePaints();
        gridLabels = null;
        clockMinute = -1;
        updateClock();
        Symbols.warm(getContext(), "bell", 26 * k);
        Symbols.warm(getContext(), "bedtime", 21 * k);   // the sleep timer's "Off in", at lQuote's size
        layoutShelf();
        layoutStatus();
        layoutDrawer();
        layoutLight();
        hero = null;
        heroFrom = null;
        // No photo yet (or none at all, in Continue Watching): the glass reads the plain background from the first frame.
        if (bgTo == null && bgFadeAt == 0) neutralGlass();
        updatePicks();
        motionDirty = true;
        wake();
    }

    private void makePaints() {
        labelPaint = Ui.text(Ui.medium, 25 * k, 0xC7FFFFFF);
        labelPaint.setLetterSpacing(0.1f);
        titlePaint = new TextPaint(Ui.text(Ui.displayMedium, 76 * k, 0xFFFFFFFF));
        titlePaint.setLetterSpacing(0.005f);
        metaPaint = Ui.text(Ui.medium, 29 * k, 0xD1FFFFFF);
        metaPaint.setLetterSpacing(0.014f);
        clockPaint = Ui.numbers(Ui.thin, 176 * k, 0xFFFFFFFF);
        clockPaint.setLetterSpacing(-0.01f);
        for (Paint p : new Paint[] {labelPaint, titlePaint, metaPaint, clockPaint}) p.setShadowLayer(22 * k, 0, 2 * k, 0x59000000);
        lTitle = Ui.text(Ui.displaySemibold, 76 * k, L_INK);
        lTitle.setLetterSpacing(0.004f);
        lBadge = Ui.text(Ui.semibold, 22 * k, 0xFFFFFFFF);   // [custom]
        lTab = Ui.text(Ui.medium, 30 * k, L_DIM);
        lTabOn = Ui.text(Ui.semibold, 30 * k, L_INK);
        lCardTitle = Ui.text(Ui.semibold, 31 * k, L_INK);
        lCardTitle.setLetterSpacing(0.012f);
        lCardMeta = Ui.text(Ui.medium, 25 * k, L_DIM);
        lQuote = Ui.numbers(Ui.regular, 21 * k, L_FAINT);
        lTip = Ui.text(Ui.semibold, 29 * k, L_INK);   // [custom] the names inside the open tabs and buttons
        lWeatherSub = Ui.text(Ui.medium, 25 * k, L_DIM);   // [custom] the high and low under the title line's weather
        lWeatherTemp = Ui.text(Ui.medium, 40 * k, L_INK);   // [custom] the degrees, bigger than the condition beside them
        lDate = Ui.text(Ui.semibold, 34 * k, L_DIM);
        lClock = Ui.numbers(Ui.light, 200 * k, L_INK);
        lClock.setLetterSpacing(-0.01f);
        lWeather = Ui.text(Ui.medium, 34 * k, L_DIM);
        lClockQuote = Ui.numbers(Ui.medium, 28 * k, L_DIM);
        lSmallClock = Ui.numbers(Ui.medium, 29 * k, L_INK);
        smallClockCap = Ui.cap(lSmallClock);
        lightGradient = tintShade = null;
        buttonPaint = Ui.text(Ui.semibold, 29 * k, INK);
        capsuleText = Ui.numbers(Ui.medium, 29 * k, 0xF2FFFFFF);
        tipPaint = Ui.text(Ui.semibold, 25 * k, 0xF2FFFFFF);
        tipPaint.setTextAlign(Paint.Align.CENTER);
        tipPaint.setShadowLayer(16 * k, 0, 1 * k, 0x99000000);
        // Quotes: a subtle detail, smaller and dimmer than the rest.
        quotePaint = Ui.numbers(Ui.regular, 21 * k, 0xB8FFFFFF);
        quotePaint.setShadowLayer(14 * k, 0, 1 * k, 0x99000000);
        staleQuote = Ui.text(Ui.medium, 21 * k, 0x99FFFFFF);
        staleQuote.setTextAlign(Paint.Align.RIGHT);
        rowTitle = Ui.text(Ui.semibold, 25 * k, 0xB3FFFFFF);
        drawerLabel = Ui.text(Ui.medium, 23 * k, 0xEBFFFFFF);
        drawerLabel.setTextAlign(Paint.Align.CENTER);
        cardTitle = Ui.text(Ui.semibold, 25 * k, 0xB3FFFFFF);
        cardText = Ui.text(Ui.medium, 29 * k, 0xF2FFFFFF);
        cardDim = Ui.numbers(Ui.medium, 23 * k, 0xADFFFFFF);
        rainPaint = Ui.numbers(Ui.medium, 23 * k, 0xFFFFFFFF);
        rainPaint.setTextAlign(Paint.Align.RIGHT);
        cardDimRight = Ui.text(Ui.medium, 21 * k, 0x99FFFFFF);
        cardDimRight.setTextAlign(Paint.Align.RIGHT);
        bigTemp = Ui.numbers(Ui.light, 100 * k, 0xFFFFFFFF);
        hourPaint = Ui.numbers(Ui.medium, 22 * k, 0xADFFFFFF);
        hourPaint.setTextAlign(Paint.Align.CENTER);
        hourTemp = Ui.numbers(Ui.medium, 26 * k, 0xF2FFFFFF);
        hourTemp.setTextAlign(Paint.Align.CENTER);
        dayLow = Ui.numbers(Ui.medium, 22 * k, 0xADFFFFFF);
        dayLow.setTextAlign(Paint.Align.CENTER);
        pricePaint = Ui.numbers(Ui.medium, 26 * k, 0xF2FFFFFF);
        pricePaint.setTextAlign(Paint.Align.RIGHT);
        changePaint = Ui.numbers(Ui.semibold, 21 * k, 0xFFFFFFFF);
        changePaint.setTextAlign(Paint.Align.CENTER);
        sheetTitle = Ui.text(Ui.displaySemibold, 40 * k, 0xFFFFFFFF);
        sheetTitle.setTextAlign(Paint.Align.CENTER);
        gridLabel = new TextPaint(Ui.text(Ui.medium, 24 * k, 0x99FFFFFF));
        gridLabel.setTextAlign(Paint.Align.CENTER);
        toastPaint = new TextPaint(Ui.text(Ui.medium, 26 * k, 0xF2FFFFFF));
        menuTitlePaint = Ui.text(Ui.semibold, 34 * k, L_INK);
        menuSubPaint = Ui.text(Ui.medium, 25 * k, L_DIM);
        menuOptionPaint = Ui.text(Ui.medium, 30 * k, L_INK);
        if (menuOpen) layoutMenu();
        shadow.setMaskFilter(new BlurMaskFilter(SHADOW_BLUR * k, BlurMaskFilter.Blur.NORMAL));
        shadowSoft.setMaskFilter(new BlurMaskFilter(12 * k, BlurMaskFilter.Blur.NORMAL));
        shadowDeep.setMaskFilter(new BlurMaskFilter(DEEP_BLUR * k, BlurMaskFilter.Blur.NORMAL));
        halo.setMaskFilter(new BlurMaskFilter(22 * k, BlurMaskFilter.Blur.NORMAL));
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(2 * k);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(2.5f * k);
        onPlaying();   // the line fits the new size; a title that came before the first layout bounces and is said now
    }

    // MARK: - Frames: 60 per second while something moves; nothing is redrawn when still

    @Override public void doFrame(long frameTimeNanos) {
        if (!running) return;
        float dt = lastNanos == 0 ? 1 / 60f : Math.min(0.05f, (frameTimeNanos - lastNanos) / 1e9f);
        lastNanos = frameTimeNanos;
        long up = SystemClock.uptimeMillis();

        settleWhileSliding();
        boolean tilesMoving = step(tileFocus, dt);
        boolean topReorderFrame = reorderTop && reorderAnim;
        if (reorderAnim) {
            boolean moving = stepReorder(dt, up);
            if (!topReorderFrame) tilesMoving |= moving;
        }
        boolean statusMoving = step(statusFocus, dt);
        boolean heroMoving = heroFocus.step(dt);
        boolean tabsMoving = false, topMoving = topReorderFrame;   // [custom] the tabs are on the hero layer, the buttons on the status one
        for (int i = 0; i < topFocus.length; i++) {
            if (!topFocus[i].step(dt)) continue;
            if (i < TABS) tabsMoving = true;
            else topMoving = true;
        }
        int pills = stepTopPills();
        tabsMoving |= (pills & 1) != 0;
        topMoving |= (pills & 2) != 0;
        boolean cardsMoving = step(cardFocus, dt) | unitAt.step(dt) | unitOpen.step(dt) | cardScroll.step(dt)
                | step(watchFocus, dt) | watchScroll.step(dt) | cardsIn.step(dt);
        boolean tintMoving = tintMix.step(dt);
        if (tintMoving) {
            sky.invalidate();
            platter.invalidate();   // the glass follows the background's colour
            heroDirty = true;       // the cards' text colours too
            statusDirty = true;     // and the corner buttons' glass, on the status layer
            if (glassEasing) scene.setGlassMix(tintMix.value);
        }
        statusMoving |= topMoving;
        heroMoving |= tabsMoving | cardsMoving | marqueeOn;
        marqueeOn = false;   // [custom] the next draw says again
        boolean drawerItemsMoving = step(drawerFocus, dt) | stepDrawerPill();
        boolean selMoving = selPop.step(dt);   // [custom]
        boolean gridMoving = step(gridFocus, dt) | scroll.step(dt) | selMoving;
        boolean drawerMoving = drawer.step(dt);
        boolean rowsMoving = rows.step(dt);   // [custom]
        boolean genreMoving = false;          // [custom]
        for (int r = 0; r < genreShown.size(); r++) genreMoving |= step(genreRow[r].focus, dt) | genreRow[r].at.step(dt) | genreRow[r].open.step(dt) | genreRow[r].scroll.step(dt);
        if (genreMoving) rowsLayer.invalidate();
        boolean sheetMoving = sheet.step(dt);
        boolean toastFading = tickToast(up);
        boolean heroFading = tickHeroFade(up);
        boolean bgFading = tickBackgroundFade(up);
        boolean nightMoving = tickNight(up);
        boolean accentMoving = tickPoster(up);   // [custom]
        for (Layer l : glowLayers) {
            if (!l.sweep.moving) continue;
            l.invalidate();
            accentMoving = true;
        }
        boolean menuMoving = menu.step(dt) | menuPick.step(dt);
        if (menuMoving || nightMoving && menuOpen) menuLayer.invalidate();
        else if (!menuOpen && !folderShown() && menuLayer.getVisibility() == VISIBLE) menuLayer.setVisibility(INVISIBLE);   // [custom] folderShown
        boolean folderMoving = folderAnim.step(dt) | step(folderFocus, dt) | step(folderSlideX, dt) | step(folderSlideY, dt);   // [custom]
        boolean lifting = appMoving || folderAppMoving || selecting || folderSelecting;   // [custom] the shelf's wiggle
        liftWiggle = lifting ? WIGGLE_DEG * (float) Math.sin(SystemClock.uptimeMillis() * (2 * Math.PI / WIGGLE_MS)) : 0;
        boolean gridSliding = step(gridSlideX, dt) | step(gridSlideY, dt);
        if (lifting || gridSliding) { sheetLayer.invalidate(); gridDirty = true; }
        if (folderAppMoving || folderSelecting) menuLayer.invalidate();
        folderMoving |= lifting || gridSliding;
        if (folderMoving || selMoving && folderSelecting) menuLayer.invalidate();
        boolean recentMoving = recents != null && recents.step(dt);
        if (recents != null) {
            if (recents.visible() != (recentLayer.getVisibility() == VISIBLE)) recentLayer.setVisibility(recents.visible() ? VISIBLE : INVISIBLE);
            if (recentMoving) recentLayer.invalidate();   // idle, the cards are drawn once
            setUnderRecents(recents.covering());
        }

        if (drawerMoving || sheetMoving || motionDirty || rowsMoving) updateMotion();   // [custom] rowsMoving
        if (rowsLayer.getVisibility() == VISIBLE && (heroMoving || heroDirty || bgFading)) rowsLayer.invalidate();   // [custom]
        // Opening and closing the drawer only moves the cached layers: redrawing the glass on every frame made the TV
        // drop frames (measured: ~50 ms of GPU per frame). The app tiles have no glass; the top buttons fade out as
        // they rise; the drawer is drawn resting in place; the glass shelf is redrawn once the drawer stops, so the
        // glass shows the background where it ended up.
        if (tilesMoving || tilesDirty) tiles.invalidate();
        if (statusMoving || statusDirty || bgFading) status.invalidate();
        if (heroMoving || heroDirty || heroFading) heroLayer.invalidate();
        if (drawerItemsMoving || drawerDirty || bgFading) drawerLayer.invalidate();
        if (gridMoving || gridDirty) sheetLayer.invalidate();
        if (drawerMoving || bgFading) sky.invalidate();
        if (bgFading || (drawerWasMoving && !drawerMoving)) platter.invalidate();
        drawerWasMoving = drawerMoving;
        tilesDirty = statusDirty = heroDirty = drawerDirty = gridDirty = motionDirty = false;
        if (updateClock()) {
            // 9:59 to 10:00 (or 12 to 24 hours): the small clock got wider or narrower, and the buttons follow.
            if (smallClockWidth() != smallClockW) layoutLight();
            layoutStatus();
            status.invalidate();
            if (hero != null && hero.clock) {
                refreshHero(false);
                heroLayer.invalidate();
            } else if (titleClock && !clockMode() && heroLayer != null) {
                heroLayer.invalidate();   // [custom] the time as the top title
            }
            if (clockMode()) heroLayer.invalidate();
        }

        // Busy: something is moving. [custom] An open sheet or drawer that has settled no longer counts: every key and
        // pointer event, and each menu, folder and toast, wakes the loop (wake), so a still panel costs one frame a
        // second, not sixty.
        boolean busy = tilesMoving || statusMoving || heroMoving || drawerItemsMoving || gridMoving || drawerMoving || rowsMoving || genreMoving || folderMoving || selMoving   // [custom] rowsMoving, genreMoving, folderMoving
                || menuMoving || sheetMoving || toastFading || heroFading || bgFading || nightMoving || tintMoving
                || recentMoving || accentMoving || toast != null || !toasts.isEmpty();
        idle = !busy;
        if (busy) Choreographer.getInstance().postFrameCallback(this);
        else Choreographer.getInstance().postFrameCallbackDelayed(this, 1000);
    }

    private final int[] underState = new int[9];
    private boolean underHidden;

    /** Recent Apps covers the screen: the layers below aren't drawn (on slower TVs they cost more than the cards). */
    private void setUnderRecents(boolean covered) {
        if (covered == underHidden) return;
        underHidden = covered;
        View[] under = {sky, heroLayer, status, platter, tiles, drawerLayer, sheetLayer, menuLayer, toastLayer};
        for (int i = 0; i < under.length; i++) {
            if (covered) {
                underState[i] = under[i].getVisibility();
                under[i].setVisibility(INVISIBLE);
            } else {
                under[i].setVisibility(underState[i]);
            }
        }
    }

    private void wake() {
        if (!running || !idle) return;
        idle = false;
        lastNanos = 0;
        Choreographer.getInstance().removeFrameCallback(this);
        Choreographer.getInstance().postFrameCallback(this);
    }

    /** [custom] The buttons that open or close, and the pill over the focused one: 1 while the tabs' move, 2 the corner's. */
    private int stepTopPills() {
        int moving = unfold.step(AnimationUtils.currentAnimationTimeMillis());
        if (moving != 0) layoutTop(topRects, unfold.open);
        boolean focused = !sheetOpen && zone == Z_TOP && topIndex < topRects.length;
        if (focused && topIndex < TABS) lastTab = topIndex;
        else if ((moving & 1) != 0) tabPill.place(topRects[lastTab]);   // left behind: it closes with its button as it fades
        if (focused && topIndex >= TABS) lastButton = topIndex;
        else if ((moving & 2) != 0) buttonPill.place(topRects[lastButton]);
        if (!focused) return moving;
        Glide pill = topIndex < TABS ? tabPill : buttonPill;
        if (topRides) pill.place(topRects[topIndex]);   // from elsewhere: it opens with its button
        else if (pill.step(topRest[topIndex])) moving |= topIndex < TABS ? 1 : 2;
        return moving;
    }

    private boolean stepDrawerPill() {
        if (sheetOpen || zone != Z_DRAWER || drawerIndex >= drawerItems.size() || drawerIndex >= drawerFocus.length) return false;
        if (!drawer.settled() || sum(drawerFocus, 0, drawerFocus.length) < 0.3f) drawerPill.place(drawerRects[drawerIndex]);   // no redraws while the drawer slides
        return drawerPill.step(drawerRects[drawerIndex]);
    }

    /** How visible a group's pill is: one item's focus fades out as fast as the next one's comes in. */
    private static float sum(Spring[] springs, int from, int to) {
        float s = 0;
        for (int i = from; i < to; i++) s += springs[i].value;
        return Ui.clamp(s);
    }

    private static boolean step(Spring[] springs, float dt) {
        boolean moving = false;
        for (Spring s : springs) moving |= s.step(dt);
        return moving;
    }

    /** Drawer and sheet: the layers' positions and opacity (without redrawing their content). */
    private void updateMotion() {
        float d = drawer.value, dc = Ui.clamp(d), s = Ui.clamp(sheet.value);
        float home = 1 - s, top = home * (1 - smoothstep(0, 0.32f, dc));
        float shift = SHIFT * k;
        float both = rowsActive() ? d * Ui.clamp(rows.value) : 0;   // [custom] a row and the drawer are both up
        float lift = -d * shift - rows.value * ROWS_LIFT * k - both * ROWS_UP * k;   // [custom] rows: the Continue Watching row
        show(heroLayer, top, lift);
        show(status, top, lift);
        show(platter, home, lift);
        show(tiles, home, lift);
        float ra = rows.value > 0.002f || dc > 0.002f && rowsActive() ? home : 0;   // [custom]
        rowsLayer.setAlpha(ra);
        rowsLayer.setTranslationY(lift);
        rowsLayer.setVisibility(ra > 0.002f ? VISIBLE : INVISIBLE);
        float da = home * smoothstep(0.1f, 0.6f, dc);
        drawerLayer.setTranslationY((1 - d) * shift + both * ROWS_DOWN * k);   // [custom] + both × ROWS_DOWN
        drawerLayer.setAlpha(da);
        drawerLayer.setVisibility(da > 0.002f ? VISIBLE : INVISIBLE);
        sheetLayer.setVisibility(s > 0.001f || sheetOpen ? VISIBLE : INVISIBLE);
        sheetLayer.setAlpha(s);
        float scale = 1.04f - 0.04f * s;
        sheetLayer.setScaleX(scale);
        sheetLayer.setScaleY(scale);
    }

    /**
     * While the drawer slides, the focus in the drawer, the hero and the capsule jumps instead of animating: the shelf's
     * focus alone is cheap over the sliding sky (10 ms a frame on a Realtek TCL), but a redraw of the drawer's cards or
     * of the hero on top of it took 35 to 45 ms of GPU there (most frames dropped when a key came during the slide).
     */
    private void settleWhileSliding() {
        if (drawer.settled()) return;
        if (settle(drawerFocus)) drawerDirty = true;
        if (settle(cardFocus) | settle(topFocus)) heroDirty = statusDirty = true;
        if (settle(statusFocus)) statusDirty = true;
        if (!heroFocus.settled()) {
            heroFocus.snap(heroFocus.target);
            heroDirty = true;
        }
    }

    private static boolean settle(Spring[] springs) {
        boolean moved = false;
        for (Spring s : springs) {
            if (s.settled()) continue;
            s.snap(s.target);
            moved = true;
        }
        return moved;
    }

    private static void show(View v, float alpha, float translationY) {
        v.setAlpha(alpha);
        v.setTranslationY(translationY);
        v.setVisibility(alpha > 0.002f ? VISIBLE : INVISIBLE);
    }

    private void updateSleep() {
        boolean here = Prefs.sleepShown() && !android.provider.Settings.canDrawOverlays(getContext());   // else SleepOverlay
        int left = here ? SleepTimer.minutesLeft(getContext()) : 0;
        String text = left == 0 ? "" : Ui.trf("Off in {time}", "time", SleepTimer.duration(left));
        if (text.equals(sleepText)) return;
        sleepText = text;
        statusDirty = true;
    }

    private boolean updateClock() {
        long now = System.currentTimeMillis();
        long minute = now / 60_000;
        if (minute == clockMinute || clockPaint == null) return false;
        clockMinute = minute;
        clockText = Ui.clock(now);
        dateText = Ui.date(now);
        return true;
    }

    private void updatePalette() {
        HomeData.Weather wx = data.weather;
        Shaders.sky(scene.palette, System.currentTimeMillis(), wx.sunrise, wx.sunset);
        scene.applyPalette();
    }

    // MARK: - Recommendations: hero and background

    private Recs.Pick currentPick() {
        return picks.isEmpty() ? null : picks.get(Math.min(pickIndex, picks.size() - 1));
    }

    /** This hour's picks: the cards and the background image (called when Recs notifies and every 15 s). */
    private void updatePicks() {
        if (labelPaint == null) return;
        updateCards();
    }

    private static boolean samePicks(List<Recs.Pick> a, List<Recs.Pick> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!Recs.key(a.get(i)).equals(Recs.key(b.get(i)))) return false;
        return true;
    }

    /**
     * Rebuilds the hero. With `animate`, a different title slides in while the previous one slides out; details that
     * arrive later (genre, runtime) just appear.
     */
    private void refreshHero(boolean animate) {
        Hero next = makeHero();
        if (next.sameText(hero) && hero.dots == next.dots && hero.dot == next.dot && hero.button == next.button) return;
        boolean other = hero != null && (hero.clock != next.clock || !hero.title.equals(next.title));
        if (animate && other) {
            heroFrom = hero;
            heroFadeAt = SystemClock.uptimeMillis();
        }
        boolean layoutChanged = hero == null || hero.clock != next.clock;
        hero = next;
        heroDirty = true;
        if (layoutChanged) layoutStatus();
    }

    private Hero makeHero() {
        Hero h = new Hero();
        Recs.Pick p = currentPick();
        if (p == null) {
            h.clock = true;
            h.label = Ui.date(System.currentTimeMillis()).toUpperCase(Ui.locale());
            return h;
        }
        h.label = Recs.periodLabel();
        h.title = p.title == null ? "" : p.title;
        h.meta = p.meta == null ? "" : p.meta;
        h.button = p.pkg != null;
        h.dots = picks.size();
        h.dot = pickIndex;
        return h;
    }

    /** ←/→ on the hero: the next (or previous) of this hour's picks. */
    private boolean browse(int dir) {
        if (picks.size() < 2) return false;
        int next = pickIndex;
        for (int i = 0; i < picks.size(); i++) {
            next = (next + dir + picks.size()) % picks.size();
            if (zone != Z_HERO || picks.get(next).pkg != null) break;
        }
        if (next == pickIndex) return false;
        pickIndex = next;
        heroSlide = dir;
        refreshHero(true);
        Backdrop b = pickBackdrop(currentPick());
        if (b != null) showBackdrop(b);
        spoken.focusMoved();
        return true;
    }

    /** The pick's backdrop, ready to go behind the screen; null while it's being made (onRecs comes back then). */
    private Backdrop pickBackdrop(Recs.Pick p) {
        Backdrop b = recs.backdrop(p);
        return b == null || !recs.sharpReady(p, b) ? null : b;
    }

    /** Swaps the background with a cross-fade (from one image to another, from the gradient to an image, or back). */
    private void showBackdrop(Backdrop b) {
        if (b == bgTo) return;
        long up = SystemClock.uptimeMillis();
        // In the middle of another swap, start from whichever is more visible.
        if (bgFadeAt == 0 || fadeEase(bgFadeAt, up) >= 0.5f) bgFrom = bgTo;
        bgTo = b;
        bgFadeAt = up;
        nightPair = false;
        if (b != null && accentPoster) followPoster(posterColour(b));   // [custom]
        if (b == null || glassOf(b) == null) return;
        if (bgFrom == null || glassOf(bgFrom) == null) {
            scene.setFrost(frostOf(b));
            scene.setGlassImage(glassOf(b));
        } else {
            scene.setGlassImages(glassOf(bgFrom), glassOf(b));
        }
    }

    /** What the glass shows: the photo lightened (by day), darkened (at night) or blended in between. */
    private int[] glassOf(Backdrop b) {
        if (b.nightGlass == null || night <= 0.001f) return b.lightGlass;
        if (night >= 0.999f) return b.nightGlass;
        // During the transition, the blend (only for the current background; a photo fading in uses the nearer side).
        if (b != bgTo) return night < 0.5f ? b.lightGlass : b.nightGlass;
        for (int i = 0; i < glassNight.length; i++) glassNight[i] = mix(b.lightGlass[i], b.nightGlass[i], night);
        return glassNight;
    }

    /**
     * No photo: the glass reads the background's own colour (not Scene's default aurora, which isn't on screen): the
     * gray, or in Continue Watching the focused card's tint.
     */
    private void neutralGlass() {
        if (!scene.shaded()) {   // Android 8 to 12: a gray image would be one more full-area pass for the flat look
            scene.clearFrost();
            scene.clearGlass();
            nightPair = false;
            glassEasing = false;
            return;
        }
        plainImage(neutralFrostPx, Backdrop.FW, Backdrop.FH, tintTo);
        plainImage(neutralGlassPx, Backdrop.GW, Backdrop.GH, tintTo);
        scene.setFrost(neutralFrostPx);
        scene.setGlassImage(neutralGlassPx);
        nightPair = false;
        glassEasing = false;
    }

    /** The plain background (no photo) as an image for the glass, row by row (`card`: the tint's colour). */
    private void plainImage(int[] px, int width, int height, int card) {
        for (int j = 0; j < height; j++) {
            java.util.Arrays.fill(px, j * width, (j + 1) * width, plainAt((j + 0.5f) / height, card));
        }
    }

    /** The plain background's colour at height y (0 = top, 1 = bottom), as drawLightSky draws it. */
    private int plainAt(float y, int card) {
        if (!continueMode()) return blend(0xFFEBEBF0, 0xFF141416, night);
        return blend(tintColor(card), 0xFF000000, 0.2f * y);   // under drawTint's shade
    }

    /** The card's colour as a pale tint by day, a deep one at night (drawTint, before its shade). */
    private int tintColor(int card) {
        return blend(blend(0xFFEEEFF3, card, 0.34f), blend(0xFF141416, card, 0.3f), night);
    }

    /** The day glass's colour: white, or in Continue Watching white with a little of the background's tint. */
    private int glassLight() {
        if (!continueMode()) return 0xFFFFFFFF;
        return blend(0xFFFFFFFF, blend(tintFrom, tintTo, Ui.clamp(tintMix.value)), 0.18f);
    }

    /** What the frosted glass shows (drawer, toasts): the blurred photo, darkened at night. */
    private int[] frostOf(Backdrop b) {
        if (b.nightFrost == null || night <= 0.001f) return b.frost;
        if (night >= 0.999f) return b.nightFrost;
        if (b != bgTo) return night < 0.5f ? b.frost : b.nightFrost;
        for (int i = 0; i < frostNight.length; i++) frostNight[i] = mix(b.frost[i], b.nightFrost[i], night);
        return frostNight;
    }

    // MARK: - Night look

    /** Day or night right now (from the sun at your location); `animate`: with the transition. */
    private void checkNight(boolean animate) {
        boolean want = data.isNight(System.currentTimeMillis());
        if (want == nightTarget) return;
        nightTarget = want;
        if (animate && running) {
            nightFrom = night;
            nightAt = SystemClock.uptimeMillis();
        } else {
            night = want ? 1 : 0;
            nightAt = 0;
            nightChanged();
        }
    }

    /** Advances the day ⇄ night transition; true while it runs. */
    private boolean tickNight(long up) {
        if (nightAt == 0) return false;
        float t = Ui.clamp((up - nightAt) / NIGHT_MS), to = nightTarget ? 1 : 0;
        night = nightFrom + (to - nightFrom) * t * t * (3 - 2 * t);
        if (t >= 1) {
            night = to;
            nightAt = 0;
        }
        nightChanged();
        return true;
    }

    /** Redraws for the current night value (the glass now reads the lightened, blended or darkened photo). */
    private void nightChanged() {
        accent.setNight(night);   // [custom]
        if (bgFadeAt == 0 && bgTo != null && bgTo.lightGlass != null) {
            scene.setFrost(frostOf(bgTo));
            if (nightAt != 0 && bgTo.nightGlass != null) {
                if (!nightPair) {
                    scene.setGlassImages(bgTo.lightGlass, bgTo.nightGlass);
                    nightPair = true;
                }
                scene.setGlassMix(night);
            } else {
                scene.setGlassImage(glassOf(bgTo));
                nightPair = false;
            }
        } else if (bgFadeAt == 0 && bgTo == null) {
            neutralGlass();
        }
        heroDirty = statusDirty = tilesDirty = drawerDirty = true;
        sky.invalidate();
        platter.invalidate();
    }

    /** How dark it is: 0 = day, 1 = night (in between during the transition). */
    private float dark() {
        return night;
    }

    /** The day color or the night color, depending on the night value (blended during the transition). */
    private int tone(int onLight, int onDark) {
        return blend(onLight, onDark, dark());
    }

    /** [custom] A grey text color; with High contrast (Ui.contrast) it is most of the way to the full ink. */
    private int dim(int onLight, int onDark) {
        if (!Ui.contrast) return tone(onLight, onDark);
        return tone(blend(onLight, L_INK, 0.6f), blend(onDark, WHITE, 0.6f));
    }

    private float tone(float onLight, float onDark) {
        return onLight + (onDark - onLight) * dark();
    }

    /** Text colors for the current night value (dark by day, white at night). */
    private void applyTone() {
        lTitle.setColor(tone(L_INK, WHITE));
        lTab.setColor(dim(L_DIM, 0xFF8E8E93));
        lTabOn.setColor(tone(L_INK, WHITE));
        lCardTitle.setColor(tone(L_INK, WHITE));
        lCardMeta.setColor(dim(L_DIM, 0xFF98989D));
        lQuote.setColor(dim(L_FAINT, 0xB8FFFFFF));
        lTip.setColor(tone(L_INK, WHITE));
        lDate.setColor(dim(L_DIM, 0xFF98989D));
        lClock.setColor(tone(L_INK, WHITE));
        lWeather.setColor(dim(L_DIM, 0xFF98989D));
        lClockQuote.setColor(dim(L_DIM, 0xFF98989D));
        lSmallClock.setColor(Ui.alpha(tone(L_INK, 0xEBFFFFFF), 0.85f));   // as the status icons on the same line
        staleQuote.setColor(dim(L_FAINT, 0x99FFFFFF));
        if (continueMode()) applyWatchContrast();
    }

    private int watchTextBg, watchQuoteBg, watchTitleInk, watchMetaInk, watchQuoteInk;
    private int watchTitleColor, watchMetaColor, watchQuoteColor;
    private boolean watchColorsReady;

    /** Contrast changes only with the background or the day/night text colours. */
    private void applyWatchContrast() {
        int card = blend(tintFrom, tintTo, Ui.clamp(tintMix.value));
        int behind = plainAt((L_CARDS_TOP + watchH() + 70) * k / Math.max(1, h), card);
        int quoteBg = plainAt((L_TABBAR_TOP + L_TABBAR_H / 2) * k / Math.max(1, h), card);
        int title = lCardTitle.getColor(), meta = lCardMeta.getColor(), quote = lQuote.getColor();
        if (!watchColorsReady || behind != watchTextBg || quoteBg != watchQuoteBg
                || title != watchTitleInk || meta != watchMetaInk || quote != watchQuoteInk) {
            watchTextBg = behind;
            watchQuoteBg = quoteBg;
            watchTitleInk = title;
            watchMetaInk = meta;
            watchQuoteInk = quote;
            watchTitleColor = readable(title, behind);
            watchMetaColor = readable(meta, behind);
            watchQuoteColor = readable(quote, quoteBg);
            watchColorsReady = true;
        }
        lCardTitle.setColor(watchTitleColor);
        lCardMeta.setColor(watchMetaColor);
        lQuote.setColor(watchQuoteColor);
    }

    private boolean tickBackgroundFade(long up) {
        if (bgFadeAt == 0) return false;
        float e = fadeEase(bgFadeAt, up);
        if (bgTo != null && bgFrom != null && glassOf(bgFrom) != null && glassOf(bgTo) != null) {
            if (drawerLayer.getVisibility() == VISIBLE || toast != null) {
                int[] from = frostOf(bgFrom), to = frostOf(bgTo);
                for (int i = 0; i < frostMix.length; i++) frostMix[i] = mix(from[i], to[i], e);
                scene.setFrost(frostMix);
            }
            scene.setGlassMix(e);
        }
        if (e >= 1) {
            bgFadeAt = 0;
            bgFrom = null;
            if (bgTo == null) {
                neutralGlass();
            } else {
                scene.setFrost(frostOf(bgTo));
                if (glassOf(bgTo) != null) scene.setGlassImage(glassOf(bgTo));
            }
        }
        return true;
    }

    private boolean tickHeroFade(long up) {
        if (heroFadeAt == 0) return false;
        if (fadeEase(heroFadeAt, up) >= 1) {
            heroFadeAt = 0;
            heroFrom = null;
        }
        return true;
    }

    private float fadeEase(long start, long up) {
        return fadeEase(start, up, FADE_MS);
    }

    private static float fadeEase(long start, long up, float duration) {
        float t = Ui.clamp((up - start) / duration);
        return t * t * (3 - 2 * t);
    }

    private static int mix(int a, int b, float f) {
        int r = Math.round(((a >> 16) & 255) * (1 - f) + ((b >> 16) & 255) * f);
        int g = Math.round(((a >> 8) & 255) * (1 - f) + ((b >> 8) & 255) * f);
        int bl = Math.round((a & 255) * (1 - f) + (b & 255) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    // MARK: - Background

    private void drawSky(Canvas c) {
        drawLightSky(c);
    }

    /** Blends a color on top (the drawer's veil) as part of drawing the image, without another layer. */
    private android.graphics.ColorFilter veil(float amount, int color) {
        if (amount <= 0.002f) return null;
        amount = Math.round(amount * 255) / 255f;
        if (amount == veilAmount && color == veilColor) return veilFilter;
        veilAmount = amount;
        veilColor = color;
        float keep = 1 - amount;
        return veilFilter = new android.graphics.ColorMatrixColorFilter(new float[] {
            keep, 0, 0, 0, ((color >> 16) & 255) * amount,
            0, keep, 0, 0, ((color >> 8) & 255) * amount,
            0, 0, keep, 0, (color & 255) * amount,
            0, 0, 0, 1, 0});
    }

    private void drawImage(Canvas c, Bitmap image, float alpha) {
        if (image == null || alpha <= 0.004f) return;
        imagePaint.setAlpha(Math.round(255 * Math.min(1, alpha)));
        c.drawBitmap(image, null, screen, imagePaint);
    }

    // MARK: - Hero

    private static void text(Canvas c, String s, float x, float y, Paint p, int color, float alpha) {
        if (s == null || s.isEmpty()) return;
        p.setColor(Ui.alpha(color, alpha));
        c.drawText(s, x, y, p);
    }

    // MARK: - Corner capsule: time and weather (when the hero shows a recommendation) and icon-only buttons

    /** Live TV, the inputs with a device on, All Apps and Settings. */
    private static List<HomeApps.Item> statusList(Context c) {
        List<HomeApps.Item> list = new ArrayList<>();
        list.addAll(HomeApps.shortcuts(c));
        list.add(HomeApps.settings());
        return list;
    }

    private void setStatusItems(List<HomeApps.Item> list) {
        boolean same = list.size() == statusItems.size();
        for (int i = 0; same && i < list.size(); i++) same = list.get(i).key.equals(statusItems.get(i).key);
        String focusedKey = statusIndex < statusItems.size() ? statusItems.get(statusIndex).key : null;
        statusItems = list;
        if (!same || statusFocus.length != list.size()) {
            statusFocus = new Spring[list.size()];
            statusRects = new RectF[list.size()];
            int index = Math.min(statusIndex, Math.max(0, list.size() - 1));
            for (int i = 0; i < statusFocus.length; i++) {
                statusFocus[i] = new Spring(0.26f, 0.85f, 0);
                statusRects[i] = new RectF();
                if (list.get(i).key.equals(focusedKey)) index = i;   // a device came on: keep focus on the same button
            }
            statusIndex = index;
            if (zone == Z_STATUS && list.isEmpty()) zone = Z_SHELF;
            aim(statusFocus, zone == Z_STATUS ? statusIndex : -1, true);   // only the capsule's springs
            statusDirty = true;
        }
        layoutStatus();
    }

    private boolean showInfo() {
        return hero != null && !hero.clock;
    }

    private void layoutStatus() {
        if (capsuleText == null) return;
        int n = statusItems.size();
        float b = BUTTON * k, gap = 4 * k, pad = 6 * k;
        float info = 0;
        if (showInfo()) {
            info = 26 * k + capsuleText.measureText(clockText);
            HomeData.Weather wx = data.weather;
            if (!Double.isNaN(wx.temp) && Prefs.weather()) {
                info += 22 * k + Symbols.width(getContext(), Symbols.weather(wx.code, wx.isDay), 24 * k) + 8 * k
                        + capsuleText.measureText(HomeData.degrees(wx.temp));
            }
            info += 22 * k;
        }
        capsuleInfoW = info;
        float buttons = n * b + Math.max(0, n - 1) * gap;
        float right = CONTENT_R * k, top = CAPSULE_TOP * k;
        float left = right - pad - buttons - (info > 0 ? info + 12 * k : pad);
        capsuleRect.set(left, top, right, top + CAPSULE_H * k);
        float x = right - pad - buttons, cy = capsuleRect.centerY();
        for (int i = 0; i < n; i++) {
            statusRects[i].set(x, cy - b / 2, x + b, cy + b / 2);
            x += b + gap;
        }
        statusDirty = true;
    }

    // MARK: - Quotes and shelf

    /** "Last opened first": the app just left comes first, focused, before the screen shows (no file or package reads). */
    private void reorderRecent() {
        int v = Recent.version;
        if (v == recentVersion || reordering || pendingOrderSaves > 0) return;   // a move being saved goes first
        recentVersion = v;
        showRecent(Recent.orderKnown(shelf));
    }

    /** The shelf in this order, focused on its first app (nothing changes when it's already so). */
    private void showRecent(List<HomeApps.Item> ordered) {
        boolean same = true;
        for (int i = 0; same && i < ordered.size(); i++) same = ordered.get(i) == shelf.get(i);
        if (same) return;
        shelfIndex = 0;
        shelfFirst = 0;
        setShelf(ordered);
    }

    private void setShelf(List<HomeApps.Item> list) {
        wake();
        cancelReorder(true);    // the list changed under the move (an app installed or removed)
        tileShaders = new LinearGradient[0];
        boolean same = list.size() == shelf.size();
        for (int i = 0; same && i < list.size(); i++) same = list.get(i).key.equals(shelf.get(i).key);
        shelf = list;
        if (!same || tileFocus.length != list.size()) {
            tileFocus = new Spring[list.size()];
            tileSlide = new Spring[list.size()];
            tileRects = new RectF[list.size()];
            for (int i = 0; i < tileFocus.length; i++) {
                tileFocus[i] = new Spring(0.26f, 0.95f, 0);   // [custom] quicker, without the bounce
                tileSlide[i] = new Spring(0.32f, 0.86f, 0);
                tileRects[i] = new RectF();
            }
            shelfIndex = Math.min(shelfIndex, Math.max(0, list.size() - 1));
            retarget(true);
            layoutShelf();
        }
        tilesDirty = true;
        platter.invalidate();
    }

    private void layoutShelf() {
        int n = Math.min(shelf.size(), shelfVisible);
        float pad = SHELF_PAD * k, gap = TILE_GAP * k;
        float full = (CONTENT_R - MARGIN) * k;
        // Tiles in the TV banners' own 16:9, so an app's art is never stretched; never taller than L_TILE_H. The glass
        // keeps its bottom edge, so with more apps it only gets lower.
        float tw = Math.min(L_TILE_H * 16f / 9 * k, (full - Math.max(0, n - 1) * gap) / Math.max(1, n));
        float th = tw * 9f / 16;
        float width = n * tw + Math.max(0, n - 1) * gap, left = (w - width) / 2f;
        float top = (L_PLATTER_TOP + L_TILE_H) * k - th;
        platterRect.set(left - pad, top, left + width + pad, top + th + 2 * pad);
        snap(platterRect);
        shelfFirst = Math.max(0, Math.min(shelfFirst, shelf.size() - n));
        float x = left - shelfFirst * (tw + gap), y = top + pad;
        for (int i = 0; i < shelf.size(); i++) {
            tileRects[i].set(x, y, x + tw, y + th);
            snap(tileRects[i]);
            x += tw + gap;
        }
        crispLogos.clear();
    }

    /** Scrolls the shelf, one app at a time, so the focused app is shown: the tiles slide there (unless `snap`). */
    private void revealShelf(boolean snap) {
        int n = Math.min(shelf.size(), shelfVisible);
        int first = Math.max(0, Math.min(Math.max(shelfFirst, shelfIndex - n + 1), Math.min(shelfIndex, shelf.size() - n)));
        if (first == shelfFirst || tileRects.length == 0) return;
        float dx = (shelfFirst - first) * (tileRects[0].width() + TILE_GAP * k);
        for (int i = 0; i < tileRects.length; i++) {
            tileRects[i].offset(dx, 0);
            if (!snap && i < tileSlide.length) tileSlide[i].value -= dx;
        }
        shelfFirst = first;
        tilesDirty = true;
        if (snap) return;
        reorderAnim = true;   // the same slides as moving an app
        wake();
    }

    /** Shelf layer: the glass bar and its shadow (it only changes with the background). */
    private void drawPlatter(Canvas c) {
        if (shelf.isEmpty()) return;
        float radius = (TILE_RADIUS + SHELF_PAD) * k;
        tmp.set(platterRect);
        tmp.offset(0, 18 * k);
        shadow.setColor(tone(0x1F000000, 0x52000000));
        shadows.draw(c, tmp, radius, SHADOW_BLUR * k, shadow);
        // White glass by day; smoked glass at night.
        scene.liquid(c, platterRect, radius, tone(glassLight(), SMOKE), 0.3f, tone(0.03f, 0.02f),   // [custom] 0.3: thinner over the photo's colour
                tone(30, 34) * k, tone(22, 28) * k, tone(0.65f, 0.95f), 1);
    }

    /** The quotes row's text and sizes, for one set of coins, prices and text size. */
    private final class Quotes {
        final int[] coins;
        final double[] prices;
        final float size, cap, halfCap;
        final String[] values;
        final float[] glyphs, widths;

        Quotes(int[] coins, double[] all, Paint text) {
            this.coins = coins;
            size = text.getTextSize();
            cap = Ui.cap(text);
            halfCap = Ui.halfCap(text);
            int n = coins.length;
            prices = new double[n];
            values = new String[n];
            glyphs = new float[n];
            widths = new float[n];
            for (int i = 0; i < n; i++) {
                prices[i] = all[coins[i]];
                values[i] = HomeData.compact(prices[i]);
                glyphs[i] = Glyphs.width(getContext(), HomeData.COINS[coins[i]], cap);
                widths[i] = text.measureText(values[i]);
            }
        }

        boolean matches(int[] now, double[] all, float textSize) {
            if (now != coins || textSize != size) return false;
            for (int i = 0; i < coins.length; i++) if (Double.compare(all[coins[i]], prices[i]) != 0) return false;
            return true;
        }
    }

    private Quotes quotes;
    // What's playing, cut to fit the tab row and the clock's row: once per title, never while drawing.
    private String playingTab, playingClock;
    private float playingTabWidth, playingTabCap, playingClockCap;
    private final RectF barRect = new RectF();
    // The bars bounce for a few seconds when the title changes, then stand still: bouncing all along redrew the top
    // layer 10 times a second (~8% of a core on a Skyworth's Cortex-A55), the still screen nothing.
    private static final long BAR_FRAME_MS = 100, BARS_BOUNCE_MS = 3000;
    private long barsUntil;
    private String shownTitle;   // kept while the screen is hidden: showing it again with the same title is no change
    private final Runnable bars = new Runnable() {
        @Override public void run() {
            if (!running || playingTab == null) return;
            heroDirty = true;
            wake();
            if (SystemClock.uptimeMillis() < barsUntil) handler.postDelayed(this, BAR_FRAME_MS);
        }
    };

    private void bounceBars() {
        handler.removeCallbacks(bars);
        if (playingTab == null) return;
        barsUntil = SystemClock.uptimeMillis() + BARS_BOUNCE_MS;
        handler.post(bars);
    }

    /** What's playing changed (or stopped). */
    private void onPlaying() {
        fitPlaying();
        heroDirty = true;
        wake();
        // Only a new title bounces the bars and is said to TalkBack: not a subtitle some players rewrite every second (the
        // time), and not the same title again when the screen shows.
        String title = playing.title, now = playing.text;
        if (title != null && now != null && running && playingTab != null && !title.equals(shownTitle)) {
            shownTitle = title;
            bounceBars();
            if (readerOn()) announceForAccessibility(Ui.trf("Now playing: {what}", "what", now.replace(" · ", ", ")));
        }
    }

    /**
     * A screen reader is on (TalkBack, or another service that speaks): only then is a new title announced. Other
     * accessibility services (a button mapper, a sleep timer) would get the announcement too, for nothing.
     */
    private boolean readerOn() {
        AccessibilityManager am = getContext().getSystemService(AccessibilityManager.class);
        return am != null && am.isEnabled()
                && !am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).isEmpty();
    }

    private void fitPlaying() {
        String now = playing.text;
        if (now == null || lQuote == null) {
            playingTab = playingClock = null;
            return;
        }
        fitPaint.set(lQuote);
        playingTab = TextUtils.ellipsize(now, fitPaint, 640 * k, TextUtils.TruncateAt.END).toString();
        playingTabWidth = lQuote.measureText(playingTab);
        playingTabCap = Ui.cap(lQuote);
        playingClockCap = Ui.cap(lClockQuote);
        fitPaint.set(lClockQuote);
        playingClock = TextUtils.ellipsize(now, fitPaint, (CONTENT_R - MARGIN - 60) * k, TextUtils.TruncateAt.END).toString();
    }

    /** Coin logo + price in the configured currency, in a row at the right end of the tab bar. */
    private void drawQuotes(Canvas c) {
        boolean clock = clockMode();
        // At the right margin, under the round buttons: the shelf's glass is narrower and centred with few apps.
        float right = CONTENT_R * k;
        applyTone();
        Paint text = clock ? lClockQuote : lQuote;
        // What an app is playing takes the quotes' place while it plays.
        String line = clock ? playingClock : playingTab;
        if (line != null) {
            float cap = clock ? playingClockCap : playingTabCap, gap = cap * 0.6f;
            float base = clock ? L_QUOTES_BASE * k : (L_TABBAR_TOP + L_TABBAR_H / 2) * k + cap / 2;
            float x = clock ? MARGIN * k : right - playingTabWidth - gap - NowPlaying.barsWidth(cap);
            NowPlaying.drawBars(c, x, base, cap, text, SystemClock.uptimeMillis() < barsUntil, barRect);
            c.drawText(line, x + NowPlaying.barsWidth(cap) + gap, base, text);
            return;
        }
        // One read of the list, so n always matches the coins drawn below.
        int[] coins = HomeData.active();
        int n = coins.length;
        if (n == 0) return;
        // Measured once per set of prices: this row is redrawn on every frame of the cards' focus animation, and
        // measuring text there cost ~3 ms a frame on a Mi Box 3.
        Quotes q = quotes;
        if (q == null || !q.matches(coins, data.prices, text.getTextSize())) {
            q = quotes = new Quotes(coins, data.prices, text);
        }
        // On the tab row, at the right.
        float base = clock ? L_QUOTES_BASE * k : (L_TABBAR_TOP + L_TABBAR_H / 2) * k + q.halfCap;
        float cap = q.cap, gap = (clock ? 8 : 6) * k, spacing = (clock ? 32 : 24) * k;
        float total = spacing * (n - 1);
        for (int i = 0; i < n; i++) total += q.glyphs[i] + gap + q.widths[i];
        float x = clock ? MARGIN * k : right - total;
        int coinColor = clock ? text.getColor() : tone(0xB38E8E93, 0x8CFFFFFF);
        for (int i = 0; i < n; i++) {
            Glyphs.coin(getContext(), c, HomeData.COINS[coins[i]], x + q.glyphs[i] / 2, base - cap / 2, cap, coinColor);
            x += q.glyphs[i] + gap;
            c.drawText(q.values[i], x, base, text);
            x += q.widths[i] + spacing;
        }
        String stale = HomeData.staleness(data.pricesAt, 5 * 60_000L);
        if (stale.isEmpty()) return;
        if (clock) c.drawText(stale, x - spacing + 24 * k + staleQuote.measureText(stale), base, staleQuote);
        else c.drawText(stale, right - total - 24 * k, base, staleQuote);
    }

    private void drawTiles(Canvas c) {
        // The focused one last: it grows over its neighbors without being covered by them.
        int top = -1;
        float most = 0.02f;
        for (int i = 0; i < shelf.size(); i++) {
            if (tileFocus[i].value > most) {
                most = tileFocus[i].value;
                top = i;
            }
        }
        if (!reorderTop && liftIndex >= 0 && liftIndex < shelf.size() && moveLift.value > 0.02f) top = liftIndex;
        int last = Math.min(shelf.size(), shelfFirst + shelfVisible);
        // Scrolling, tiles slide in and out through the glass's sides (only those that show any part are drawn). Only
        // then: on a shelf that fits, the clip would cut the end tiles' shadows in a straight line.
        boolean scrolls = shelf.size() > shelfVisible;
        if (scrolls) {
            c.save();
            c.clipRect(platterRect.left, 0, platterRect.right, h);
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < shelf.size(); i++) {
                if ((pass == 0) == (i == top)) continue;
                float slid = i < tileSlide.length ? tileSlide[i].value : 0;
                if (tileRects[i].right + slid <= platterRect.left || tileRects[i].left + slid >= platterRect.right) continue;
                // Moving apps: the tile slides from where it was and the lifted one wiggles (only then: no extra work
                // otherwise).
                float dx = i < tileSlide.length ? tileSlide[i].value : 0;
                float angle = !reorderTop && i == liftIndex ? wiggle * moveLift.value : 0;
                if (dx == 0 && angle == 0) {
                    drawShelfTile(c, i);
                    continue;
                }
                c.save();
                c.translate(dx, 0);
                c.rotate(angle, tileRects[i].centerX(), tileRects[i].centerY());
                drawShelfTile(c, i);
                c.restore();
            }
        }
        if (scrolls) c.restore();
        // More apps than fit: a small arrow inside the glass's edge on each side that has more, where no tile reaches
        // even focused (inside the screen's safe area).
        float cy = platterRect.centerY(), size = 28 * k, inset = 14 * k;
        int ink = tone(0x99000000, 0xCCFFFFFF);
        if (last < shelf.size()) Symbols.draw(getContext(), c, "chevron_right", platterRect.right - inset, cy, size, ink);
        if (shelfFirst > 0) {
            c.save();
            c.scale(-1, 1, platterRect.left + inset, cy);
            Symbols.draw(getContext(), c, "chevron_right", platterRect.left + inset, cy, size, ink);
            c.restore();
        }
    }

    /**
     * App icon like the ones in the tvOS 27 Dock: the brand color edge to edge (a soft gradient) with the logo.
     * Focused: it grows 20% from the center, with a deep shadow (it "rises" toward the viewer) and a subtle glow at the
     * top. No border and no reflection, as Apple does it.
     */
    private void drawShelfTile(Canvas c, int i) {
        HomeApps.Item it = shelf.get(i);
        // Lifted to be moved: a little bigger than focused, with a deeper shadow.
        float l = !reorderTop && i == liftIndex ? Math.max(0, moveLift.value) : 0;
        float f = tileFocus[i].value, fc = Ui.clamp(f), s = 1 + FOCUS_GROW * f + LIFT_GROW * l;
        RectF base = tileRects[i];
        float bw = base.width(), bh = base.height(), r0 = TILE_RADIUS * k;
        float cx = base.centerX(), cy = base.centerY();
        cell.set(cx - bw * s / 2, cy - bh * s / 2, cx + bw * s / 2, cy + bh * s / 2);
        float r = r0 * s;
        // Shadow at the resting icon size, enlarged by the transform (so the blur stays cached): short at rest, deep
        // and lower when focused.
        c.save();
        c.translate(cx, cy);
        c.scale(s, s);
        tmp.set(-bw / 2, -bh / 2, bw / 2, bh / 2);
        tmp.offset(0, (4 + 14 * f + 6 * l) * k);
        shadowDeep.setColor(Ui.alpha(0xFF000000, tone(0.14f, 0.3f) + tone(0.18f, 0.3f) * fc + 0.14f * Ui.clamp(l)));
        shadows.draw(c, tmp, r0, DEEP_BLUR * k, shadowDeep);
        c.restore();
        int[] style = TILE_STYLE.get(it.key);
        if (it.logo != null && style != null) {
            if (tileShaders.length != shelf.size() || tileShaderH != bh) {
                tileShaders = new LinearGradient[shelf.size()];
                tileShaderH = bh;
                tileGlow = new LinearGradient(0, -bh / 2, 0, 0, 0x14FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
            }
            if (tileShaders[i] == null) {
                tileShaders[i] = new LinearGradient(0, -bh / 2, 0, bh / 2, style[0], style[1], Shader.TileMode.CLAMP);
            }
            c.save();
            c.translate(cx, cy);
            c.scale(s, s);
            tmp.set(-bw / 2, -bh / 2, bw / 2, bh / 2);
            tileFill.setShader(tileShaders[i]);
            tileFill.setAlpha(255);
            c.drawRoundRect(tmp, r0, r0, tileFill);
            if (fc > 0.01f) {
                tileFill.setShader(tileGlow);
                tileFill.setAlpha(Math.round(255 * fc));
                c.drawRoundRect(tmp, r0, r0, tileFill);
                tileFill.setAlpha(255);
            }
            tileFill.setShader(null);
            c.restore();
            drawLogo(c, it, cell, s, style[2]);
        } else if (it.logo != null) {
            tileFill.setShader(null);
            tileFill.setColor(0xFF161618);
            c.drawRoundRect(cell, r, r, tileFill);
            drawLogo(c, it, cell, s, 0);
        } else {
            if (it.tile != null) roundImage(c, it.tile, it.tileShader, cell, r);
        }
        glow(c, cell, r, 1 + i, tileFocus[i].target > 0.5f && liftIndex < 0);   // [custom]
        if (fc > 0.01f) focusRing(c, cell, r, fc, tone(L_INK, WHITE), 1);   // [custom] dark on the light look, white at night
    }

    /** [custom] The white ring that says "this one" on a focused tile or card, with the pop (Enhanced). */
    private void focusRing(Canvas c, RectF card, float r, float fc, int color, float s) {
        float gap = 6 * k / s, width = ringW * k / s;   // outside the card, a gap apart; `s`: the canvas is scaled by it
        ringRect.set(card);
        ringRect.inset(-gap - width / 2, -gap - width / 2);
        rim.setStrokeWidth(width);
        accent.ring(c, ringRect, r + gap, rim, color, fc, color == 0xFFFFFFFF);   // white: All Apps, dark by day too
        rim.setStrokeWidth(2.5f * k);
    }

    private final RectF ringRect = new RectF();
    private final Layer[] glowLayers;   // [custom]
    private final float ringW;   // Thick focus frame: the same ring, wider (Settings restarts the home screen)

    /**
     * `image` stretched over `cell`, with corners of radius `r`: the shader of an anti-aliased rounded rectangle. A
     * clipPath there isn't anti-aliased on some GPUs (stair-stepped corners on a MediaTek TV), and on Android 8 to 11 it
     * cost a mask on every frame of a focus animation (measured on a Mi Box 3: most of a 49 ms frame). `shader` is the
     * image's own, made with it (HomeApps.Item, Backdrop) and dropped with it; the canvas does the scaling, so drawing
     * changes nothing in it and allocates nothing.
     */
    private void roundImage(Canvas c, Bitmap image, BitmapShader shader, RectF cell, float r) {
        float sx = cell.width() / image.getWidth(), sy = cell.height() / image.getHeight();
        c.save();
        c.translate(cell.left, cell.top);
        c.scale(sx, sy);
        imageFill.setShader(shader);
        c.drawRoundRect(0, 0, image.getWidth(), image.getHeight(), r / sx, r / sy, imageFill);
        imageFill.setShader(null);
        c.restore();
    }

    /** The image cropped at the center to the cell's shape (not stretched), at `alpha`. */
    private void coverImage(Canvas c, Bitmap image, BitmapShader shader, RectF cell, float r, float alpha) {
        float iw = image.getWidth(), ih = image.getHeight();
        float sw = Math.min(iw, cell.width() / cell.height() * ih), sl = (iw - sw) / 2;
        float sx = cell.width() / sw, sy = cell.height() / ih;
        c.save();
        c.translate(cell.left, cell.top);
        c.scale(sx, sy);
        c.translate(-sl, 0);
        imageFill.setShader(shader);
        imageFill.setAlpha(Math.round(255 * alpha));
        c.drawRoundRect(sl, 0, sl + sw, ih, r / sx, r / sy, imageFill);
        imageFill.setAlpha(255);
        imageFill.setShader(null);
        c.restore();
    }

    /**
     * Logo at its "optical" size (all with the same amount of ink, plus each one's own adjustment, never past 80% × 62%
     * of the tile), centered and already filtered down to the focused tile size and to the resting one: focused or at
     * rest it is drawn pixel for pixel, without resampling (on a 720p UI, shrinking at draw time made it look jagged).
     */
    private void drawLogo(Canvas c, HomeApps.Item it, RectF box, float s, int mode) {
        boolean rest = s < 1 + FOCUS_GROW / 2;
        Bitmap logo = crispLogo(it, mode == 2 && it.logoDark != null, rest);
        if (logo == null) return;
        float scale = rest ? s : s / (1 + FOCUS_GROW);
        float dw = logo.getWidth() * scale, dh = logo.getHeight() * scale;
        float left = box.centerX() - dw / 2, top = box.centerY() - dh / 2;
        if (rest ? Math.abs(scale - 1) < 0.002f : scale > 0.998f) {
            left = Math.round(left);
            top = Math.round(top);
        }
        tmp.set(left, top, left + dw, top + dh);
        bitmapPaint.setColorFilter(mode == 1 ? whiteLogo : null);
        c.drawBitmap(logo, null, tmp, bitmapPaint);
        bitmapPaint.setColorFilter(null);
    }

    private Bitmap crispLogo(HomeApps.Item it, boolean dark, boolean rest) {
        Bitmap src = dark ? it.logoDark : it.logo;
        if (tileRects.length == 0) return src;
        String key = it.key + "@" + System.identityHashCode(src) + "@" + Math.round(tileRects[0].width()) + (rest ? "@rest" : "");
        Bitmap cached = crispLogos.get(key);
        if (cached != null) return cached;
        float bw = tileRects[0].width() * (1 + FOCUS_GROW), bh = tileRects[0].height() * (1 + FOCUS_GROW);
        float lw = src.getWidth(), lh = src.getHeight();
        float scale = (float) Math.sqrt(bw * bh * 0.085f / (lw * lh * Math.max(0.08f, it.logoInk))) * it.logoScale;
        scale = Math.min(scale, Math.min(bw * 0.76f / lw, bh * 0.58f / lh));
        if (rest) scale /= 1 + FOCUS_GROW;
        Bitmap out = Ui.downscale(src, Math.round(lw * scale), Math.round(lh * scale));
        crispLogos.put(key, out);
        return out;
    }

    // MARK: - Bottom drawer

    private static List<HomeApps.Item> drawerList(Context c) {
        List<HomeApps.Item> list = HomeApps.orderedInputs(c);
        list.addAll(HomeApps.drawerShortcuts(c));
        list.addAll(BluetoothAudio.items(c));   // empty unless on in Home Settings, and until the drawer has read the speakers
        list.addAll(HomeAssistant.items(c));   // empty unless configured and on in Home Settings
        return list;
    }

    private void setDrawerItems(List<HomeApps.Item> list) {
        String focusKey = drawerIndex >= 0 && drawerIndex < drawerItems.size() ? drawerItems.get(drawerIndex).key : null;
        int inputs = 0;
        while (inputs < list.size() && (list.get(inputs).kind == HomeApps.INPUT || list.get(inputs).kind == HomeApps.LIVE_TV)) inputs++;
        boolean same = list.size() == drawerItems.size();
        for (int i = 0; same && i < list.size(); i++) {
            same = list.get(i).key.equals(drawerItems.get(i).key) && list.get(i).connected == drawerItems.get(i).connected;
        }
        int home = inputs;
        while (home < list.size() && list.get(home).kind != HomeApps.HOME_ASSISTANT) home++;
        int bt = inputs;
        while (bt < home && list.get(bt).kind != HomeApps.BLUETOOTH) bt++;
        drawerItems = list;
        drawerInputs = inputs;
        drawerBt = bt;
        drawerHome = home;
        int was = drawerIndex;
        if (focusKey != null) {   // a group that comes or goes before the focused tile must not move the focus to another one
            for (int i = 0; i < list.size(); i++) if (list.get(i).key.equals(focusKey)) { drawerIndex = i; break; }
        }
        if (drawerFocus.length != list.size()) {
            drawerFocus = new Spring[list.size()];
            drawerRects = new RectF[list.size()];
            for (int i = 0; i < drawerFocus.length; i++) {
                drawerFocus[i] = new Spring(0.24f, 1, 0);   // [custom] no bounce, as the pill
                drawerRects[i] = new RectF();
            }
            drawerIndex = Math.min(drawerIndex, Math.max(0, list.size() - 1));
            retarget(true);
        } else if (drawerIndex != was) {
            retarget(false);   // same size, the focused tile moved (two speakers swapped): the highlight follows what OK acts on
        }
        layoutDrawer();
        if (!same) drawerDirty = true;
    }

    private void layoutDrawer() {
        int n = drawerItems.size();
        float left = MARGIN * k, right = CONTENT_R * k;
        float gap = 18 * k, groupGap = 56 * k;
        int groups = Math.max(1, (drawerInputs > 0 ? 1 : 0) + (drawerBt > drawerInputs ? 1 : 0) + (drawerHome > drawerBt ? 1 : 0)
                + (n > drawerHome ? 1 : 0));
        float tw = Math.min(230 * k, (right - left - Math.max(0, n - groups) * gap - (groups - 1) * groupGap) / Math.max(1, n));
        float x = left, top = ROW_TOP * k;
        for (int i = 0; i < n; i++) {
            if ((i == drawerInputs || i == drawerBt || i == drawerHome) && i > 0) x += groupGap - gap;
            drawerRects[i].set(x, top, x + tw, top + ROW_H * k);
            snap(drawerRects[i]);
            x += tw + gap;
        }
        float cardsTop = CARDS_TOP * k, split = left + (right - left) * 0.585f;
        boolean wx = Prefs.weather(), qt = Prefs.quotes() && HomeData.active().length > 0;
        // A card that is off gives its room to the other one.
        weatherCard.set(left, cardsTop, qt ? split - 16 * k : right, cardsTop + CARDS_H * k);
        quotesCard.set(wx ? split + 16 * k : left, cardsTop, right, cardsTop + CARDS_H * k);
        snap(weatherCard);
        snap(quotesCard);
        // The symbols at their sizes at rest and focused: drawing them never scales one.
        for (HomeApps.Item it : drawerItems) {
            Symbols.warm(getContext(), it.symbol, 34 * k);
            Symbols.warm(getContext(), it.symbol, 34 * k * 1.07f);
        }
        Symbols.warmWeather(getContext(), 52 * k);
        Symbols.warmWeather(getContext(), 30 * k);
        Symbols.warm(getContext(), "sunrise", 22 * k);
        Symbols.warm(getContext(), "sunset", 22 * k);
        drawerDirty = true;
    }

    private void openDrawer() {
        if (drawerItems.isEmpty()) return;
        drawerOpen = true;
        drawer.target = 1;
        if (rowsActive()) rows.target = drawerLift();   // [custom] the last row stays up, above the drawer
        zone = Z_DRAWER;
        drawerIndex = shelf.isEmpty() ? 0 : nearest(drawerRects, tileRects[shelfIndex].centerX());
        for (int i = 0; i < drawerFocus.length; i++) drawerFocus[i].snap(i == drawerIndex ? 1 : 0);
        drawerDirty = true;
        readHome();
        readBluetooth(false);
    }

    private void closeDrawer() {
        drawerOpen = false;
        drawer.target = 0;
        zone = Z_SHELF;
        if (rowsActive() && rows.target > 0) enterSection(sections() - 1);   // [custom] back to the row it came from
        for (Spring f : drawerFocus) f.snap(0);   // the drawer goes away: its focus doesn't need to animate
        handler.removeCallbacks(homeTick);
        handler.removeCallbacks(bluetoothTick);
        if (!shelf.isEmpty() && drawerIndex < drawerRects.length) shelfIndex = nearest(tileRects, drawerRects[drawerIndex].centerX());
    }

    // MARK: - Bluetooth audio tiles

    /** Reads the paired speakers now and every BluetoothAudio.REFRESH_MS while the drawer is open (and the row is on). */
    private final Runnable bluetoothTick = () -> readBluetooth(true);

    private void readBluetooth(boolean tick) {
        handler.removeCallbacks(bluetoothTick);
        if (!running || !drawerOpen || !BluetoothAudio.available(getContext())) return;
        BluetoothAudio.refresh(getContext(), tick, this::bluetoothChanged);
        handler.postDelayed(bluetoothTick, BluetoothAudio.REFRESH_MS);
    }

    /** The list or a state changed: the group is rebuilt in place (it sits before the Home Assistant tiles). */
    private void bluetoothChanged() {
        int ha = drawerItems.size();
        for (int i = 0; i < drawerItems.size(); i++) if (drawerItems.get(i).kind == HomeApps.HOME_ASSISTANT) { ha = i; break; }
        List<HomeApps.Item> list = new ArrayList<>();
        for (int i = 0; i < ha; i++) if (drawerItems.get(i).kind != HomeApps.BLUETOOTH) list.add(drawerItems.get(i));
        list.addAll(BluetoothAudio.items(getContext()));
        list.addAll(drawerItems.subList(ha, drawerItems.size()));
        setDrawerItems(list);
        drawerDirty = true;
        wake();
    }

    private void pressBluetooth(HomeApps.Item it) {
        boolean connect = !it.connected;
        BluetoothAudio.toggle(getContext(), it.address, ok -> {
            if (!ok) {
                showToast(connect ? Ui.trf("Couldn't connect {device}.", "device", it.label)
                        : Ui.trf("Couldn't disconnect {device}.", "device", it.label));
            }
            bluetoothChanged();
            readBluetooth(false);
        });
        bluetoothChanged();   // the tile shows its new state at once
    }

    // MARK: - Home Assistant tiles

    /** Reads the tiles' states now and every HomeAssistant.REFRESH_MS while the drawer is open. */
    private final Runnable homeTick = this::readHome;

    private void readHome() {
        handler.removeCallbacks(homeTick);
        if (!running || !drawerOpen || drawerHome >= drawerItems.size()) return;
        HomeAssistant.refresh(getContext(), this::homeChanged);
        handler.postDelayed(homeTick, HomeAssistant.REFRESH_MS);
    }

    /** A state or a name changed: the tiles are drawn again (and TalkBack reads the new state). */
    private void homeChanged() {
        // A cover shows once its class is read, and a garage door or a gate goes: then the tiles themselves change.
        List<HomeApps.Item> tiles = HomeAssistant.itemsNow(getContext());
        boolean same = tiles.size() == drawerItems.size() - drawerHome;
        for (int i = 0; same && i < tiles.size(); i++) same = tiles.get(i).key.equals(drawerItems.get(drawerHome + i).key);
        if (!same) {
            List<HomeApps.Item> list = new ArrayList<>(drawerItems.subList(0, drawerHome));
            list.addAll(tiles);
            setDrawerItems(list);
        }
        for (int i = drawerHome; i < drawerItems.size(); i++) {
            HomeApps.Item it = drawerItems.get(i);
            if (it.control != null) it.label = it.control.name;
        }
        drawerDirty = true;
        wake();
    }

    private void pressHome(HomeApps.Item it) {
        if (it.control == null) return;
        HomeAssistant.activate(getContext(), it.control, ok -> {
            if (!ok) showToast(Ui.tr("Couldn't reach Home Assistant."));
            homeChanged();
        });
        homeChanged();   // a light shows its new state at once
    }

    /** Color for the drawer's text and symbols: dark by day, white at night. */
    private int drawerInk(float alpha) {
        return Ui.alpha(tone(L_INK, 0xFFFFFFFF), alpha);
    }

    /** Glass for a drawer card or button: white by day, smoked at night (both during the transition). */
    private void drawerGlass(Canvas c, RectF r, float radius, float lightTint, int shadowColor, float drop) {
        float dk = dark();
        if (dk < 0.999f) {
            tmp.set(r);
            tmp.offset(0, drop);
            shadow.setColor(Ui.alpha(shadowColor, 1 - dk));
            shadows.draw(c, tmp, radius, SHADOW_BLUR * k, shadow);
            scene.glass(c, r, radius, glassLight(), lightTint, 0, 0, 0.02f, 1, 1 - dk);
        }
        if (dk > 0.001f) scene.glass(c, r, radius, SMOKE, 0.28f, 0, 0, 0.02f, 1, dk);
    }

    private void drawerCard(Canvas c, RectF r) {
        drawerGlass(c, r, 30 * k, 0.72f, 0x1A000000, 10 * k);
    }

    private void drawDrawer(Canvas c) {
        if (drawerItems.isEmpty()) return;
        rowTitle.setColor(dim(L_DIM, 0xB3FFFFFF));
        cardTitle.setColor(dim(L_DIM, 0xB3FFFFFF));
        cardText.setColor(drawerInk(0.95f));
        cardDim.setColor(dim(L_DIM, 0xADFFFFFF));
        cardDimRight.setColor(dim(L_FAINT, 0x99FFFFFF));
        bigTemp.setColor(drawerInk(1));
        hourPaint.setColor(dim(L_DIM, 0xADFFFFFF));
        hourTemp.setColor(drawerInk(0.95f));
        dayLow.setColor(dim(L_DIM, 0xADFFFFFF));
        pricePaint.setColor(drawerInk(0.95f));
        float titleBase = ROW_TITLE * k;
        if (drawerInputs > 0) c.drawText(Ui.tr("Inputs"), drawerRects[0].left + 4 * k, titleBase, rowTitle);
        if (drawerInputs < drawerBt) c.drawText(Ui.tr("Shortcuts"), drawerRects[drawerInputs].left + 4 * k, titleBase, rowTitle);
        if (drawerBt < drawerHome) c.drawText(Ui.tr("Bluetooth"), drawerRects[drawerBt].left + 4 * k, titleBase, rowTitle);
        if (drawerHome < drawerItems.size()) c.drawText("Home Assistant", drawerRects[drawerHome].left + 4 * k, titleBase, rowTitle);
        int top = -1;
        for (int i = 0; i < drawerItems.size(); i++) if (drawerFocus[i].value > 0.02f && (top < 0 || drawerFocus[i].value > drawerFocus[top].value)) top = i;
        // [custom] The glass of every tile, the pill that travels over it, then what the tiles show.
        float pill = sum(drawerFocus, 0, drawerFocus.length);
        for (int i = 0; i < drawerItems.size(); i++) if (i != top) drawDrawerTile(c, i, true, pill);
        if (top >= 0) drawDrawerTile(c, top, true, pill);
        if (pill > 0.01f) drawPill(c, drawerPill, 1 + 0.07f * pill, 20 * k * (1 + 0.07f * pill), pill, WHITE, 12 * k, 0.45f, zone == Z_DRAWER && !sheetOpen ? 1 + drawerIndex : 0);
        for (int i = 0; i < drawerItems.size(); i++) drawDrawerTile(c, i, false, pill);
        if (Prefs.weather()) drawWeatherCard(c, weatherCard);
        if (Prefs.quotes() && HomeData.active().length > 0) drawQuotesCard(c, quotesCard);
    }

    /** Square drawer button: symbol and name; an input with no device is dimmed. Focused: white, with dark text. */
    /** [custom] A travelling highlight: white, `s` times the item's size, a soft shadow under it. */
    private void drawPill(Canvas c, Glide pill, float s, float r, float alpha, int color, float drop, float dark, int key) {
        float hw = pill.at.width() * s / 2, hh = pill.at.height() * s / 2;
        cell.set(pill.at.centerX() - hw, pill.at.centerY() - hh, pill.at.centerX() + hw, pill.at.centerY() + hh);
        tmp.set(cell);
        tmp.offset(0, drop * alpha);
        shadow.setColor(Ui.alpha(0xFF000000, dark * alpha));
        shadows.draw(c, tmp, r, SHADOW_BLUR * k, shadow);
        accent.pill(c, cell, r, fill, color, alpha);
        glow(c, cell, r, key, key != 0);
    }

    private void drawDrawerTile(Canvas c, int i, boolean glass, float pillAlpha) {
        HomeApps.Item it = drawerItems.get(i);
        float f = Ui.clamp(drawerFocus[i].value), s = 1 + 0.07f * f;
        RectF base = drawerRects[i];
        float cx = base.centerX(), cy = base.centerY();
        cell.set(cx - base.width() * s / 2, cy - base.height() * s / 2, cx + base.width() * s / 2, cy + base.height() * s / 2);
        float r = 20 * k * s;
        if (glass) {   // [custom] the glass of all the tiles first, then the pill, then what they show
            if (f < 0.99f) drawerGlass(c, cell, r, 0.7f, 0x14000000, 6 * k);
            return;
        }
        f = drawerPill.covers(base) * pillAlpha;
        boolean off = (it.kind == HomeApps.INPUT || it.kind == HomeApps.BLUETOOTH) && !it.connected
                || it.kind == HomeApps.HOME_ASSISTANT && it.control != null && !it.control.on();
        int ink = blend(tone(off ? 0xFF8E8E93 : L_INK, off ? 0x6BFFFFFF : 0xF2FFFFFF), INK, f);
        Symbols.draw(getContext(), c, it.symbol, cx, cell.top + cell.height() * 0.4f, 34 * k * s, ink);
        drawerLabel.setColor(ink);
        drawerLabel.setTextSize(23 * k * s);
        float room = cell.width() - 16 * k, wide = drawerLabel.measureText(it.label);
        // A long name ("Home Settings", an input you renamed) shrinks a little before it gets cut.
        if (wide > room) drawerLabel.setTextSize(Math.max(18 * k * s, 23 * k * s * room / wide));
        fitPaint.set(drawerLabel);
        String label = TextUtils.ellipsize(it.label, fitPaint, room, TextUtils.TruncateAt.END).toString();
        c.drawText(label, cx, cell.top + cell.height() * 0.8f, drawerLabel);
        drawerLabel.setTextSize(23 * k);
    }

    /** Weather for your location: now (large), the next 6 hours or 5 days, and sunrise and sunset. */
    private void drawWeatherCard(Canvas c, RectF r) {
        drawerCard(c, r);
        if (Ui.LEGACY) weatherSnapshot.draw(c, r, drawerCardsKey(), cc -> drawWeather(cc, r));
        else drawWeather(c, r);
    }

    private void drawWeather(Canvas c, RectF r) {
        refreshDrawerText();
        float x = r.left + 34 * k;
        c.drawText(weatherTitle, x, r.top + 54 * k, cardTitle);
        HomeData.Weather wx = textWeather;
        if (Double.isNaN(wx.temp)) {
            c.drawText(Ui.tr("No weather data right now."), x, r.top + 120 * k, cardDim);
            return;
        }
        if (!rainText.isEmpty()) {
            rainPaint.setColor(dim(L_FAINT, 0x99FFFFFF));   // the card's quiet tone, as the prices' note beside it
            c.drawText(rainText, r.right - 34 * k, r.top + 54 * k, rainPaint);
        }
        String symbol = Symbols.weather(wx.code, wx.isDay);
        float sw = Symbols.width(getContext(), symbol, 52 * k);
        Symbols.draw(getContext(), c, symbol, x + sw / 2, r.top + 132 * k, 52 * k, drawerInk(0.95f));
        c.drawText(nowTemp, x + sw + 18 * k - Ui.leftBearing(bigTemp, nowTemp), r.top + 170 * k, bigTemp);
        c.drawText(HomeData.condition(wx.code, wx.isDay), x, r.top + 220 * k, cardText);
        c.drawText(highLow, x, r.top + 258 * k, cardDim);
        float split = r.left + 392 * k;
        fill.setShader(null);
        fill.setColor(tone(0x1A000000, 0x24FFFFFF));
        c.drawRoundRect(split - k, r.top + 34 * k, split + k, r.bottom - 34 * k, k, k, fill);
        float hx = split + 30 * k;
        if (textDays) {
            float hw = (r.right - 30 * k - hx) / 5;
            for (int i = 0; i < wx.days.size() && i < 5; i++) {
                float hc = hx + hw * (i + 0.5f);
                c.drawText(dayText[i], hc, r.top + 96 * k, hourPaint);
                Symbols.draw(getContext(), c, Symbols.weather(wx.dayCode.get(i), true), hc, r.top + 142 * k, 30 * k, drawerInk(0.9f));
                // The high, then the low dimmed, centered together (closer than the next day, so the pairs read apart).
                float maxW = hourTemp.measureText(dayMaxText[i]), minW = dayLow.measureText(dayMinText[i]), gap = 6 * k;
                float left = hc - (maxW + gap + minW) / 2;
                c.drawText(dayMaxText[i], left + maxW / 2, r.top + 196 * k, hourTemp);
                c.drawText(dayMinText[i], left + maxW + gap + minW / 2, r.top + 196 * k, dayLow);
            }
        } else {
            float hw = (r.right - 30 * k - hx) / 6;
            for (int i = 0; i < wx.hours.size() && i < 6; i++) {
                float hc = hx + hw * (i + 0.5f);
                c.drawText(hourText[i], hc, r.top + 96 * k, hourPaint);
                Symbols.draw(getContext(), c, Symbols.weather(wx.hourCode.get(i), wx.hourDay.get(i)), hc, r.top + 142 * k, 30 * k, drawerInk(0.9f));
                c.drawText(hourTempText[i], hc, r.top + 196 * k, hourTemp);
            }
        }
        float sx = hx, base = r.top + 258 * k;
        if (wx.sunrise != 0) sx = sunItem(c, "sunrise", sunriseText, sx, base) + 36 * k;
        if (wx.sunset != 0) sunItem(c, "sunset", sunsetText, sx, base);
    }

    private void refreshDrawerText() {
        HomeData.Weather wx = data.weather;
        boolean settings = Prefs.version != textPrefs || !Ui.language.equals(textLanguage);
        textPrefs = Prefs.version;
        textLanguage = Ui.language;
        if (wx != textWeather || settings) {
            textWeather = wx;
            textRainMinute = -1;   // new weather or a new language: the rain text is built again, not a minute later
            weatherTitle = Prefs.city().isEmpty() ? Ui.tr("Weather") : Prefs.city();
            nowTemp = HomeData.degrees(wx.temp);
            highLow = HomeData.highLow(wx, "   ");
            textDays = Prefs.forecast().equals("days") && !wx.days.isEmpty();   // no days yet (an older forecast, offline): the hours
            for (int i = 0; textDays && i < wx.days.size() && i < 5; i++) {
                dayText[i] = HomeData.weekday(wx.days.get(i));
                dayMaxText[i] = HomeData.degrees(wx.dayMax.get(i));
                dayMinText[i] = HomeData.degrees(wx.dayMin.get(i));
            }
            for (int i = 0; !textDays && i < wx.hours.size() && i < 6; i++) {
                hourText[i] = HomeData.hour(wx.hours.get(i));
                hourTempText[i] = HomeData.degrees(wx.hourTemp.get(i));
            }
            sunriseText = Ui.trf("Sunrise {time}", "time", Ui.time(wx.sunrise));
            sunsetText = Ui.trf("Sunset {time}", "time", Ui.time(wx.sunset));
        }
        // From the hours already fetched: the first rain in them, and the count down to it ("Rain in 1 h"). Once a
        // minute: the count moves, and the text must not be built again on every frame.
        long minute = System.currentTimeMillis() / 60_000;
        if (minute != textRainMinute) {
            textRainMinute = minute;
            int rain = HomeData.rainInHours(wx, System.currentTimeMillis());
            rainText = rain < 0 ? "" : rain == 0 ? Ui.tr("Rain now") : Ui.trf("Rain in {hours} h", "hours", rain);
        }
        if (data.pricesAt != textPricesAt || minute != textMinute || settings) {
            textPricesAt = data.pricesAt;
            textMinute = minute;
            String stale = HomeData.staleness(data.pricesAt, 5 * 60_000L);
            staleText = stale.isEmpty() ? Ui.tr("24h change") : Ui.trf("quotes|{ago}", "ago", stale);
            for (int i = 0; i < HomeData.COINS.length; i++) {
                priceText[i] = HomeData.coinPrice(i, data.prices[i]);
                changeText[i] = HomeData.change(data.changes[i]);
            }
        }
    }

    private float sunItem(Canvas c, String symbol, String label, float x, float base) {
        float size = 22 * k, sw = Symbols.width(getContext(), symbol, size);
        Symbols.draw(getContext(), c, symbol, x + sw / 2, base - Ui.halfCap(cardDim), size, dim(L_DIM, 0xB3FFFFFF));
        c.drawText(label, x + sw + 10 * k, base, cardDim);
        return x + sw + 10 * k + cardDim.measureText(label);
    }

    /** Prices in the configured currency with the 24 h change (green/red, like Apple's Stocks app). */
    private void drawQuotesCard(Canvas c, RectF r) {
        drawerCard(c, r);
        if (Ui.LEGACY) quotesSnapshot.draw(c, r, drawerCardsKey(), cc -> drawPrices(cc, r));
        else drawPrices(c, r);
    }

    /**
     * What the drawer cards show depends on: the data, the settings, the language, day or night, and the minute (the
     * sunrise and sunset, "12 min ago").
     */
    private String drawerCardsKey() {
        return data.weatherAt + "|" + data.pricesAt + "|" + Prefs.version + "|" + Ui.language + "|"
                + Float.floatToIntBits(dark()) + "|" + System.currentTimeMillis() / 60_000;
    }

    /**
     * Android 8 to 11: a drawer card's content (its text and symbols, not its glass) kept as a bitmap. The drawer is
     * redrawn on every frame of its focus animation, and laying that text out again took ~15 ms a frame on a Mi Box 3.
     */
    private static final class Snapshot {
        private Bitmap bitmap;
        private String key = "";

        void draw(Canvas c, RectF r, String key, Consumer<Canvas> content) {
            int left = Math.round(r.left), top = Math.round(r.top);
            int w = Math.max(1, Math.round(r.right) - left), h = Math.max(1, Math.round(r.bottom) - top);
            if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                this.key = "";
            }
            if (!key.equals(this.key)) {
                bitmap.eraseColor(0);
                Canvas cc = new Canvas(bitmap);
                cc.translate(-left, -top);
                content.accept(cc);
                this.key = key;
            }
            c.drawBitmap(bitmap, left, top, null);
        }
    }

    private final Snapshot weatherSnapshot = new Snapshot(), quotesSnapshot = new Snapshot();

    private void drawPrices(Canvas c, RectF r) {
        float x = r.left + 34 * k, right = r.right - 34 * k;
        refreshDrawerText();
        c.drawText(Ui.tr("Crypto"), x, r.top + 54 * k, cardTitle);
        c.drawText(staleText, right, r.top + 54 * k, cardDimRight);
        float cap = Ui.cap(cardText);
        int[] coins = HomeData.active();
        for (int j = 0; j < coins.length; j++) {
            int i = coins[j];
            float base = r.top + (110 + 52 * j) * k, mid = base - cap / 2;
            float gw = Glyphs.width(getContext(), HomeData.COINS[i], cap);
            Glyphs.coin(getContext(), c, HomeData.COINS[i], x + 14 * k, mid, cap, dim(L_DIM, 0xCCFFFFFF));
            c.drawText(HomeData.coinName(i), x + Math.max(gw, 28 * k) / 2 + 30 * k, base, cardText);
            c.drawText(priceText[i], right - 128 * k, base, pricePaint);
            double change = data.changes[i];
            if (Double.isNaN(change)) continue;
            int color = change >= 0 ? tone(0xFF248A3D, UP_COLOR) : tone(0xFFD70015, DOWN_COLOR);
            tmp.set(right - 108 * k, mid - 17 * k, right, mid + 17 * k);
            fill.setShader(null);
            fill.setColor(Ui.alpha(color, 0.2f));
            c.drawRoundRect(tmp, 17 * k, 17 * k, fill);
            changePaint.setColor(color);
            c.drawText(changeText[i], tmp.centerX(), mid + Ui.halfCap(changePaint), changePaint);
        }
    }

    // MARK: - Focus

    /** Sets the springs' targets from the current focus (snap: no animation). */
    private void retarget(boolean snap) {
        retargetGenres(snap);   // [custom] the genre rows' focus follows the zone too
        revealShelf(snap);
        // Only the group whose focus changed is redrawn (moving along the shelf doesn't redraw the hero or capsule).
        boolean tilesChanged = aim(tileFocus, !sheetOpen && zone == Z_SHELF ? shelfIndex : -1, snap);
        boolean statusChanged = aim(statusFocus, !sheetOpen && zone == Z_STATUS ? statusIndex : -1, snap);
        boolean drawerChanged = aim(drawerFocus, !sheetOpen && zone == Z_DRAWER ? drawerIndex : -1, snap);
        boolean heroChanged = heroFocus.target != (!sheetOpen && zone == Z_HERO ? 1 : 0);
        heroFocus.target = !sheetOpen && zone == Z_HERO ? 1 : 0;
        if (snap) heroFocus.snap(heroFocus.target);
        int top = !sheetOpen && zone == Z_TOP ? topIndex : -1;
        // [custom] the pill travels only within its own row
        boolean stays = top >= 0 && sum(topFocus, top < TABS ? 0 : TABS, top < TABS ? TABS : topFocus.length) > 0.3f;
        if (top >= 0 && topFocus[top].target != 1) topRides = !stays;
        boolean topChanged = aim(topFocus, top, snap);
        topChanged |= openTop(snap);
        heroChanged |= aim(cardFocus, !sheetOpen && zone == Z_CARDS ? cardIndex : -1, snap) | topChanged;
        int opened = !cardHighlight && zone == Z_CARDS ? 1 : 0;   // [custom]
        heroChanged |= unitAt.target != cardIndex || unitOpen.target != opened;
        unitAt.target = cardIndex;
        if (snap || unitOpen.value < 0.02f) unitAt.snap(cardIndex);   // none open: this one opens where it stands
        unitOpen.target = opened;
        if (snap) unitOpen.snap(opened);
        float scrollTo = Math.max(0, cardIndex - 4);    // [custom] highlighted: five across, then it scrolls
        heroChanged |= cardScroll.target != scrollTo;
        cardScroll.target = scrollTo;
        if (snap) cardScroll.snap(scrollTo);
        if (picksMode() && !cards.isEmpty()) {
            handler.removeCallbacks(bgFollow);
            handler.postDelayed(bgFollow, BG_FOLLOW_MS);
        }
        heroChanged |= aim(watchFocus, !sheetOpen && zone == Z_WATCH ? watchIndex : -1, snap);
        updateTint();
        // The row scrolls so the focused card is at most the third one on screen ([custom] the fifth, on the tall cards).
        float watchTo = watchScrollFor(watchIndex);
        if (watchScroll.target != watchTo || snap) {
            heroChanged = true;
            if (snap) watchScroll.snap(watchTo); else watchScroll.target = watchTo;
        }
        statusChanged |= topChanged;
        tilesDirty |= snap || tilesChanged;
        statusDirty |= snap || statusChanged;
        heroDirty |= snap || heroChanged;
        drawerDirty |= snap || drawerChanged;
        spoken.focusMoved();
    }

    /** Aims a group's springs (only `focused` at 1); returns true if any target changed. */
    private static boolean aim(Spring[] springs, int focused, boolean snap) {
        boolean changed = false;
        for (int i = 0; i < springs.length; i++) {
            float target = i == focused ? 1 : 0;
            changed |= springs[i].target != target;
            springs[i].target = target;
            if (snap) springs[i].snap(target);
        }
        return changed;
    }

    // MARK: - "All Apps" sheet

    private void setOthers(List<HomeApps.Item> list) {
        if (appMoving) return;   // [custom] a reload while an app is being moved waits for the drop
        String focusKey = sheetOpen && gridIndex < others.size() ? others.get(gridIndex).key : null;   // [custom] the focus stays on its app
        others = list;
        for (int i = 0; focusKey != null && i < list.size(); i++) if (focusKey.equals(list.get(i).key)) gridIndex = i;
        gridFocus = new Spring[list.size()];
        for (int i = 0; i < gridFocus.length; i++) gridFocus[i] = new Spring(0.26f, 1, 0);
        gridSlideX = new Spring[list.size()];   // [custom]
        gridSlideY = new Spring[list.size()];
        for (int i = 0; i < gridSlideX.length; i++) { gridSlideX[i] = new Spring(0.3f, 0.82f, 0); gridSlideY[i] = new Spring(0.3f, 0.82f, 0); }
        gridLabels = null;
        gridIndex = Math.min(gridIndex, Math.max(0, list.size() - 1));
        retargetGrid(true);
        gridDirty = true;
    }

    // [custom] What Back from an app opened in All Apps (or in one of its folders) gives back; Home clears it (reset).
    private boolean returnToSheet;
    private String returnFolderKey;
    private int returnFolderIndex;

    /** The folder the app was opened from, open again (no animation) and focused on that app; All Apps as it was otherwise. */
    private void restoreFolder() {
        String key = returnFolderKey;
        returnFolderKey = null;
        folderOpen = false;
        folderAnim.snap(0);
        if (key == null) return;
        for (int i = 0; i < others.size(); i++) {
            HomeApps.Item it = others.get(i);
            if (it.kind != HomeApps.FOLDER || !key.equals(it.key)) continue;
            gridIndex = i;
            retargetGrid(true);
            float shift = scroll.value * GRID_ROW * k;
            float gridWidth = COLUMNS * GRID_W + (COLUMNS - 1) * GRID_GAP;
            float x = (1920 - gridWidth) / 2 * k + (i % COLUMNS) * (GRID_W + GRID_GAP) * k;
            float y = GRID_TOP * k + (i / COLUMNS) * GRID_ROW * k - shift;
            RectF from = new RectF(x, y, x + GRID_W * k, y + GRID_H * k);
            Folders.Folder f = Folders.byKey(Folders.all(), key);
            if (f == null) return;
            folderItem = it;
            folderIndex = returnFolderIndex;
            from.inset(-from.width() * 0.04f, -from.height() * 0.04f);   // [custom] the tile as drawn with the focus on it
            folderFrom.set(from);
            fillFolder(f);
            folderOpen = true;
        folderRetarget(true);   // [custom]
            folderAnim.snap(1);
            menuLayer.setVisibility(VISIBLE);
            menuLayer.invalidate();
            return;
        }
    }

    /** All Apps from the remote's button: opens the sheet, or closes it when it is already open. */
    void showAllApps() {
        if (!running) {   // pressed inside another app: All Apps on the way back, not the home screen
            allAppsOnResume = true;
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - allAppsAt < 400) return;   // one press can arrive twice (the Apps key and ACTION_ALL_APPS)
        allAppsAt = now;
        if (sheetOpen) {
            closeSheet();
            return;
        }
        reset(false);
        frostSheet();   // [custom]
        openSheet();
    }

    private boolean allAppsOnResume;
    private long allAppsAt;

    /** The remote's Input key (RemoteKeys, through HomeActivity): the drawer on the first input, as the top button. */
    void showInputs() {
        if (!running) {
            inputsOnResume = true;
            return;
        }
        reset(false);
        openInputs();
    }

    private boolean inputsOnResume;

    private void openInputs() {
        openDrawer();
        for (int i = 0; i < drawerItems.size(); i++) {
            if (drawerItems.get(i).kind == HomeApps.INPUT) {
                drawerIndex = i;
                break;
            }
        }
        retarget(false);
    }

    /** [custom] Copies the screen as All Apps' background; call before openSheet, while the home screen still shows. */
    private void frostSheet() {
        ScreenBlur.capture(activity, handler, b -> {
            if (b == null) return;
            // Tinted once here (and with Accent tint): one full-screen draw a frame.
            accent.glass(new Canvas(b), new RectF(0, 0, b.getWidth(), b.getHeight()), 0, new Paint(Paint.DITHER_FLAG),
                    tone(0x8A48484E, 0x9E0B0B0D), 1, 0, b.getWidth());
            sheetFrostPaint.setShader(screenShader(b));
            sheetFrosted = true;
            gridDirty = true;
            sheetLayer.invalidate();
            wake();
        });
    }

    /** [custom] A ScreenBlur copy stretched over the screen. */
    private BitmapShader screenShader(Bitmap b) {
        BitmapShader shader = Frost.filter(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP), BitmapShader.FILTER_MODE_LINEAR);
        Matrix m = new Matrix();
        m.setScale((float) w / b.getWidth(), (float) h / b.getHeight());
        shader.setLocalMatrix(m);
        return shader;
    }

    private void openSheet() {
        if (appsStale) reload();   // [custom] apps changed while it was closed
        int hints = Prefs.holdHintsLeft();   // [custom] first-use hint: folders and Select several are behind a hold
        if (hints > 0) {
            Prefs.setHoldHintsLeft(hints - 1);
            showToast(Ui.tr("Hold OK on an app for more"));
        }
        sheetOpen = true;
        gridIndex = 0;
        scroll.snap(0);
        retargetGrid(true);
        retarget(false);
        sheet.target = 1;
        gridDirty = true;
    }

    private void closeSheet() {
        if (appMoving) dropGridMove();   // [custom] leaving All Apps keeps the app where it was moved
        if (selecting) endSelecting();   // [custom]
        sheetOpen = false;
        sheet.target = 0;
        retarget(false);
        if (shelfEdited) {     // the grid was kept as it was while open: apps that went to the shelf leave it now
            shelfEdited = false;
            reload();
        }
    }

    private void retargetGrid(boolean snap) {
        for (int i = 0; i < gridFocus.length; i++) {
            gridFocus[i].target = sheetOpen && i == gridIndex ? 1 : 0;
            if (snap) gridFocus[i].snap(gridFocus[i].target);
        }
        int rows = Math.max(1, (others.size() + COLUMNS - 1) / COLUMNS);
        int visible = Math.min(rows, VISIBLE_ROWS);
        int r = gridIndex / COLUMNS;
        float target = scroll.target;
        if (r < target) target = r;
        else if (r > target + visible - 1) target = r - visible + 1;
        scroll.target = Math.max(0, Math.min(rows - visible, target));
        if (snap) scroll.snap(scroll.target);
        spoken.focusMoved();
    }

    private void drawSheet(Canvas c) {
        if (sheetFrosted) c.drawRect(screen, sheetFrostPaint);   // [custom] the home screen, blurred
        else c.drawColor(0xA8000000);
        float shift = scroll.value * GRID_ROW * k;
        c.drawText(appMoving ? Ui.tr("Arrows move it · OK drops it · Back cancels")   // [custom]
                : selecting ? selectingTitle() : Ui.tr("All Apps"), w / 2f, 124 * k - shift, sheetTitle);
        int n = others.size();
        if (gridLabels == null || gridLabels.length != n) {
            gridLabels = new String[n];
            for (int i = 0; i < n; i++) {
                gridLabels[i] = TextUtils.ellipsize(others.get(i).label, gridLabel, (GRID_W - 10) * k, TextUtils.TruncateAt.END).toString();
            }
        }
        float gridWidth = COLUMNS * GRID_W + (COLUMNS - 1) * GRID_GAP;
        float left = (1920 - gridWidth) / 2 * k;
        float gridTop = GRID_TOP * k;
        for (int i = 0; i < n; i++) {
            int r = i / COLUMNS, col = i % COLUMNS;
            float y = gridTop + r * GRID_ROW * k - shift;
            if (y > h || y + GRID_ROW * k < 0) continue;
            float x = left + col * (GRID_W + GRID_GAP) * k;
            gridCell.set(x, y, x + GRID_W * k, y + GRID_H * k);
            if (i < gridSlideX.length) gridCell.offset(gridSlideX[i].value, gridSlideY[i].value);   // [custom] sliding
            float f = gridFocus[i].value;
            boolean tick = selecting && others.get(i).kind == HomeApps.APP;   // [custom]
            boolean on = tick && selected.contains(others.get(i).pkg);
            float tilt = wiggleAngle(appMoving && i == gridIndex || on);   // [custom] the shelf's wiggle
            if (tilt != 0) { c.save(); c.rotate(tilt, gridCell.centerX(), gridCell.centerY()); }
            drawCard(c, others.get(i), popCell(gridCell, i, on), GRID_RADIUS * k, f, appMoving && i == gridIndex ? 0.16f : 0.08f,
                    sheetOpen && i == gridIndex && !appMoving ? 1 + i : 0);   // [custom] lifted
            if (tilt != 0) c.restore();
            if (tick) drawCheck(c, cell, on);
            else if (others.get(i).fresh) {   // [custom] installed today: a blue dot in the corner
                c.drawCircle(cell.right - 16 * k, cell.top + 16 * k, 7 * k, freshDot);
            }
            if (sheetOpen && i == gridIndex) focusedCell.set(cell);
            gridLabel.setColor(blend(gridDim, 0xFFFFFFFF, Ui.clamp(f)));   // [custom] gridDim
            c.drawText(gridLabels[i], gridCell.centerX(), gridCell.bottom + (40 + 6 * f) * k, gridLabel);
        }
    }

    /** 16:9 sheet card. Focused (the shelf's subtle focus): it grows, with a shadow, a soft sheen and a thin border. */
    private void drawCard(Canvas c, HomeApps.Item it, RectF base, float radius, float f, float grow, int key) {
        float s = 1 + grow * f;
        float cx = base.centerX(), cy = base.centerY();
        cell.set(cx - base.width() * s / 2, cy - base.height() * s / 2, cx + base.width() * s / 2, cy + base.height() * s / 2);
        float r = radius * s;
        float fc = Ui.clamp(f);
        if (f > 0.01f) {
            tmp.set(cell);
            tmp.offset(0, 16 * k * f);
            shadow.setColor(Ui.alpha(0xFF000000, 0.55f * fc));
            shadows.draw(c, tmp, r, SHADOW_BLUR * k, shadow);
        }
        if (it.tile != null) roundImage(c, it.tile, it.tileShader, cell, r);
        if (f > 0.01f) {
            float bh = base.height();
            if (cardSheen == null || cardSheenH != bh) {
                cardSheen = new LinearGradient(0, -bh / 2, 0, 0, 0x1AFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
                cardSheenH = bh;
            }
            c.save();
            c.translate(cx, cy);
            c.scale(s, s);
            tmp.set(-base.width() / 2, -bh / 2, base.width() / 2, bh / 2);
            sheen.setShader(cardSheen);
            sheen.setAlpha(Math.round(255 * fc));
            c.drawRoundRect(tmp, radius, radius, sheen);
            sheen.setAlpha(255);
            c.restore();
        }
        if (fc < 0.99f) {
            veil.setColor(Ui.alpha(0xFF000000, 0.08f * (1 - fc)));
            c.drawRoundRect(cell, r, r, veil);
        }
        border.setColor(0x14FFFFFF);
        c.drawRoundRect(cell, r, r, border);
        glow(c, cell, r, key, key != 0);   // [custom]
        if (f > 0.01f) {
            focusRing(c, cell, r, fc, 0xFFFFFFFF, 1);   // [custom] was a faint 1.5 px line (the sheet is always dark)
        }
    }

    // MARK: - Toasts

    void showToast(String text) {
        toasts.add(text);
        announceForAccessibility(text);
        wake();
    }

    /** [custom] Fades out the toast showing `text` now (or drops it from the queue): its hint no longer applies. */
    private void dismissToast(String text) {
        toasts.remove(text);
        if (toast != null && toastText != null && toastText.equals(text)) {
            long up = SystemClock.uptimeMillis();
            toastAt = Math.min(toastAt, up - (TOAST_MS - 400));   // starts the fade-out, unless it's already further
            toastLayer.invalidate();
            wake();
        }
    }

    /** Advances the toast queue; returns true while a toast fades in or out (animation). */
    private boolean tickToast(long up) {
        if (toast != null && up - toastAt > TOAST_MS) {
            toast = null;
            toastLayer.invalidate();
        }
        if (toast == null && toastPaint != null) {
            String next = toasts.poll();
            if (next != null) {
                toast = layout(next);
                toastText = next;
                toastAt = up;
            }
        }
        if (toast == null) return false;
        long age = up - toastAt;
        boolean fading = age < 350 || age > TOAST_MS - 450;
        if (fading) toastLayer.invalidate();
        return fading;
    }

    private float titleRight;   // where the top title ends (0: none), so toasts don't cover it

    private void drawToast(Canvas c) {
        if (toast == null) return;
        float age = (SystemClock.uptimeMillis() - toastAt) / 1000f;
        float a = Math.min(Ui.clamp(age / 0.3f), Ui.clamp((TOAST_MS / 1000f - age) / 0.4f));
        if (a <= 0) return;
        float padX = 28 * k, padY = 18 * k, icon = 26 * k, iconW = Symbols.width(getContext(), "bell", icon);
        float tw = toast.getWidth() + iconW + 16 * k, th = toast.getHeight();
        float toastTop = 64 * k - (1 - a) * 16 * k;
        // Centered, unless that covers the title (a long one, such as Continue Watching): then just right of it.
        float left = Math.max((w - tw) / 2f - padX, Math.min(titleRight + 40 * k, w - tw - 2 * padX - MARGIN * k));
        tmp.set(left, toastTop, left + tw + 2 * padX, toastTop + th + 2 * padY);
        int save = c.saveLayerAlpha(tmp.left - 4, tmp.top - 4, tmp.right + 4, tmp.bottom + 4, Math.round(255 * a));
        scene.glass(c, tmp, Math.min(tmp.height() / 2, 32 * k), SMOKE, 0.55f, 0, 0, 0.02f, 1);
        Symbols.draw(getContext(), c, "bell", tmp.left + padX + iconW / 2, tmp.centerY(), icon, 0xEBFFFFFF);
        c.translate(tmp.left + padX + iconW + 16 * k, tmp.top + padY);
        toast.draw(c);
        c.restoreToCount(save);
    }

    private StaticLayout layout(String text) {
        int max = Math.round(720 * k);
        int width = (int) Math.min(max, Math.ceil(Layout.getDesiredWidth(text, toastPaint)));
        return StaticLayout.Builder.obtain(text, 0, text.length(), toastPaint, Math.max(1, width))
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build();
    }

    /** New notices from the main process (mode switches, the check after the TV boots): those from the last 24 h. */
    private void checkNotices() {
        final Context c = getContext().getApplicationContext();
        LOADER.execute(() -> {
            JSONArray list = HomeMode.state(c).optJSONArray("notices");
            if (list == null) return;
            long seen = ui.getLong("seenNotice", 0), newest = seen;
            long cutoff = System.currentTimeMillis() - 24 * 3600_000L;
            final List<String> fresh = new ArrayList<>();
            for (int i = list.length() - 1; i >= 0; i--) {   // the list comes newest first
                JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                long at = o.optLong("at");
                if (at <= seen || at < cutoff) continue;
                fresh.add(o.optString("text"));
                newest = Math.max(newest, at);
            }
            if (newest > seen) ui.edit().putLong("seenNotice", newest).apply();
            if (!fresh.isEmpty()) handler.post(() -> { for (String t : fresh) showToast(t); });
        });
    }

    // MARK: - Lists (in the background, so returning to the home screen isn't delayed)

    private void reload() {
        final Context c = getContext().getApplicationContext();
        final int orderAtLoad = orderRevision;
        // The shelf and All Apps (100 to 500 ms of package queries on a TV) only when they can have changed.
        long up = SystemClock.uptimeMillis();
        final boolean apps = appsStale || Prefs.version != appsVersion || Ui.generation != appsGeneration
                || up - appsAt > APPS_MAX_AGE_MS;
        if (apps) {
            appsStale = false;
            appsVersion = Prefs.version;
            appsGeneration = Ui.generation;
            appsAt = up;
        }
        // Without a full reload, "Last opened first" still reads the list again: an app opened from the screensaver in
        // another process (Android 11 to 12L) changed only the file.
        final List<HomeApps.Item> from = !apps && Prefs.shelfRecent() ? shelf : null;
        // CVTE boards (#577): the firmware's sources arrive a moment after the first lists were built, and the top
        // button set to an input (Home Settings > Live TV button) is made from them as the drawer is. Read before
        // the lists are built, so rows that arrive meanwhile are asked for again rather than taken as drawn.
        final int cvteGen = HomeApps.cvteGeneration();
        final boolean cvteNew = cvteGen != cvteGenDrawn;
        LOADER.execute(() -> {
            // An input on the shelf follows its device (its name, its icon): the shelf alone is read again for that,
            // on every return to the home screen too, since the inputs change while it isn't showing.
            final List<HomeApps.Item> s = apps || HomeApps.shelfInputsChanged(c) ? HomeApps.shelf(c, true) : null;
            final List<HomeApps.Item> recent = from != null ? Recent.order(c, from) : null;
            final List<HomeApps.Item> st = statusList(c);
            final List<HomeApps.Item> d = drawerList(c);
            final List<HomeApps.Item> o = apps ? HomeApps.others(c) : null;
            final List<HomeApps.Item> top = apps || cvteNew ? HomeApps.topButtons(c) : null;   // they change with Prefs too
            // Only read when it's shown: with the picks or the clock, Continue Watching costs nothing.
            final String mode = Prefs.topContent();
            final boolean allowed = WatchNext.allowed(c);
            // [custom] also for the Continue Watching row, with the same title from two apps (Nuvio Arc and One) once
            final List<WatchNext.Item> w = mode.equals(Prefs.TOP_CONTINUE) || Prefs.cwRow()
                    ? mergeWatching(WatchNext.load(c)) : new ArrayList<>();
            handler.post(() -> {
                // A provider/package refresh must not cancel a drag or undo a move that was just saved.
                boolean keepOrder = reordering || pendingOrderSaves > 0 || orderAtLoad != orderRevision;
                if (top != null && !keepOrder) setLightButtons(top);
                setTopContent(mode, w, allowed);
                if (s != null && !keepOrder) setShelf(s);
                else if (s == null && recent != null && shelf == from && !keepOrder) showRecent(recent);
                if (s != null && keepOrder) appsStale = true;
                setStatusItems(st);
                setDrawerItems(d);
                // [custom] All Apps open (Back brings it back now): the new list goes in too, unless something is in progress
                if (o != null && (!sheetOpen || !selecting && !menuOpen)) {
                    setOthers(o);
                    if (sheetOpen) refreshOpenFolder();   // Back from Downloader (in a folder) comes back to that folder: it follows too
                } else if (o != null) appsStale = true;   // in the middle of a move, a selection or a menu: next time
                if (!(cvteNew && keepOrder)) cvteGenDrawn = cvteGen;   // built from these rows (the buttons too)
            });
        });
    }

    /** Apps installed, removed or updated (also while another app is open): the next reload reads them again. */
    private final LauncherApps.Callback packages = new LauncherApps.Callback() {
        @Override public void onPackageAdded(String pkg, UserHandle user) {
            HomeMode.packageChanged(getContext(), pkg);   // a package turned back on can come as added
            appsChanged();
        }
        @Override public void onPackageRemoved(String pkg, UserHandle user) { appsChanged(); }
        @Override public void onPackageChanged(String pkg, UserHandle user) {
            HomeMode.packageChanged(getContext(), pkg);
            appsChanged();
        }
        @Override public void onPackagesAvailable(String[] pkgs, UserHandle user, boolean replacing) { appsChanged(); }
        @Override public void onPackagesUnavailable(String[] pkgs, UserHandle user, boolean replacing) { appsChanged(); }
    };

    private void appsChanged() {
        appsStale = true;
        if (running) {   // [custom] an install sends several events: one reload after they stop, not one per event
            handler.removeCallbacks(reloadSoon);
            handler.postDelayed(reloadSoon, 1500);
        }
    }

    // MARK: - Keys: only the arrows, OK, Back and Settings (system keys pass through to the system)

    /** A mouse (or a touch screen) clicks what is under it, like OK on the focused item. */
    @Override public boolean onTouchEvent(MotionEvent e) {
        wake();   // [custom] the frame loop rests while a panel is still
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchX = e.getX();
                touchY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (Math.hypot(e.getX() - touchX, e.getY() - touchY) < 24 * k) tap(e.getX(), e.getY());
                return true;
            default:
                return true;
        }
    }

    /** A mouse moves the focus to what is under the pointer, like a trackpad on tvOS. */
    @Override public boolean onHoverEvent(MotionEvent e) {
        wake();   // [custom] the frame loop rests while a panel is still
        if (e.getActionMasked() == MotionEvent.ACTION_HOVER_MOVE) hover(e.getX(), e.getY());
        return true;
    }

    /** The mouse wheel moves through the shelf, the cards, the drawer and All Apps. */
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        wake();   // [custom] the frame loop rests while a panel is still
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v != 0) {
                wheel(v < 0 ? 1 : -1);
                return true;
            }
        }
        return super.onGenericMotionEvent(e);
    }

    /**
     * The item the pointer was last over (zone * 1000 + index, -1: none). Hover moves the focus only when the pointer
     * comes onto another item, as LG's mouseover does: a resting pointer nudged by a hand (an air mouse) doesn't pull
     * the focus back from where the arrows took it.
     */
    private int hovered = -1;
    private static final int H_MENU = 7, H_GRID = 8;   // hover's codes for the menu's rows and All Apps' cells

    /** True when the pointer has just come onto (zone, index); index -1 (nothing there) only forgets the last one. */
    private boolean entered(int zone, int index) {
        int code = index < 0 ? -1 : zone * 1000 + index;
        if (code == hovered) return false;
        hovered = code;
        return code >= 0;
    }

    private void hover(float x, float y) {
        wake();
        if (reordering) return;
        if (menuOpen) {   // only the menu's rows: what's behind it stays as it was
            int row = menuAt(x, y);
            if (entered(H_MENU, row)) moveMenu(row - menuIndex);
            return;
        }
        if (sheetOpen) {
            int hit = gridAt(x, y, true);
            if (entered(H_GRID, hit) && hit != gridIndex) {
                gridIndex = hit;
                retargetGrid(false);
                gridDirty = true;
            }
            return;
        }
        if (drawerOpen) {
            int hit = hit(drawerRects, x, y);
            if (entered(Z_DRAWER, hit) && (zone != Z_DRAWER || drawerIndex != hit)) {
                zone = Z_DRAWER;
                drawerIndex = hit;
                retarget(false);
            }
            return;
        }
        x -= burnX;   // the layers below are drawn that far from their resting places (BurnIn)
        y -= burnY;
        int z = Z_TOP, hit = topAt(x, y);
        if (hit < 0) {
            z = Z_CARDS;
            hit = cardAt(x, y, true);
        }
        if (hit < 0) {
            z = Z_WATCH;
            hit = watchAt(x, y, true);
        }
        if (hit < 0) {
            z = Z_SHELF;
            hit = tileAt(x, y);
        }
        if (!entered(z, hit)) return;
        int now = zone == Z_TOP ? topIndex : zone == Z_CARDS ? cardIndex : zone == Z_WATCH ? watchIndex : shelfIndex;
        if (zone == z && now == hit) return;
        zone = z;
        if (z == Z_TOP) {
            topIndex = hit;
            if (hit < SEARCH) selectTab(hit);   // as with the arrows (and on LG): focusing a tab selects it
        } else if (z == Z_CARDS) {
            cardIndex = hit;
        } else if (z == Z_WATCH) {
            watchIndex = hit;
        } else {
            shelfIndex = hit;
        }
        retarget(false);
    }

    private void wheel(int dir) {
        wake();
        if (reordering) return;   // the arrows move the lifted app; the wheel would move the focus off it
        if (menuOpen) {
            moveMenu(dir);
        } else if (sheetOpen) {
            int next = Math.max(0, Math.min(others.size() - 1, gridIndex + dir * COLUMNS));
            if (next != gridIndex) {
                gridIndex = next;
                retargetGrid(false);
                gridDirty = true;
            }
        } else if (drawerOpen) {
            int next = Math.max(0, Math.min(drawerItems.size() - 1, drawerIndex + dir));
            if (next != drawerIndex) {
                zone = Z_DRAWER;
                drawerIndex = next;
                retarget(false);
            }
        } else if (zone == Z_CARDS && !cards.isEmpty()) {
            int next = Math.max(0, Math.min(cards.size() - 1, cardIndex + dir));
            if (next != cardIndex) {
                cardIndex = next;
                retarget(false);
            }
        } else if (zone == Z_WATCH && !watching.isEmpty()) {
            int next = Math.max(0, Math.min(watching.size() - 1, watchIndex + dir));
            if (next != watchIndex) {
                watchIndex = next;
                retarget(false);
            }
        } else if (!shelf.isEmpty()) {
            int next = Math.max(0, Math.min(shelf.size() - 1, shelfIndex + dir));
            if (next != shelfIndex) {
                zone = Z_SHELF;
                shelfIndex = next;
                retarget(false);
            }
        }
    }

    private void tap(float x, float y) {
        wake();
        if (reordering) return;
        if (menuOpen) {   // a click on a row picks it; anywhere else closes the menu (never what's behind it)
            int row = menuAt(x, y);
            if (row < 0) {
                closeMenu(false);
                click.move();
                return;
            }
            menuIndex = row;
            menuPick.target = row;
            pickMenu();
            return;
        }
        if (sheetOpen) {
            int hit = gridAt(x, y, false);
            if (hit >= 0) {
                gridIndex = hit;
                retargetGrid(false);
                gridDirty = true;   // [custom] no move sound: activate's is the click's one
                activate();
            }
            return;
        }
        if (drawerOpen) {
            int hit = hit(drawerRects, x, y);
            if (hit >= 0) {
                zone = Z_DRAWER;
                drawerIndex = hit;
                retarget(false);
                activate();
            }
            return;
        }
        x -= burnX;   // as in hover
        y -= burnY;
        int hit = topAt(x, y);
        if (hit >= 0) {
            zone = Z_TOP;
            topIndex = hit;
            retarget(false);
            activate();
            return;
        }
        hit = cardAt(x, y, false);
        if (hit >= 0) {
            zone = Z_CARDS;
            cardIndex = hit;
            retarget(false);
            activate();
            return;
        }
        hit = watchAt(x, y, false);
        if (hit >= 0) {
            zone = Z_WATCH;
            watchIndex = hit;
            retarget(false);
            activate();
            return;
        }
        hit = tileAt(x, y);
        if (hit >= 0) {
            zone = Z_SHELF;
            shelfIndex = hit;
            retarget(false);
            activate();
        }
    }

    /** The menu's row under a point, if any. */
    private int menuAt(float x, float y) {
        for (int i = 0; i < menuCount; i++) {
            menuRow(i, hitBox);
            if (hitBox.contains(x, y)) return i;
        }
        return -1;
    }

    /**
     * The tab or round button under a point: the tabs only with the picks, and only the buttons there now (a shorter
     * list leaves the old places of the others in topRects).
     */
    private int topAt(float x, float y) {
        int hit = hit(topRects, x, y);
        return hit >= TABS + lightButtons.size() || hit >= 0 && hit < TABS && !picksMode() ? -1 : hit;
    }

    /**
     * The picks' card under a point, if any. Hovering (`still`) only takes a card that keeps its row where it is: the
     * row scrolls so the focused card is the third (retarget), so hovering the one peeking in at the edge, or the first
     * one of a scrolled row, would slide the next one under the pointer, and the focus would run along the row as the
     * pointer moves. A click takes any card.
     */
    private int cardAt(float x, float y, boolean still) {
        int hit = hit(cardRects, x, y);
        if (hit < 0 || hit >= cards.size()) return -1;
        return still && (cardHighlight ? Math.max(0, hit - 4) != cardScroll.target : zone == Z_CARDS && hit != cardIndex) ? -1 : hit;   // [custom]
    }

    /** The Continue Watching card under a point, if any (only the ones on screen; `still` as in cardAt). */
    private int watchAt(float x, float y, boolean still) {
        if (!continueMode()) return -1;
        for (int i = 0; i < watching.size(); i++) {
            watchRect(i, hitBox);
            if (hitBox.left > w || hitBox.right <= watchLeftEdge()) continue;
            if (!hitBox.contains(x, y)) continue;
            return still && watchScrollFor(i) != watchScroll.target ? -1 : i;
        }
        return -1;
    }

    /**
     * The shelf tile under a point, if any: only the ones on screen. The next tile's place is just past the glass, at the
     * screen's edge, and a pointer resting there would scroll the shelf one app at a time to its end.
     */
    private int tileAt(float x, float y) {
        int last = Math.min(tileRects.length, shelfFirst + Math.min(shelf.size(), shelfVisible));
        for (int i = shelfFirst; i < last; i++) if (tileRects[i].contains(x, y)) return i;
        return -1;
    }

    private static int hit(RectF[] rects, float x, float y) {
        for (int i = 0; i < rects.length; i++) if (!rects[i].isEmpty() && rects[i].contains(x, y)) return i;
        return -1;
    }

    /**
     * The All Apps cell under a point, if any (the sheet's own layout, scrolled). Hovering (`still`) only takes the
     * rows on screen: a row peeks in at the bottom (and at the top once scrolled), and focusing it would scroll the
     * next one under the pointer (retargetGrid's rows).
     */
    private int gridAt(float x, float y, boolean still) {
        float gridWidth = COLUMNS * GRID_W + (COLUMNS - 1) * GRID_GAP;
        float left = (1920 - gridWidth) / 2 * k, top = GRID_TOP * k - scroll.value * GRID_ROW * k;
        float cw = GRID_W * k, ch = GRID_H * k, gap = GRID_GAP * k, row = GRID_ROW * k;
        for (int i = 0; i < others.size(); i++) {
            int r = i / COLUMNS, col = i % COLUMNS;
            float x0 = left + col * (cw + gap), y0 = top + r * row;
            if (x >= x0 && x < x0 + cw && y >= y0 && y < y0 + ch) {
                if (still && (r < scroll.target || r > scroll.target + VISIBLE_ROWS - 1)) return -1;
                focusedCell.set(x0, y0, x0 + cw, y0 + ch);
                return i;
            }
        }
        return -1;
    }

    boolean onKey(KeyEvent e) {
        wake();
        click.key(e);   // [custom]
        if (menuOpen) return menuKey(e);
        if (folderOpen) return folderKey(e);   // [custom]
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (recents != null && recents.isOpen()) {   // not as it fades out: an OK or ▲ then is the home screen's, not a card's
            int was = recents.focus();
            boolean handled = recents.key(e);
            recentLayer.invalidate();
            if (recents.focus() != was) spoken.focusMoved();
            if (!recents.visible() || recents.count() == 0) spoken.readAgain();
            return handled;
        }
        if (down && e.getKeyCode() == KeyEvent.KEYCODE_APP_SWITCH && !Prefs.recents().equals("off")) {
            openRecents();
            return true;
        }
        if (reordering) return reorderKey(e, down);
        int code = e.getKeyCode();
        if (down && pace.tooSoon(e)) return true;   // [custom]
        if (down && code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER
                && code != KeyEvent.KEYCODE_NUMPAD_ENTER) {
            holdArmed = false;      // another key while OK is held: no move mode, no menu
            handler.removeCallbacks(holdStart);
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down) move(-1, 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) move(1, 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) move(0, -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) move(0, 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                // Opens on release, and only if the press happened here: the release of an OK pressed inside another
                // app opens nothing.
                // Held (~0.5 s) on a shelf app: move mode; on an app in All Apps: on or off the shelf (with Folders in
                // All Apps on, its menu, and a folder's); on a Continue Watching card: its menu. A timer, since not
                // every remote repeats a held key, or the long-press repeat, whichever comes first; the release after
                // a hold opens nothing.
                if (down) {
                    if (e.getRepeatCount() == 0) {
                        okDown = true;
                        okHeld = false;
                        handler.removeCallbacks(holdStart);
                        // [custom] was: sheetOpen ? canToggleShelf(gridIndex) : canReorder() || canHold() (the All Apps menu, picks' rating)
                        holdArmed = sheetOpen ? !appMoving && gridIndex < others.size() : canShelfMenu() || canReorder() || canHold() || canRate();
                        if (holdArmed) handler.postDelayed(holdStart, HOLD_MS);
                    } else if (okDown && holdArmed && e.isLongPress()) {
                        hold();
                    }
                } else {
                    holdArmed = false;
                    handler.removeCallbacks(holdStart);
                    if (okDown && !okHeld && !e.isCanceled() && spoken.keyClick()) activate();
                    okDown = okHeld = false;
                }
                return true;
            case KeyEvent.KEYCODE_SETTINGS:
            case KeyEvent.KEYCODE_NOTIFICATION:
                // The remote's Settings button opens TV Settings; ours stay on the gear on screen. TCL's and Hisense's
                // gear (NOTIFICATION) is a Remote Buttons choice (RemoteKeys, first): with Nothing, the key is left alone.
                // Where the system takes the key first, it never gets here.
                if (RemoteKeys.HISENSE || RemoteKeys.TCL || RemoteKeys.HAIER) return false;
                if (down && e.getRepeatCount() == 0) HomeApps.open(activity, HomeApps.tvSettings(), this, w / 2, h / 2, 1, 1);
                return true;
            case KeyEvent.KEYCODE_MENU:
                // Philips' Google TV TA7 sends a plain MENU from its Menu button (scan code 139, #522), which nothing on
                // our home screen answered: there it opens TV Settings. Only here, never through the key service, so
                // Menu inside other apps stays theirs; on other brands the key is left alone.
                if (!RemoteKeys.PHILIPS_GTV) return false;
                if (down && e.getRepeatCount() == 0) HomeApps.open(activity, HomeApps.tvSettings(), this, w / 2, h / 2, 1, 1);
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (down) {
                    if (e.getRepeatCount() == 0) backDown = true;
                } else {
                    if (backDown && !e.isCanceled()) back();
                    backDown = false;
                }
                return true;
            default:
                return false;
        }
    }

    private void back() {
        if (sheetOpen && appMoving) {   // [custom] Back puts the moved app where it was
            cancelGridMove();
        } else if (sheetOpen && selecting) {   // [custom] Back ends Select several
            endSelecting();
        } else if (sheetOpen) {
            closeSheet();
        } else if (zone == Z_DRAWER || zone == WIDGETS) {
            closeDrawer();
            retarget(false);
        } else if (zone != Z_SHELF) {
            if (zone == Z_WATCH || zone == Z_GENRE) rows.target = 0;   // [custom] leaving the rows lowers them
            zone = Z_SHELF;
            retarget(false);
        } else {
            return;
        }
        click.back();   // [custom] here and wherever Back closes something: was move()
    }

    private void move(int dx, int dy) {
        if (sheetOpen && appMoving) {   // [custom]
            moveGridApp(dx, dy);
            return;
        }
        if (sheetOpen) {
            moveGrid(dx, dy);
            return;
        }
        if (zone == Z_GENRE && dx != 0) {   // [custom] along a genre row
            moveGenre(dx);
            return;
        }
        if (dy != 0 && rowsActive() && (zone == Z_WATCH || zone == Z_GENRE || zone == Z_SHELF && dy > 0) && moveRows(dy)) return;   // [custom]
        if (moveLight(dx, dy)) return;
        switch (zone) {
            case Z_SHELF:
                if (dx != 0) {
                    int next = Math.max(0, Math.min(shelf.size() - 1, shelfIndex + dx));
                    if (next == shelfIndex) return;
                    shelfIndex = next;
                } else if (dy < 0) {
                    if (hero != null && hero.button) {
                        zone = Z_HERO;
                    } else if (!statusItems.isEmpty()) {
                        zone = Z_STATUS;
                        statusIndex = shelf.isEmpty() ? 0 : nearest(statusRects, tileRects[shelfIndex].centerX());
                    } else {
                        return;
                    }
                } else {
                    if (drawerItems.isEmpty()) return;
                    openDrawer();
                }
                break;
            case Z_HERO:
                if (dx != 0) {
                    if (!browse(dx)) return;
                } else if (dy < 0) {
                    if (statusItems.isEmpty()) return;
                    zone = Z_STATUS;
                    statusIndex = 0;
                } else {
                    zone = Z_SHELF;
                }
                break;
            case Z_STATUS:
                if (dx != 0) {
                    int next = Math.max(0, Math.min(statusItems.size() - 1, statusIndex + dx));
                    if (next == statusIndex) return;
                    statusIndex = next;
                } else if (dy > 0) {
                    if (hero != null && hero.button) {
                        zone = Z_HERO;
                    } else {
                        zone = Z_SHELF;
                        if (!shelf.isEmpty()) shelfIndex = nearest(tileRects, statusRects[statusIndex].centerX());
                    }
                } else {
                    return;
                }
                break;
            case WIDGETS: {
                List<Integer> on = widgets();
                int at = on.indexOf(widgetIndex);
                if (dy < 0 || at < 0) {
                    zone = Z_DRAWER;
                } else if (dx != 0 && at + dx >= 0 && at + dx < on.size()) {
                    widgetIndex = on.get(at + dx);
                } else {
                    return;
                }
                break;
            }
            default:
                if (dx != 0) {
                    int next = Math.max(0, Math.min(drawerItems.size() - 1, drawerIndex + dx));
                    if (next == drawerIndex) return;
                    drawerIndex = next;
                } else if (dy < 0) {
                    closeDrawer();
                } else if (talkBack() && !widgets().isEmpty()) {
                    // Only with TalkBack: the widgets are there to be read, and this is how it gets to them.
                    zone = WIDGETS;
                    widgetIndex = widgets().get(0);
                } else {
                    return;
                }
                break;
        }
        retarget(false);
        click.move();
    }

    private static int nearest(RectF[] rects, float x) {
        int best = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < rects.length; i++) {
            float d = Math.abs(rects[i].centerX() - x);
            if (d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }

    private void moveGrid(int dx, int dy) {
        int n = others.size();
        if (n == 0) return;
        int r = gridIndex / COLUMNS, col = gridIndex % COLUMNS;
        int rows = (n + COLUMNS - 1) / COLUMNS;
        int next = gridIndex;
        if (dx != 0) {
            int candidate = gridIndex + dx;
            if (candidate >= 0 && candidate < n && candidate / COLUMNS == r) next = candidate;
        } else {
            int targetRow = r + dy;
            if (targetRow >= 0 && targetRow < rows) next = Math.min(n - 1, targetRow * COLUMNS + col);
        }
        if (next == gridIndex) return;
        gridIndex = next;
        retargetGrid(false);
        click.move();
        gridDirty = true;
    }

    /** Home pressed twice (HomeActivity). */
    void showRecents() {
        openRecents();
    }

    /** Recent Apps over a blurred copy of the screen (without the copy, over a dark veil). */
    private void openRecents() {
        if (recents == null) {
            recents = new RecentApps(activity, new RecentApps.Host() {
                @Override public void open(HomeApps.Item item) {
                    handler.post(() -> {
                        if (!HomeApps.open(activity, item, HomeView.this, getWidth() / 2, getHeight() / 2, 1, 1)) {
                            showToast(Ui.trf("Couldn't open {app}.", "app", item.label));
                        }
                    });
                }
                @Override public void repaint() {
                    recentLayer.postInvalidate();
                    handler.post(() -> { wake(); spoken.readAgain(); });   // the list arrived: TalkBack reads the cards
                }
            }, k, accent);
        }
        ScreenBlur.capture(activity, handler, blurred -> {
            recents.setBackdrop(blurred);
            recents.open();
            recentLayer.setVisibility(VISIBLE);
            recentLayer.invalidate();
            spoken.readAgain();
            wake();
        });
    }

    private void activate() {
        if (sheetOpen && appMoving) {   // [custom] OK drops the moved app
            dropGridMove();
            return;
        }
        wake();
        if (reordering) {   // TalkBack's click while moving an app: drop it
            dropReorder();
            return;
        }
        if (sheetOpen && selecting && !menuOpen) {   // [custom] OK ticks or unticks the app
            if (gridIndex < others.size()) toggleSelected(others.get(gridIndex));
            return;
        }
        if (menuOpen) {
            pickMenu();
            return;
        }
        HomeApps.Item it;
        RectF r;
        if (!sheetOpen && zone == WIDGETS) return;   // a widget is only read
        if (sheetOpen) {
            if (others.isEmpty()) return;
            it = others.get(gridIndex);
            r = focusedCell;
        } else if (zone == Z_HERO) {
            Recs.Pick p = currentPick();
            if (p == null || p.pkg == null) return;
            it = HomeApps.app(p.pkg, Recs.serviceName(p), p.link);
            r = heroButton;
        } else if (zone == Z_STATUS) {
            if (statusItems.isEmpty()) return;
            it = statusItems.get(statusIndex);
            r = statusRects[statusIndex];
        } else if (zone == Z_DRAWER) {
            if (drawerItems.isEmpty()) return;
            it = drawerItems.get(drawerIndex);
            r = drawerRects[drawerIndex];
        } else if (zone == Z_TOP) {
            if (topIndex == SEARCH) {   // [custom]
                click.open();
                openSearch(topRects[topIndex]);
                return;
            }
            if (topIndex < TABS) {
                selectTab(topIndex);
                return;
            }
            it = lightButtons.get(topIndex - TABS);
            r = topRects[topIndex];
        } else if (zone == Z_GENRE) {   // [custom]
            openGenreItem();
            return;
        } else if (zone == Z_WATCH) {
            if (watchIndex >= watching.size()) return;
            if (showWatchWith(watching.get(watchIndex))) return;   // [custom] its app or another one: ask which
            click.open();
            openWatching(watching.get(watchIndex));
            return;
        } else if (zone == Z_CARDS) {
            Recs.Pick p = cardIndex < cards.size() ? cards.get(cardIndex) : null;
            if (p != null && openPage(p, cardRects[cardIndex])) return;   // [custom]
            if (p == null || p.pkg == null) return;
            if (showOpenWith(p)) return;   // [custom] two or more apps chosen: ask which one
            it = HomeApps.app(p.pkg, Recs.serviceName(p), p.link);
            r = cardRects[cardIndex];
        } else {
            if (shelf.isEmpty()) return;
            it = shelf.get(shelfIndex);
            r = tileRects[shelfIndex];
        }
        click.open();
        if (it.kind == HomeApps.FOLDER) {   // [custom] the folder grows out of its tile
            openFolder(it, r);
            return;
        }
        if (it.kind == HomeApps.SEARCH) {   // [custom]
            openSearch(r);
            return;
        }
        if (it.kind == HomeApps.RECENTS) {
            openRecents();
            return;
        }
        if (it.kind == HomeApps.HOME_ASSISTANT) {
            pressHome(it);
            return;
        }
        if (it.kind == HomeApps.BLUETOOTH) {
            pressBluetooth(it);
            return;
        }
        if (it.kind == HomeApps.ALL_APPS) {
            frostSheet();   // [custom]
            openSheet();
            return;
        }
        if (it.kind == HomeApps.INPUTS) {
            openInputs();
            return;
        }
        final boolean statusPanel = it.intent != null && it.intent.getComponent() != null
                && it.intent.getComponent().getClassName().endsWith("TvStatusActivity");
        if (it.kind == HomeApps.SETTINGS || statusPanel) {   // [custom] the panel's glass is this screen, blurred (ScreenBlur)
            final int x = Math.round(r.left), y = Math.round(r.top), rw = Math.round(r.width()), rh = Math.round(r.height());
            final boolean dark = night >= 0.5f;
            ScreenBlur.capture(activity, handler, blurred -> {
                if (statusPanel) TvStatusActivity.setBackdrop(blurred, dark); else SettingsActivity.setBackdrop(blurred, dark);
                if (!HomeApps.open(activity, it, this, x, y, rw, rh)) showToast(Ui.trf("Couldn't open {app}.", "app", it.label));
            });
            return;
        }
        boolean opened = HomeApps.open(activity, it, this, Math.round(r.left), Math.round(r.top),
                Math.round(r.width()), Math.round(r.height()));
        if (!opened) showToast(Ui.trf("Couldn't open {app}.", "app", it.label));
        else if (sheetOpen) { returnToSheet = true; returnFolderKey = null; }   // [custom] Back from the app: All Apps as it was
    }

    // MARK: - Holding OK: All Apps puts the app on the shelf or takes it off (with Folders in All Apps on, a menu
    // with that and the folders); on the shelf, the app is lifted to move; on a Continue Watching card, its menu opens

    private void hold() {
        if (sheetOpen) {
            if (appMoving) return;   // [custom]
            handler.removeCallbacks(holdStart);
            holdArmed = false;
            okHeld = true;      // the release must not open the app
            okDown = false;     // the menu gets keys now
            showAppMenu();      // [custom] was toggleShelf(): Move, Add to / Remove from shelf, App info
        } else if (canShelfMenu()) {   // [custom]
            showShelfMenu();
        } else if (canReorder()) {
            startReorder();
        } else if (canHold()) {
            handler.removeCallbacks(holdStart);
            holdArmed = false;
            okDown = false;     // the menu gets keys now: this press's release must not pick an option
            showMenu();
        } else if (canRate()) {   // [custom] Your taste
            handler.removeCallbacks(holdStart);
            holdArmed = false;
            okHeld = true;      // the release must not open the pick
            okDown = false;
            if (Prefs.titlePage()) {   // Love it and Not for me are on its page: holding plays it
                playNow = true;
                activate();
                playNow = false;
                return;
            }
            showRateMenu(zone == Z_GENRE ? genreItems.get(genreSection).get(genreItem[genreSection]) : cards.get(cardIndex));
        }
    }

    /** TalkBack's long click on an app in All Apps (once per press, if the remote's hold also arrives). */
    private void a11yHold() {
        if (SystemClock.uptimeMillis() - toggledAt < 1000) return;
        if (okDown) okHeld = true;     // the remote's release must not open the app
        if (gridIndex < others.size() && offersOptions(others.get(gridIndex))) {   // [custom] App options is in the menu
            okDown = false;
            showAppMenu();
            return;
        }
        toggleShelf();
    }

    private boolean canToggleShelf(int i) {
        if (!sheetOpen || i >= others.size()) return false;
        HomeApps.Item it = others.get(i);
        return it.kind == HomeApps.APP && it.pkg != null;
    }

    /** Puts the focused app at the end of the shelf, or takes it off if it's there; a toast says which. */
    private void toggleShelf() {
        if (canToggleShelf(gridIndex)) toggleShelf(others.get(gridIndex));
        else {
            handler.removeCallbacks(holdStart);
            holdArmed = false;
        }
    }

    private void toggleShelf(final HomeApps.Item it) {   // [custom] also from the menu of an app in an open folder
        handler.removeCallbacks(holdStart);
        holdArmed = false;
        okHeld = true;
        toggledAt = SystemClock.uptimeMillis();
        final Context c = getContext().getApplicationContext();
        click.open();
        LOADER.execute(() -> {
            // On the shelf means shown there: an app that launches or an input the TV lists, within the limit, as
            // in Settings > Shelf (see ShelfKeys).
            List<String> list = new ArrayList<>(HomeApps.shelfPackages(c));
            PackageManager pm = c.getPackageManager();
            Set<String> launchable = new HashSet<>();
            List<Folders.Folder> folders = Folders.all();   // [custom] a folder on the shelf holds a place too
            for (String p : list) if (HomeApps.launchIntent(pm, p) != null || Folders.byKey(folders, p) != null) launchable.add(p);
            int max = HomeApps.maxShelf(c);
            List<String> shown = ShelfKeys.resolve(list, launchable, HomeApps.inputKeys(c), max);
            boolean on = shown.contains(it.pkg);
            final String text;
            list.remove(it.pkg);
            if (on) {
                text = Ui.trf("Removed from the shelf: {app}", "app", it.label);
            } else {
                if (shown.size() >= max) {
                    handler.post(() -> showToast(Ui.tr("The shelf is full. Make room in Free My TV Enhanced › Shelf.")));
                    return;
                }
                list.add(it.pkg);
                text = Ui.trf("Added to the shelf: {app}", "app", it.label);
            }
            Prefs.setShelf(list);   // here, so the next hold reads the new list
            handler.post(() -> {
                shelfEdited = true;
                showToast(text);
                reload();
            });
        });
    }

    // MARK: - [custom] Your taste: Love it / Not for me on a held pick (Taste, ENHANCED.md phase 4)

    private final RectF clipBox = new RectF();
    private boolean playNow;   // hold OK: past the title's page

    /** [custom] The title's own page, or false: it plays (hold OK, or Title page is off). */
    private boolean openPage(Recs.Pick p, RectF card) {
        if (playNow || !Prefs.titlePage() || p.id <= 0 || p.kind == null) return false;
        click.open();
        TitleActivity.open(activity, recs, p, this, card);
        return true;
    }

    private boolean canRate() {
        if (zone == Z_GENRE && !sheetOpen && !drawerOpen && genreSection < genreItems.size()) return true;
        return zone == Z_CARDS && !sheetOpen && !drawerOpen && picksMode() && cardIndex < cards.size() && cards.get(cardIndex).id > 0;
    }

    private void showRateMenu(Recs.Pick p) {
        if (menuOpen || menuTitlePaint == null || p.id <= 0) return;
        float width = (MENU_W - 2 * MENU_PAD) * k;
        menuItem = null;
        menuOpenPick = null;
        menuAppItem = null;
        menuRatePick = p;
        menuTitle = TextUtils.ellipsize(p.title, new TextPaint(menuTitlePaint), width, TextUtils.TruncateAt.END).toString();
        menuSub = Taste.on() ? "" : Ui.tr("Used when Suggestions is Your taste");
        menuOptions[0] = Ui.tr("Love it");
        menuOptions[1] = Ui.tr("Not for me");
        menuOptions[2] = Ui.tr("Cancel");
        menuCount = 3;
        layoutMenu();
        menuOpen = true;
        menuIndex = 0;
        menuPick.snap(0);
        menu.target = 1;
        menuLayer.setVisibility(VISIBLE);
        menuLayer.invalidate();
        wake();
        click.open();
        spoken.focusMoved();
    }

    /** Saved quietly (no restart); the picks are fetched again with the new taste (its stamp changed). */
    private void ratePick(Recs.Pick p, int choice) {
        if (choice == 0) {
            Prefs.loveTitle(Recs.key(p), p.title);
            showToast(Ui.trf("More like {title} coming up.", "title", p.title));
        } else if (choice == 1) {
            Prefs.notForMe(Recs.key(p));
            showToast(Ui.trf("{title} won't be suggested again.", "title", p.title));
        } else {
            click.move();
            return;
        }
        click.open();
        recs.refreshIfStale();
    }

    // MARK: - [custom] Undo: the shelf and the folders as they were before a hold-OK menu changed them

    private static final long UNDO_MS = 30_000;
    private String undoShelf, undoFolders;
    private long undoUntil;

    /** The first hold-OK: the hint has done its job. */
    private void heldOk() {
        if (Prefs.holdHintsLeft() > 0) Prefs.setHoldHintsLeft(0);
        dismissToast(Ui.tr("Hold OK on an app for more"));
    }

    private boolean undoReady() {
        return SystemClock.uptimeMillis() < undoUntil;
    }

    /** Before a menu choice: what it may change. Shortly after, if it changed something, Undo is offered for 30 s. */
    private void keepForUndo() {
        List<String> shelf = Prefs.shelf();
        undoShelf = shelf == null ? null : String.join(",", shelf);
        undoFolders = Prefs.foldersJson();
        handler.removeCallbacks(offerUndo);
        handler.postDelayed(offerUndo, 400);
    }

    private final Runnable offerUndo = () -> {
        List<String> shelf = Prefs.shelf();
        String now = shelf == null ? null : String.join(",", shelf);
        if (java.util.Objects.equals(now, undoShelf) && Prefs.foldersJson().equals(undoFolders)) return;
        undoUntil = SystemClock.uptimeMillis() + UNDO_MS;
        showToast(Ui.tr("Changed your mind? Hold OK and pick Undo."));
    };

    private void undo() {
        if (!undoReady()) return;
        undoUntil = 0;
        Prefs.setFoldersJson(undoFolders);
        Prefs.restoreShelf(undoShelf);
        shelfEdited = true;
        click.open();
        showToast(Ui.tr("Undone."));
        refreshOpenFolder();
        foldersChanged();
    }

    // MARK: - [custom] All Apps: the menu of a held app (Move, Add to / Remove from shelf, App info), ENHANCED.md

    private void showAppMenu() {
        if (menuOpen || menuTitlePaint == null || gridIndex >= others.size()) return;
        HomeApps.Item it = others.get(gridIndex);
        if (selecting) {   // [custom] what to do with the ticked apps
            showBulkMenu(it);
            return;
        }
        if (it.kind == HomeApps.FOLDER) {
            showFolderMenu(it);
            return;
        }
        float width = (MENU_W - 2 * MENU_PAD) * k;
        menuMode = M_APP;   // [custom] a folder choice before must not carry over to this menu
        menuItem = null;
        menuOpenPick = null;
        menuRatePick = null;
        menuAppItem = it;
        menuTitle = TextUtils.ellipsize(it.label, new TextPaint(menuTitlePaint), width, TextUtils.TruncateAt.END).toString();
        menuSub = "";
        int n = 0;
        heldOk();   // [custom]
        if (undoReady()) menuOptions[n++] = Ui.tr("Undo");   // [custom]
        menuOptions[n++] = Ui.tr("Move");
        if (canToggleShelf(gridIndex)) {
            menuOptions[n++] = HomeApps.shelfPackages(getContext()).contains(it.pkg) ? Ui.tr("Remove from the shelf") : Ui.tr("Add to the shelf");
        }
        if (it.kind == HomeApps.APP && it.pkg != null) menuOptions[n++] = Ui.tr("Add to folder");   // [custom] phase 6
        if (it.kind == HomeApps.APP && it.pkg != null) menuOptions[n++] = Ui.tr("Select several");   // [custom]
        if (it.kind == HomeApps.APP && it.pkg != null) menuOptions[n++] = Ui.tr("App info");
        if (it.kind == HomeApps.APP && it.pkg != null && AppLock.on(getContext())) {   // [custom] App lock
            menuOptions[n++] = AppLock.locked(getContext(), it.pkg) ? Ui.tr("Unlock") : Ui.tr("Lock");
        }
        if (offersOptions(it)) menuOptions[n++] = Ui.tr("App options");   // [custom]
        if (it.kind == HomeApps.APP && HomeMode.mayUninstall(getContext(), it.pkg)) menuOptions[n++] = Ui.tr("Uninstall");   // [custom]
        menuOptions[n++] = Ui.tr("Cancel");
        menuCount = n;
        layoutMenu();
        menuOpen = true;
        menuIndex = 0;
        menuPick.snap(0);
        menu.target = 1;
        menuLayer.setVisibility(VISIBLE);
        menuLayer.invalidate();
        wake();
        click.open();
        spoken.focusMoved();
    }

    private void pickAppMenu(HomeApps.Item it, int choice) {
        String option = choice < menuCount ? menuOptions[choice] : "";
        if (option.equals(Ui.tr("Undo"))) {   // [custom]
            undo();
            return;
        }
        if (menuMode == M_OPTIONS) {   // [custom] nothing here for Undo to bring back
            pickOption(it, option);
            return;
        }
        if (option.equals(Ui.tr("App options"))) {   // [custom]
            showOptions(it);
            return;
        }
        if (!option.isEmpty() && !option.equals(Ui.tr("Cancel"))) keepForUndo();   // [custom]
        if (menuMode == M_SHELF) {   // [custom]
            if (option.equals(Ui.tr("Move"))) startReorder();
            else if (option.equals(Ui.tr("Remove from the shelf"))) toggleShelf(it);
            else click.move();
            return;
        }
        if (menuMode != M_APP) {
            pickFolderMenu(it, choice, option);
            return;
        }
        if (option.equals(Ui.tr("Add to folder"))) {
            bulkPkgs.clear();
            showFolderPicker(it);
            return;
        }
        if (option.equals(Ui.tr("Select several"))) {   // [custom]
            selecting = true;
            selected.clear();
            selected.add(it.pkg);
            popSelected(gridIndex, true);
            gridDirty = true;
            sheetLayer.invalidate();
            click.open();
            return;
        }
        if (option.equals(Ui.tr("Lock"))) {   // [custom] App lock
            AppLock.setLocked(getContext(), it.pkg, true);
            showToast(Ui.trf("{app} is locked", "app", it.label));
            return;
        }
        if (option.equals(Ui.tr("Unlock"))) {   // [custom] the PIN first
            AppLock.ask(activity, Ui.tr("Unlock"), () -> {
                AppLock.setLocked(getContext(), it.pkg, false);
                showToast(Ui.trf("{app} is unlocked", "app", it.label));
            });
            return;
        }
        if (option.equals(Ui.tr("Move"))) {
            startGridMove();
        } else if (option.equals(Ui.tr("Add to the shelf")) || option.equals(Ui.tr("Remove from the shelf"))) {
            toggleShelf();
        } else if (option.equals(Ui.tr("App info"))) {
            openAppInfo(it);
        } else if (option.equals(Ui.tr("Uninstall"))) {   // [custom]
            confirmUninstall(java.util.Collections.singletonList(it.pkg));
        } else {
            click.move();
        }
    }

    // MARK: - [custom] App options (AppActions, Home Settings > App options): force stop, clear cache, clear data. One row
    // of a held app's menu opens them; with "on the shelf" too, holding OK there opens a menu instead of lifting the app.

    private boolean offersOptions(HomeApps.Item it) {
        return !Prefs.appOptions().equals("off") && it.kind == HomeApps.APP && AppActions.mayStop(getContext(), it.pkg);
    }

    /** A shelf app with something to choose: "Last opened first" places the apps itself, so no Move and no Remove there. */
    private boolean hasShelfMenu(HomeApps.Item it) {
        return Prefs.appOptions().equals("all") && it.kind == HomeApps.APP && it.pkg != null
                && (!Prefs.shelfRecent() || offersOptions(it));
    }

    private boolean canShelfMenu() {
        return !sheetOpen && !menuOpen && !reordering && !drawerOpen && zone == Z_SHELF && shelfIndex < shelf.size()
                && hasShelfMenu(shelf.get(shelfIndex));
    }

    private void showShelfMenu() {
        handler.removeCallbacks(holdStart);
        holdArmed = false;
        if (menuTitlePaint == null || !canShelfMenu()) return;
        okHeld = true;      // the release must not open the app
        okDown = false;     // the menu gets keys now
        HomeApps.Item it = shelf.get(shelfIndex);
        List<String> options = new ArrayList<>();
        if (canReorder()) options.add(Ui.tr("Move"));
        if (!Prefs.shelfRecent()) options.add(Ui.tr("Remove from the shelf"));
        if (offersOptions(it)) options.add(Ui.tr("App options"));
        options.add(Ui.tr("Cancel"));
        openMenuOf(M_SHELF, it, it.label, "", options);
    }

    /** The app under the focus, wherever its menu was opened (All Apps, an open folder, the shelf). */
    private HomeApps.Item focusedApp() {
        List<HomeApps.Item> list = folderOpen ? folderApps : sheetOpen ? others : zone == Z_SHELF ? shelf : null;
        int i = folderOpen ? folderIndex : sheetOpen ? gridIndex : shelfIndex;
        return list != null && i < list.size() ? list.get(i) : null;
    }

    /** The options' own menu; for an app behind App lock, its PIN first. */
    private void showOptions(HomeApps.Item it) {
        if (AppLock.on(getContext()) && AppLock.locked(getContext(), it.pkg)) {
            AppLock.ask(activity, Ui.tr("App options"), () -> openOptions(it));
        } else {
            openOptions(it);
        }
    }

    private void openOptions(HomeApps.Item it) {
        final Context c = getContext().getApplicationContext();
        LOADER.execute(() -> {
            final boolean data = AppActions.mayClearData(c, it.pkg);   // asks the package manager: not on the UI thread
            handler.post(() -> {
                HomeApps.Item now = focusedApp();
                if (!running || menuOpen || now == null || !it.pkg.equals(now.pkg)) return;   // the focus moved on meanwhile
                List<String> options = new ArrayList<>();
                options.add(Ui.tr("Force stop"));
                options.add(Ui.tr("Clear cache"));
                if (data) options.add(Ui.tr("Clear data…"));
                options.add(Ui.tr("Cancel"));
                openMenuOf(M_OPTIONS, it, it.label, Ui.tr("App options"), options);
            });
        });
    }

    private void pickOption(HomeApps.Item it, String option) {
        final Context c = getContext().getApplicationContext();
        if (option.equals(Ui.tr("Force stop"))) runAppAction(() -> AppActions.forceStop(c, it.pkg, it.label));
        else if (option.equals(Ui.tr("Clear cache"))) runAppAction(() -> AppActions.clearCache(c, it.pkg, it.label));
        else if (option.equals(Ui.tr("Clear data…"))) confirmClearData(it);
        else click.move();
    }

    /** Asks first, with Cancel focused: the app's sign-ins and settings go, and nothing brings them back. */
    private void confirmClearData(HomeApps.Item it) {
        final Context c = getContext().getApplicationContext();
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(Ui.trf("Clear the data of {app}?", "app", it.label))
                .setMessage(Ui.tr("This signs you out of it and deletes its settings and downloads, as if it was just installed. This can't be undone."))
                .setPositiveButton(Ui.tr("Clear data"), (dlg, w) -> runAppAction(() -> AppActions.clearData(c, it.pkg, it.label)))
                .setNegativeButton(Ui.tr("Cancel"), null)
                .show();
        d.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    /** On a thread of its own (the TV's ADB can take seconds); its answer is a toast. Nothing may escape (the watchdog counts it). */
    private void runAppAction(java.util.function.Supplier<String> action) {
        click.open();
        new Thread(() -> {
            try {
                String text = action.get();
                handler.post(() -> showToast(text));
            } catch (RuntimeException e) {
                AppLog.w("app action: " + e);
            }
        }, "app-action").start();
    }

    /** The app's page in the TV's settings (force stop, storage, uninstall); a toast if the TV has none. */
    private void openAppInfo(HomeApps.Item it) {
        click.open();
        try {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", it.pkg, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            AppLog.w("app info for " + it.pkg + ": " + e.getMessage());
            showToast(Ui.trf("Couldn't open {app}.", "app", Ui.tr("App info")));
        }
    }

    private void startGridMove() {
        if (gridIndex >= others.size()) return;
        gridMoveOrigin = new ArrayList<>(others);
        appMoving = true;
        gridDirty = true;
        sheetLayer.invalidate();
        click.open();
    }

    /** The lifted app trades places with its neighbor in that direction (rows: the app below or above it). */
    private void moveGridApp(int dx, int dy) {
        int n = others.size(), r = gridIndex / COLUMNS, col = gridIndex % COLUMNS;
        int next = gridIndex;
        if (dx != 0) {
            int candidate = gridIndex + dx;
            if (candidate >= 0 && candidate < n && candidate / COLUMNS == r) next = candidate;
        } else {
            int candidate = (r + dy) * COLUMNS + col;
            if (candidate >= 0 && candidate < n) next = candidate;
        }
        if (next == gridIndex) return;
        List<HomeApps.Item> list = new ArrayList<>(others);
        list.add(next, list.remove(gridIndex));
        others = list;
        int step = next > gridIndex ? 1 : -1;   // [custom] each app slides from the place it had
        for (int j = gridIndex; j != next; j += step) gridSlideFrom(j, j + step);
        gridSlideFrom(next, gridIndex);
        Spring moving = gridFocus[gridIndex];   // the focus travels with the app
        gridFocus[gridIndex] = gridFocus[next];
        gridFocus[next] = moving;
        gridLabels = null;
        gridIndex = next;
        retargetGrid(false);
        click.move();
        gridDirty = true;
    }

    private void gridSlideFrom(int now, int was) {
        if (now >= gridSlideX.length) return;
        float px = (GRID_W + GRID_GAP) * k, py = GRID_ROW * k;
        gridSlideX[now].snap((was % COLUMNS - now % COLUMNS) * px);
        gridSlideY[now].snap((was / COLUMNS - now / COLUMNS) * py);
        gridSlideX[now].target = gridSlideY[now].target = 0;
    }

    private void dropGridMove() {
        appMoving = false;
        gridMoveOrigin = null;
        List<String> keys = new ArrayList<>();
        for (HomeApps.Item it : others) if (it.key != null) keys.add(it.key);
        Prefs.setAllAppsOrder(keys);
        gridDirty = true;
        click.open();
    }

    private void cancelGridMove() {
        appMoving = false;
        if (gridMoveOrigin != null) {
            HomeApps.Item moved = others.get(gridIndex);
            setOthers(gridMoveOrigin);
            gridIndex = Math.max(0, others.indexOf(moved));
            retargetGrid(true);
        }
        appMoving = false;
        gridMoveOrigin = null;
        gridDirty = true;
    }

    // MARK: - [custom] Folders (Folders, ENHANCED.md phase 6)

    /** Opens a menu of the app menu's kind, with these options (the last is Cancel). */
    private void openMenuOf(int mode, HomeApps.Item it, String title, String sub, List<String> options) {
        heldOk();   // [custom]
        if (mode != M_FOLDER_PICK && mode != M_OPTIONS && undoReady()) {   // [custom] Undo first (the folder picker counts its rows)
            options = new ArrayList<>(options);
            options.add(0, Ui.tr("Undo"));
        }
        float width = (MENU_W - 2 * MENU_PAD) * k;
        menuItem = null;
        menuOpenPick = null;
        menuRatePick = null;
        menuAppItem = it;
        menuTitle = TextUtils.ellipsize(title, new TextPaint(menuTitlePaint), width, TextUtils.TruncateAt.END).toString();
        menuSub = sub;
        menuCount = Math.min(menuOptions.length, options.size());
        for (int i = 0; i < menuCount; i++) menuOptions[i] = options.get(i);
        menuMode = mode;
        layoutMenu();
        menuOpen = true;
        menuIndex = 0;
        menuPick.snap(0);
        menu.target = 1;
        menuLayer.setVisibility(VISIBLE);
        menuLayer.invalidate();
        wake();
        click.open();
        spoken.focusMoved();
    }

    /** Add to folder: every folder there is (but the one the app is already in), New folder, Cancel. For bulkPkgs
     *  when there are some (Select several), else for the app. */
    private void showFolderPicker(HomeApps.Item app) {
        menuFolders.clear();
        for (Folders.Folder f : Folders.all()) {
            if (bulkPkgs.isEmpty() && f.apps.contains(app.pkg)) continue;
            if (menuFolders.size() < menuOptions.length - 3) menuFolders.add(f);   // 11 rows fit the screen
        }
        List<String> options = new ArrayList<>();
        for (Folders.Folder f : menuFolders) options.add(f.name);
        options.add(Ui.tr("New folder"));
        options.add(Ui.tr("Cancel"));
        String title = bulkPkgs.size() > 1 ? Ui.trf("{n} apps", "n", bulkPkgs.size()) : app.label;
        openMenuOf(M_FOLDER_PICK, app, title, Ui.tr("Add to folder"), options);
    }

    /** [custom] Held OK while selecting in All Apps. */
    private void showBulkMenu(HomeApps.Item it) {
        int n = selected.size();
        List<String> options = new ArrayList<>();
        if (n > 0) {
            options.add(Ui.tr("Add to folder"));
            options.add(Ui.tr("Add to the shelf"));
            if (anyUninstallable()) options.add(Ui.tr("Uninstall"));   // [custom]
            options.add(Ui.tr("Clear the selection"));
        }
        options.add(Ui.tr("Done"));
        options.add(Ui.tr("Cancel"));
        openMenuOf(M_BULK, it, Ui.trf("{n} selected", "n", n), "", options);
    }

    /** [custom] Held OK while selecting in an open folder. */
    private void showFolderBulkMenu(HomeApps.Item it) {
        int n = selected.size();
        List<String> options = new ArrayList<>();
        if (n > 0) {
            options.add(Ui.tr("Remove from folder"));
            options.add(Ui.tr("Move to another folder"));
            options.add(Ui.tr("Add to the shelf"));                    // [custom]
            if (anyUninstallable()) options.add(Ui.tr("Uninstall"));   // [custom]
        }
        options.add(Ui.tr("Done"));
        options.add(Ui.tr("Cancel"));
        openMenuOf(M_FOLDER_BULK, it, Ui.trf("{n} selected", "n", n), folderItem.label, options);
    }

    private String selectingTitle() {
        return Ui.trf("{n} selected · OK ticks · Hold OK for actions · Back ends", "n", selected.size());
    }

    // [custom] The pop of a card just ticked (it springs a little bigger) or unticked (back down); the others hold still.
    private final Spring selPop = new Spring(0.3f, 0.55f, 1);
    private int selPopIndex = -1;
    private final RectF popRect = new RectF();

    private void popSelected(int index, boolean on) {
        selPopIndex = index;
        selPop.snap(on ? 0 : 1);
        selPop.target = on ? 1 : 0;
    }

    /** The card's rectangle, bigger by the pop: a ticked card sits 6% up, the one just toggled springs there. */
    private RectF popCell(RectF base, int index, boolean on) {
        float g = index == selPopIndex ? selPop.value : on ? 1 : 0;
        if (g < 0.002f && g > -0.002f) return base;
        popRect.set(base);
        popRect.inset(-base.width() * 0.03f * g, -base.height() * 0.03f * g);
        return popRect;
    }

    private void toggleSelected(HomeApps.Item it) {
        if (it.kind != HomeApps.APP || it.pkg == null) {
            click.move();
            return;
        }
        if (!selected.remove(it.pkg)) selected.add(it.pkg);
        popSelected(folderSelecting ? folderIndex : gridIndex, selected.contains(it.pkg));
        click.open();
        gridDirty = true;
        sheetLayer.invalidate();
        menuLayer.invalidate();
        spoken.focusMoved();
    }

    private void endSelecting() {
        selPopIndex = -1;
        selecting = false;
        folderSelecting = false;
        selected.clear();
        bulkPkgs.clear();
        gridDirty = true;
        sheetLayer.invalidate();
        menuLayer.invalidate();
    }

    /** A tick in the card's top right corner: filled when ticked, an empty ring when not. */
    private void drawCheck(Canvas c, RectF card, boolean on) {
        if (on) {   // [custom] a blue wash and ring: a ticked app is easy to find (card or label alike)
            float rr = GRID_RADIUS * k;
            checkFill.setStyle(Paint.Style.FILL);
            checkFill.setColor(0x302F7CF6);
            c.drawRoundRect(card, rr, rr, checkFill);
            checkLine.setStyle(Paint.Style.STROKE);
            checkLine.setStrokeWidth(5 * k);
            checkLine.setColor(0xFF2F7CF6);
            c.drawRoundRect(card, rr, rr, checkLine);
        }
        float r = 20 * k, cx = card.right - r - 12 * k, cy = card.top + r + 12 * k;
        checkFill.setStyle(Paint.Style.FILL);
        checkFill.setColor(on ? 0xFF2F7CF6 : 0x66000000);
        c.drawCircle(cx, cy, r, checkFill);
        checkLine.setStyle(Paint.Style.STROKE);
        checkLine.setStrokeCap(Paint.Cap.ROUND);
        checkLine.setStrokeWidth(4 * k);
        checkLine.setColor(0xFFFFFFFF);
        if (on) {
            c.drawLine(cx - 9 * k, cy, cx - 3 * k, cy + 7 * k, checkLine);
            c.drawLine(cx - 3 * k, cy + 7 * k, cx + 10 * k, cy - 7 * k, checkLine);
        } else {
            c.drawCircle(cx, cy, r - 2 * k, checkLine);
        }
    }

    /** A folder's own menu in All Apps. */
    private void showFolderMenu(HomeApps.Item folder) {
        List<String> options = new ArrayList<>();
        options.add(Ui.tr("Move"));
        options.add(Ui.tr("Rename"));
        options.add(HomeApps.shelfPackages(getContext()).contains(folder.key) ? Ui.tr("Remove from the shelf") : Ui.tr("Add to the shelf"));
        options.add(Ui.tr("Delete folder"));
        options.add(Ui.tr("Cancel"));
        openMenuOf(M_FOLDER, folder, folder.label, "", options);
    }

    /** Held OK on an app inside the open folder. */
    private void showInFolderMenu() {
        if (!folderOpen || folderIndex >= folderApps.size() || menuOpen) return;
        HomeApps.Item app = folderApps.get(folderIndex);
        if (folderSelecting) {   // [custom]
            showFolderBulkMenu(app);
            return;
        }
        List<String> options = new ArrayList<>();
        if (folderApps.size() > 1) options.add(Ui.tr("Move"));   // [custom] its place in the folder
        options.add(Ui.tr("Remove from folder"));
        options.add(Ui.tr("Move to another folder"));   // [custom]
        options.add(HomeApps.shelfPackages(getContext()).contains(app.pkg)   // [custom]
                ? Ui.tr("Remove from the shelf") : Ui.tr("Add to the shelf"));
        options.add(Ui.tr("Select several"));            // [custom]
        options.add(Ui.tr("App info"));                  // [custom]
        if (offersOptions(app)) options.add(Ui.tr("App options"));   // [custom]
        if (HomeMode.mayUninstall(getContext(), app.pkg)) options.add(Ui.tr("Uninstall"));   // [custom]
        options.add(Ui.tr("Cancel"));
        openMenuOf(M_IN_FOLDER, app, app.label, folderItem.label, options);
    }

    private void pickFolderMenu(HomeApps.Item it, int choice, String option) {
        if (option.equals(Ui.tr("Cancel")) || option.isEmpty()) {
            click.move();
            return;
        }
        click.open();
        String folderId = it.key != null && it.key.startsWith(Folders.PREFIX) ? it.key.substring(Folders.PREFIX.length()) : null;
        if (menuMode == M_FOLDER_PICK) {
            final List<String> pkgs = bulkPkgs.isEmpty() ? java.util.Collections.singletonList(it.pkg) : new ArrayList<>(bulkPkgs);
            if (choice < menuFolders.size()) {
                Folders.addAll(menuFolders.get(choice).id, pkgs);
                showToast(Ui.trf("Added to {folder}.", "folder", menuFolders.get(choice).name));
                afterFolderPick();
            } else {
                askName(Ui.tr("New folder"), Ui.trf("Folder {n}", "n", Folders.all().size() + 1), name -> {
                    Folders.Folder f = Folders.create(name, pkgs);
                    showToast(Ui.trf("Added to {folder}.", "folder", f.name));
                    afterFolderPick();
                });
            }
        } else if (menuMode == M_BULK) {   // [custom] Select several in All Apps
            if (option.equals(Ui.tr("Add to folder"))) {
                bulkPkgs.clear();
                bulkPkgs.addAll(selected);
                showFolderPicker(it);
            } else if (option.equals(Ui.tr("Add to the shelf"))) {
                addSelectedToShelf();
            } else if (option.equals(Ui.tr("Uninstall"))) {   // [custom]
                confirmUninstall(new ArrayList<>(selected));
            } else if (option.equals(Ui.tr("Clear the selection"))) {
                selected.clear();
                gridDirty = true;
                sheetLayer.invalidate();
            } else {   // Done
                endSelecting();
            }
        } else if (menuMode == M_FOLDER_BULK) {   // [custom] Select several in a folder
            if (option.equals(Ui.tr("Remove from folder"))) {
                for (String pkg : selected) Folders.remove(pkg);
                showToast(Ui.trf("{n} back in All Apps.", "n", selected.size()));
                endSelecting();
                refreshOpenFolder();
                foldersChanged();
            } else if (option.equals(Ui.tr("Move to another folder"))) {
                bulkPkgs.clear();
                bulkPkgs.addAll(selected);
                showFolderPicker(it);
            } else if (option.equals(Ui.tr("Add to the shelf"))) {   // [custom]
                addSelectedToShelf();
            } else if (option.equals(Ui.tr("Uninstall"))) {   // [custom]
                confirmUninstall(new ArrayList<>(selected));
            } else {   // Done
                endSelecting();
            }
        } else if (menuMode == M_FOLDER) {
            if (option.equals(Ui.tr("Move"))) {
                startGridMove();
            } else if (option.equals(Ui.tr("Rename"))) {
                askName(Ui.tr("Rename"), it.label, name -> {
                    Folders.rename(folderId, name);
                    foldersChanged();
                });
            } else if (option.equals(Ui.tr("Delete folder"))) {
                Folders.delete(folderId);
                List<String> shelfKeys = new ArrayList<>(HomeApps.shelfPackages(getContext()));
                if (shelfKeys.remove(it.key)) Prefs.setShelf(shelfKeys);
                showToast(Ui.trf("{folder} deleted; its apps are back in All Apps.", "folder", it.label));
                foldersChanged();
            } else {   // Add to / Remove from the shelf
                List<String> shelfKeys = new ArrayList<>(HomeApps.shelfPackages(getContext()));
                if (!shelfKeys.remove(it.key)) shelfKeys.add(it.key);
                Prefs.setShelf(shelfKeys);
                shelfEdited = true;
                foldersChanged();
            }
        } else if (menuMode == M_IN_FOLDER) {
            if (option.equals(Ui.tr("Move"))) {   // [custom]
                folderMoveOrigin = new ArrayList<>(folderApps);
                folderAppMoving = true;
                showToast(Ui.tr("Arrows move it · OK drops it · Back cancels"));
                menuLayer.invalidate();
                return;
            }
            if (option.equals(Ui.tr("Move to another folder"))) {   // [custom]
                bulkPkgs.clear();
                bulkPkgs.add(it.pkg);
                showFolderPicker(it);
                return;
            }
            if (option.equals(Ui.tr("Select several"))) {   // [custom]
                folderSelecting = true;
                selected.clear();
                selected.add(it.pkg);
                popSelected(folderIndex, true);
                menuLayer.invalidate();
                return;
            }
            if (option.equals(Ui.tr("Add to the shelf")) || option.equals(Ui.tr("Remove from the shelf"))) {   // [custom]
                toggleShelf(it);
                return;
            }
            if (option.equals(Ui.tr("App info"))) {   // [custom]
                openAppInfo(it);
                return;
            }
            if (option.equals(Ui.tr("Uninstall"))) {   // [custom]
                confirmUninstall(java.util.Collections.singletonList(it.pkg));
                return;
            }
            Folders.remove(it.pkg);
            showToast(Ui.trf("{app} is back in All Apps.", "app", it.label));
            refreshOpenFolder();
            foldersChanged();
        }
    }

    /** [custom] Select several, in All Apps or a folder: the ticked apps go to the end of the shelf. */
    private void addSelectedToShelf() {
        List<String> shelfKeys = new ArrayList<>(HomeApps.shelfPackages(getContext()));
        int added = 0;
        for (String pkg : selected) if (!shelfKeys.contains(pkg)) { shelfKeys.add(pkg); added++; }
        Prefs.setShelf(shelfKeys);
        shelfEdited = true;
        showToast(Ui.trf("{n} added to the shelf.", "n", added));
        endSelecting();
        foldersChanged();
    }

    private boolean anyUninstallable() {   // [custom]
        for (String pkg : selected) if (HomeMode.mayUninstall(getContext(), pkg)) return true;
        return false;
    }

    /**
     * [custom] Uninstall, only after the owner says yes on the TV: names the apps, says their data goes too, and the
     * focus starts on Cancel. Apps HomeMode.mayUninstall refuses (system apps, this app) are left out and not listed.
     */
    private void confirmUninstall(List<String> pkgs) {
        if (pkgs.size() == 1 && !Capabilities.adb(getContext()) && HomeMode.mayUninstall(getContext(), pkgs.get(0))) {
            try {   // no ADB (Original mode, a Fire TV): Android's own screen asks and removes it
                activity.startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkgs.get(0))));
            } catch (RuntimeException e) {
                AppLog.w("uninstall: " + e);
                showToast(Ui.trf("Couldn't uninstall {app}.", "app", pkgs.get(0)));
            }
            return;
        }
        final List<String> ok = new ArrayList<>();
        final StringBuilder names = new StringBuilder();
        PackageManager pm = getContext().getPackageManager();
        for (String pkg : pkgs) {
            if (!HomeMode.mayUninstall(getContext(), pkg)) continue;
            ok.add(pkg);
            if (ok.size() <= 8) {
                try {
                    names.append("\n• ").append(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
                } catch (PackageManager.NameNotFoundException e) {
                    names.append("\n• ").append(pkg);
                }
            }
        }
        if (ok.isEmpty()) {
            showToast(Ui.tr("Only apps you installed can be uninstalled."));
            return;
        }
        if (ok.size() > 8) names.append("\n").append(Ui.trf("and {n} more", "n", ok.size() - 8));
        String title = ok.size() == 1 ? Ui.tr("Uninstall this app?") : Ui.trf("Uninstall {n} apps?", "n", ok.size());
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setMessage(Ui.tr("Its data goes too, and this can't be undone.") + "\n" + names)
                .setPositiveButton(Ui.tr("Uninstall"), (dlg, w) -> runUninstall(ok))
                .setNegativeButton(Ui.tr("Cancel"), null)
                .show();
        d.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    private void runUninstall(final List<String> pkgs) {   // [custom]
        showToast(Ui.tr("Uninstalling…"));
        final Context c = getContext().getApplicationContext();
        new Thread(() -> {
            final List<String> done = HomeMode.uninstall(c, pkgs);
            handler.post(() -> {
                for (String pkg : done) Folders.remove(pkg);
                if (done.size() == pkgs.size()) showToast(Ui.trf("{n} uninstalled.", "n", done.size()));
                else showToast(Ui.trf("{n} of {total} uninstalled.", "n", done.size(), "total", pkgs.size()));
                endSelecting();
                refreshOpenFolder();
                appsStale = true;
                foldersChanged();
            });
        }, "uninstall").start();
    }

    /** [custom] After apps went into a folder: selection over, the open folder (if any) and the lists again. */
    private void afterFolderPick() {
        endSelecting();
        refreshOpenFolder();
        foldersChanged();
    }

    private void refreshOpenFolder() {
        if (!folderOpen) return;
        Folders.Folder f = folderItem == null ? null : Folders.byKey(Folders.all(), folderItem.key);
        if (f == null) closeFolder();
        else fillFolder(f);
    }

    /** The name, typed on our keyboard. */
    private void askName(String title, String initial, java.util.function.Consumer<String> done) {
        TypeView.ask(activity, title, null, Ui.tr("Name"), Ui.tr("OK"), initial, done);
    }

    /** All Apps and the shelf again, now (All Apps may be open: it isn't left for later). */
    private void foldersChanged() {
        final Context c = getContext().getApplicationContext();
        LOADER.execute(() -> {
            List<HomeApps.Item> o = HomeApps.others(c);
            handler.post(() -> {
                if (!appMoving) setOthers(o);
                gridDirty = true;
                reload();
            });
        });
    }

    private boolean folderShown() {
        return folderOpen || folderAnim.value > 0.002f;
    }

    private void fillFolder(Folders.Folder f) {
        folderApps.clear();
        PackageManager pm = getContext().getPackageManager();
        for (String pkg : f.apps) {
            android.content.Intent launch = HomeApps.launchIntent(pm, pkg);
            if (launch == null) continue;
            android.content.pm.ResolveInfo ri = pm.resolveActivity(launch, 0);
            HomeApps.Item it = HomeApps.app(pkg, ri != null ? String.valueOf(ri.loadLabel(pm)) : pkg);
            it.setTile(HomeApps.tileFor(getContext(), pkg));
            folderApps.add(it);
        }
        folderIndex = Math.min(folderIndex, Math.max(0, folderApps.size() - 1));
        folderRetarget(true);   // [custom]
        layoutFolder();
        menuLayer.invalidate();
    }

    private final Paint folderBackPaint = new Paint(Paint.FILTER_BITMAP_FLAG);   // [custom]

    private void openFolder(HomeApps.Item it, RectF from) {
        Folders.Folder f = Folders.byKey(Folders.all(), it.key);
        if (f == null) return;
        folderItem = it;
        if (!it.key.equals(folderFrostKey)) folderFrosted = false;   // [custom]
        if (Prefs.folderMoves()) ScreenBlur.capture(activity, handler, b -> {   // [custom] folderMoves: not in Light
            if (b == null) return;
            folderFrostPaint.setShader(screenShader(b));
            Bitmap dim = b.copy(Bitmap.Config.ARGB_8888, true);   // the dim baked in, for around the panel
            new Canvas(dim).drawColor(0x73000000);
            folderBackPaint.setShader(screenShader(dim));
            folderFrosted = true;
            folderFrostKey = it.key;
            menuLayer.invalidate();
        });
        folderIndex = 0;
        folderFrom.set(from);
        fillFolder(f);
        folderOpen = true;
        folderRetarget(true);   // [custom]
        folderAnim.target = 1;
        if (folderPlain) folderAnim.snap(1);
        menuLayer.setVisibility(VISIBLE);
        menuLayer.invalidate();
        wake();
    }

    private void closeFolder() {
        if (!folderOpen) return;
        if (folderSelecting) endSelecting();   // [custom]
        if (folderAppMoving) dropFolderMove();   // [custom] leaving keeps the app where it was moved
        folderOpen = false;
        folderAnim.target = 0;   // it shrinks back into its tile
        if (folderPlain) folderAnim.snap(0);
        handler.removeCallbacks(folderHold);
        menuLayer.invalidate();
        wake();
    }

    private static final int F_COLUMNS = 4;

    /** The panel: four apps across, centered, as many rows as it takes (up to the screen). */
    private void layoutFolder() {
        int n = Math.max(1, folderApps.size()), rows = Math.min(3, (n + F_COLUMNS - 1) / F_COLUMNS);
        folderPlain = !Prefs.folderMoves();   // [custom] Light: no animation either
        int cols = Math.min(F_COLUMNS, n);
        float pw = (cols * GRID_W + (cols - 1) * GRID_GAP + 2 * 60) * k;
        float ph = (110 + rows * GRID_ROW + 30) * k;
        float top = folderPlain ? (GRID_TOP - 110) * k : (h - ph) / 2f;   // [custom] a page starts where All Apps' grid does
        folderPanel.set((w - pw) / 2f, top, (w + pw) / 2f, top + ph);
    }

    private void folderCell(int i, RectF out) {
        int col = i % F_COLUMNS, row = i / F_COLUMNS;
        float x = folderPanel.left + (60 + col * (GRID_W + GRID_GAP)) * k, y = folderPanel.top + (110 + row * GRID_ROW) * k;
        out.set(x, y, x + GRID_W * k, y + GRID_H * k);
    }

    /**
     * Apple TV's folder: the panel grows out of the folder's tile while All Apps blurs behind it, and the four small
     * apps of the tile's preview fly to their places and grow into cards (the rest come out of the panel's middle);
     * closing runs it backward, so the apps settle back into the tile. Moves and scales only: nothing is made per frame.
     */
    private void drawFolder(Canvas c) {
        float v = Math.max(0, folderAnim.value), a = Ui.clamp(v);   // [custom] no undershoot below the tile
        if (a <= 0.002f || folderItem == null) return;
        fill.setShader(null);
        if (folderPlain) {   // [custom] Folder animation off: All Apps' page with this folder's apps under its name
            if (sheetFrosted) c.drawRect(screen, sheetFrostPaint);
            else c.drawColor(0xF21C1C1F);
            c.drawText(folderItem.label, w / 2f, 124 * k, sheetTitle);
            for (int i = 0; i < folderApps.size() && i < 3 * F_COLUMNS; i++) {
                folderCell(i, gridCell);
                gridCell.offset(folderSlideX[i].value, folderSlideY[i].value);   // [custom]
                float f = folderFocus[i].value;
                boolean on = folderSelecting && selected.contains(folderApps.get(i).pkg);
                float tilt = wiggleAngle(folderAppMoving && i == folderIndex || on);   // [custom]
                if (tilt != 0) { c.save(); c.rotate(tilt, gridCell.centerX(), gridCell.centerY()); }
                drawCard(c, folderApps.get(i), popCell(gridCell, i, on), GRID_RADIUS * k, f, folderAppMoving && f > 0 ? 0.16f : 0.08f,
                    folderOpen && !menuOpen && !folderAppMoving && i == folderIndex && f > 0.5f ? 1 + i : 0);
                if (tilt != 0) c.restore();
                if (folderSelecting) drawCheck(c, cell, on);
                gridLabel.setColor(f > 0 ? 0xFFFFFFFF : gridDim);   // [custom] gridDim
                c.drawText(gridLabelFor(folderApps.get(i)), gridCell.centerX(), gridCell.bottom + 40 * k, gridLabel);
            }
            return;
        }
        if (folderFrosted) {   // [custom] All Apps goes out of focus and dims: one full-screen draw (two choked the slower TV)
            folderBackPaint.setAlpha(Math.round(255 * a));
            c.drawRect(screen, folderBackPaint);
        } else {
            fill.setColor(Ui.alpha(0xB3000000, a));
            c.drawRect(screen, fill);
        }
        tmp.set(folderFrom.left + (folderPanel.left - folderFrom.left) * v, folderFrom.top + (folderPanel.top - folderFrom.top) * v,
                folderFrom.right + (folderPanel.right - folderFrom.right) * v, folderFrom.bottom + (folderPanel.bottom - folderFrom.bottom) * v);
        float r = (GRID_RADIUS + (44 - GRID_RADIUS) * a) * k;
        shadowDeep.setColor(Ui.alpha(0xFF000000, 0.5f * a));
        shadows.draw(c, tmp, r, DEEP_BLUR * k, shadowDeep);
        if (folderFrosted) {   // [custom] All Apps behind it, blurred, under the panels' glass
            folderFrostPaint.setAlpha(255);
            c.drawRoundRect(tmp, r, r, folderFrostPaint);
        }
        accent.glass(c, tmp, r, fill, folderFrosted ? tone(0x8A48484E, 0x9E0B0B0D) : 0xF21C1C1F, 1, 0, w);
        fill.setColor(Ui.alpha(0xFF2C2C30, 1 - smoothstep(0, 0.7f, a)));   // [custom] it starts as the tile's own dark
        c.drawRoundRect(tmp, r, r, fill);
        border.setColor(Ui.alpha(0x26FFFFFF, a));
        c.drawRoundRect(tmp, r, r, border);
        float content = Ui.clamp((v - 0.6f) / 0.4f);
        if (content > 0.01f) {
            sheetTitle.setAlpha(Math.round(255 * content));
            c.drawText(folderItem.label, folderPanel.centerX(), folderPanel.top + 70 * k, sheetTitle);
            sheetTitle.setAlpha(255);
        }
        // [custom] Where the tile's preview has its four apps (Folders.tile: 18 around, 12 between, at the tile's size).
        float tx = folderFrom.width() / HomeApps.TILE_W, ty = folderFrom.height() / HomeApps.TILE_H;
        float mw = (HomeApps.TILE_W - 48) / 2f, mh = (HomeApps.TILE_H - 48) / 2f;
        for (int i = 0; i < folderApps.size() && i < 3 * F_COLUMNS; i++) {
            folderCell(i, gridCell);
            gridCell.offset(folderSlideX[i].value, folderSlideY[i].value);   // [custom] sliding into place
            boolean preview = i < 4;
            float e = preview ? v : smoothstep(0.3f, 1, a);
            if (!preview && e <= 0.01f) continue;
            float fromX = preview ? folderFrom.left + (18 + (i % 2) * (mw + 12) + mw / 2) * tx : tmp.centerX();
            float fromY = preview ? folderFrom.top + (18 + (i / 2) * (mh + 12) + mh / 2) * ty : tmp.centerY();
            float fromW = preview ? mw * tx / gridCell.width() : 0, fromH = preview ? mh * ty / gridCell.height() : 0;
            float cx = gridCell.centerX(), cy = gridCell.centerY();
            float f = folderFocus[i].value * content;   // [custom] glides from app to app
            boolean on = folderSelecting && selected.contains(folderApps.get(i).pkg);   // [custom]
            c.save();
            c.translate(fromX + (cx - fromX) * e, fromY + (cy - fromY) * e);
            c.scale(fromW + (1 - fromW) * e, fromH + (1 - fromH) * e);
            c.translate(-cx, -cy);
            c.rotate(wiggleAngle(folderAppMoving && i == folderIndex || on), cx, cy);   // [custom] the shelf's wiggle
            drawCard(c, folderApps.get(i), popCell(gridCell, i, on), GRID_RADIUS * k, f, folderAppMoving && f > 0 ? 0.16f : 0.08f,
                    folderOpen && !menuOpen && !folderAppMoving && i == folderIndex && f > 0.5f ? 1 + i : 0);   // [custom] lifted
            if (folderSelecting) drawCheck(c, cell, on);
            if (content > 0.01f) {
                gridLabel.setColor(Ui.alpha(f > 0 ? 0xFFFFFFFF : gridDim, content));   // [custom] gridDim
                c.drawText(gridLabelFor(folderApps.get(i)), cx, gridCell.bottom + 40 * k, gridLabel);
            }
            c.restore();
        }
    }

    private String gridLabelFor(HomeApps.Item it) {
        return TextUtils.ellipsize(it.label, gridLabel, (GRID_W - 10) * k, TextUtils.TruncateAt.END).toString();
    }

    private boolean folderKey(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        int n = folderApps.size();
        if (down && pace.tooSoon(e)) return true;   // [custom]
        if (folderAppMoving) return folderMoveKey(e, down, n);   // [custom]
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down && n > 0) {
                    int code = e.getKeyCode();
                    int d = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1
                            : code == KeyEvent.KEYCODE_DPAD_UP ? -F_COLUMNS : F_COLUMNS;
                    int next = folderIndex + d;
                    if (next >= 0 && next < Math.min(n, 3 * F_COLUMNS) && (d == 1 || d == -1 ? next / F_COLUMNS == folderIndex / F_COLUMNS : true)) {
                        folderIndex = next;
                        folderRetarget(false);   // [custom] it glides
                        click.move();
                        menuLayer.invalidate();
                    }
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (down) {
                    if (e.getRepeatCount() == 0) {
                        folderHeld = false;
                        handler.postDelayed(folderHold, HOLD_MS);
                    }
                } else {
                    handler.removeCallbacks(folderHold);
                    if (!folderHeld && folderSelecting && folderIndex < n) {   // [custom] OK ticks
                        toggleSelected(folderApps.get(folderIndex));
                    } else if (!folderHeld && folderIndex < n) {
                        HomeApps.Item app = folderApps.get(folderIndex);
                        folderCell(folderIndex, gridCell);
                        click.open();
                        final String openKey = folderItem.key;
                        final int openIndex = folderIndex;
                        closeFolder();
                        if (!HomeApps.open(activity, app, this, Math.round(gridCell.left), Math.round(gridCell.top),
                                Math.round(gridCell.width()), Math.round(gridCell.height()))) {
                            showToast(Ui.trf("Couldn't open {app}.", "app", app.label));
                        } else {   // [custom] Back from the app: the folder open again, on the same app
                            returnToSheet = true;
                            returnFolderKey = openKey;
                            returnFolderIndex = openIndex;
                        }
                    }
                    folderHeld = false;
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!down) {
                    if (folderSelecting) endSelecting();   // [custom]
                    else closeFolder();
                    click.back();
                }
                return true;
            default:
                return false;
        }
    }

    /** [custom] Keys while an app is lifted in the folder: arrows trade places, OK drops it, Back puts it back. */
    private boolean folderMoveKey(KeyEvent e, boolean down, int n) {
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                if (!down) return true;
                int code = e.getKeyCode();
                int d = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1
                        : code == KeyEvent.KEYCODE_DPAD_UP ? -F_COLUMNS : F_COLUMNS;
                int next = folderIndex + d;
                boolean sameRow = d != 1 && d != -1 || next / F_COLUMNS == folderIndex / F_COLUMNS;
                if (next >= 0 && next < Math.min(n, 3 * F_COLUMNS) && sameRow) {
                    folderApps.add(next, folderApps.remove(folderIndex));
                    folderShift(folderIndex, next);
                    folderIndex = next;
                    folderRetarget(true);
                    click.move();
                    menuLayer.invalidate();
                }
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (!down) dropFolderMove();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!down) {
                    HomeApps.Item moved = folderApps.get(folderIndex);
                    folderApps.clear();
                    folderApps.addAll(folderMoveOrigin);
                    folderIndex = Math.max(0, folderApps.indexOf(moved));
                    folderRetarget(true);
                    folderAppMoving = false;
                    folderMoveOrigin = null;
                    click.back();
                    menuLayer.invalidate();
                }
                return true;
            default:
                return true;   // nothing else while it's lifted
        }
    }

    private void dropFolderMove() {
        folderAppMoving = false;
        folderMoveOrigin = null;
        List<String> order = new ArrayList<>();
        for (HomeApps.Item it : folderApps) order.add(it.pkg);
        if (folderItem != null) Folders.reorder(folderItem.key, order);
        click.open();
        menuLayer.invalidate();
        foldersChanged();   // the folder's tile shows its first four
    }

    // MARK: - Moving shelf apps and top buttons

    /** What a person can move on the shelf: an app, an input or a folder (all save their place by key, see ShelfKeys). */
    private static boolean movable(HomeApps.Item it) {
        return it.pkg != null || it.kind == HomeApps.INPUT || it.kind == HomeApps.LIVE_TV
                || it.kind == HomeApps.FOLDER;   // [custom]
    }

    private boolean canReorder() {
        if (sheetOpen || menuOpen) return false;
        if (zone == Z_TOP) return topIndex >= TABS && topIndex < TABS + lightButtons.size() && lightButtons.size() > 1;
        // "Last opened first" places the shelf's apps itself
        if (zone != Z_SHELF || shelfIndex >= shelf.size() || shelf.size() < 2 || Prefs.shelfRecent()) return false;
        return movable(shelf.get(shelfIndex));
    }

    private static String reorderHint() {
        return Ui.tr("← → to move · OK to drop · Back to cancel");
    }

    private void startReorder() {
        handler.removeCallbacks(holdStart);
        holdArmed = false;
        if (reordering || !canReorder()) return;
        cancelReorder(true);   // settle an earlier drop before lifting another row
        wake();
        reorderTop = zone == Z_TOP;
        orderRevision++;
        reordering = reorderAnim = okHeld = true;
        reorderOrigin = new ArrayList<>(reorderTop ? lightButtons : shelf);
        liftIndex = reorderTop ? topIndex - TABS : shelfIndex;
        reorderAt = SystemClock.uptimeMillis();
        moveLift.target = 1;
        click.open();
        showToast(reorderHint());
        retarget(false);    // TalkBack reads "Moving <app>, position i of n"
    }

    /** Keys while moving an app: nothing else on the home screen gets them (system keys still go to the system). */
    private boolean reorderKey(KeyEvent e, boolean down) {
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) shiftReorder(e.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                // The press that lifted the app is still held: its repeats and release do nothing; a new press drops it.
                if (down && e.getRepeatCount() == 0) {
                    okDown = okHeld = false;
                    dropReorder();
                } else if (!down) {
                    okDown = okHeld = false;
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (down) {
                    if (e.getRepeatCount() == 0) backDown = true;
                } else {
                    if (backDown && !e.isCanceled()) {
                        cancelReorder(false);
                        click.back();
                    }
                    backDown = false;
                }
                return true;
            default:
                return false;
        }
    }

    /** Swaps the lifted app with its neighbor; both slide from where they are to their new slots. */
    private void shiftReorder(int dx) {
        if (reorderTop) {
            int i = topIndex - TABS, j = i + dx;
            if (j < 0 || j >= lightButtons.size()) return;
            java.util.Collections.swap(lightButtons, i, j);
            Spring focus = topFocus[TABS + i];
            topFocus[TABS + i] = topFocus[TABS + j];
            topFocus[TABS + j] = focus;
            Spring slide = topSlide[i];
            topSlide[i] = topSlide[j];
            topSlide[j] = slide;
            float d = topRects[TABS + i].left - topRects[TABS + j].left;
            topSlide[j].value += d;
            topSlide[i].value -= d;
            topIndex = TABS + j;
            liftIndex = j;
            reorderAnim = statusDirty = true;
            wake();
            retarget(false);
            click.move();
            return;
        }
        int i = shelfIndex, j = i + dx;
        if (j < 0 || j >= shelf.size()) return;
        HomeApps.Item it = shelf.get(i);
        shelf.set(i, shelf.get(j));
        shelf.set(j, it);
        Spring f = tileFocus[i];
        tileFocus[i] = tileFocus[j];
        tileFocus[j] = f;
        Spring s = tileSlide[i];
        tileSlide[i] = tileSlide[j];
        tileSlide[j] = s;
        float d = tileRects[i].left - tileRects[j].left;
        tileSlide[j].value += d;
        tileSlide[i].value -= d;
        if (tileShaders.length == shelf.size()) {
            LinearGradient g = tileShaders[i];
            tileShaders[i] = tileShaders[j];
            tileShaders[j] = g;
        }
        shelfIndex = liftIndex = j;
        reorderAnim = true;
        wake();
        retarget(false);
        click.move();
    }

    /** OK: drops the item where it is and saves that row's new order. */
    private void dropReorder() {
        if (!reordering) return;
        dismissToast(reorderHint());
        reordering = false;
        orderRevision++;
        moveLift.target = 0;
        List<HomeApps.Item> items = reorderTop ? lightButtons : shelf;
        boolean changed = false;
        for (int i = 0; i < items.size() && !changed; i++) changed = items.get(i) != reorderOrigin.get(i);
        reorderOrigin = null;
        click.open();
        retarget(false);
        if (!changed) { if (appsStale && running) reloadSoon(); return; }
        final List<String> order = new ArrayList<>();
        if (reorderTop) {
            for (HomeApps.Item it : lightButtons) order.add(it.key);
            // Unavailable buttons (for example a missing store) keep their saved slots.
            List<String> saved = Prefs.topButtons();
            Prefs.setTopButtons(VisibleOrder.replace(saved == null ? HomeApps.TOP_DEFAULT : saved, order));
            if (appsStale && running) reloadSoon();
            return;
        }
        for (HomeApps.Item it : shelf) order.add(ShelfKeys.stored(it.pkg, it.key));
        final Context c = getContext().getApplicationContext();
        pendingOrderSaves++;
        LOADER.execute(() -> {
            // The saved list may hold more than the shelf shows (apps not installed, past the limit): the shown ones
            // take their new order in the same slots, the others stay where they were.
            List<String> all = HomeApps.shelfPackages(c), out = new ArrayList<>(all);
            int next = 0;
            for (int s = 0; s < out.size() && next < order.size(); s++) {
                if (order.contains(out.get(s))) out.set(s, order.get(next++));
            }
            if (next < order.size()) {
                out = new ArrayList<>(order);
                for (String p : all) if (!order.contains(p)) out.add(p);
            }
            final List<String> save = out;
            handler.post(() -> {
                Prefs.setShelf(save);
                pendingOrderSaves--;
                if (appsStale && running) reloadSoon();
            });
        });
    }

    /** Back, or leaving the home screen: the original order comes back (sliding, unless `snap`). */
    private void cancelReorder(boolean snap) {
        if (!reordering && !reorderAnim) return;
        if (reordering) {
            dismissToast(reorderHint());
            reordering = false;
            orderRevision++;
            moveLift.target = 0;
            int n = reorderTop ? lightButtons.size() : shelf.size();
            if (reorderTop && reorderOrigin != null && reorderOrigin.size() == n) {
                HomeApps.Item lifted = lightButtons.get(topIndex - TABS);
                Spring[] focus = new Spring[n], slide = new Spring[n];
                for (int a = 0; a < n; a++) {
                    int b = lightButtons.indexOf(reorderOrigin.get(a));
                    focus[a] = topFocus[TABS + b];
                    slide[a] = topSlide[b];
                    slide[a].value += topRects[TABS + b].left - topRects[TABS + a].left;
                }
                lightButtons.clear();
                lightButtons.addAll(reorderOrigin);
                for (int a = 0; a < n; a++) {
                    topFocus[TABS + a] = focus[a];
                    topSlide[a] = slide[a];
                }
                liftIndex = lightButtons.indexOf(lifted);
                topIndex = liftIndex + TABS;
                statusDirty = true;
            } else if (!reorderTop && reorderOrigin != null && reorderOrigin.size() == n) {
                HomeApps.Item lifted = shelf.get(shelfIndex);
                Spring[] focus = new Spring[n], slide = new Spring[n];
                LinearGradient[] shaders = tileShaders.length == n ? new LinearGradient[n] : tileShaders;
                for (int a = 0; a < n; a++) {
                    int b = shelf.indexOf(reorderOrigin.get(a));
                    focus[a] = tileFocus[b];
                    slide[a] = tileSlide[b];
                    slide[a].value += tileRects[b].left - tileRects[a].left;
                    if (shaders != tileShaders) shaders[a] = tileShaders[b];
                }
                shelf = reorderOrigin;
                tileFocus = focus;
                tileSlide = slide;
                tileShaders = shaders;
                shelfIndex = liftIndex = shelf.indexOf(lifted);
            }
            reorderOrigin = null;
            retarget(snap);
            if (appsStale && running) reloadSoon();
        }
        if (snap) {
            moveLift.snap(0);
            for (Spring s : tileSlide) s.snap(0);
            for (Spring s : topSlide) s.snap(0);
            wiggle = 0;
            liftIndex = -1;
            reorderAnim = false;
            reorderTop = false;
            statusDirty = true;
            tilesDirty = true;
        } else {
            wake();
        }
    }

    /** One frame of the move: the slides, the lift and the wiggle. Returns true while any of them moves. */
    private boolean stepReorder(float dt, long up) {
        boolean moving = step(tileSlide, dt) | step(topSlide, dt) | moveLift.step(dt);
        if (reordering || moveLift.value > 0.001f) {
            wiggle = WIGGLE_DEG * (float) Math.sin((up - reorderAt) * (2 * Math.PI / WIGGLE_MS));
            moving = true;
        } else {
            wiggle = 0;
        }
        reorderAnim = moving;
        if (!moving) {
            if (reorderTop) {
                reorderTop = false;
                nameTop();   // [custom]
                openTop(false);
                buttonPill.place(topRects[Math.min(topIndex, topRects.length - 1)]);
                topRides = true;
            }
            liftIndex = -1;
        }
        return moving;
    }

    // MARK: - TalkBack: every reachable item as a virtual node (Spoken). Id = group * 1000 + index + 1.

    /** The drawer's weather (0) and quotes (1) cards: read by TalkBack, never focused by the remote. */
    private static final int GRID = 9, WIDGETS = 8, MENU_ITEMS = 10, RECENT_CARDS = 11, WATCH_NOTE = 12;

    private boolean recentsOpen() {
        return recents != null && recents.isOpen();   // not while it fades out: TalkBack reads the home screen again
    }

    private static int a11yId(int group, int index) {
        return group * 1000 + index + 1;
    }

    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return spoken;
    }

    private void a11yItems(List<Integer> out) {
        if (recentsOpen()) {   // it covers the screen: only its cards are read (or, with none, its message)
            for (int i = 0; i < Math.max(1, recents.count()); i++) out.add(a11yId(RECENT_CARDS, i));
            return;
        }
        if (menuOpen) {
            for (int i = 0; i < menuCount; i++) out.add(a11yId(MENU_ITEMS, i));
            return;
        }
        if (sheetOpen) {
            for (int i = 0; i < others.size(); i++) out.add(a11yId(GRID, i));
            return;
        }
        for (int i = picksMode() ? 0 : TABS; i < TABS + lightButtons.size(); i++) out.add(a11yId(Z_TOP, i));
        for (int i = 0; i < Math.min(Recs.MAX_CARDS, cards.size()); i++) out.add(a11yId(Z_CARDS, i));
        if (continueMode()) for (int i = 0; i < watching.size(); i++) out.add(a11yId(Z_WATCH, i));
        if (continueMode() && spokenWatchNote() != null) out.add(a11yId(WATCH_NOTE, 0));   // the row's note, read as text
        for (int i = shelfFirst; i < Math.min(shelf.size(), shelfFirst + shelfVisible); i++) out.add(a11yId(Z_SHELF, i));
        for (int i = 0; i < drawerItems.size(); i++) out.add(a11yId(Z_DRAWER, i));
        if (drawerOpen && Prefs.weather()) out.add(a11yId(WIDGETS, 0));
        if (drawerOpen && Prefs.quotes() && HomeData.active().length > 0) out.add(a11yId(WIDGETS, 1));
    }

    private String a11yText(int id) {
        int group = (id - 1) / 1000, i = (id - 1) % 1000;
        switch (group) {
            case RECENT_CARDS:
                if (!recentsOpen()) return "";
                return recents.count() == 0 ? Ui.tr("Recent Apps") + ". " + recents.emptyText() : recents.spoken(i);
            case MENU_ITEMS:
                if (!menuOpen || i >= menuCount) return "";
                return (i == 0 && menuItem != null ? menuItem.title + ". " : "") + menuOptions[i] + ", "
                        + Ui.trf("{i} of {n}", "i", i + 1, "n", menuCount);
            case GRID:
                if (i >= others.size()) return "";
                return label(others, i) + ", " + Ui.trf("{i} of {n}", "i", i + 1, "n", others.size());
            case Z_TOP:
                if (reordering && reorderTop && i == topIndex) {
                    return Ui.trf("Moving {app}, position {n} of {total}",
                            "app", label(lightButtons, i - TABS), "n", i - TABS + 1, "total", lightButtons.size());
                }
                if (i >= TABS) return label(lightButtons, i - TABS);
                if (i == SEARCH) return tabs()[i];   // [custom]
                return Ui.trf("{name}, tab {i} of {n}", "name", tabs()[i], "i", i + 1, "n", SEARCH);
            case Z_CARDS: return i < cards.size() ? pickText(cards.get(i)) : "";
            case Z_WATCH:
                if (i >= watching.size()) return "";
                WatchNext.Item it = watching.get(i);
                String left = timeLeft(it);
                return it.title + (it.episode != null ? ", " + it.episode : "") + (left != null ? ", " + left : "")
                        + (it.app != null && !it.app.isEmpty() ? ". " + Ui.trf("App: {app}", "app", it.app) : "");
            case Z_SHELF:
                if (reordering && !reorderTop && i == shelfIndex) {
                    return Ui.trf("Moving {app}, position {n} of {total}",
                            "app", label(shelf, i), "n", i + 1, "total", shelf.size());
                }
                return label(shelf, i);
            case Z_DRAWER: return label(drawerItems, i);
            case WIDGETS: return i == 0 ? weatherText() : quotesText();
            case WATCH_NOTE: {
                String note = continueMode() ? spokenWatchNote() : null;
                return note == null ? "" : note;
            }
            default: return "";
        }
    }

    /**
     * Where the item is now. Items off screen (the closed drawer, the sheet's hidden rows, the top while the drawer is
     * open) get a thin strip at that edge, so TalkBack's arrows can still reach them; going there brings them in.
     */
    private boolean a11yBounds(int id, Rect out) {
        int group = (id - 1) / 1000, i = (id - 1) % 1000;
        float dy;
        switch (group) {
            case RECENT_CARDS:
                if (!recentsOpen()) return false;
                if (recents.count() == 0) recents.emptyBounds(a11yRect);
                else if (!recents.bounds(i, a11yRect)) return false;
                dy = 0;
                break;
            case MENU_ITEMS:
                if (!menuOpen || i >= menuCount) return false;
                menuRow(i, a11yRect);
                dy = 0;
                break;
            case GRID: {
                if (!sheetOpen || i >= others.size()) return false;
                float gridWidth = COLUMNS * GRID_W + (COLUMNS - 1) * GRID_GAP;
                float x = ((1920 - gridWidth) / 2 + (i % COLUMNS) * (GRID_W + GRID_GAP)) * k;
                float y = (GRID_TOP + (i / COLUMNS - scroll.target) * GRID_ROW) * k;
                a11yRect.set(x, y, x + GRID_W * k, y + GRID_H * k);
                dy = 0;
                break;
            }
            case Z_TOP:
                if (i >= TABS + lightButtons.size()) return false;
                a11yRect.set(topRest[i]);
                dy = (i < TABS ? heroLayer : status).getTranslationY();
                break;
            case Z_CARDS:
                if (i >= Math.min(Recs.MAX_CARDS, cards.size())) return false;
                a11yRect.set(cardRects[i]);
                dy = heroLayer.getTranslationY();
                break;
            case Z_WATCH:
                if (i >= watching.size()) return false;
                watchRect(i, a11yRect);
                dy = heroLayer.getTranslationY();
                break;
            case WATCH_NOTE: {
                if (!continueMode() || spokenWatchNote() == null) return false;
                float top = (watching.isEmpty() ? L_CARDS_TOP + 30 : L_CARDS_TOP + WatchArt.H + 105) * k;
                a11yRect.set(MARGIN * k, top, CONTENT_R * k, top + (watching.isEmpty() ? 80 : 50) * k);
                dy = heroLayer.getTranslationY();
                break;
            }
            case Z_SHELF:
                if (i >= tileRects.length) return false;
                a11yRect.set(tileRects[i]);
                dy = tiles.getTranslationY();
                break;
            case Z_DRAWER:
                if (i >= drawerRects.length) return false;
                a11yRect.set(drawerRects[i]);
                dy = drawerOpen ? 0 : h;
                break;
            case WIDGETS:
                if (!drawerOpen) return false;
                a11yRect.set(i == 0 ? weatherCard : quotesCard);
                dy = 0;
                break;
            default:
                return false;
        }
        a11yRect.offset(0, dy);
        float edge = 24 * k;
        if (a11yRect.top >= h - edge) a11yRect.set(a11yRect.left, h - edge, a11yRect.right, h);
        else if (a11yRect.bottom <= edge) a11yRect.set(a11yRect.left, 0, a11yRect.right, edge);
        a11yRect.round(out);
        return out.width() > 0 && out.height() > 0;
    }

    /** What holding OK does on an item, TalkBack offers as a long click. */
    private boolean a11yHolds(int id) {
        int group = (id - 1) / 1000, i = (id - 1) % 1000;
        if (group == RECENT_CARDS) return recentsOpen() && recents.stoppable(i);   // TalkBack's long click closes it, as ▲ does
        if (group == GRID) return canToggleShelf(i);
        if (group == Z_TOP) {
            return !reordering && !menuOpen && !sheetOpen && lightButtons.size() > 1
                    && i >= TABS && i < TABS + lightButtons.size();
        }
        if (group == Z_SHELF) {   // TalkBack's long click lifts the app or opens its menu, as holding OK does
            if (!reordering && !menuOpen && !sheetOpen && i < shelf.size() && hasShelfMenu(shelf.get(i))) return true;   // [custom]
            return !reordering && !menuOpen && !sheetOpen && shelf.size() > 1 && i < shelf.size()
                    && movable(shelf.get(i));
        }
        return group == Z_WATCH && !menuOpen && continueMode() && i < watching.size();
    }

    private int a11yFocused() {
        if (recentsOpen()) return a11yId(RECENT_CARDS, recents.count() == 0 ? 0 : recents.focus());
        if (menuOpen) return a11yId(MENU_ITEMS, menuIndex);
        if (sheetOpen) return others.isEmpty() ? -1 : a11yId(GRID, gridIndex);
        switch (zone) {
            case Z_TOP: return a11yId(Z_TOP, topIndex);
            case Z_CARDS: return cardIndex < cards.size() ? a11yId(Z_CARDS, cardIndex) : -1;
            case Z_WATCH: return watchIndex < watching.size() ? a11yId(Z_WATCH, watchIndex) : -1;
            case Z_SHELF: return shelf.isEmpty() ? -1 : a11yId(Z_SHELF, shelfIndex);
            case Z_DRAWER: return drawerItems.isEmpty() ? -1 : a11yId(Z_DRAWER, drawerIndex);
            case WIDGETS: return a11yId(WIDGETS, widgetIndex);
            default: return -1;
        }
    }

    /** The drawer's widgets that are on (0 weather, 1 quotes), with the drawer open. */
    private List<Integer> widgets() {
        List<Integer> out = new ArrayList<>();
        if (!drawerOpen) return out;
        if (Prefs.weather()) out.add(0);
        if (Prefs.quotes() && HomeData.active().length > 0) out.add(1);
        return out;
    }

    /**
     * The background is the focused pick's, as on Netflix and Prime Video: once the focus has rested on it BG_FOLLOW_MS,
     * so a quick run along the row fades once. Its backdrop is already in memory (this tab's picks all are).
     */
    private final Runnable bgFollow = new Runnable() {
        @Override public void run() {
            if (!running || !picksMode() || cards.isEmpty()) return;
            warmUnits();   // [custom]
            Backdrop b = pickBackdrop(cards.get(Math.min(cardIndex, cards.size() - 1)));   // [custom] warmUnits first
            // Not built yet (updateCards shows it when it is), or already there: nothing to fade, no frame to draw
            if (b == null || b == bgTo) return;
            showBackdrop(b);
            wake();
        }
    };

    /** A spoken-feedback service (TalkBack) is on. */
    private boolean talkBack() {
        AccessibilityManager am = (AccessibilityManager) getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        return am != null && am.isEnabled()
                && !am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).isEmpty();
    }

    /** TalkBack moved to an item: the remote's focus goes there (opening or closing the drawer on the way). */
    private void a11yFocus(int id) {
        wake();
        int group = (id - 1) / 1000, i = (id - 1) % 1000;
        if (recentsOpen()) {
            if (group == RECENT_CARDS) recents.setFocus(i);
            recentLayer.invalidate();
            return;
        }
        if (menuOpen) {
            if (group == MENU_ITEMS && i < menuCount && i != menuIndex) moveMenu(i - menuIndex);
            return;
        }
        if (group == GRID) {
            if (!sheetOpen || i >= others.size()) return;
            gridIndex = i;
            retargetGrid(false);
            gridDirty = true;
            click.move();
            return;
        }
        if (sheetOpen || reordering) return;
        switch (group) {
            case Z_DRAWER:
                if (i >= drawerItems.size()) return;
                if (!drawerOpen) openDrawer();
                drawerIndex = i;
                break;
            case WIDGETS:
                if (!widgets().contains(i)) return;
                widgetIndex = i;
                break;
            case Z_TOP:
                if (i >= TABS + lightButtons.size() || (i < TABS && !picksMode())) return;
                if (drawerOpen) closeDrawer();
                topIndex = i;
                if (i < SEARCH) selectTab(i);
                break;
            case Z_CARDS:
                if (i >= cards.size()) return;
                if (drawerOpen) closeDrawer();
                cardIndex = i;
                break;
            case Z_WATCH:
                if (i >= watching.size()) return;
                if (drawerOpen) closeDrawer();
                watchIndex = i;
                break;
            case Z_SHELF:
                if (i >= shelf.size()) return;
                if (drawerOpen) closeDrawer();
                shelfIndex = i;
                break;
            default:
                return;
        }
        zone = group;
        retarget(false);
        click.move();
    }

    private static String label(List<HomeApps.Item> list, int i) {
        if (i < 0 || i >= list.size() || list.get(i).label == null) return "";
        HomeApps.Item it = list.get(i);
        if (it.kind == HomeApps.BLUETOOTH) {
            return Ui.trf("{name}, {state}", "name", it.label, "state", it.connected ? Ui.tr("Connected") : Ui.tr("Not connected"));
        }
        if (it.kind == HomeApps.HOME_ASSISTANT && it.control != null && it.control.hasOnOff()) {
            return Ui.trf("{name}, {state}", "name", it.label, "state", it.control.on() ? Ui.tr("On") : Ui.tr("Off"));
        }
        return it.label;
    }

    /** A recommendation: title, details and the app that plays it. */
    private static String pickText(Recs.Pick p) {
        if (p == null) return "";
        StringBuilder s = new StringBuilder(p.title == null ? "" : p.title);
        if (p.meta != null && !p.meta.isEmpty()) s.append(", ").append(p.meta);
        String app = Recs.serviceName(p);
        if (app != null && !app.isEmpty()) s.append(". App: ").append(app);
        return s.toString();
    }

    /** The weather card as TalkBack reads it: what it shows, in the same words and units. */
    private String weatherText() {
        StringBuilder s = new StringBuilder(Prefs.city().isEmpty() ? Ui.tr("Weather") : Prefs.city());
        HomeData.Weather wx = data.weather;
        if (Double.isNaN(wx.temp)) return s.append(". ").append(Ui.tr("No weather data right now.")).toString();
        s.append(". ").append(HomeData.degrees(wx.temp)).append(", ").append(HomeData.condition(wx.code, wx.isDay)).append(". ")
                .append(Ui.trf("High {max}, low {min}.", "max", HomeData.degrees(wx.max), "min", HomeData.degrees(wx.min)));
        if (Prefs.forecast().equals("days") && !wx.days.isEmpty()) {   // as the card: the hours until there are days
            StringBuilder list = new StringBuilder();
            for (int i = 0; i < wx.days.size() && i < 5; i++) {
                // "Monday: High 25°, low 18°; Tuesday: …": the whole day ("Sun" and "Sat" are words of their own), and
                // which number is the high (the sentence's own end dropped).
                String range = Ui.trf("High {max}, low {min}.", "max", HomeData.degrees(wx.dayMax.get(i)),
                        "min", HomeData.degrees(wx.dayMin.get(i))).replaceAll("[.。।]$", "");
                if (i > 0) list.append("; ");
                list.append(HomeData.weekdayName(wx.days.get(i))).append(": ").append(range);
            }
            s.append(' ').append(Ui.trf("Next days: {list}.", "list", list));
        } else if (!wx.hours.isEmpty()) {
            StringBuilder list = new StringBuilder();
            for (int i = 0; i < wx.hours.size() && i < 6; i++) {
                if (i > 0) list.append(", ");
                list.append(HomeData.hour(wx.hours.get(i))).append(' ').append(HomeData.degrees(wx.hourTemp.get(i)));
            }
            s.append(' ').append(Ui.trf("Next hours: {list}.", "list", list));
        }
        if (wx.sunrise != 0) s.append(' ').append(Ui.trf("talkback|Sunrise {time}", "time", Ui.time(wx.sunrise))).append('.');
        if (wx.sunset != 0) s.append(' ').append(Ui.trf("Sunset {time}", "time", Ui.time(wx.sunset))).append('.');
        return s.toString();
    }

    /** The quotes card as TalkBack reads it: each coin with its price and 24 h change. */
    private String quotesText() {
        StringBuilder s = new StringBuilder(Ui.tr("Crypto"));
        String stale = HomeData.staleness(data.pricesAt, 5 * 60_000L);
        s.append(", ").append(stale.isEmpty() ? Ui.tr("24h change") : Ui.trf("quotes|{ago}", "ago", stale)).append('.');
        for (int i : HomeData.active()) {
            s.append(' ').append(HomeData.coinName(i)).append(' ').append(HomeData.coinPrice(i, data.prices[i]));
            if (!Double.isNaN(data.changes[i])) s.append(", ").append(HomeData.change(data.changes[i]));
            s.append('.');
        }
        return s.toString();
    }

    // MARK: - Light design: title, tabs, cards and icon-only buttons

    private static final String[] TAB_SYMBOLS = {"explore", "movie", "shows", "search"};
    private static final float TAB_SIZE = 28;

    private void layoutLight() {
        if (lTab == null) return;
        smallClockW = smallClockWidth();
        nameTop();   // [custom]
        openTop(true);
        float top = L_CARDS_TOP * k, ch = L_CARD_H * k, g = L_CARD_GAP * k, left = MARGIN * k, tall = L_TALL_W * k;
        for (HomeApps.Item it : lightButtons) {
            Symbols.warm(getContext(), it.symbol, 27 * k);
        }
        for (String name : TAB_SYMBOLS) Symbols.warm(getContext(), name, TAB_SIZE * k);
        if (Prefs.statusIcons()) {   // at the sizes drawStatusIcon uses: drawing never scales a 150 px PNG down to 25
            for (String name : STATUS_SYMBOLS) {
                Symbols.warm(getContext(), name, Symbols.pointSizeForHeight(getContext(), name, L_STATUS * k * statusScale(name)));
            }
        }
        Symbols.warmWeather(getContext(), 40 * k);
        Symbols.warmWeather(getContext(), 34 * k);   // [custom] the weather after "For You"
        heroDirty = statusDirty = true;
        layoutCards();
    }

    /** [custom] How open card i is (0: its poster, 1: the whole width), with the open one at `at` in a row `amount` open. */
    private float open(int i, float at, float amount) {
        return cardHighlight ? 0 : Ui.clamp(amount) * Math.max(0, 1 - Math.abs(i - at));
    }

    /**
     * [custom] The top row's places with each one that open (0: only its icon, 1: with its name): the tabs from the left
     * margin, the corner buttons from the right one (they open to the left).
     */
    private void layoutTop(RectF[] out, float[] open) {
        float b = L_BUTTON * k, x = MARGIN * k, top = L_TABBAR_TOP * k, right = CONTENT_R * k;
        for (int i = 0; i < TABS; i++) {
            float wide = b + (nameX() + topNames[i] + NAME_END * k - b) * open[i];
            out[i].set(x, top, x + wide, top + b);
            x += wide + L_TAB_GAP * k;
        }
        if (smallClockW > 0) right -= smallClockW + 16 * k;   // the small clock takes the far right
        top = L_BUTTON_CY * k - b / 2;
        for (int i = TABS + lightButtons.size() - 1; i >= TABS; i--) {
            float wide = b + (nameX() + topNames[i] + NAME_END * k - b) * open[i];
            out[i].set(right - wide, top, right, top + b);
            right -= wide + L_BUTTON_GAP * k;
        }
    }

    private static final float L_TAB_GAP = 14, NAME_END = 26;
    private final float[] openRest = new float[TABS + HomeApps.MAX_TOP];

    private float nameX() {
        return 62 * k;
    }

    /** [custom] The names, and how wide each is: again when the buttons or their order change. */
    private void nameTop() {
        for (int i = 0; i < TABS + lightButtons.size(); i++) {
            topLabels[i] = TextUtils.ellipsize(i < TABS ? tabs()[i] : lightButtons.get(i - TABS).label, new TextPaint(lTip),
                    360 * k, TextUtils.TruncateAt.END).toString();
            topNames[i] = lTip.measureText(topLabels[i]);
        }
    }

    /** [custom] Opens the focused button and closes every other, the chosen tab too; all closed while a button is being moved. */
    private boolean openTop(boolean snap) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        boolean changed = false, focused = !sheetOpen && zone == Z_TOP;
        for (int i = 0; i < openRest.length; i++) {
            boolean open = focused && i == topIndex && !reorderTop;
            changed |= unfold.set(i, open, snap, now);
            openRest[i] = open ? 1 : 0;
        }
        layoutTop(topRest, openRest);
        if (snap) layoutTop(topRects, openRest);
        if (changed) wake();
        return changed;
    }

    /** [custom] A tab's or a button's icon and, as far as it's open, its name. */
    private void drawOpening(Canvas c, int i, RectF r, String symbol, float size, int color) {
        Symbols.draw(getContext(), c, symbol, r.left + 34 * k, r.centerY(), size, color);
        float shown = unfold.name[i];
        if (shown < 0.01f) return;
        lTip.setColor(Ui.alpha(color, shown));
        boolean cut = unfold.open[i] < 1;
        if (cut) {
            c.save();
            c.clipRect(r.left, r.top, r.right - 14 * k, r.bottom);
        }
        c.drawText(topLabels[i], r.left + nameX(), r.centerY() + Ui.halfCap(lTip), lTip);
        if (cut) c.restore();
    }

    private void layoutCards() {
        layoutRow(cardRects, Recs.MAX_CARDS, cardSlots, L_CARDS_TOP * k, unitAt.value, unitOpen.value, cardScroll.value, cardsFrom * cardsIn.value * 60 * k);
    }

    /** A row of cards side by side: the open one wide, the others tall, sliding as `at` moves. */
    private void layoutRow(RectF[] rects, int n, int slots, float top, float at, float amount, float posters, float shift) {
        float ch = L_CARD_H * k, g = L_CARD_GAP * k, tall = L_TALL_W * k;
        float wide = L_UNIT_W * k;   // [custom] leaves room for the whole card before it and the whole one after
        float o = cardHighlight ? 0 : Ui.clamp(amount);   // [custom] from the posters' scroll to the open card's
        // The open card in the middle of the screen; the first one at the left margin, the last one ending at the right one.
        float before = (w / 2 - wide / 2 - MARGIN * k) / (tall + g), last = slots - 1 - ((CONTENT_R - MARGIN) * k - wide) / (tall + g);
        float scroll = posters + (Math.max(0, Math.min(at - before, last)) - posters) * o;
        float x = MARGIN * k - scroll * (tall + g) + shift;
        for (int i = 0; i < n; i++) {
            float cw = tall + (wide - tall) * open(i, at, amount);
            rects[i].set(x, top, x + cw, top + ch);
            snap(rects[i]);
            x += cw + g;
        }
    }

    /** The three cards of the current tab (Explore, Movies, Shows) and the background taken from the focused one. */
    private void updateCards() {
        cardSlots = Prefs.cards();
        cardHighlight = Prefs.cardHighlight();   // [custom]
        cwRow = Prefs.cwRow();                   // [custom]
        titleClock = Prefs.titleClock();         // [custom]
        if (!picksMode()) {
            // No picks on screen: no cards, and the plain gradient behind, or with the clock your photo if there is one.
            if (!cards.isEmpty()) cards = new ArrayList<>();
            boolean own = clockMode() && Photos.homeOn(getContext());
            Backdrop b = own ? Photos.backdrop(getContext(), ownReady) : null;
            if (b != null || !own) showBackdrop(b);
            heroDirty = true;
            return;
        }
        List<Recs.Pick> list = recs.now(TAB_KIND[tab]);
        if (!samePicks(list, cards)) {
            cards = list;
            cardIndex = Math.min(cardIndex, Math.max(0, list.size() - 1));
            if (zone == Z_CARDS && list.isEmpty()) zone = Z_SHELF;
            retarget(false);   // the wide card and the scroll follow the clamped index, whatever has the focus
        }
        // This tab's cards, then the first three of the others (what shows at first): switching tabs is quick, and
        // the images stay under Recs's cap in memory.
        for (Recs.Pick p : list) recs.backdrop(p);
        for (int t = 0; t < TAB_KIND.length; t++) {
            if (t == tab) continue;
            List<Recs.Pick> other = recs.now(TAB_KIND[t]);
            for (int i = 0; i < Math.min(3, other.size()); i++) recs.backdrop(other.get(i));
        }
        // Picks bring their own background; without them (no TMDB key), your photo if there is one.
        boolean own = !picksOn() && Photos.homeOn(getContext());
        Backdrop b = own ? Photos.backdrop(getContext(), ownReady)
                : cards.isEmpty() ? null : pickBackdrop(cards.get(Math.min(cardIndex, cards.size() - 1)));
        if (b != null || (cards.isEmpty() && !own)) showBackdrop(b);
        heroDirty = true;
        spoken.focusMoved();    // new picks under the focused card
        updateGenreRows();      // [custom] the rows leave out what the picks show
    }

    /** Your photo's background is ready (or new photos came in): draw it. */
    private final Runnable ownReady = () -> {
        if (running) updatePicks();
    };

    // MARK: - Continue watching (Settings > Top of the screen)

    /** Picks need a TMDB key: without one, "picks" shows the clock, like "nothing". */
    private boolean picksMode() {
        return topMode.equals(Prefs.TOP_PICKS) && picksOn();
    }

    /** The clock, the date and the weather: nothing at the top, or picks without a TMDB key. */
    private boolean clockMode() {
        return !picksMode() && !continueMode();
    }

    /** The small clock at the top right: only where the big clock isn't (Top of the screen on Clock already reads the time there). */
    private boolean smallClockShowing() {
        return Prefs.cornerClock() && !clockMode();
    }

    /** Its width now; 0 while it doesn't show. Measured at layout and on the minute, never while drawing. */
    private float smallClockWidth() {
        if (!smallClockShowing()) return 0;
        float w = lSmallClock.measureText(clockText);
        HomeData.Weather wx = data.weather;
        if (!Prefs.cornerWeather() || !Prefs.weather() || Double.isNaN(wx.temp)) {
            smallTemp = "";
            return w;
        }
        float size = smallSymbolSize();
        smallSymbol = Symbols.weather(wx.code, wx.isDay);
        smallTemp = HomeData.degrees(wx.temp);
        Symbols.warm(getContext(), smallSymbol, size);
        smallSymbolW = Symbols.width(getContext(), smallSymbol, size);
        smallTempW = lSmallClock.measureText(smallTemp);
        return w + smallSymbolW + SMALL_WX_GAP * k + smallTempW + SMALL_WX_SEP * k;
    }

    /** Between the weather symbol and its degrees, and between the degrees and the time. */
    private static final float SMALL_WX_GAP = 8, SMALL_WX_SEP = 22;

    private float smallSymbolSize() {
        return lSmallClock.getTextSize() * 0.95f;
    }

    /** The small clock, with the weather before it when there is some ("☾ 19°  23:55"). */
    private void drawSmallClock(Canvas c, float cy) {
        float x = CONTENT_R * k - smallClockW, base = cy + smallClockCap / 2;
        if (!smallTemp.isEmpty()) {
            Symbols.draw(getContext(), c, smallSymbol, x + smallSymbolW / 2, cy, smallSymbolSize(), lSmallClock.getColor());
            x += smallSymbolW + SMALL_WX_GAP * k;
            c.drawText(smallTemp, x, base, lSmallClock);
            x += smallTempW + SMALL_WX_SEP * k;
        }
        c.drawText(clockText, x, base, lSmallClock);
    }

    private boolean continueMode() {
        return topMode.equals(Prefs.TOP_CONTINUE);
    }

    /** What the top shows now (from reload, off the main thread) and, for Continue Watching, its list. */
    private void setTopContent(String mode, List<WatchNext.Item> list, boolean allowed) {
        if (!hiddenNow.isEmpty()) {
            List<WatchNext.Item> shown = new ArrayList<>(list.size());
            for (WatchNext.Item it : list) if (!hiddenNow.contains(WatchNext.hideKey(it))) shown.add(it);
            list = shown;
        }
        boolean modeChanged = !mode.equals(topMode);
        boolean listChanged = !sameWatching(list, watching);
        // The permission (granted or taken back) and the first read change what an empty row says: redraw for those.
        boolean textChanged = allowed != watchAllowed || !watchLoaded && mode.equals(Prefs.TOP_CONTINUE);
        watchAllowed = allowed;
        if (mode.equals(Prefs.TOP_CONTINUE) || cwRow) watchLoaded = true;   // [custom] cwRow
        if (!modeChanged && !listChanged) {
            if (textChanged) heroDirty = true;
            return;
        }
        topMode = mode;
        if (watchArt != null) watchArt.setTall(tallWatch());   // [custom] the tall cards' pictures (the posters) or the wide ones
        if (modeChanged) {
            closeMenu(false);
            layoutLight();   // the small clock comes and goes with the big one, and the top buttons make room
        }
        watching = list;
        if (!list.isEmpty() && Recs.hasKey(getContext())) {   // [custom] the badges (a lookup per new title, off this thread)
            WatchInfo.load(getContext(), list, () -> post(() -> {
                watchTitles = null;
                heroDirty = true;
                heroLayer.invalidate();
                wake();
            }));
        }
        fixRows();   // [custom] the Continue Watching row came or went
        watchTitles = null;
        watchIndex = Math.min(watchIndex, Math.max(0, list.size() - 1));
        boolean lost = zone == Z_WATCH && list.isEmpty() || !picksMode() && (zone == Z_CARDS || zone == Z_TOP && topIndex < TABS);
        if (modeChanged || lost) zone = Z_SHELF;
        if (modeChanged) {
            updateCards();
            if (bgTo == null && bgFadeAt == 0) neutralGlass();   // the plain background depends on the mode too
            sky.invalidate();   // the background's gradient depends on the mode
        }
        retarget(modeChanged);
        heroDirty = true;
    }

    private static boolean sameWatching(List<WatchNext.Item> a, List<WatchNext.Item> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            WatchNext.Item x = a.get(i), y = b.get(i);
            // The episode and the link too: "S2 E6" becoming "S2 E7" keeps the title, often the picture and a 0 position.
            if (!x.pkg.equals(y.pkg) || !x.title.equals(y.title) || x.position != y.position || x.duration != y.duration
                    || !java.util.Objects.equals(x.episode, y.episode) || !java.util.Objects.equals(x.intent, y.intent)
                    || !java.util.Objects.equals(x.picture(), y.picture())) return false;
        }
        return true;
    }

    /** Card i's place on screen (without its focus growth), scrolled with the row. */
    private void watchRect(int i, RectF out) {
        float step = (watchW() + watchGap()) * k;
        float x = MARGIN * k + i * step - watchScroll.value * step;
        float y = (cwRowActive() ? cwTop() + 70 : L_CARDS_TOP) * k;   // [custom] the row under the shelf
        out.set(x, y, x + watchW() * k, y + watchH() * k);
    }

    // [custom] Continue Watching on top has the picks' cards (tall, five across, the same gap); the row under the shelf
    // keeps its wide ones. The two never show together.
    private boolean tallWatch() {
        return continueMode();
    }

    private float watchW() {
        return tallWatch() ? L_TALL_W : WatchArt.W;
    }

    private float watchH() {
        return tallWatch() ? L_CARD_H : WatchArt.H;
    }

    private float watchGap() {
        return tallWatch() ? L_CARD_GAP : WATCH_GAP;
    }

    /** The row's scroll (in cards) that shows card i: at most the fifth on screen (tall, as the picks) or the third. */
    private float watchScrollFor(int i) {
        int across = tallWatch() ? 5 : 3;
        return Math.max(0, Math.min(i - (across - 1), watching.size() - across));
    }

    /** Each card's title and details line ("Netflix · S2 E5 · 23 min left"), cut to the card's width once per list. */
    private void prepareWatchTexts() {
        int n = watching.size();
        watchTitles = new String[n];
        watchMetas = new String[n];
        watchLeft = new String[n];
        watchIcon = new String[n];
        java.util.Set<String> players = new java.util.HashSet<>();   // [custom] the apps that only play
        for (WatchNext.Item w : watching) if (Recs.isPlayer(getContext(), w.pkg)) players.add(w.pkg);
        watchRight = new String[n];
        watchYear = new String[n];
        TextPaint tp = new TextPaint(lCardTitle), mp = new TextPaint(lCardMeta);
        float width = watchW() * k, metaWidth = (tallWatch() ? WatchArt.W : watchW()) * k;   // [custom] a tall card's meta is shown wider, as the picks'
        for (int i = 0; i < n; i++) {
            WatchNext.Item it = watching.get(i);
            // [custom] The picks' badges (length top left, rating top right, year bottom left) from TMDB (WatchInfo);
            // a badge only where the data is known.
            String[] info = WatchInfo.get(it);
            String len = info == null || info[1] == null || info[1].isEmpty() ? null : info[1];
            if (it.clip && it.duration > 0) len = Recs.runtime(Math.max(1, Math.round(it.duration / 60_000f)));   // its app says how long it is
            String rate = info == null || info[0] == null || info[0].isEmpty() ? null : info[0];
            watchYear[i] = info == null || info[2] == null || info[2].isEmpty() ? null : info[2];
            watchLeft[i] = len;
            String owner = players.contains(it.pkg) ? WatchInfo.service(it) : null;   // [custom] Nuvio only plays: the owner's logo from TMDB,
            watchIcon[i] = owner != null ? owner : it.pkg;                              // and the player's own icon when TMDB has none
            watchRight[i] = rate;
            watchTitles[i] = TextUtils.ellipsize(it.title, tp, width, TextUtils.TruncateAt.END).toString();
            StringBuilder meta = new StringBuilder(it.app == null ? "" : it.app);
            if (it.episode != null) meta.append(meta.length() > 0 ? " · " : "").append(it.episode);
            String left = timeLeft(it);
            if (left != null) meta.append(meta.length() > 0 ? " · " : "").append(left);
            watchMetas[i] = TextUtils.ellipsize(meta.toString(), mp, metaWidth, TextUtils.TruncateAt.END).toString();
        }
        watchTextsK = k;
        watchTextsGen = Ui.generation;
    }

    private static String timeLeft(WatchNext.Item it) {
        if (it.progress() < 0) return null;
        long min = Math.max(1, (it.duration - it.position) / 60_000);
        return min >= 60 ? Ui.trf("{h} h {m} min left", "h", min / 60, "m", min % 60) : Ui.trf("{n} min left", "n", min);
    }

    private void drawWatchRow(Canvas c) {
        if (watching.isEmpty()) {
            if (!watchLoaded) return;   // not read yet: saying "nothing" now could be wrong
            String text = emptyWatchText();
            c.drawText(text, MARGIN * k, (L_CARDS_TOP + 60) * k, lCardMeta);
            return;
        }
        if (watchTitles == null || watchTextsK != k || watchTextsGen != Ui.generation) prepareWatchTexts();
        int top = -1;
        for (int i = 0; i < watching.size(); i++) if (watchFocus[i].value > 0.02f && (top < 0 || watchFocus[i].value > watchFocus[top].value)) top = i;
        // Cards scrolled past the left margin slide out under this edge instead of leaving a sliver there (the first
        // card's focus growth and shadow still fit).
        c.save();
        c.clipRect(watchLeftEdge(), 0, w + bleed, cwRowActive() ? (cwTop() + ROWS_H) * k : h);   // [custom] the row's layer sits below h
        for (int i = 0; i < watching.size(); i++) if (i != top) drawWatchCard(c, i);
        if (top >= 0) drawWatchCard(c, top);
        c.restore();
        String note = watchNote();
        if (note != null) c.drawText(note, MARGIN * k, (L_CARDS_TOP + WatchArt.H + 140) * k, lCardMeta);
    }

    private float watchLeftEdge() {
        return (MARGIN - 32) * k;
    }

    /** `ink`, or as much nearer black (light backgrounds) or white (dark ones) as it takes for 4.5:1 on `bg`. */
    private static int readable(int ink, int bg) {
        float lb = luminance(bg);
        int target = lb > 0.18f ? 0xFF000000 : 0xFFFFFFFF;   // either one reaches 4.5:1 on its side of 0.18
        for (int i = 0; i < 10; i++) {
            int c = blend(ink, target, i / 10f);
            float lc = luminance(blend(bg, c | 0xFF000000, (c >>> 24) / 255f));
            if ((Math.max(lb, lc) + 0.05f) / (Math.min(lb, lc) + 0.05f) >= 4.5f) return c;
        }
        return target;
    }

    /** Relative luminance (WCAG) of an opaque colour. */
    private static float luminance(int c) {
        return 0.2126f * linear((c >> 16) & 255) + 0.7152f * linear((c >> 8) & 255) + 0.0722f * linear(c & 255);
    }

    private static float linear(int v) {
        float x = v / 255f;
        return x <= 0.04045f ? x / 12.92f : (float) Math.pow((x + 0.055f) / 1.055f, 2.4);
    }

    /** Like a pick's card (same focus, shadow, sheen and rim), with the progress bar on the picture. */
    private void drawWatchCard(Canvas c, int i) {
        watchRect(i, cell);
        if (cell.left > w + bleed || cell.right <= watchLeftEdge()) return;   // scrolled off screen
        WatchNext.Item it = watching.get(i);
        boolean tallCard = tallWatch();   // [custom]
        float v = watchFocus[i].value, f = Ui.clamp(v), s = 1 + 0.07f * v;   // [custom] the picks' pop (7%, no ring)
        float bw = cell.width(), bh = cell.height(), r0 = 18 * k, r = r0 * s;
        float cx = cell.centerX(), cy = cell.centerY() - 10 * k * v, textLeft = cell.left, textTop = cell.bottom;
        c.save();
        c.translate(cx, cy);
        c.scale(s, s);
        tmp.set(-bw / 2, -bh / 2, bw / 2, bh / 2);
        tmp.offset(0, (10 + 14 * f) * k);
        shadowDeep.setColor(Ui.alpha(0xFF000000, tone(0.14f, 0.32f) + tone(0.2f, 0.28f) * f));
        shadows.draw(c, tmp, r0, DEEP_BLUR * k, shadowDeep);
        c.restore();
        cell.set(cx - bw * s / 2, cy - bh * s / 2, cx + bw * s / 2, cy + bh * s / 2);
        Bitmap img = tallCard ? watchArt.get(it.posterUri, it.posterKey, it.bannerKey, it.pkg)   // [custom] the poster on the tall card
                : watchArt.get(it.pictureUri, it.pictureKey, it.bannerKey, it.pkg);
        if (img != null) {
            roundImage(c, img, watchArt.shader(img), cell, r);
        } else {
            fill.setShader(null);
            fill.setColor(tone(0xFFDADADF, 0xFF2C2C2E));
            c.drawRoundRect(cell, r, r, fill);
        }
        float progress = it.progress();
        if (progress >= 0) {
            float inset = 16 * k * s, bar = 6 * k * s, bottom = cell.bottom - inset;
            fill.setShader(null);
            fill.setColor(0x73000000);
            tmp.set(cell.left + inset, bottom - bar, cell.right - inset, bottom);
            c.drawRoundRect(tmp, bar / 2, bar / 2, fill);
            tmp.right = tmp.left + Math.max(bar, tmp.width() * progress);
            accent.pill(c, tmp, bar / 2, fill, 0xF2FFFFFF, 1);   // [custom] Accent color
        }
        if (f > 0.01f) {
            // Drawn at the card's resting size, scaled with it: the gradients are made once, not on every frame.
            if (watchSheen == null || watchShaderW != bw) {
                watchSheen = new LinearGradient(-bw / 2, -bh / 2, 0, bh / 2, 0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
                watchRim = new LinearGradient(0, -bh / 2, 0, bh / 2, 0xE6FFFFFF, 0x59FFFFFF, Shader.TileMode.CLAMP);
                watchShaderW = bw;
            }
            int alpha = Math.round(255 * f);
            c.save();
            c.translate(cx, cy);
            c.scale(s, s);
            tmp.set(-bw / 2, -bh / 2, bw / 2, bh / 2);
            sheen.setShader(watchSheen);
            sheen.setAlpha(alpha);
            c.drawRoundRect(tmp, r0, r0, sheen);
            sheen.setAlpha(255);
            glow(c, tmp, r0, 700 + i, watchFocus[i].target > 0.5f);   // [custom]
            rim.setShader(watchRim);
            rim.setAlpha(alpha);
            rim.setStrokeWidth(2.5f * k / s);
            focusRing(c, tmp, r0, Ui.clamp(f), tone(L_INK, WHITE), s);   // [custom] the ring in both focus modes, with a gap
            rim.setStrokeWidth(2.5f * k);
            rim.setAlpha(255);
            c.restore();
        }
        drawBadge(c, cell, watchLeft[i], false, false, 0);   // [custom]
        drawBadge(c, cell, watchRight[i], true, false, 0);
        drawBadge(c, cell, watchYear[i], false, true, progress >= 0 ? 16 * k * s : 0);   // above the progress bar
        drawServiceIcon(c, cell, watchIcon != null && i < watchIcon.length ? watchIcon[i] : null);   // [custom] the service, not the player
        c.drawText(watchTitles[i], textLeft, textTop + 46 * k, lCardTitle);
        if (watchMetas[i].isEmpty()) return;
        if (!tallCard) {
            c.drawText(watchMetas[i], textLeft, textTop + 80 * k, lCardMeta);
            return;
        }
        // [custom] A tall card's details line is for the focused card only, wider than the card, as the picks' (drawHighlightMeta).
        if (f < 0.02f) return;
        float tw = lCardMeta.measureText(watchMetas[i]), right = textLeft + watchW() * k;
        float mx = textLeft + tw <= CONTENT_R * k ? textLeft : Math.max(MARGIN * k, right - tw);
        int a = lCardMeta.getAlpha();
        lCardMeta.setAlpha(Math.round(a * f));
        c.drawText(watchMetas[i], mx, textTop + 80 * k, lCardMeta);
        lCardMeta.setAlpha(a);
    }

    /** Resumes it where you left it (the app's own link); if that link can't be used, the app itself. */
    private void openWatching(WatchNext.Item it) {
        Intent link = it.intent == null ? null : linkIntent(it.intent, it.pkg);
        if (link != null && link.resolveActivity(activity.getPackageManager()) != null) {
            try {
                activity.startActivity(link.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Recent.note(activity, it.pkg);   // the shelf's "Last opened first" counts it too
                return;
            } catch (ActivityNotFoundException | SecurityException e) {
                AppLog.w("continue watching link: " + e.getMessage());
            }
        }
        if (!openApp(it)) showToast(Ui.trf("Couldn't open {app}.", "app", appName(it)));
    }

    /**
     * Another app wrote this link (#94's linkIntent, by @GizmoH2o): it only ever opens that app, never ours or a third
     * one, with no selector and no permissions handed along. Null if it can't be used.
     */
    private static Intent linkIntent(String uri, String pkg) {
        if (HomeMode.PKG.equals(pkg)) return null;
        Intent intent;
        try {
            intent = uri.startsWith("intent:") ? Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
                    : new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri));
        } catch (java.net.URISyntaxException | RuntimeException e) {   // a bad launchFlags= throws NumberFormatException
            AppLog.w("continue watching link: " + e.getMessage());
            return null;
        }
        if (intent.getComponent() != null && !intent.getComponent().getPackageName().equals(pkg)) return null;
        intent.setSelector(null);
        intent.setPackage(pkg);
        intent.setFlags(intent.getFlags() & ~(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION));
        return intent;
    }

    /** The item's app by name, for a toast (its package if the name is unknown). */
    private static String appName(WatchNext.Item it) {
        return it.app != null && !it.app.isEmpty() ? it.app : it.pkg;
    }

    /** The item's app, from its start (guarded like HomeApps.open: a missing or refusing app shows a toast). */
    private boolean openApp(WatchNext.Item it) {
        Intent launch = HomeApps.launchIntent(activity.getPackageManager(), it.pkg);
        if (launch == null) return false;
        try {
            activity.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Recent.note(activity, it.pkg);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            AppLog.w("couldn't open " + it.pkg + ": " + e.getMessage());
            return false;
        }
    }

    // MARK: - [custom] Continue Watching as its own row under the shelf (ENHANCED.md phase 3)

    /** The row is on, the picks are at the top (with Continue Watching at the top there is no row), and it has cards. */
    private boolean cwRowActive() {
        return cwRow && picksMode() && !watching.isEmpty();
    }

    // [custom] The rows under the shelf, as sections: Continue Watching (cwRowActive) first, then the genre rows (genreShown).

    private int sections() {
        return genreShown.size() + (cwRowActive() ? 1 : 0);
    }

    private boolean rowsActive() {
        return picksMode() && sections() > 0;
    }

    private float sectionTop(int s) {
        return cwRowActive() ? (s == 0 ? ROWS_AT : genreTop(s - 1)) : genreTop(s);
    }

    private float cwTop() {
        return ROWS_AT;
    }

    /** Genre row r's top: under the Continue Watching row when it shows. */
    private float genreTop(int r) {
        return ROWS_AT + (cwRowActive() ? ROWS_H + GENRE_GAP : 0) + r * GENRE_H;
    }

    /**
     * With the drawer open: the last row just above it, the same gap whatever its height (a genre row is shorter than
     * Continue Watching, whose height the drawer's place was set for).
     */
    private float drawerLift() {
        int last = sections() - 1;
        float height = cwRowActive() && last == 0 ? ROWS_H : GENRE_H;
        return (sectionTop(last) - ROWS_FOCUS - (ROWS_H - height)) / ROWS_LIFT;
    }

    /** rows' target (in ROWS_LIFT units) that brings section s's top to its place (ROWS_FOCUS, GENRE_FOCUS). */
    private float liftFor(int s) {
        return (sectionTop(s) - (cwRowActive() && s == 0 ? ROWS_FOCUS : GENRE_FOCUS)) / ROWS_LIFT;
    }

    private int currentSection() {
        int cw = cwRowActive() ? 1 : 0;
        return zone == Z_GENRE ? genreSection + cw : zone == Z_WATCH && cw == 1 ? 0 : -1;
    }

    private void enterSection(int s) {
        if (cwRowActive() && s == 0) {
            zone = Z_WATCH;
        } else {
            zone = Z_GENRE;
            genreSection = s - (cwRowActive() ? 1 : 0);
        }
        rows.target = liftFor(s);
    }

    /** ↓ from the shelf raises the first row; ↑/↓ go from row to row; ↑ on the first lowers them, ↓ on the last opens the drawer. */
    private boolean moveRows(int dy) {
        int s = currentSection(), n = sections();
        if (zone == Z_SHELF) {
            enterSection(0);
            if (zone == Z_WATCH && !shelf.isEmpty() && shelfIndex < tileRects.length) {
                float x = tileRects[shelfIndex].centerX();
                int best = 0;
                for (int i = 0; i < watching.size(); i++) {
                    watchRect(i, tmp);
                    if (Math.abs(tmp.centerX() - x) < Math.abs(tmpCenter(best) - x)) best = i;
                }
                watchIndex = best;
            }
        } else if (dy < 0) {
            if (s <= 0) {
                zone = Z_SHELF;
                rows.target = 0;
            } else {
                enterSection(s - 1);
            }
        } else if (s >= n - 1) {
            if (drawerItems.isEmpty()) return true;
            openDrawer();
        } else {
            enterSection(s + 1);
        }
        retarget(false);
        retargetGenres(false);
        rowsLayer.invalidate();
        wake();
        click.move();
        return true;
    }

    private void moveGenre(int dx) {
        int s = genreSection;
        if (s >= genreItems.size()) return;
        int next = Math.max(0, Math.min(genreItems.get(s).size() - 1, genreItem[s] + dx));
        if (next == genreItem[s]) return;
        genreItem[s] = next;
        retargetGenres(false);
        rowsLayer.invalidate();
        wake();
        click.move();
    }

    private void retargetGenres(boolean snap) {
        for (int r = 0; r < genreShown.size(); r++) {
            CardRow row = genreRow[r];
            boolean here = zone == Z_GENRE && r == genreSection;
            for (int i = 0; i < GenreRows.PER_ROW; i++) {
                row.focus[i].target = here && !sheetOpen && i == genreItem[r] ? 1 : 0;
                if (snap) row.focus[i].snap(row.focus[i].target);
            }
            row.at.target = genreItem[r];
            if (snap || row.open.value < 0.02f) row.at.snap(genreItem[r]);
            row.open.target = here && !cardHighlight ? 1 : 0;
            row.scroll.target = Math.max(0, genreItem[r] - 4);   // five across, then it scrolls
            if (snap) {
                row.open.snap(row.open.target);
                row.scroll.snap(row.scroll.target);
            }
            if (here && !cardHighlight) {   // the photos of the open card and of the ones a key away
                List<Recs.Pick> items = genreItems.get(r);
                for (int i = Math.max(0, genreItem[r] - 1); i <= genreItem[r] + 1 && i < items.size(); i++) genreRows.art(items.get(i));
            }
        }
    }

    /** The genre rows that have titles for this tab, in the chosen order. */
    private void updateGenreRows() {
        genreShown.clear();
        genreItems.clear();
        if (picksMode()) {
            java.util.Set<String> shown = new java.util.HashSet<>();   // what the picks already show stays out of the rows
            for (Recs.Pick p : cards) shown.add(Recs.key(p));
            for (String g : GenreRows.chosen()) {
                List<Recs.Pick> items = new ArrayList<>();
                for (Recs.Pick p : genreRows.row(g, TAB_KIND[tab])) {
                    if (items.size() < GenreRows.PER_ROW && shown.add(Recs.key(p))) items.add(p);   // nor twice across rows
                }
                if (items.isEmpty()) continue;
                genreShown.add(g);
                genreItems.add(items);
                if (!Ui.lite) genreRows.prefetch(items);   // [custom] this tab's images, before the rows slide in (not in Light)
            }
        }
        for (int r = 0; r < genreShown.size(); r++) genreItem[r] = Math.min(genreItem[r], genreItems.get(r).size() - 1);
        fixRows();
        retargetGenres(true);
    }

    /** Sections came or went: a focus on one that's gone goes to the shelf, and the rows come down with it. */
    private void fixRows() {
        if (zone == Z_GENRE && genreSection >= genreShown.size() || zone == Z_WATCH && !continueMode() && !cwRowActive()) {
            zone = Z_SHELF;
            rows.target = 0;
            retarget(false);
        } else if (!rowsActive() && rows.target > 0) {
            rows.target = 0;
        } else if (rows.target > 0 && currentSection() >= 0 && !drawerOpen) {
            rows.target = liftFor(currentSection());
        }
    }

    private float tmpCenter(int i) {
        watchRect(i, hitBox);
        return hitBox.centerX();
    }

    private void drawRows(Canvas c) {
        applyTone();
        lTabOn.setColor(tone(L_INK, WHITE));
        if (cwRowActive()) {
            c.drawText(Ui.tr("Continue Watching"), MARGIN * k, (cwTop() + 24) * k, lTabOn);   // [custom] 34: the focused card's ring touched it
            drawWatchRow(c);
        }
        for (int r = 0; r < genreShown.size(); r++) drawGenreRow(c, r);
    }

    /** A genre row: its name, then the same cards as the picks at the top. */
    private void drawGenreRow(Canvas c, int r) {
        float top = genreTop(r);
        c.drawText(Ui.tr(genreShown.get(r)), MARGIN * k, (top + 24) * k, lTabOn);   // [custom] 34, as Continue Watching
        List<Recs.Pick> items = genreItems.get(r);
        CardRow row = genreRow[r];
        layoutRow(row.rects, items.size(), items.size(), (top + GENRE_CARDS) * k, row.at.value, row.open.value, row.scroll.value, 0);
        int on = 0;
        for (int i = 1; i < items.size(); i++) if (row.focus[i].value > row.focus[on].value) on = i;
        for (int i = 0; i < items.size(); i++) if (i != on) drawLightCard(c, row, items.get(i), i);
        drawLightCard(c, row, items.get(on), on);   // over its neighbours
    }

    /** OK on a genre card: through Open picks with (the chooser with two apps or more), as a pick going to Nuvio. */
    private void openGenreItem() {
        if (genreSection >= genreItems.size()) return;
        List<Recs.Pick> items = genreItems.get(genreSection);
        if (genreItem[genreSection] >= items.size()) return;
        Recs.Pick p = items.get(genreItem[genreSection]);
        clipBox.set(genreRow[genreSection].rects[genreItem[genreSection]]);
        clipBox.offset(0, rowsLayer.getTranslationY());
        if (openPage(p, clipBox)) return;
        if (showOpenWith(p)) return;
        if (p.pkg == null) {
            showToast(Ui.tr("Choose an app in Home Settings › Picks › Open picks with."));
            return;
        }
        click.open();
        RectF r = genreRow[genreSection].rects[genreItem[genreSection]];
        HomeApps.Item it = HomeApps.app(p.pkg, p.title, p.link);
        if (!HomeApps.open(activity, it, this, Math.round(r.left), Math.round(h / 2f), Math.round(r.width()), Math.round(r.height()))) {
            showToast(Ui.trf("Couldn't open {app}.", "app", p.title));
        }
    }

    /**
     * The same title (and episode) from two apps comes once, from the first of the Open picks with apps that has it
     * (Nuvio Arc before Nuvio One), else the first listed. Both forks publish what you watch in either.
     */
    private static List<WatchNext.Item> mergeWatching(List<WatchNext.Item> list) {
        List<String> order = Prefs.openWith();
        Map<String, Integer> at = new HashMap<>();
        List<WatchNext.Item> out = new ArrayList<>();
        for (WatchNext.Item it : list) {
            String key = it.title.trim().toLowerCase(java.util.Locale.ROOT) + "|" + (it.episode == null ? "" : it.episode);
            Integer i = at.get(key);
            if (i == null) {
                at.put(key, out.size());
                out.add(it);
            } else if (rank(order, it.pkg) < rank(order, out.get(i).pkg)) {
                out.set(i, it);
            }
        }
        return out;
    }

    private static int rank(List<String> order, String pkg) {
        int i = order.indexOf(pkg);
        return i < 0 ? Integer.MAX_VALUE : i;
    }

    // MARK: - [custom] Open with: the apps a pick can open in (OpenWith, ENHANCED.md)

    /** A pick going to Nuvio, with two or more apps chosen: the chooser opens, and true. Else false (it just opens). */
    private boolean showOpenWith(Recs.Pick p) {
        if (menuOpen || menuTitlePaint == null || !"nuvio".equals(p.app) || p.link == null) return false;
        List<String[]> apps = playNow ? OpenWith.choice(activity) : OpenWith.chosen(activity);
        if (apps.size() < 2) return false;
        float width = (MENU_W - 2 * MENU_PAD) * k;
        menuItem = null;
        menuOpenPick = p;
        menuWatchSource = null;   // [custom]
        menuApps.clear();
        menuApps.addAll(apps);
        menuTitle = TextUtils.ellipsize(p.title, new TextPaint(menuTitlePaint), width, TextUtils.TruncateAt.END).toString();
        menuSub = Ui.tr("Open with");
        for (int i = 0; i < apps.size(); i++) {
            menuOptions[i] = TextUtils.ellipsize(apps.get(i)[1], new TextPaint(menuOptionPaint), width, TextUtils.TruncateAt.END).toString();
        }
        menuOptions[apps.size()] = Ui.tr("Cancel");
        menuCount = apps.size() + 1;
        layoutMenu();
        menuOpen = true;
        menuIndex = 0;
        menuPick.snap(0);
        menu.target = 1;
        menuLayer.setVisibility(VISIBLE);
        menuLayer.invalidate();
        wake();
        click.open();
        spoken.focusMoved();
        return true;
    }

    /**
     * [custom] OK on a Continue Watching card: the picks' chooser with the card's own app first ("default"), then the apps
     * of Home Settings > Continue Watching opens with, which open the title's Nuvio link (the TMDB id WatchInfo found).
     * With no TMDB match (no title link) the chooser still opens, headed "Open with (search manually)": the other apps open
     * at their home. False, and the card just opens as before, when no other app is chosen or for a clip (a YouTube video).
     */
    private boolean showWatchWith(WatchNext.Item it) {
        if (it.clip || menuOpen || menuTitlePaint == null) return false;
        String[] ref = WatchInfo.ref(it);   // null: no TMDB match (or no key, or not looked up yet): no title link to hand over
        List<String[]> apps = new ArrayList<>();
        for (String[] a : OpenWith.chosen(activity)) if (!a[0].equals(it.pkg)) apps.add(a);   // its own app is option 0
        if (apps.isEmpty()) return false;
        Recs.Pick p = new Recs.Pick();
        p.title = it.title;
        p.app = "nuvio";
        if (ref != null) {
            try {
                p.id = Integer.parseInt(ref[1]);
                p.kind = ref[0];
                p.link = Recs.nuvioLink(p.kind, p.id);
            } catch (NumberFormatException e) {
                p.link = null;
                ref = null;
            }
        }   // no link: the other app opens at its home, and you search the title there ("Open with (search manually)")
        float width = (MENU_W - 2 * MENU_PAD) * k;
        menuItem = null;
        menuOpenPick = p;
        menuWatchSource = it;
        menuApps.clear();
        menuApps.addAll(apps);
        menuTitle = TextUtils.ellipsize(it.title, new TextPaint(menuTitlePaint), width, TextUtils.TruncateAt.END).toString();
        menuSub = ref != null ? Ui.tr("Open with") : Ui.tr("Open with (search manually)");
        menuOptions[0] = TextUtils.ellipsize(appName(it), new TextPaint(menuOptionPaint), width, TextUtils.TruncateAt.END).toString();
        for (int i = 0; i < apps.size(); i++) {
            menuOptions[i + 1] = TextUtils.ellipsize(apps.get(i)[1], new TextPaint(menuOptionPaint), width, TextUtils.TruncateAt.END).toString();
        }
        menuOptions[apps.size() + 1] = Ui.tr("Cancel");
        menuCount = apps.size() + 2;
        layoutMenu();
        menuOpen = true;
        menuIndex = 0;
        menuPick.snap(0);
        menu.target = 1;
        menuLayer.setVisibility(VISIBLE);
        menuLayer.invalidate();
        wake();
        click.open();
        spoken.focusMoved();
        return true;
    }

    /**
     * The chooser's option: the pick's page in that app (the same link; only the app changes), or Cancel. From a
     * Continue Watching card (`watch`), option 0 is the card's own app.
     */
    private void openPickWith(Recs.Pick p, int choice, WatchNext.Item watch) {
        if (watch != null) {
            if (choice == 0) {
                click.open();
                openWatching(watch);
                return;
            }
            choice--;
        }
        if (choice >= menuApps.size()) {
            click.move();
            return;
        }
        String[] app = menuApps.get(choice);
        click.open();
        HomeApps.Item it = HomeApps.app(app[0], app[1], p.link);
        RectF r = watch != null ? new RectF() : cardRects[Math.min(cardIndex, cardRects.length - 1)];
        if (watch != null) watchRect(Math.min(watchIndex, Math.max(0, watching.size() - 1)), r);
        boolean opened = HomeApps.open(activity, it, this, Math.round(r.left), Math.round(r.top),
                Math.round(r.width()), Math.round(r.height()));
        if (!opened) showToast(Ui.trf("Couldn't open {app}.", "app", app[1]));
    }

    // MARK: - Continue Watching: the menu of a held card

    private boolean canHold() {
        return zone == Z_WATCH && !sheetOpen && !drawerOpen && (continueMode() || cwRowActive()) && watchIndex < watching.size();   // [custom] cwRowActive
    }

    /** The focused card's menu (held OK, or TalkBack's long click). */
    private void showMenu() {
        if (menuOpen || !canHold() || menuTitlePaint == null) return;
        menuItem = watching.get(watchIndex);
        float width = (MENU_W - 2 * MENU_PAD) * k;
        String title = menuItem.title + (menuItem.episode != null ? " · " + menuItem.episode : "");
        menuTitle = TextUtils.ellipsize(title, new TextPaint(menuTitlePaint), width, TextUtils.TruncateAt.END).toString();
        menuSub = menuItem.app == null ? "" : TextUtils.ellipsize(menuItem.app, new TextPaint(menuSubPaint), width,
                TextUtils.TruncateAt.END).toString();
        menuOptions[0] = Ui.tr("Hide from Continue Watching");
        menuOptions[1] = Ui.tr("Open the app");
        menuOptions[2] = Ui.tr("Cancel");
        menuCount = 3;          // [custom]
        menuOpenPick = null;    // [custom]
        menuAppItem = null;     // [custom]
        layoutMenu();
        menuOpen = true;
        menuIndex = 0;
        menuPick.snap(0);
        menu.target = 1;
        menuLayer.setVisibility(VISIBLE);
        menuLayer.invalidate();
        wake();
        click.open();
        spoken.focusMoved();
    }

    /** The panel, centered on the screen: title, the app's name (if known) and the three options. */
    private void layoutMenu() {
        float rows = (MENU_PAD + 34 + (menuSub.isEmpty() ? 0 : 38) + 32 + (menuCount - 1) * MENU_STEP + MENU_ROW + MENU_INSET) * k;
        float left = (w - MENU_W * k) / 2, top = (h - rows) / 2;
        menuPanel.set(left, top, left + MENU_W * k, top + rows);
        menuOptionsTop = top + (MENU_PAD + 34 + (menuSub.isEmpty() ? 0 : 38) + 32) * k;
        if (menuSheen == null) {
            menuSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
            menuRim = new Paint(Paint.ANTI_ALIAS_FLAG);
            menuRim.setStyle(Paint.Style.STROKE);
            menuRim.setStrokeWidth(1.5f * k);
        }
        menuSheen.setShader(new LinearGradient(0, top, 0, top + 220 * k, tone(0x29FFFFFF, 0x1FFFFFFF), 0x00FFFFFF, Shader.TileMode.CLAMP));
        menuRim.setShader(new LinearGradient(0, top, 0, top + rows, 0x52FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
        if (!menuOpen) {   // [custom] opening: the glass is the screen as it is now; the dialog waits for that copy (a frame or two)
            menuFrost = null;
            menuFrostWait = true;
            ScreenBlur.capture(activity, handler, b -> {
                menuFrost = b;
                if (b != null) {
                    menuFrostShader = screenShader(b);
                    menuFrostPaint.setShader(menuFrostShader);
                }
                menuFrostWait = false;
                if (menuOpen) {
                    menu.snap(0);
                    menu.target = 1;
                }
                menuLayer.invalidate();
            });
        }
    }

    private void menuRow(int i, RectF out) {
        float y = menuOptionsTop + i * MENU_STEP * k;
        out.set(menuPanel.left + MENU_INSET * k, y, menuPanel.right - MENU_INSET * k, y + MENU_ROW * k);
    }

    private void closeMenu(boolean snap) {
        if (!menuOpen && !snap) return;
        boolean was = menuOpen;
        menuOpen = false;
        menuOpenPick = null;   // [custom]
        menuWatchSource = null;   // [custom]
        menuAppItem = null;    // [custom]
        menuRatePick = null;   // [custom]
        menuMode = M_APP;
        menu.target = 0;
        if (snap) {
            menu.snap(0);
            menuLayer.setVisibility(INVISIBLE);
        }
        menuLayer.invalidate();
        wake();
        if (was) spoken.focusMoved();
    }

    private boolean menuKey(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (down && pace.tooSoon(e)) return true;   // [custom]
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) moveMenu(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) moveMenu(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (down) {
                    if (e.getRepeatCount() == 0) okDown = true;
                } else {
                    if (okDown && !e.isCanceled() && spoken.keyClick()) pickMenu();
                    okDown = false;
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (down) {
                    if (e.getRepeatCount() == 0) backDown = true;
                } else {
                    if (backDown && !e.isCanceled()) {
                        closeMenu(false);
                        click.back();
                    }
                    backDown = false;
                }
                return true;
            default:
                return false;
        }
    }

    private void moveMenu(int d) {
        int next = Math.max(0, Math.min(menuCount - 1, menuIndex + d));
        if (next == menuIndex) return;
        menuIndex = next;
        menuPick.target = next;
        menuLayer.invalidate();
        wake();
        click.move();
        spoken.focusMoved();
    }

    private void pickMenu() {
        WatchNext.Item it = menuItem;
        int choice = menuIndex;
        Recs.Pick openPick = menuOpenPick;   // [custom] the Open with chooser
        WatchNext.Item watchSource = menuWatchSource;   // [custom] ... of a Continue Watching card
        HomeApps.Item appItem = menuAppItem;   // [custom] the All Apps menu
        int mode = menuMode;
        Recs.Pick ratePick = menuRatePick;      // [custom] Love it / Not for me
        closeMenu(false);
        if (ratePick != null) {
            ratePick(ratePick, choice);
            return;
        }
        if (openPick != null) {
            openPickWith(openPick, choice, watchSource);
            return;
        }
        if (appItem != null) {
            menuMode = mode;   // closeMenu reset it (a menu this choice opens sets its own)
            pickAppMenu(appItem, choice);
            if (!menuOpen) menuMode = M_APP;   // [custom] no new menu: back to the app menu's kind
            return;
        }
        if (it == null) return;
        if (choice == 0) {
            click.open();
            hideWatching(it);
        } else if (choice == 1) {
            click.open();
            if (openApp(it)) return;
            showToast(Ui.trf("Couldn't open {app}.", "app", appName(it)));
        } else {
            click.move();
        }
    }

    /** Remembered (Settings > Home Settings shows it again) and taken off the row now; the focus stays in place. */
    private void hideWatching(WatchNext.Item it) {
        String key = WatchNext.hideKey(it);
        Set<String> hidden = Prefs.watchHidden();
        hidden.add(key);
        Prefs.setWatchHidden(hidden);
        hiddenNow.add(key);
        List<WatchNext.Item> list = new ArrayList<>(watching.size());
        for (WatchNext.Item x : watching) if (!key.equals(WatchNext.hideKey(x))) list.add(x);
        watching = list;
        watchTitles = null;
        watchIndex = Math.min(watchIndex, Math.max(0, list.size() - 1));
        if (list.isEmpty() && zone == Z_WATCH) zone = Z_SHELF;
        retarget(false);
        heroDirty = true;
        showToast(Ui.tr("Hidden. Settings > Home Settings shows them again."));
    }

    /** Only while it shows (its layer is invisible otherwise); texts were cut to size when it opened. */
    private void drawMenu(Canvas c) {
        if (menuFrostWait) return;
        float v = menu.value, a = Ui.clamp(v);
        if (a <= 0.004f) return;
        fill.setShader(null);
        fill.setColor(Ui.alpha(tone(0x28000000, 0x50000000), a));
        c.drawRect(screen, fill);
        float s = 0.92f + 0.08f * v, r = MENU_R * k;
        c.save();
        c.scale(s, s, menuPanel.centerX(), menuPanel.centerY());
        tmp.set(menuPanel);
        tmp.offset(0, 18 * k);
        shadowDeep.setColor(Ui.alpha(0xFF000000, tone(0.22f, 0.5f) * a));
        shadows.draw(c, tmp, r, DEEP_BLUR * k, shadowDeep);
        // [custom] As TV Status's panel: painted glass (TVs turn window blur off), a sheen at the top and a thin rim.
        if (menuFrost != null) {   // blurred screen behind, under a lighter glass (as Settings)
            menuFrostPaint.setAlpha(Math.round(255 * a));
            c.drawRoundRect(menuPanel, r, r, menuFrostPaint);
        }
        accent.glass(c, menuPanel, r, fill, menuFrost != null ? tone(0x8A48484E, 0x9E0B0B0D) : tone(0xEC5A5A62, 0xEC1C1C1E), a, menuPanel.left, menuPanel.right);
        if (menuSheen != null) {
            menuSheen.setAlpha(Math.round(255 * a));
            c.drawRoundRect(menuPanel, r, r, menuSheen);
        }
        if (menuRim != null) {
            tmp.set(menuPanel);
            tmp.inset(k, k);
            menuRim.setAlpha(Math.round(255 * a));
            c.drawRoundRect(tmp, r, r, menuRim);
        }
        float x = menuPanel.left + MENU_PAD * k, y = menuPanel.top + (MENU_PAD + 34) * k;
        menuTitlePaint.setColor(Ui.alpha(0xFFFFFFFF, a));
        c.drawText(menuTitle, x, y, menuTitlePaint);
        if (!menuSub.isEmpty()) {
            menuSubPaint.setColor(Ui.alpha(0x94FFFFFF, a));
            c.drawText(menuSub, x, y + 38 * k, menuSubPaint);
        }
        // The focus pill slides between the options: white, with a soft shadow, as TV Status's focused row.
        float rowR = (MENU_R - MENU_INSET) * k, pick = menuPick.value;
        menuRow(0, tmp);
        tmp.offset(0, pick * MENU_STEP * k);
        tmp.offset(0, 8 * k);
        shadowDeep.setColor(Ui.alpha(0x66000000, a));
        shadows.draw(c, tmp, rowR, 18 * k, shadowDeep);
        tmp.offset(0, -8 * k);
        accent.pill(c, tmp, rowR, fill, WHITE, a);   // [custom] Accent color
        glow(c, tmp, rowR, 100 + Math.round(menuPick.target), menuOpen);
        for (int i = 0; i < menuCount; i++) {
            menuRow(i, tmp);
            float f = Ui.clamp(1 - Math.abs(pick - i));
            boolean danger = i == 0 && menuOpenPick == null && menuAppItem == null && menuRatePick == null;   // hiding is the destructive one: red
            int color = danger ? blend(0xFFFF6B64, accent.on() ? INK : 0xFFD70015, f) : blend(0xF2FFFFFF, INK, f);
            menuOptionPaint.setColor(Ui.alpha(color, a));
            c.drawText(menuOptions[i], tmp.left + 28 * k, tmp.centerY() + Ui.halfCap(menuOptionPaint), menuOptionPaint);
        }
        c.restore();
    }

    /** [custom] Search's own page, out of its button. */
    private void openSearch(RectF from) {
        SearchActivity.open(activity, recs, this, from);
    }

    /** [custom] The arrows' way to a tab: its cards come once the pill has got there, not in its first frames. */
    private void focusTab(int index) {
        if (index == tab) return;
        cardsFrom = index > tab ? 1 : -1;
        tab = index;
        tabWaits = true;
        handler.removeCallbacks(tabFollow);
        handler.postDelayed(tabFollow, 150);
        heroDirty = true;
    }

    private boolean tabWaits;
    private final Runnable tabFollow = this::followTab;

    private void followTab() {
        handler.removeCallbacks(tabFollow);
        if (!tabWaits) return;
        tabWaits = false;
        cardsIn.snap(1);
        cardsIn.target = 0;
        openTab();
        wake();
    }

    private void selectTab(int index) {
        if (index == tab) return;
        tab = index;
        openTab();
    }

    private void openTab() {
        tabWaits = false;   // [custom]
        // A tab opens at its first pick, its row at the start: at once, as sliding back would first show the new
        // tab's cards scrolled to where the last tab was.
        cardIndex = 0;
        unitAt.snap(0);   // [custom]
        cardScroll.snap(0);
        openTop(false);   // [custom]
        updateCards();
        updateGenreRows();   // [custom] the rows follow the tab
        heroDirty = true;
    }

    /**
     * Background: the focused card's photo, heavily blurred and almost white; without it, a light gradient. At night,
     * the same photo almost black (or a dark gradient), drawn on top during the transition.
     */
    private void drawLightSky(Canvas c) {
        long up = SystemClock.uptimeMillis();
        float e = bgFadeAt == 0 ? 1 : fadeEase(bgFadeAt, up);
        boolean fading = bgFadeAt != 0;
        // Drawer open: the background lightens (by day) or darkens (at night), as a filter on the drawing itself.
        android.graphics.ColorFilter v = veil(tone(0.32f, 0.42f) * Ui.clamp(drawer.value), blend(0xFFFFFFFF, 0xFF000000, night));
        if (bgTo == null || (fading && bgFrom == null)) {
            if (lightGradient == null) lightGradient = Ui.gradient(h, 0xFFF5F5F7, 0xFFE2E2E7);
            if (nightGradient == null) nightGradient = Ui.gradient(h, 0xFF1C1C1E, 0xFF0B0B0D);
            fill.setColorFilter(v);
            fill.setColor(0xFF000000);
            if (continueMode()) {
                drawTint(c);
            } else if (night < 0.999f) {
                fill.setShader(lightGradient);
                c.drawRect(screen, fill);
            }
            if (night > 0.001f && !continueMode()) {
                fill.setShader(nightGradient);
                fill.setAlpha(Math.round(255 * night));
                c.drawRect(screen, fill);
                fill.setAlpha(255);
            }
            fill.setShader(null);
            fill.setColorFilter(null);
        }
        imagePaint.setColorFilter(v);
        if (fading && bgFrom != null) drawLightImage(c, bgFrom, bgTo == null ? 1 - e : 1);
        if (bgTo != null) drawLightImage(c, bgTo, fading ? e : 1);
        imagePaint.setColorFilter(null);
    }

    /** The card's colour as a pale tint by day, a deep one at night, with a fixed shade toward the bottom. */
    private void drawTint(Canvas c) {
        fill.setShader(null);
        fill.setColor(tintColor(blend(tintFrom, tintTo, Ui.clamp(tintMix.value))));
        c.drawRect(screen, fill);
        if (tintShade == null) tintShade = new LinearGradient(0, 0, 0, h, 0x00000000, 0x33000000, Shader.TileMode.CLAMP);
        fill.setShader(tintShade);
        c.drawRect(screen, fill);
        fill.setShader(null);
    }

    /** The colour to ease toward: the focused card's (or the last one focused), once its picture is in. */
    private void updateTint() {
        if (!continueMode() || watching.isEmpty()) {
            if (tinted) {
                tinted = false;
                tintFrom = tintTo = TINT_WAIT;
                tintMix.snap(1);
                sky.invalidate();
                platter.invalidate();
                if (bgTo == null && bgFadeAt == 0) neutralGlass();
            }
            return;
        }
        WatchNext.Item it = watching.get(Math.min(watchIndex, watching.size() - 1));
        Integer color = watchArt.color(it.pictureKey, it.bannerKey);
        if (color == null || tinted && color == tintTo) return;
        // The first colour eases in from TINT_WAIT like any other change: no jump when the pictures arrive.
        tinted = true;
        tintFrom = blend(tintFrom, tintTo, Ui.clamp(tintMix.value));
        tintTo = color;
        if (accentPoster) followPoster(Accent.of(new int[] {color}));   // [custom] a Continue Watching card's picture
        tintMix.snap(0);
        tintMix.target = 1;
        easeGlass();
        sky.invalidate();
        platter.invalidate();
        drawerDirty = heroDirty = true;
        wake();
    }

    /**
     * The glass eases from the old tint to the new one with the background: both as images, blended by the doFrame
     * (Android 13+, where the glass reads them). Before that, the glass is a flat fill of glassLight(), which already
     * follows the tint: no images to fill on every move.
     */
    private void easeGlass() {
        if (bgTo != null || bgFadeAt != 0 || Build.VERSION.SDK_INT < 33) return;
        if (tintGlassPx == null) tintGlassPx = new int[Backdrop.GW * Backdrop.GH];
        plainImage(neutralGlassPx, Backdrop.GW, Backdrop.GH, tintFrom);
        plainImage(tintGlassPx, Backdrop.GW, Backdrop.GH, tintTo);
        scene.setGlassImages(neutralGlassPx, tintGlassPx);
        scene.setGlassMix(0);
        plainImage(neutralFrostPx, Backdrop.FW, Backdrop.FH, tintTo);   // the drawer's glass: closed while the row moves
        scene.setFrost(neutralFrostPx);
        nightPair = false;
        glassEasing = true;
    }

    private final Paint sharpVeil = new Paint(Paint.DITHER_FLAG);
    private Shader ownDay, ownNight;   // your photo's veils: less toward the right (built with the size)

    /**
     * Background blur off: the photo itself, then white (by day) or near-black (at night) over it, as much as the soft
     * background has mixed in, so the text over it keeps its contrast. The drawer's filter applies to both alike.
     */
    private void drawSharp(Canvas c, Bitmap sharp, boolean own, float alpha) {
        drawImage(c, sharp, alpha);
        sharpVeil.setColorFilter(imagePaint.getColorFilter());
        if (own && ownDay == null) {
            ownDay = ownVeil(0xFFFFFF, Backdrop.DAY, Backdrop.OWN_DAY);
            ownNight = ownVeil(0x0B0B0D, Backdrop.NIGHT, Backdrop.OWN_NIGHT);
        }
        if (night < 0.999f) drawVeil(c, own ? ownDay : null, 0xFFFFFF, own ? 1 : Backdrop.DAY, alpha * (1 - night));
        if (night > 0.001f) drawVeil(c, own ? ownNight : null, 0x0B0B0D, own ? 1 : Backdrop.NIGHT, alpha * night);
        sharpVeil.setColorFilter(null);
        sharpVeil.setShader(null);
    }

    private void drawVeil(Canvas c, Shader shader, int rgb, float amount, float alpha) {
        sharpVeil.setShader(shader);
        sharpVeil.setColor(rgb | Math.round(255 * Ui.clamp(amount * alpha)) << 24);
        c.drawRect(screen, sharpVeil);
    }

    private Shader ownVeil(int rgb, float left, float right) {
        int n = 9;
        int[] colors = new int[n];
        float[] at = new float[n];
        for (int i = 0; i < n; i++) {
            at[i] = Backdrop.EASE_FROM + (Backdrop.EASE_TO - Backdrop.EASE_FROM) * i / (n - 1);
            colors[i] = rgb | Math.round(255 * Backdrop.ease(at[i], left, right)) << 24;
        }
        return new LinearGradient(0, 0, w, 0, colors, at, Shader.TileMode.CLAMP);
    }

    private void drawLightImage(Canvas c, Backdrop b, float alpha) {
        Bitmap sharp = b.sharp;
        if (sharp != null) {
            drawSharp(c, sharp, b.own, alpha);
            return;
        }
        if (night < 0.999f || b.nightImage == null) drawImage(c, b.lightImage, alpha);
        if (night > 0.001f) drawImage(c, b.nightImage, alpha * night);
    }

    private void drawLightTop(Canvas c) {
        applyTone();
        if (clockMode()) {
            titleRight = 0;
            drawClock(c);
            if (HomeData.coinCount() > 0 || playingTab != null) drawQuotes(c);
            return;
        }
        String hello = topTitle();   // [custom] the time, with Time and weather on (else "For You" / "Continue Watching")
        c.drawText(hello, MARGIN * k - Ui.leftBearing(lTitle, hello), L_TITLE_BASE * k, lTitle);
        titleRight = MARGIN * k + lTitle.measureText(hello);
        if (!picksMode()) {
            if (continueMode()) drawWatchRow(c);
            if (HomeData.coinCount() > 0 || playingTab != null) drawQuotes(c);
            return;
        }
        // [custom] The tabs and Search are icons; the chosen tab keeps its name on a little glass, and the focused one opens
        // to its name under the pill that travels between them.
        float focus = sum(topFocus, 0, TABS), r = L_TABBAR_H / 2 * k;
        float rest = 1 - focus * tabPill.covers(topRects[tab]);
        if (rest > 0.01f) {
            fill.setShader(null);
            fill.setColor(Ui.alpha(tone(WHITE, 0x7AFFFFFF), 0.42f * rest));
            c.drawRoundRect(topRects[tab], r, r, fill);
        }
        if (focus > 0.01f) {
            cell.set(tabPill.at);
            tmp.set(cell);
            tmp.offset(0, 8 * k * focus);
            shadow.setColor(Ui.alpha(0xFF000000, tone(0.22f, 0.4f) * focus));
            shadows.pill(c, tmp, SHADOW_BLUR * k, shadow);
            accent.pill(c, cell, r, fill, 0xFFFFFFFF, focus);
            glow(c, cell, r, 300 + topIndex, zone == Z_TOP && topIndex < TABS && !sheetOpen);
        }
        for (int i = 0; i < TABS; i++) {
            int color = blend(i == tab ? tone(L_INK, WHITE) : tone(L_DIM, 0xB3FFFFFF), L_INK, focus * tabPill.covers(topRects[i]));   // always dark on the pill
            drawOpening(c, i, topRects[i], TAB_SYMBOLS[i], TAB_SIZE * k, color);
        }
        layoutCards();
        int top = -1;
        int slots = cardSlots;   // the others aren't drawn: at 3, no card peeks in at the right edge
        for (int i = 0; i < slots; i++) if (cardFocus[i].value > 0.02f && (top < 0 || cardFocus[i].value > cardFocus[top].value)) top = i;
        for (int i = 0; i < slots; i++) if (i != top) drawLightCard(c, i);
        if (top >= 0) drawLightCard(c, top);
        if (HomeData.coinCount() > 0 || playingTab != null) drawQuotes(c);
    }

    private boolean picksOn() {
        return Recs.hasKey(getContext());
    }

    /** [custom] The top title: the time with Time and weather on, else upstream's "For You" / "Continue Watching". */
    private String topTitle() {
        if (titleClock) return clockText;
        return picksMode() ? Ui.tr("For You") : Ui.tr("Continue Watching");
    }

    /**
     * [custom] The weather now (icon, degrees, condition) on the title's line, after the time and the status icons, in
     * the status icons' layer: redrawn with them once a minute, never while the focus moves on the cards or shelf.
     */
    private void drawTitleWeather(Canvas c, float x) {
        HomeData.Weather wx = data.weather;
        if (!Prefs.weather() || Double.isNaN(wx.temp)) return;
        if (data.weatherAt != titleWeatherAt || Prefs.version != titleWeatherPrefs) {
            titleWeatherAt = data.weatherAt;
            titleWeatherPrefs = Prefs.version;
            titleTemp = HomeData.degrees(wx.temp);
            titleCondition = HomeData.condition(wx.code, wx.isDay);
        }
        // [custom] The time's height is the ruler: the icon and the degrees on its middle line (the Wi-Fi icon's), the
        // condition starting at the top of the digits, the day's high and low on their bottom edge (the baseline).
        float size = 34 * k, cy = L_BUTTON_CY * k;
        float timeBase = L_TITLE_BASE * k, timeTop = timeBase - Ui.cap(lTitle);
        String symbol = Symbols.weather(wx.code, wx.isDay);
        float sw = Symbols.width(getContext(), symbol, size);
        Symbols.draw(getContext(), c, symbol, x + sw / 2, cy, size, Symbols.weatherColor(wx.code, wx.isDay));
        int was = lWeather.getColor();
        lWeather.setColor(tone(L_INK, WHITE));   // [custom] the text in the time's color
        float tx = x + sw + 12 * k;
        lWeatherTemp.setColor(lWeather.getColor());
        c.drawText(titleTemp, tx, cy + Ui.halfCap(lWeatherTemp), lWeatherTemp);   // on the middle line, like the icon
        float cx = tx + lWeatherTemp.measureText(titleTemp) + 20 * k;
        c.drawText(titleCondition, cx, timeTop + Ui.cap(lWeather), lWeather);
        lWeather.setColor(was);
        // The day's high and low, quieter: the unselected tabs' color (the same words as the drawer's card).
        if (!Double.isNaN(wx.max) && !Double.isNaN(wx.min)) {
            if (titleRangeAt != data.weatherAt || !Ui.language.equals(titleRangeLanguage)) {
                titleRangeAt = data.weatherAt;
                titleRangeLanguage = Ui.language;
                titleRange = HomeData.highLow(wx, "  ");
            }
            lWeatherSub.setColor(lTab.getColor());
            c.drawText(titleRange, cx, timeBase, lWeatherSub);
        }
    }

    private String titleTemp = "", titleCondition = "";

    private String titleRange = "", titleRangeLanguage = "";
    private long titleRangeAt = -1;
    private Paint lWeatherSub, lWeatherTemp;   // [custom] the high and low, and the degrees, on the title's line

    /**
     * [custom] Under a highlighted card's title: its meta line (Trakt's reason first, then genre, length, year, service),
     * fading in with the focus. Wider than the card (the cards beside it only show a title above this line); near the
     * right edge it ends at the card's right instead, so it's never cut.
     */
    private void drawHighlightMeta(Canvas c, Recs.Pick p, RectF base, float f) {
        // [custom] The genre and the streaming app are on the card now (drawServiceAndGenre), so this line keeps only the
        // reason: a thumb and the loved title ("Because you loved …" in the details), inside the card's own width. A title
        // that doesn't fit scrolls: after 1.5 s, to its end, rests 2 s, and again from the start while the card has focus.
        if (f < 0.02f && marqueePick == p) marqueePick = null;   // left the card: the next focus starts over
        if (f < 0.02f || p.tag == null || p.tag.isEmpty()) return;
        boolean thumb = p.loved != null && !p.loved.isEmpty();
        String full = thumb ? p.loved : p.tag;
        float icon = thumb ? 26 * k : 0, gap = thumb ? 10 * k : 0;
        float left = base.left + icon + gap, room = base.width() - icon - gap;
        float width = lCardMeta.measureText(full);
        int a = lCardMeta.getAlpha();
        lCardMeta.setAlpha(Math.round(a * f));
        float y = base.bottom + 80 * k;
        if (thumb) drawThumb(c, base.left, y - Ui.halfCap(lCardMeta), icon, lCardMeta.getColor());
        long now = SystemClock.uptimeMillis();
        if (f > 0.5f && marqueePick != p) { marqueePick = p; marqueeT0 = now; }
        float travel = width - room;
        if (travel > 0 && f > 0.9f && marqueePick == p) {
            long dur = Math.max(1800, (long) (travel / (60 * k) * 1000)), period = 1500 + dur + 2000;   // 60 px/s, but never under 1.8 s: a short overflow would twitch
            long t = (now - marqueeT0) % period - 1500;
            c.save();
            c.clipRect(left, y - 60 * k, base.right, y + 20 * k);
            if (t >= 0 && t < dur) {
                float u = (float) t / dur;
                c.drawText(full, left - travel * u * u * (3 - 2 * u), y, lCardMeta);   // eased: no jolt at either end
                marqueeOn = true;   // moving: a frame per refresh
            } else {
                if (t >= dur) {
                    c.drawText(full, left - travel, y, lCardMeta);
                } else {
                    fitPaint.set(lCardMeta);
                    c.drawText(TextUtils.ellipsize(full, fitPaint, room, TextUtils.TruncateAt.END).toString(), left, y, lCardMeta);
                }
                long next = t < 0 ? -t : period - 1500 - t;   // ms to the next move, or to the cycle's wrap during the end rest
                removeCallbacks(marqueeWake);
                postDelayed(marqueeWake, Math.max(16, next));   // nothing moves until then: no frames, one wake
            }
            c.restore();
        } else {
            fitPaint.set(lCardMeta);
            String text = TextUtils.ellipsize(full, fitPaint, room, TextUtils.TruncateAt.END).toString();
            float tw = lCardMeta.measureText(text);
            float x = left + tw <= CONTENT_R * k ? left : Math.max(MARGIN * k + icon + gap, base.right - tw);
            c.drawText(text, x, y, lCardMeta);
        }
        lCardMeta.setAlpha(a);
    }

    private Recs.Pick marqueePick;   // [custom] the pick whose reason line scrolls
    private long marqueeT0;
    private boolean marqueeOn;       // set while drawing: the frame loop keeps running while the line moves
    private final Runnable marqueeWake = () -> { heroDirty = true; wake(); };

    // [custom] A thumbs-up in the text's own colour (dark on the light look, white at night), drawn as a path: no image.
    private static final float[][] THUMB = {{1, 9}, {5, 9}, {5, 21}, {1, 21}};
    private static final float[][] HAND = {{7, 9}, {14.2f, 1.2f}, {15.2f, 4.4f}, {14, 8}, {21, 8}, {23, 10}, {23, 12},
            {20, 19.5f}, {18, 21}, {9, 21}, {7, 19}};
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path thumbPath = new Path();

    private void drawThumb(Canvas c, float left, float cy, float size, int color) {
        if (thumbPath.isEmpty()) {
            for (float[][] poly : new float[][][] {THUMB, HAND}) {
                thumbPath.moveTo(poly[0][0], poly[0][1]);
                for (int i = 1; i < poly.length; i++) thumbPath.lineTo(poly[i][0], poly[i][1]);
                thumbPath.close();
            }
            thumbPaint.setPathEffect(new android.graphics.CornerPathEffect(1.3f));
        }
        thumbPaint.setColor(color);
        c.save();
        c.translate(left, cy - size / 2);
        c.scale(size / 24f, size / 24f);
        c.drawPath(thumbPath, thumbPaint);
        c.restore();
    }

    /**
     * [custom] The card's badges, small dark glass pills: its length at the top left ("1h 46m", "3 seasons", "Series"),
     * TMDB's rating at the top right ("★ 7.6"), the year at the bottom left. On the picks and the genre rows. A rounded
     * rectangle and a line of text each: no layer, no blur.
     */
    private void drawBadges(Canvas c, RectF card, Recs.Pick p) {
        drawBadge(c, card, p.length, false, false);
        drawBadge(c, card, p.rating, true, false);
        drawBadge(c, card, p.year, false, true);
    }

    /** One pill in a corner of the card: top or bottom, left or right. */
    private void drawBadge(Canvas c, RectF card, String text, boolean right, boolean bottom) {
        drawBadge(c, card, text, right, bottom, 0);
    }

    /** `raise`: a bottom pill sits this much higher (above the Continue Watching progress bar). */
    private void drawBadge(Canvas c, RectF card, String text, boolean right, boolean bottom, float raise) {
        if (text == null || lBadge == null) return;
        float pad = 11 * k, bh = 34 * k, inset = 12 * k, tw = lBadge.measureText(text);
        float left = right ? card.right - inset - tw - 2 * pad : card.left + inset;
        float top = bottom ? card.bottom - inset - bh - raise : card.top + inset;
        badge.set(left, top, left + tw + 2 * pad, top + bh);
        fill.setShader(null);
        fill.setColor(0x99101012);
        c.drawRoundRect(badge, bh / 2, bh / 2, fill);
        int was = border.getColor();
        border.setColor(0x33FFFFFF);
        c.drawRoundRect(badge, bh / 2, bh / 2, border);
        border.setColor(was);
        c.drawText(text, badge.left + pad, badge.centerY() + Ui.halfCap(lBadge), lBadge);
    }

    private final RectF badge = new RectF();
    private String[] watchIcon;   // [custom] each Continue Watching card's icon app

    // [custom] A pick's streaming app and genre on the card: the app's own icon under the length badge (top left), the genre
    // as a badge at the bottom right (the year's other corner).
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF iconRect = new RectF();
    private final Map<String, String> genreShort = new HashMap<>();
    private final Runnable iconsLoaded = this::onIconsLoaded;

    private void onIconsLoaded() {   // an icon came in, on the loader's thread
        post(() -> {
            heroDirty = true;
            heroLayer.invalidate();
            wake();
        });
    }

    private void drawServiceAndGenre(Canvas c, RectF card, Recs.Pick p, boolean genreBadge) {
        // TMDB's logo of the service that carries the title; else the TV's app it streams on; else the app that opens it (Nuvio)
        drawServiceIcon(c, card, p.logo != null ? p.logo : p.servicePkg != null ? p.servicePkg : p.app != null ? p.pkg : null);
        if (!genreBadge) return;   // a genre row is that genre already
        if (p.genre == null || p.genre.isEmpty()) return;
        String g = genreShort.get(p.genre);
        if (g == null) {   // "Action & Adventure" → "Action": a corner badge is short, and the year is at its other side
            int cut = p.genre.indexOf(" & ");
            if (cut < 0) cut = p.genre.indexOf('/');
            g = (cut > 0 ? p.genre.substring(0, cut) : p.genre).trim();
            if (g.length() > 14) g = g.substring(0, 13).trim() + "…";
            genreShort.put(p.genre, g);
        }
        // [custom] The year sits at the same corner's other side: a long span ("1997–2002") on a narrow card pushed the
        // genre over it. The genre gets what's left (shortened with …), or goes when almost nothing is.
        int width = Math.round(card.width() / 4);   // made once per card width (the pop changes it by a few pixels: not each frame)
        if (p.genreFit == null || p.genreFitW != width) {
            float pad = 11 * k, room = card.width() - 24 * k - 8 * k - (p.year == null ? 0 : lBadge.measureText(p.year) + 2 * pad) - 2 * pad;
            fitPaint.set(lBadge);
            p.genreFit = lBadge.measureText(g) <= room ? g
                    : room < 40 * k ? "" : TextUtils.ellipsize(g, fitPaint, room, TextUtils.TruncateAt.END).toString();
            p.genreFitW = width;
        }
        if (p.genreFit.isEmpty()) return;
        drawBadge(c, card, p.genreFit, true, true, 0);
    }

    /** The app's own icon under the length badge (top left); nothing while it loads or when the app has none. */
    private void drawServiceIcon(Canvas c, RectF card, String pkg) {
        if (pkg == null) return;
        Bitmap icon = ServiceIcons.get(getContext(), pkg, Math.round(44 * k), iconsLoaded);
        if (icon == null) return;
        float left = card.left + 12 * k, top = card.top + 12 * k + 34 * k + 8 * k;
        iconRect.set(left, top, left + icon.getWidth(), top + icon.getHeight());
        c.drawBitmap(icon, null, iconRect, iconPaint);
    }

    private void drawClock(Canvas c) {
        float x = MARGIN * k;
        c.drawText(dateText, x - Ui.leftBearing(lDate, dateText), L_DATE_BASE * k, lDate);
        c.drawText(clockText, x - Ui.leftBearing(lClock, clockText), L_CLOCK_BASE * k, lClock);
        HomeData.Weather wx = data.weather;
        if (!Prefs.weather() || Double.isNaN(wx.temp)) return;
        if (data.weatherAt != weatherLineAt || Prefs.version != weatherLinePrefs || !Ui.language.equals(weatherLineLanguage)) {
            weatherLineAt = data.weatherAt;
            weatherLinePrefs = Prefs.version;
            weatherLineLanguage = Ui.language;
            weatherLine = HomeData.degrees(wx.temp) + "  " + HomeData.condition(wx.code, wx.isDay) + "   "
                    + HomeData.highLow(wx, "  ");
        }
        float size = 40 * k, base = L_WEATHER_BASE * k;
        String symbol = Symbols.weather(wx.code, wx.isDay);
        float sw = Symbols.width(getContext(), symbol, size);
        Symbols.draw(getContext(), c, symbol, x + sw / 2, base - Ui.halfCap(lWeather), size, Symbols.weatherColor(wx.code, wx.isDay));   // [custom]
        c.drawText(weatherLine, x + sw + 16 * k, base, lWeather);
    }

    /**
     * Recommendation card: the title's photo (already at the focused card size, so it stays sharp), rounded corners and
     * a soft shadow; when focused, it grows 5%, rises and lights up its border. Below it, the title (and on the large
     * card, genre · runtime · service).
     */
    private void drawLightCard(Canvas c, int i) {
        drawLightCard(c, null, i < cards.size() ? cards.get(i) : null, i);
    }

    /** `row`: a genre row's, or null for the picks at the top. */
    private void drawLightCard(Canvas c, CardRow row, Recs.Pick p, int i) {   // [custom]
        if (!cardHighlight) {
            drawUnit(c, row, p, i);
            return;
        }
        RectF base = row == null ? cardRects[i] : row.rects[i];
        if (base.right < -bleed || base.left > getWidth() + bleed) return;   // slid off screen
        float v = (row == null ? cardFocus : row.focus)[i].value, f = Ui.clamp(v), s = 1 + 0.07f * v;   // [custom] pops up like a shelf tile
        float bw = base.width(), bh = base.height(), r0 = 18 * k;
        float cx = base.centerX(), cy = base.centerY() - 10 * k * v;
        cell.set(cx - bw * s / 2, cy - bh * s / 2, cx + bw * s / 2, cy + bh * s / 2);
        float r = r0 * s;
        c.save();
        c.translate(cx, cy);
        c.scale(s, s);
        tmp.set(-bw / 2, -bh / 2, bw / 2, bh / 2);
        tmp.offset(0, (10 + 14 * f) * k);
        shadowDeep.setColor(Ui.alpha(0xFF000000, tone(0.14f, 0.32f) + tone(0.2f, 0.28f) * f));
        shadows.draw(c, tmp, r0, DEEP_BLUR * k, shadowDeep);
        c.restore();
        Backdrop b = p == null || row != null ? null : recs.backdrop(p);
        Bitmap img = b == null ? null : b.wide;
        Recs.Poster poster = row == null ? recs.poster(p) : genreRows.poster(p);
        if (poster != null) {
            coverImage(c, poster.bitmap, poster.shader, cell, r, 1);
        } else if (img != null) {
            coverImage(c, img, b.wideShader, cell, r, 1);
        } else {
            fill.setShader(null);
            fill.setColor(tone(0xFFDADADF, 0xFF2C2C2E));
            c.drawRoundRect(cell, r, r, fill);
        }
        if (f > 0.01f) {
            if (lightSheens.length != cardRects.length) {
                lightSheens = new LinearGradient[cardRects.length];
                lightRims = new LinearGradient[cardRects.length];
            }
            if (lightSheens[i] == null) {   // in a unit box: the matrix below stretches them to the card as it widens
                lightSheens[i] = new LinearGradient(-0.5f, -0.5f, 0, 0.5f, 0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
                lightRims[i] = new LinearGradient(0, -0.5f, 0, 0.5f, 0xE6FFFFFF, 0x59FFFFFF, Shader.TileMode.CLAMP);
            }
            imageMatrix.setScale(bw, bh);
            lightSheens[i].setLocalMatrix(imageMatrix);
            lightRims[i].setLocalMatrix(imageMatrix);
            int alpha = Math.round(255 * f);
            c.save();
            c.translate(cx, cy);
            c.scale(s, s);
            tmp.set(-bw / 2, -bh / 2, bw / 2, bh / 2);
            sheen.setShader(lightSheens[i]);
            sheen.setAlpha(alpha);
            c.drawRoundRect(tmp, r0, r0, sheen);
            sheen.setAlpha(255);
            glow(c, tmp, r0, cardKey(row, i), (row == null ? cardFocus : row.focus)[i].target > 0.5f);   // [custom]
            rim.setShader(lightRims[i]);
            rim.setAlpha(alpha);
            rim.setStrokeWidth(2.5f * k / s);
            focusRing(c, tmp, r0, Ui.clamp(f), tone(L_INK, WHITE), s);   // [custom] the ring in both focus modes, with a gap
            rim.setStrokeWidth(2.5f * k);
            rim.setAlpha(255);
            c.restore();
        }
        if (p != null) {   // [custom]
            drawBadges(c, cell, p);
            drawServiceAndGenre(c, cell, p, row == null);
        }
        // The cards peeking in at the sides show only their image: their text would start off screen.
        if (p == null || base.left < 0 || base.left > (CONTENT_R - 100) * k) return;
        fitPaint.set(lCardTitle);
        c.drawText(TextUtils.ellipsize(p.title, fitPaint, bw, TextUtils.TruncateAt.END).toString(), base.left, base.bottom + 46 * k, lCardTitle);
        drawHighlightMeta(c, p, base, f);   // [custom]
    }

    // MARK: - [custom] Card focus: Grow. The focused poster opens into a wide card where it stands (after Stremio Origin's
    // Unfold): its photo on the left, the title, rating, year, length and story on the right.

    private static final long ART_MS = 240;
    private Paint unitMeta, unitStar;
    private TextPaint unitTitle, unitBody;
    private float unitK;
    private final Matrix unitMatrix = new Matrix();
    private final android.util.LruCache<Recs.Pick, UnitText> unitTexts = new android.util.LruCache<>(8);

    /** An opened card's texts, laid out once per title. */
    private static final class UnitText {
        Recs.Pick pick;
        String overview, meta, titleLogo;
        int generation;
        StaticLayout title, body;
        Bitmap words, logo;   // the text as drawn, and the logo it was asked with
        boolean asked;
        long waitingAt, artAt;   // its photo wasn't in when it opened: when it came, it fades in
    }

    private UnitText unitText(Recs.Pick p) {
        if (unitTitle == null || unitK != k) {
            unitK = k;
            unitTitle = new TextPaint(Ui.text(Ui.displaySemibold, 46 * k, WHITE));
            unitBody = new TextPaint(Ui.text(Ui.regular, 25 * k, 0xE6FFFFFF));
            unitMeta = Ui.text(Ui.semibold, 25 * k, 0xE6FFFFFF);
            unitStar = Ui.text(Ui.semibold, 25 * k, 0xFFFFC94D);
            unitTexts.evictAll();
        }
        UnitText t = unitTexts.get(p);
        if (t != null && t.generation == Ui.generation && p.overview == t.overview && p.titleLogo == t.titleLogo) {
            askWords(t);   // again once its logo is in
            return t;
        }
        t = new UnitText();
        t.pick = p;
        t.generation = Ui.generation;
        t.overview = p.overview;
        t.titleLogo = p.titleLogo;
        int width = Math.round(L_WORDS_W * k);
        t.title = lines(p.title == null ? "" : p.title, unitTitle, width, 2, 1.05f);
        t.body = lines(p.overview == null ? "" : p.overview, unitBody, width, 6, 1.2f);
        StringBuilder meta = new StringBuilder();
        for (String s : new String[] {p.year, p.length, p.genre}) {
            if (s != null && !s.isEmpty()) meta.append(meta.length() > 0 || p.rating != null ? "  ·  " : "").append(s);
        }
        float room = width - (p.rating == null ? 0 : unitStar.measureText(p.rating));
        t.meta = TextUtils.ellipsize(meta, new TextPaint(unitMeta), room, TextUtils.TruncateAt.END).toString();
        askWords(t);
        unitTexts.put(p, t);
        return t;
    }

    private void askWords(final UnitText t) {
        final Bitmap logo = unitLogo(t.pick);
        if (t.asked && logo == t.logo) return;
        t.asked = true;
        t.logo = logo;
        LOADER.execute(() -> {
            final Bitmap b = unitWords(t, logo);
            handler.post(() -> {
                if (t.logo != logo) return;   // a newer one is on its way
                t.words = b;
                heroDirty = true;
                wake();
            });
        });
    }

    private static StaticLayout lines(String text, TextPaint paint, int width, int max, float spacing) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width).setMaxLines(max).setLineSpacing(0, spacing)
                .setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build();
    }

    private Bitmap unitLogo(Recs.Pick p) {
        return p.titleLogo == null ? null : ServiceIcons.title(getContext(), p.titleLogo, Math.round(420 * k), Math.round(116 * k), iconsLoaded);
    }

    /** The cards a key away: their texts and logos are ready before they open. */
    private void warmUnits() {
        if (cardHighlight || !picksMode()) return;
        for (int i = Math.max(0, cardIndex - 1); i <= cardIndex + 1 && i < Math.min(cardSlots, cards.size()); i++) {
            unitText(cards.get(i));
        }
    }

    /** Which card it is, for its streak: the genre rows share a layer. */
    private int cardKey(CardRow row, int i) {
        return row == null ? 500 + i : 1000 * (1 + genreSection) + i;
    }

    private void drawUnit(Canvas c, CardRow row, Recs.Pick p, int i) {
        RectF base = row == null ? cardRects[i] : row.rects[i];
        if (base.right < -bleed || base.left > getWidth() + bleed) return;   // slid off screen
        float open = row == null ? open(i, unitAt.value, unitOpen.value) : open(i, row.at.value, row.open.value);
        float f = Ui.clamp((row == null ? cardFocus : row.focus)[i].value), r = 18 * k;
        tmp.set(base);
        tmp.offset(0, (10 + 8 * f) * k);
        shadowDeep.setColor(Ui.alpha(0xFF000000, tone(0.14f, 0.32f) + tone(0.12f, 0.16f) * f));
        shadows.draw(c, tmp, r, DEEP_BLUR * k, shadowDeep, true);
        float narrow = 1 - Ui.clamp((open - 0.04f) / 0.4f);   // the poster, leaving as the card opens
        Bitmap art = null;
        BitmapShader artShader = null;
        if (row == null) {
            Backdrop b = p == null ? null : recs.backdrop(p);
            if (b != null) {
                art = b.wide;
                artShader = b.wideShader;
            }
        } else if (narrow < 0.999f) {
            GenreRows.Art a = genreRows.art(p);
            if (a != null) {
                art = a.bitmap;
                artShader = a.shader;
            }
        }
        Recs.Poster poster = row == null ? recs.poster(p) : genreRows.poster(p);
        if (poster == null || narrow < 0.999f) {
            UnitText t = p == null ? null : unitText(p);
            long now = SystemClock.uptimeMillis();
            float in = 1;   // the photo: there from the first frame, or fading in over the poster's blur when it came late
            if (art == null) {
                if (t != null) t.waitingAt = now;
            } else if (t != null && t.waitingAt != 0) {
                if (t.artAt == 0) t.artAt = now;
                in = Ui.clamp((now - t.artAt) / (float) ART_MS);
                if (in < 1) marqueeOn = true;   // the frame loop goes on
                else t.waitingAt = t.artAt = 0;
            }
            if (art == null || in < 1) {
                if (poster != null) {
                    unitMatrix.setScale(base.width() / poster.soft.getWidth(), base.height() / poster.soft.getHeight());
                    unitMatrix.postTranslate(base.left, base.top);
                    drawThrough(c, poster.softShader, base, r, 1);
                } else {
                    fill.setShader(null);
                    fill.setColor(tone(0xFFDADADF, 0xFF2C2C2E));
                    c.drawRoundRect(base, r, r, fill);
                }
            }
            if (art != null) {   // never stretched: the card uncovers it from its left edge
                float s = base.height() / art.getHeight();
                unitMatrix.setScale(s, s);
                unitMatrix.postTranslate(base.left, base.top);
                drawThrough(c, artShader, base, r, in);
            }
        }
        if (poster != null && narrow > 0.001f) {
            cell.set(base.left, base.top, base.left + L_TALL_W * k, base.bottom);
            coverImage(c, poster.bitmap, poster.shader, cell, r, narrow);
        }
        glow(c, base, r, cardKey(row, i), (row == null ? cardFocus : row.focus)[i].target > 0.5f);   // [custom]
        if (f > 0.01f) {   // the GPU works over the whole of what a ring encloses: only its four sides are let through
            float in = 14 * k, out = (10 + ringW) * k;
            for (int side = 0; side < 4; side++) {
                c.save();
                if (side == 0) c.clipRect(base.left - out, base.top - out, base.right + out, base.top + in);
                else if (side == 1) c.clipRect(base.left - out, base.bottom - in, base.right + out, base.bottom + out);
                else if (side == 2) c.clipRect(base.left - out, base.top + in, base.left + in, base.bottom - in);
                else c.clipRect(base.right - in, base.top + in, base.right + out, base.bottom - in);
                focusRing(c, base, r, f, tone(L_INK, WHITE), 1);
                c.restore();
            }
        }
        if (p == null) return;
        if (open < 0.12f) {   // the badges say on the poster what the open card has as text
            drawBadges(c, base, p);
            drawServiceAndGenre(c, base, p, row == null);
        }
        float words = Ui.clamp((open - 0.7f) / 0.3f);   // last to come, first to go
        if (words > 0.01f) drawUnitText(c, unitText(p), base, words);
        // Under a poster its title; under the open card only why it's there (Trakt's or Your taste's reason).
        if (base.left < 0 || base.left > (CONTENT_R - 100) * k) return;
        if (open < 0.98f) {
            fitPaint.set(lCardTitle);
            int a = lCardTitle.getAlpha();
            lCardTitle.setAlpha(Math.round(a * (1 - open)));
            c.drawText(TextUtils.ellipsize(p.title, fitPaint, L_TALL_W * k, TextUtils.TruncateAt.END).toString(), base.left, base.bottom + 46 * k, lCardTitle);
            lCardTitle.setAlpha(a);
        }
        if (p.tag != null && !p.tag.isEmpty()) {
            fitPaint.set(lCardMeta);
            c.drawText(TextUtils.ellipsize(p.tag, fitPaint, base.width(), TextUtils.TruncateAt.END).toString(), base.left, base.bottom + (80 - 34 * open) * k, lCardMeta);
        }
    }

    /** `shader`, placed by unitMatrix, inside a rounded rectangle. */
    private void drawThrough(Canvas c, BitmapShader shader, RectF r, float radius, float alpha) {
        shader.setLocalMatrix(unitMatrix);
        imageFill.setShader(shader);
        imageFill.setAlpha(Math.round(255 * alpha));
        c.drawRoundRect(r, radius, radius, imageFill);
        imageFill.setAlpha(255);
        imageFill.setShader(null);
    }

    /** The card's text, made ready off screen: one picture to draw, where the letters took 8 ms of GPU a frame. */
    private void drawUnitText(Canvas c, UnitText t, RectF card, float alpha) {
        if (t.words == null) return;
        float x = card.left + (L_WORDS_X - WORDS_PAD + 16 * (1 - alpha)) * k;
        iconPaint.setAlpha(Math.round(255 * alpha));
        c.save();
        c.clipRect(card);
        c.drawBitmap(t.words, Math.round(x), Math.round(card.top), iconPaint);
        c.restore();
        iconPaint.setAlpha(255);
    }

    private static final int WORDS_PAD = 6;

    /** Background thread. The logo (or the title), then rating, year, length and genre on one line, then the story: one centered block. */
    private Bitmap unitWords(UnitText t, Bitmap logo) {
        Bitmap b = Bitmap.createBitmap(Math.round((L_WORDS_W + 2 * WORDS_PAD) * k), Math.round(L_CARD_H * k), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float head = logo != null ? logo.getHeight() : t.title.getHeight(), x = WORDS_PAD * k;
        float line = 25 * k, body = t.overview == null || t.overview.isEmpty() ? 0 : t.body.getHeight() + 22 * k;
        float y = (b.getHeight() - (head + 28 * k + line + body)) / 2;
        c.translate(x, y);
        if (logo != null) c.drawBitmap(logo, 0, 0, null);
        else t.title.draw(c);
        c.translate(0, head + 28 * k + line);
        String rating = t.pick.rating;
        if (rating != null) c.drawText(rating, 0, -3 * k, unitStar);
        c.drawText(t.meta, rating == null ? 0 : unitStar.measureText(rating), -3 * k, unitMeta);
        c.translate(0, 22 * k);
        if (body > 0) t.body.draw(c);
        return Backdrop.gpu(b);
    }

    /**
     * The round buttons (Live TV, HDMI Inputs and Settings by default): icon-only glass circles (light by day, smoked at
     * night); the focused one opens to its name under a white pill (the tvOS focus). [custom] opens; its name was below it.
     */
    private boolean updateNews;   // [custom]
    private long newsRead = -1;
    private final Paint newsDot = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** [custom] The Settings button's orange dot: something newer than what runs. Reads the file only when it changed. */
    private void checkNews() {
        long changed = Updates.changed(getContext());
        if (changed == newsRead) return;
        newsRead = changed;
        boolean news = Updates.news(Updates.state(getContext()), Updates.installedVersion(getContext()));
        if (news == updateNews) return;
        updateNews = news;
        status.invalidate();
    }

    private void drawLightButtons(Canvas c) {
        applyTone();
        drawStatusIcons(c);
        // [custom] First every button's glass, then the pill that travels over them, then their symbols (all at once while
        // a button is being moved).
        float pill = sum(topFocus, TABS, topFocus.length);
        for (int n = 0, count = lightButtons.size(); n < (reorderTop ? count : 2 * count); n++) {
            boolean glass = n < count, marks = reorderTop || n >= count;
            int slot = n % count;
            if (n == count && pill > 0.01f) {
                tmp.set(buttonPill.at);
                tmp.offset(0, 14 * k * pill);
                shadow.setColor(Ui.alpha(0xFF000000, tone(0.24f, 0.5f) * pill));
                shadows.pill(c, tmp, SHADOW_BLUR * k, shadow);
                accent.pill(c, buttonPill.at, buttonPill.at.height() / 2, fill, 0xFFFFFFFF, pill);
                glow(c, buttonPill.at, buttonPill.at.height() / 2, 1 + topIndex, zone == Z_TOP && topIndex >= TABS && !sheetOpen);
            }
            int i = slot;
            // The lifted button passes over its neighbors while they exchange places.
            if (reorderTop && liftIndex >= 0 && liftIndex < lightButtons.size()) {
                if (slot == lightButtons.size() - 1) i = liftIndex;
                else if (slot >= liftIndex) i = slot + 1;
            }
            HomeApps.Item it = lightButtons.get(i);
            RectF r = topRects[TABS + i];
            float lift = reorderTop && i == liftIndex ? Math.max(0, moveLift.value) : 0;
            float dx = topSlide[i].value;
            boolean transform = dx != 0 || lift > 0.001f;
            if (transform) {
                c.save();
                c.translate(dx, -6 * k * lift);
                if (lift > 0.001f) c.rotate(wiggle * lift, r.centerX(), r.centerY());
            }
            float f = reorderTop ? Ui.clamp(topFocus[TABS + i].value) : pill * buttonPill.covers(r), s = 1 + LIFT_GROW * lift, rad = r.height() / 2 * s;
            cell.set(r);
            cell.inset(-r.width() * (s - 1) / 2, -r.height() * (s - 1) / 2);
            if (glass && (reorderTop || f < 0.99f)) {   // [custom] none under the whole pill
            tmp.set(cell);
            tmp.offset(0, 6 * k);
            shadow.setColor(Ui.alpha(0xFF000000, tone(0.1f, 0.3f)));
            shadows.pill(c, tmp, SHADOW_BLUR * k, shadow);
            scene.liquid(c, cell, rad, tone(glassLight(), SMOKE), 0.3f, tone(0.02f, 0.01f),   // [custom] 0.3, as the shelf
                    12 * k, 8 * k,
                    tone(0.6f, 0.45f), reorderTop ? 1 - f : 1);
            }
            if (!marks) {
                if (transform) c.restore();
                continue;
            }
            if (reorderTop && f > 0.01f) {
                accent.pill(c, cell, rad, fill, 0xFFFFFFFF, f);   // [custom] Accent color
            }
            drawOpening(c, TABS + i, cell, it.symbol, 27 * k, blend(tone(L_INK, 0xEBFFFFFF), L_INK, f));   // [custom]
            if (updateNews && it.kind == HomeApps.SETTINGS) {   // [custom]
                newsDot.setColor(0xFFFF9F0A);
                c.drawCircle(cell.left + rad * 1.68f, cell.centerY() - rad * 0.68f, 8 * k * s, newsDot);
            }
            if (transform) c.restore();
        }
        float cy = L_BUTTON_CY * k;
        if (smallClockW > 0) drawSmallClock(c, cy);
        if (sleepText.isEmpty()) return;
        // No buttons: the countdown keeps left of the small clock.
        float right = (lightButtons.isEmpty() ? CONTENT_R * k - smallClockW : topRects[TABS].left) - 28 * k;
        float tw = lQuote.measureText(sleepText), size = lQuote.getTextSize();
        c.drawText(sleepText, right - tw, cy + Ui.halfCap(lQuote), lQuote);
        Symbols.draw(getContext(), c, "bedtime", right - tw - size * 0.9f, cy, size, lQuote.getColor());
    }

    /** Wi-Fi/Ethernet, Bluetooth (when something is connected) and a USB drive, at the top left. */
    private void drawStatusIcons(Canvas c) {
        if (!Prefs.statusIcons() && !(titleClock && !clockMode())) return;   // [custom] or the weather after the time
        float height = L_STATUS * k, gap = L_STATUS_GAP * k;
        int color = Ui.alpha(tone(L_INK, 0xEBFFFFFF), 0.85f);
        float x = MARGIN * k;
        // The top title ("For You", or "Continue Watching") is on this line too: the icons start after it, not on it.
        if (!clockMode()) x += lTitle.measureText(topTitle()) + gap;   // [custom] topTitle(): the time or the title
        if (Prefs.statusIcons()) {   // [custom] the weather below may follow without the icons
            if (network != 0) x = drawStatusIcon(c, network == 2 ? "ethernet" : "wifi", x, height, gap, color);
            if (bluetoothConnected) x = drawStatusIcon(c, "bluetooth", x, height, gap, color);
            if (usbConnected) x = drawStatusIcon(c, "usb", x, height, gap, color);
        }
        if (titleClock && !clockMode()) drawTitleWeather(c, x + 6 * k);   // [custom]
    }

    /** Narrow symbols need a little more height to look as big as wide ones. */
    private static float statusScale(String name) {
        if ("bluetooth".equals(name)) return 1.18f;
        if ("usb".equals(name)) return 1.3f;
        return 1;
    }

    /** Draws a status icon left-aligned at `left`; returns where the next one starts. */
    private float drawStatusIcon(Canvas c, String name, float left, float height, float gap, int color) {
        float size = Symbols.pointSizeForHeight(getContext(), name, height * statusScale(name));
        float width = Symbols.width(getContext(), name, size);
        Symbols.draw(getContext(), c, name, left + width / 2, L_BUTTON_CY * k, size, color);
        return left + width + gap;
    }

    private boolean moveLight(int dx, int dy) {
        if (dy != 0 && tabWaits) followTab();   // [custom] leaving the tabs at once: onto the new cards
        switch (zone) {
            case Z_SHELF:
                // Up from an empty shelf too: move()'s older zones (the hero, the corner capsule) aren't drawn any more.
                if (dy >= 0) return false;
                if (!picksMode()) {
                    // No tabs or picks: up goes to what you were watching, or to the corner buttons.
                    if (continueMode() && !watching.isEmpty()) {
                        zone = Z_WATCH;
                    } else if (!lightButtons.isEmpty()) {
                        zone = Z_TOP;
                        topIndex = TABS;
                    } else {
                        return true;
                    }
                    break;
                }
                if (cards.isEmpty()) {
                    if (!picksOn() && lightButtons.isEmpty()) return true;   // no tabs and no buttons above
                    zone = Z_TOP;
                    topIndex = picksMode() ? tab : TABS;
                } else {
                    zone = Z_CARDS;
                    cardIndex = nearest(cardRects, cards.size(), shelf.isEmpty() ? w / 2f : tileRects[shelfIndex].centerX());
                }
                break;
            case Z_CARDS:
                if (dx != 0) {
                    int next = Math.max(0, Math.min(cards.size() - 1, cardIndex + dx));
                    if (next == cardIndex) return true;
                    cardIndex = next;
                } else if (dy < 0) {
                    zone = Z_TOP;
                    topIndex = tab;     // as on Apple TV: moving up to the tabs focuses the selected tab
                } else {
                    zone = Z_SHELF;
                    if (!shelf.isEmpty()) shelfIndex = nearest(tileRects, tileRects.length, cardRects[cardIndex].centerX());
                }
                break;
            case Z_WATCH:
                if (dx != 0) {
                    int next = Math.max(0, Math.min(watching.size() - 1, watchIndex + dx));
                    if (next == watchIndex) return true;
                    watchIndex = next;
                } else if (dy < 0) {
                    if (lightButtons.isEmpty()) return true;
                    zone = Z_TOP;
                    topIndex = TABS;
                } else {
                    zone = Z_SHELF;
                }
                break;
            case Z_TOP:
                if (dx != 0 && !picksMode() && topIndex + dx < TABS) return true;   // no tabs to the left
                if (dy > 0 && !picksMode()) {
                    zone = continueMode() && !watching.isEmpty() ? Z_WATCH : Z_SHELF;
                    break;
                }
                if (dx != 0) {
                    int next = Math.max(picksMode() ? 0 : TABS, Math.min(TABS - 1 + lightButtons.size(), topIndex + dx));
                    if (next == topIndex) return true;
                    topIndex = next;
                    if (topIndex < SEARCH) focusTab(topIndex);   // like Apple TV tabs: focusing a tab selects it
                } else if (dy > 0) {
                    if (cards.isEmpty()) {
                        zone = Z_SHELF;
                    } else {
                        zone = Z_CARDS;
                        cardIndex = nearest(cardRects, cards.size(), topRects[topIndex].centerX());
                    }
                } else if (topIndex < TABS && !lightButtons.isEmpty()) {
                    topIndex = TABS;   // up from the tabs reaches the corner buttons without walking the row
                } else {
                    return true;
                }
                break;
            default:
                return false;
        }
        retarget(false);
        click.move();
        return true;
    }

    private static int nearest(RectF[] rects, int count, float x) {
        int best = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < Math.min(count, rects.length); i++) {
            float d = Math.abs(rects[i].centerX() - x);
            if (d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }

    // MARK: - Helpers

    /** Rounds a shape's edges to whole pixels (crisp at rest; a scale animation moves them again). */
    private static void snap(RectF r) {
        r.set(Math.round(r.left), Math.round(r.top), Math.round(r.right), Math.round(r.bottom));
    }

    private static float smoothstep(float e0, float e1, float x) {
        float t = Ui.clamp((x - e0) / (e1 - e0));
        return t * t * (3 - 2 * t);
    }

    private static int blend(int a, int b, float f) {
        int aa = a >>> 24, ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int ba = b >>> 24, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return (Math.round(aa + (ba - aa) * f) << 24) | (Math.round(ar + (br - ar) * f) << 16)
                | (Math.round(ag + (bg - ag) * f) << 8) | Math.round(ab + (bb - ab) * f);
    }
}
