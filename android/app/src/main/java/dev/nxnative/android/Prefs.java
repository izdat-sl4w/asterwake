package dev.nxnative.android;

import android.content.Context;
import android.content.SharedPreferences;

/** The launcher's own settings (the on-screen controls keep theirs in TouchControls): the overlay over the game, frame generation. */
final class Prefs {
    private Prefs() {}

    /**
     * A settings file, read again whenever another process has written it. The launcher and the game (GameActivity, in its own process :game) each keep the file in memory:
     * with MODE_PRIVATE a change made in the game's panel stayed unseen by the launcher, whose next write put its old copy back over it, so in-game settings came back
     * as they were. MODE_MULTI_PROCESS reloads the file on each getSharedPreferences when it changed on disk (deprecated, still honoured), so every access goes through
     * here, and writes use commit(): written before the call returns, so Stop (which ends the game's process) cannot drop one still queued by apply().
     */
    @SuppressWarnings("deprecation")
    static SharedPreferences open(Context c, String name) { return c.getSharedPreferences(name, Context.MODE_MULTI_PROCESS); }
    static SharedPreferences of(Context c) { return open(c, "launcher"); }

    /**
     * The update channel (Settings › Updates › Update channel; UpdateCheck.STABLE or HOTFIX): "update_channel", else the older Small fix updates switch
     * ("hotfix_updates", 0.3.42 to 0.3.45: on = Hotfix, off = Stable) when it was ever written, else UpdateCheck.DEFAULT_CHANNEL (UpdateCheck.channel). Read
     * on every check, nothing is migrated at start. A choice writes both keys, so an older app installed later (a rollback) keeps the player's choice too.
     */
    static String updateChannel(Context c) {
        SharedPreferences p = of(c);
        return UpdateCheck.channel(p.getString("update_channel", null), p.contains("hotfix_updates") ? p.getBoolean("hotfix_updates", true) : null);
    }
    static void updateChannel(Context c, String channel) {
        of(c).edit().putString("update_channel", channel).putBoolean("hotfix_updates", !UpdateCheck.skipsHotfix(channel)).commit();
    }

    /** Settings › Updates › Back up saves before updating (UpdateBackupUi): every changed save is backed up before an in-app update installs; on by default, written only when toggled */
    /** The update tag the player last saw in Settings (the update dot on Home's Settings button goes until a newer one comes) */
    static String updateSeen(Context c) { return of(c).getString("update_seen", ""); }
    static void updateSeen(Context c, String tag) { of(c).edit().putString("update_seen", tag).apply(); }
    static boolean backupBeforeUpdate(Context c) { return of(c).getBoolean("backup_before_update", true); }
    static void backupBeforeUpdate(Context c, boolean on) { of(c).edit().putBoolean("backup_before_update", on).commit(); }

    /** The overlay over the game (master switch: the frame rate and the other items top right, Overlay; the build tag top left is always shown); on by default. DM_OVERLAY=0 / 1 in env.txt overrides it for a run. */
    static boolean overlay(Context c) { return of(c).getBoolean("overlay", true); }
    static void overlay(Context c, boolean on) { of(c).edit().putBoolean("overlay", on).commit(); }

    /** Whether GameActivity shows the newest log lines over the black screen until the game's first frame (on by default; crashes still show). */
    static boolean startupLog(Context c) { return of(c).getBoolean("startup_log", false); }
    static void startupLog(Context c, boolean on) { of(c).edit().putBoolean("startup_log", on).commit(); }

    /** Debug logs (Settings): the game starts with DM_LOG=all, every log group as the test runs have it; a DM_LOG line of env.txt or the game's Extra environment comes later and wins. Off by default */
    static boolean debugLogs(Context c) { return of(c).getBoolean("debug_logs", false); }
    static void debugLogs(Context c, boolean on) { of(c).edit().putBoolean("debug_logs", on).commit(); }

    /** Zero means Auto. Keep explicit choices as ceilings, even if today's limit is lower. */
    static int shaderWorkers(Context c) { return Math.max(0, of(c).getInt("shader_workers", 0)); }
    static void shaderWorkers(Context c, int n) { of(c).edit().putInt("shader_workers", n).commit(); }
    static int shaderWorkerLimit(Context c, int requested) {
        android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
        c.getSystemService(android.app.ActivityManager.class).getMemoryInfo(m);
        return PackPolicy.shaderWorkers(requested, Runtime.getRuntime().availableProcessors(), m.availMem, m.threshold,
                m.lowMemory, LayerWatch.thermal(c));
    }

    /** Home's tile order the player chose (GameOrder: game ids, one per line); empty: the order the games were added in */
    static java.util.List<String> gameOrder(Context c) { return GameOrder.decode(of(c).getString("game_order", "")); }
    static void gameOrder(Context c, java.util.List<String> ids) { of(c).edit().putString("game_order", GameOrder.encode(ids)).commit(); }
    /** The names the player gave games (GameNames: one line per game); empty: none */
    static String gameNames(Context c) { return of(c).getString("game_names", ""); }
    static void gameNames(Context c, String v) { of(c).edit().putString("game_names", v).commit(); }
    /** Home's layout (HomeLayout): 0 the sideways row of tiles (default), 1 a grid with the names, 2 a list */
    static int homeLayout(Context c) { return of(c).getInt("home_layout", 0); }
    static void homeLayout(Context c, int v) { of(c).edit().putInt("home_layout", v).commit(); }
    /** Settings › Appearance › Card style: the shape of Home's game cards in every layout (HomeLayout.SQUARE, PORTRAIT, WIDE) */
    static int cardStyle(Context c) { return of(c).getInt("card_style", 0); }
    static void cardStyle(Context c, int v) { of(c).edit().putInt("card_style", v).commit(); }

    /** The bananas popped on the launcher's background (BananaBackgroundView), all time; shown in Settings › About */
    static long bananasPopped(Context c) { return of(c).getLong("bananas_popped", 0); }
    static long addBananaPopped(Context c) { long n = bananasPopped(c) + 1; of(c).edit().putLong("bananas_popped", n).commit(); return n; }
    /** The in-game clean picture: stats, log, build tag, on-screen controls and the panel arrow hidden together. One saved flag, so hiding survives a
     *  restart as a whole; the overlay and log settings themselves are not changed, and showing everything returns to them. */
    static boolean clean(Context c) { return of(c).getBoolean("clean", false); }
    static void clean(Context c, boolean on) { of(c).edit().putBoolean("clean", on).commit(); }

    /** Split readings inherit the previous group until the user changes them. Lower-screen keys are independent. */
    static boolean overlayItem(Context c, String key) { return overlayItem(of(c), key); }
    static boolean overlayItem(SharedPreferences p, String key) {
        String name = "overlay_" + key;
        if (p.contains(name)) return p.getBoolean(name, true);
        switch (key) {
            case "game_fps": case "presented": case "frame": case "fg": return p.getBoolean("overlay_fps", true);
            case "charge": case "temp": return p.getBoolean("overlay_battery", true);
            case "app_ram": case "system_ram": return p.getBoolean("overlay_memory", true);
            case "fsr4_mode": case "fsr4_time": case "fsr4_size": return p.getBoolean("overlay_fsr4", true);
            default: return true;
        }
    }
    static void overlayItem(Context c, String key, boolean on) { of(c).edit().putBoolean("overlay_" + key, on).commit(); }

    /**
     * The "Building shaders (N)" label over the game (LayerStatus.shown): Off, the count alone (default: tiny, it says the game is still filling its shaders and no more), or the full words.
     * A build that is paused (hot phone, low battery, full storage) is always said, in every choice. A choice made before this setting existed (the Overlay's old "shaders" item switched
     * off) reads as Off. Hiding the label never stops the build
     */
    static int layerLabel(Context c) {
        android.content.SharedPreferences p = of(c);
        if (!p.contains("layer_label")) return p.getBoolean("overlay_shaders", true) ? LayerStatus.LABEL_NUMBER : LayerStatus.LABEL_OFF;
        return Math.max(LayerStatus.LABEL_OFF, Math.min(LayerStatus.LABEL_FULL, p.getInt("layer_label", LayerStatus.LABEL_NUMBER)));
    }
    static void layerLabel(Context c, int v) { of(c).edit().putInt("layer_label", v).commit(); }

    /** Settings › Display › Lower screen, in the order of arr_lower_screen. */
    static final int LOWER_STATS = 0, LOWER_COVER = 1, LOWER_OFF = 2, LOWER_COMPANION = 3;
    static int companionMode(Context c, String id) {
        return of(c).getInt(gameKey("companion_screen", id), LOWER_COMPANION);
    }
    static void companionMode(Context c, String id, int mode) {
        of(c).edit().putInt(gameKey("companion_screen", id), mode).commit();
    }
    static int lowerScreen(Context c) {
        int mode = of(c).getInt("lower_screen", LOWER_STATS);
        return mode >= LOWER_STATS && mode <= LOWER_OFF ? mode : LOWER_STATS;
    }
    static void lowerScreen(Context c, int mode) { of(c).edit().putInt("lower_screen", mode).commit(); }

    /** The game's window size (Game resolution): DM_WINDOW_SIZE for the host (loader.c window_apply), "1920x1080" (Phone 1080p, the default), "original" (the game's own, 2880x1620 in Donkey Kong Bananza), "1280x720" (Phone 720p: less GPU time a frame), "2560x1440" (Phone 1440p: for QHD screens), "960x540" (Phone 540p: for weaker GPUs) or "848x480" (Phone 480p). DM_WINDOW_SIZE in env.txt overrides it for a run.
     *  A game whose profile has graphics_scale rows gets the graphics scale and operation mode that give the size instead (Profile.resolutionEnv).
     *  Listed from the largest. The stored value is the size itself, so the order can change; the default is WINDOW_DEFAULT. */
    static final String[] WINDOWS = {"original", "2560x1440", "1920x1080", "1280x720", "960x540", "848x480"},
            WINDOW_NAMES = {Tx.s(R.string.game_original_the_game_s_own), Tx.s(R.string.game_phone_1440p_2560x1440), Tx.s(R.string.game_phone_1080p_1920x1080), Tx.s(R.string.game_phone_720p_1280x720), Tx.s(R.string.game_phone_540p_960x540), Tx.s(R.string.game_phone_480p_848x480)},
            WINDOW_SHORT = {Tx.s(R.string.game_original), "1440p", "1080p", "720p", "540p", "480p"};
    static final String WINDOW_DEFAULT = "1920x1080";   // Phone 1080p
    /** A window size's name in the lists, its short name for a settings row (short); the value itself when it is none of WINDOWS (an env.txt-style size) */
    static String windowName(String v, boolean shortName) {
        int i = java.util.Arrays.asList(WINDOWS).indexOf(v);
        return i < 0 ? v : (shortName ? WINDOW_SHORT : WINDOW_NAMES)[i];
    }
    static String window(Context c) { return of(c).getString("window", WINDOW_DEFAULT); }
    static void window(Context c, String v) { of(c).edit().putString("window", v).commit(); }

    // ---- A game's own settings (its Manage sheet › Game settings, the in-game panel), stored per title ID as "<key>@<title ID>"; a game without its own value
    // takes the default (the main screen's Settings, global). DKB with nothing of its own set runs exactly as before ----
    static String gameKey(String key, String titleId) { return key + "@" + titleId; }
    /** Game settings › Console mode: DM_OPMODE at the next start, 1 docked or 0 handheld; -1 the mode Resolution gives. A game with graphics_scale rows starts on a row of the mode (Profile.inMode) */
    static int opMode(Context c, String id) { return of(c).getInt(gameKey("op_mode", id), -1); }
    static void opMode(Context c, String id, int v) { android.content.SharedPreferences.Editor e = of(c).edit(); (v < 0 ? e.remove(gameKey("op_mode", id)) : e.putInt(gameKey("op_mode", id), v)).commit(); }
    /** Rumble (Rumble.java): the main screen's default (on), then each game's own */
    static boolean rumble(Context c) { return of(c).getBoolean("rumble", true); }
    static void rumbleDefault(Context c, boolean on) { of(c).edit().putBoolean("rumble", on).commit(); }
    static boolean rumble(Context c, String titleId) { return of(c).getBoolean(gameKey("rumble", titleId), rumble(c)); }
    static void rumble(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("rumble", titleId), on).commit(); }
    static boolean ownRumble(Context c, String titleId) { return of(c).contains(gameKey("rumble", titleId)); }
    /** null: back to the default (the main screen's value) */
    static void rumbleOwn(Context c, String titleId, Boolean on) {
        if (on == null) of(c).edit().remove(gameKey("rumble", titleId)).commit(); else rumble(c, titleId, on);
    }
    /** The app's volume in percent (AppVolume, DM_AUDIO_VOLUME): the main screen's default (100: every game and the UI sounds), then each game's own */
    static int volume(Context c) { return AppVolume.clamp(of(c).getInt("app_volume", AppVolume.DEFAULT)); }
    static void volumeDefault(Context c, int pct) { of(c).edit().putInt("app_volume", AppVolume.clamp(pct)).commit(); }
    static int volume(Context c, String titleId) { return AppVolume.clamp(of(c).getInt(gameKey("app_volume", titleId), volume(c))); }
    static void volume(Context c, String titleId, int pct) { of(c).edit().putInt(gameKey("app_volume", titleId), AppVolume.clamp(pct)).commit(); }
    static boolean ownVolume(Context c, String titleId) { return of(c).contains(gameKey("app_volume", titleId)); }
    /** null: back to the default (the main screen's value) */
    static void volumeOwn(Context c, String titleId, Integer pct) {
        if (pct == null) of(c).edit().remove(gameKey("app_volume", titleId)).commit(); else volume(c, titleId, pct);
    }
    /** Use fast cores (Native.pinThreads): the main screen's default (off: not measured yet, and it may work against the ADPF hint session of vka_perf.c), then each game's own */
    static boolean pinThreads(Context c) { return of(c).getBoolean("pin_threads", false); }
    static void pinThreadsDefault(Context c, boolean on) { of(c).edit().putBoolean("pin_threads", on).commit(); }
    static boolean pinThreads(Context c, String titleId) { return of(c).getBoolean(gameKey("pin_threads", titleId), pinThreads(c)); }
    static void pinThreads(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("pin_threads", titleId), on).commit(); }
    /** Xbox button label swap: 0 off; 1 labels (the prompts' A/B and X/Y drawn the Xbox way: DM_XBOX_LABELS, hle_fs.c); 2 labels + confirm with A (A and B by label,
     *  DM_PAD_LABELLED=2, so only X/Y are redrawn). The main screen's default (off), then each game's own */
    static final String[] XBOX_NAMES = {"Off", "Swap labels for X/Y and A/B", "Swap labels for X/Y, swap buttons A/B"};
    static int xboxButtons(Context c) { int v = of(c).getInt("xbox_buttons", 0); return v >= 0 && v < XBOX_NAMES.length ? v : 0; }
    static void xboxButtonsDefault(Context c, int v) { of(c).edit().putInt("xbox_buttons", v).commit(); }
    static int xboxButtons(Context c, String titleId) { int v = of(c).getInt(gameKey("xbox_buttons", titleId), xboxButtons(c)); return v >= 0 && v < XBOX_NAMES.length ? v : 0; }
    static boolean ownXboxButtons(Context c, String titleId) { return of(c).contains(gameKey("xbox_buttons", titleId)); }
    /** null: back to Default (follows Settings) */
    static void xboxButtons(Context c, String titleId, Integer v) {
        if (v == null) of(c).edit().remove(gameKey("xbox_buttons", titleId)).commit(); else of(c).edit().putInt(gameKey("xbox_buttons", titleId), v).commit();
    }
    static String xboxLabel(int v) { return Tx.arr(R.array.arr_xbox)[v]; }
    /** The in-game panel's Player 1 (PadOrder): the chosen gamepad's InputDevice descriptor, for every game; "" = automatic */
    static String padFirst(Context c) { return of(c).getString("pad_first", ""); }
    static void padFirst(Context c, String key) { of(c).edit().putString("pad_first", key == null ? "" : key).commit(); }

    /** Button mapping (PadMap, DM_PAD_MAP): Settings' default ("" = none: the host's default), then each game's own (unset = Settings'; "" = none for this game) */
    static String padMap(Context c) { return of(c).getString("pad_map", ""); }
    static void padMapDefault(Context c, String spec) { of(c).edit().putString("pad_map", spec == null ? "" : spec).commit(); }
    static String padMap(Context c, String titleId) { return of(c).getString(gameKey("pad_map", titleId), padMap(c)); }
    static boolean ownPadMap(Context c, String titleId) { return of(c).contains(gameKey("pad_map", titleId)); }
    /** null: back to Default (follows Settings) */
    static void padMap(Context c, String titleId, String spec) { put(c, gameKey("pad_map", titleId), spec); }

    /** Game settings › Display (per game): false = Fit (keep aspect, letterboxed; the default), true = Stretch to screen (DM_VK_STRETCH=1: the picture fills the display) */
    /** Settings › Screen rotation: false = Landscape (the default: the game window is locked to landscape on a phone), true = Automatic (no orientation request, the window follows the display, portrait too) */
    static final String[] ROTATION_NAMES = {"Landscape", "Automatic"};
    static boolean rotationAuto(Context c) { return of(c).getBoolean("rotation_auto", false); }
    static void rotationAuto(Context c, boolean on) { of(c).edit().putBoolean("rotation_auto", on).commit(); }
    /** A game's own value if it has one, else the main screen's */
    static boolean rotationAuto(Context c, String titleId) { return of(c).getBoolean(gameKey("rotation_auto", titleId), rotationAuto(c)); }
    static boolean ownRotationAuto(Context c, String titleId) { return of(c).contains(gameKey("rotation_auto", titleId)); }
    /** null: back to the default */
    static void rotationAuto(Context c, String titleId, Boolean on) {
        if (on == null) of(c).edit().remove(gameKey("rotation_auto", titleId)).commit(); else of(c).edit().putBoolean(gameKey("rotation_auto", titleId), on).commit();
    }
    static final String[] DISPLAY_NAMES = {"Fit (keep aspect)", "Stretch to screen"};
    static boolean stretch(Context c, String titleId) { return of(c).getBoolean(gameKey("stretch", titleId), false); }
    static void stretch(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("stretch", titleId), on).commit(); }
    /** The in-game panel's Picture size (per game): the picture's share of its fitted or stretched size, PictureFit.SIZE_MIN..100 % (DM_VK_PICTURE_SIZE; 100, the default, is not passed) */
    static int pictureSize(Context c, String titleId) { return PictureFit.size(of(c).getInt(gameKey("picture_size", titleId), PictureFit.SIZE_MAX)); }
    static void pictureSize(Context c, String titleId, int pct) { of(c).edit().putInt(gameKey("picture_size", titleId), PictureFit.size(pct)).commit(); }

    /** The in-game panel's own size and text size (PanelLook: 0 Small, 1 Normal, 2 Large), for every game */
    static int panelSize(Context c) { return PanelLook.of(of(c).getInt("panel_size", PanelLook.NORMAL)); }
    static void panelSize(Context c, int v) { of(c).edit().putInt("panel_size", PanelLook.of(v)).commit(); }
    /** Settings › Controller: in-game panel (PadPanel.OPEN_*): how a controller opens and closes the in-game panel, for every game; Home, or − and + held, by default */
    static int panelPad(Context c) { return PadPanel.open(of(c).getInt("panel_pad", PadPanel.OPEN_BOTH)); }
    static void panelPad(Context c, int v) { of(c).edit().putInt("panel_pad", PadPanel.open(v)).commit(); }
    /** A game's own value if it has one, else the main screen's */
    static int panelPad(Context c, String titleId) { return PadPanel.open(of(c).getInt(gameKey("panel_pad", titleId), panelPad(c))); }
    static boolean ownPanelPad(Context c, String titleId) { return of(c).contains(gameKey("panel_pad", titleId)); }
    /** null: back to the default */
    static void panelPad(Context c, String titleId, Integer v) {
        if (v == null) of(c).edit().remove(gameKey("panel_pad", titleId)).commit(); else of(c).edit().putInt(gameKey("panel_pad", titleId), PadPanel.open(v)).commit();
    }
    /** The one-time hint over the game that says how the panel opens (GameActivity.panelHint), once it has been shown */
    static boolean panelHinted(Context c) { return of(c).getBoolean("panel_hint", false); }
    static void panelHinted(Context c, boolean v) { of(c).edit().putBoolean("panel_hint", v).commit(); }
    static int panelText(Context c) { return PanelLook.of(of(c).getInt("panel_text", PanelLook.NORMAL)); }
    static void panelText(Context c, int v) { of(c).edit().putInt("panel_text", PanelLook.of(v)).commit(); }
    /** Games whose speed follows the measured frame rate (their profile has fps_decouple sead: the host's sead_rate) get a frame limit instead of 60 / 30 / 20 locking.
     *  The limit is one of PACE_CAPS: 0 = 60 fps (the game's fastest rate, where the measured rate is clamped), or at most that many frames a second (paceOf) */
    static final int[] PACE_CAPS = {0, 45, 40, 30, 20};   // saved as the rate itself (fps_cap), not an index: 20 was added last, the others keep their meaning
    static boolean paced(String titleId) { Profile p = Profile.of(titleId); return p != null && p.decoupled; }
    /** Games that count frames and keep their speed by skipping late frames' presents through their own draw flag (fps_decouple skip: dm/host/android/mtf_speed.c). No frame
     *  limit and no change to presentation: the game's own interval holds a shown frame for the frames skipped before it */
    static boolean frameSkip(String titleId) { Profile p = Profile.of(titleId); return p != null && p.frameSkip; }
    /** Games that show Full game speed at low frame rates (decouple): the paced ones and the frame-skip ones */
    static boolean fullSpeed(String titleId) { return paced(titleId) || frameSkip(titleId); }
    /** Games the host's frame limiter caps (hle_fpslock.c fps_limit_wait, DM_FPS_LIMIT): the paced ones, and those whose profile sets a default limit (game.tsv fps_limit, a game
     *  with no limiter of its own the host can write). Both get a frame limit (PACE_CAPS) in place of 60 / 30 / 20 locking */
    /** Full game speed at low frame rates (per game, default on), for paced games: sead's controller hands the game the measured frame rate (hle_fpslock.c sead_rate); for frame-skip
     *  games: frames behind real time are not presented (mtf_speed.c).
     *  Off: the game's own 60 / interval, as on the console (DM_FPS_DECOUPLE=0 at start, Native.decoupleSet while it runs). Game settings and the in-game panel share it */
    static boolean decouple(Context c, String titleId) { return of(c).getBoolean(gameKey("decouple", titleId), true); }
    static void decouple(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("decouple", titleId), on).commit(); }
    /** Games whose framework runs whole fixed steps a frame that the host holds (game.tsv fps_steps: hle_fpslock.c steps_tick), as Mario Kart World's */
    static boolean steps(String titleId) { Profile p = Profile.of(titleId); return p != null && p.steps; }
    /** Hold 60 fps (per game, default off), for steps games at the cap of 60: one step a frame always, where the game's own mode runs two (30 fps) after a frame its work
     *  overran. A frame that runs long then plays a little slower instead of dropping to 30 (DM_FPS_HOLD60=1 at start, Native.hold60Set while it runs) */
    static boolean fullVegetation(Context c, String titleId) { return of(c).getBoolean(gameKey("full_vegetation", titleId), Recommend.bool(rec(c, titleId, Recommend.VEGETATION), true)); }
    static void fullVegetation(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("full_vegetation", titleId), on).commit(); }
    /** Advanced › 3D scene (Game settings, a game with scene_scale rows: SceneRes; before the Resolution presets, Scene resolution): the row's name, "" for Game default (the game's own palette).
     *  Applies under Advanced only (resolutionChoice); a value from before the presets picks the preset it matches (ResPresets.current) */
    static String sceneRes(Context c, String titleId) { return of(c).getString(gameKey("scene_res", titleId), ""); }
    static void sceneRes(Context c, String titleId, String name) {
        if (name == null || name.isEmpty()) of(c).edit().remove(gameKey("scene_res", titleId)).commit(); else of(c).edit().putString(gameKey("scene_res", titleId), name).commit();
    }
    static boolean gameOption(Context c, String titleId, String env) { return of(c).getBoolean(gameKey("opt_" + env, titleId), Recommend.bool(rec(c, titleId, Recommend.OPTION + env), false)); }
    static void gameOption(Context c, String titleId, String env, boolean on) { of(c).edit().putBoolean(gameKey("opt_" + env, titleId), on).commit(); }
    static boolean hold60(Context c, String titleId) { return of(c).getBoolean(gameKey("hold60", titleId), Recommend.bool(rec(c, titleId, Recommend.HOLD60), false)); }
    static void hold60(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("hold60", titleId), on).commit(); }
    static String HOLD60_TEXT() { return Tx.s(R.string.game_hold60_text); }
    static boolean limited(String titleId) { Profile p = Profile.of(titleId); return p != null && (p.decoupled || p.fpsLimit > 0); }
    /** A game the host found no limiter for (ownRate): the cap screens offer the host's own frame limit (PACE_CAPS), experimental (PRESENT_ONLY_NOTE) */
    static boolean ownRateCaps(Context c, String titleId) { return !limited(titleId) && ownRate(c, titleId); }
    /**
     * Such a game with a cap the player chose: the host paces it itself, presenting on its own tick with the game's present interval ignored, as a paced game without the
     * decoupling (GameActivity). It can lower the game's rate and raise one the game holds at 30; a game whose logic counts frames then runs slower or faster
     */
    static boolean hostCapped(Context c, String titleId) { return ownRateCaps(c, titleId) && ownFpsCap(c, titleId); }
    /** The caps a game's screens offer: PACE_CAPS, and for a game the host paces itself (ownRateCaps) first the screen's faster rates, 120 and 90, when it has them */
    static int[] paceCaps(Context c, String titleId) {
        Profile p = Profile.of(titleId);
        if (p != null && p.fpsProfileCaps.length > 0) return p.fpsProfileCaps;
        if (!ownRateCaps(c, titleId)) return PACE_CAPS;
        android.view.Display d = ((android.hardware.display.DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(android.view.Display.DEFAULT_DISPLAY);
        float hz = 60;
        if (d != null) for (android.view.Display.Mode m : d.getSupportedModes()) hz = Math.max(hz, m.getRefreshRate());
        int[] fast = Math.round(hz) >= 120 ? new int[] {120, 90} : Math.round(hz) >= 90 ? new int[] {90} : new int[0];
        int[] out = java.util.Arrays.copyOf(fast, fast.length + PACE_CAPS.length);
        System.arraycopy(PACE_CAPS, 0, out, fast.length, PACE_CAPS.length);
        return out;
    }
    static boolean fpsProfile(String titleId) {
        Profile p = Profile.of(titleId);
        return p != null && p.fpsProfileCaps.length > 0;
    }
    /** The profile's default frame limit (game.tsv fps_limit), 0 without one */
    static int profileLimit(String titleId) { Profile p = Profile.of(titleId); return p == null ? 0 : p.fpsLimit; }
    /** A saved cap as one of PACE_CAPS: the highest at or below it, 20 below that (the main screen's 15 for the other games). Since 20 was added a saved 20 or 15 (only the main
     *  screen's default can be one) is 20 fps here, where it was 30 */
    static int paceOf(int v) { return v <= 0 ? 0 : v >= 120 ? 120 : v >= 90 ? 90 : v >= 60 ? 0 : v >= 45 ? 45 : v >= 40 ? 40 : v >= 30 ? 30 : 20; }   // 90, 120: paceCaps' own-rate games only
    /** 0 is the game's fastest rate: 60 for a paced game (the decoupling's measured rate is clamped there); Uncapped for another limited game, where it is no frame limit */
    static String paceLabel(String titleId, int v) {
        if (v <= 0 && limited(titleId) && !paced(titleId) && !fpsProfile(titleId)) return Tx.s(R.string.game_uncapped);   // (a profile-cap game's 0 is Game owned)
        return Tx.s(R.string.game_n_fps, v <= 0 ? 60 : v);
    }
    /** A limited game's cap as saved, without capOf (which turns 45 and 40 into 30 for the other games): its own, else its profile's fps_limit, else the main screen's default, as one of PACE_CAPS */
    static int paceCap(Context c, String titleId) {
        int pl = profileLimit(titleId);
        if (fpsProfile(titleId)) {
            int saved = of(c).getInt(gameKey("fps_cap", titleId), pl);
            if (saved == -1) return 0;   // Game owned
            if (saved == 0) saved = 60;   // older frame-limit preferences stored 60 as 0
            for (int cap : Profile.of(titleId).fpsProfileCaps) if (cap == saved) return cap;
            return pl;
        }
        Integer r = recCap(c, titleId);   // the recommended limit comes before the profile's and the main screen's (Recommend.effective)
        return paceOf(of(c).getInt(gameKey("fps_cap", titleId), r != null ? r : pl > 0 ? pl : of(c).getInt("fps_cap", -1)));
    }
    /** The recommended frame rate cap as the launcher stores it (Recommend.cap), null for none */
    static Integer recCap(Context c, String titleId) { return Recommend.cap(rec(c, titleId, Recommend.FPS_CAP), limited(titleId)); }
    /** Game settings › Reset to defaults: every choice of the game's own back to the main screen's default (Extra environment's lines stay) */
    static final String[] GAME_SETTINGS = {"npu_enabled", "npu_flow", "npu_fsr", "npu_mlfg", "window", "op_mode", "render_pct", "gfx_quality", "fps_cap", "fps_locker", "gpu_driver", "skip_query_waits", "gpu_ts", "gpu_diagnostics", "pause_return", "ndsr_choice2", "ndsr_sharp", "drs2", "ram_saver", "ram_saver_strong", "ram_saver2", "ram_saver_level", "decouple", "hold60", "vk_adpf_span_any", "full_vegetation", "gsr2_clarity", "dlss_sharp", "dlss_mode", "scene_res", "res_preset", "aspect", "cheats", "screen_scale", "quiet_lower_screen", "custom_card"};
    static void resetGame(Context c, String titleId) {
        SharedPreferences.Editor e = of(c).edit();
        for (String k : GAME_SETTINGS) e.remove(gameKey(k, titleId));
        e.remove(gameKey("lp_mode", titleId));   // Turn Link Play off, retaining the saved host and room for next time.
        e.remove(gameKey("lan_play", titleId)); e.remove(gameKey("lan_peers", titleId));   // Turn LAN play off and clear its peer list.
        Profile p = Profile.of(titleId);
        if (p != null) {
            for (Profile.Option opt : p.options) e.remove(gameKey("opt_" + opt.env, titleId));
        }
        e.commit();
        texDetail(c, titleId, null);   // (kept in its Advanced rows, not in GAME_SETTINGS)
    }

    // ---- Recommended settings per phone (game.tsv recommend rows: Recommend). Computed at each read, never stored: a release that changes a recommendation reaches every
    // player who did not set that setting for the game. The game's own value wins, then the recommendation, then the main screen's default, then the built-in one ----

    /** What the readiness check found on a driver (Recommend.keep of its answer), kept per driver choice (Recommend.SYSTEM or an installed driver's folder name):
     *  GameActivity's start-up check and the Readiness check screen write it; the matches read it */
    static void rememberFacts(Context c, String driverChoice, String vulkan) {
        String k = Recommend.keep(vulkan);
        if (!k.isEmpty() && !k.equals(of(c).getString("vk_facts@" + driverChoice, ""))) of(c).edit().putString("vk_facts@" + driverChoice, k).commit();
    }
    /** The phone's own driver's facts from GLES (Recommend.glFacts; GpuGl at the launcher's start), kept only while no readiness check has answered on that driver, so
     *  the recommendations show from a fresh install on; the check's own answer replaces them */
    static void rememberGlFacts(Context c, String glFacts) {
        String k = Recommend.keep(glFacts);
        if (!k.isEmpty() && of(c).getString("vk_facts@" + Recommend.SYSTEM, "").isEmpty()) of(c).edit().putString("vk_facts@" + Recommend.SYSTEM, k).commit();
    }
    static java.util.Map<String, String> facts(Context c, String driverChoice) { return Readiness.facts(of(c).getString("vk_facts@" + driverChoice, "")); }

    /** The game's process pins the recommended driver when its readiness check starts (GameActivity.readinessHold): the driver opens once a process, so facts the check
     *  writes cannot move the start to another driver than the one checked */
    private static String pinnedFor, pinnedDriver;
    static void pinDriver(Context c, String titleId) { pinnedDriver = recommendedDriver(c, titleId); pinnedFor = titleId; }

    /** A game-specific pick or matching driver row takes priority over the bundled default. */
    static String recommendedDriver(Context c, String titleId) {
        if (titleId == null) return null;
        if (titleId.equals(pinnedFor)) return pinnedDriver;
        if (ThorProfile.bundledSelected(c, titleId)) return ThorProfile.driverFor(titleId);
        Profile p = Profile.of(titleId);
        if (p == null) return null;
        if (p.recommend.isEmpty()) return ThorProfile.defaultRecommendation(c);
        java.util.Map<String, String> sys = facts(c, Recommend.SYSTEM);
        String want = Recommend.driver(Recommend.parse(p.recommend), sys);
        if (want == null) return ThorProfile.defaultRecommendation(c);
        java.util.Map<String, java.util.Map<String, String>> inst = new java.util.LinkedHashMap<>();
        java.util.List<GpuDriver.Info> drivers = GpuDriver.installed(c);   // the bundled Turnip first: the stock and test builds beside it sort ahead of it by folder
        drivers.sort(java.util.Comparator.comparing(i -> !i.dir.getName().equals(ThorProfile.driverFor(titleId))));
        for (GpuDriver.Info i : drivers) inst.put(i.dir.getName(), facts(c, i.dir.getName()));
        return Recommend.resolveDriver(want, sys, inst, of(c).getString("gpu_driver", ""));
    }

    /** The driver choice a game starts with (GpuDriver.selected's): Recommend.SYSTEM or a folder name */
    static String driverChoice(Context c, String titleId) {
        GpuDriver.Info i = GpuDriver.selected(c, titleId);
        return i == null ? Recommend.SYSTEM : i.dir.getName();
    }

    /** Resolve game options against the selected driver. Games without rows need no driver lookup for option getters. */
    private static java.util.Map<String, String> profileSettings(Context c, String titleId) {
        Profile p = titleId == null ? null : Profile.of(titleId);
        if (p == null || p.recommend.isEmpty()) return java.util.Collections.emptyMap();
        GpuDriver.Info driver = GpuDriver.selected(c, titleId);
        String folder = driver == null ? Recommend.SYSTEM : driver.dir.getName();
        java.util.Map<String, String> f = facts(c, folder);
        // A cached probe identifies the GPU, but the package in the same folder can change on update.
        String v3 = "feature.bundled_query_wait_v3";
        if (p.recommend.contains(v3)) {
            boolean supported = driver != null && ThorProfile.bundledV3(c, folder, driver.packageVersion)
                    && Readiness.queryWaitSupported(driver.queryWaitSkip, f, true, 0);
            f.put(v3, supported ? "1" : "0");
        }
        return Recommend.values(Recommend.parse(p.recommend), f);
    }

    /** The default driver can be recommended even when a game has no other settings to recommend. */
    static java.util.Map<String, String> recommended(Context c, String titleId) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>(profileSettings(c, titleId));
        String d = recommendedDriver(c, titleId);
        if (d != null) out.put(Recommend.DRIVER, d);
        return out;
    }
    static String rec(Context c, String titleId, String setting) {
        return Recommend.DRIVER.equals(setting) ? recommendedDriver(c, titleId) : profileSettings(c, titleId).get(setting);
    }

    /** Every recommended setting the game offers (Game settings shows each), as it stands: its value, the player's own or not, the recommendation */
    static java.util.List<Recommend.State> recStates(Context c, String titleId) {
        java.util.List<Recommend.State> out = new java.util.ArrayList<>();
        Profile p = Profile.of(titleId);
        if (p == null) return out;
        java.util.Map<String, String> r = recommended(c, titleId);
        if (!ResPresets.presets(p).isEmpty()) out.add(state(Recommend.RES_PRESET, resolutionChoice(c, titleId), ownResolution(c, titleId), r));
        out.add(state(Recommend.DRIVER, driverChoice(c, titleId), GpuDriver.choice(c, titleId) != null, r));
        boolean dlss = dlssGame(titleId);
        out.add(state(Recommend.UPSCALER, NpuSettings.upscale(c, titleId) ? "fsr4" : dlss ? Recommend.DLSS_MODES[GameUpscaler.dlssMode(c, titleId)] : Recommend.UPSCALERS[GameUpscaler.mode(c, titleId)],
                      dlss ? GameUpscaler.ownDlssMode(c, titleId) : GameUpscaler.ownMode(c, titleId), r));
        if (steps(titleId)) out.add(state(Recommend.HOLD60, Recommend.onOff(hold60(c, titleId)), own(c, "hold60", titleId), r));
        boolean lim = limited(titleId);
        out.add(state(Recommend.FPS_CAP, Recommend.capName(lim ? paceCap(c, titleId) : fpsCap(c, titleId), lim), ownFpsCap(c, titleId), r));
        if (p.ramSaver) out.add(Recommend.ramSaver(ramSaverLevel(c, titleId), ownRamSaver(c, titleId), ramSaverDefault(c, titleId)));
        if (drsGame(titleId)) out.add(state(Recommend.DRS, Recommend.DRS_VALUES[drs(c, titleId)], ownDrs(c, titleId), r));
        if (p.vegetationDetail) out.add(state(Recommend.VEGETATION, Recommend.onOff(fullVegetation(c, titleId)), own(c, "full_vegetation", titleId), r));
        out.add(state(Recommend.KEEP_GPU_UP, Recommend.onOff(keepGpuUp(c, titleId)), own(c, "vk_adpf_span_any", titleId), r));
        out.add(state(Recommend.PSO_ASYNC, Recommend.onOff(psoAsync(c, titleId)), own(c, "vk_pso_async", titleId), r));
        out.add(state(Recommend.PREDICT_PIPELINES, Recommend.onOff(predictPipelines(c, titleId)), AdvancedSettings.own(c, "DM_VK_PREDICT", titleId) != null, r));
        if (r.containsKey(Recommend.SKIP_QUERY_WAITS)) out.add(state(Recommend.SKIP_QUERY_WAITS, Recommend.onOff(skipQueryWaits(c, titleId)), own(c, "skip_query_waits", titleId), r));
        if (skipLayersGame(titleId)) out.add(state(Recommend.SKIP_LAYERS, Recommend.onOff(skipLayers(c, titleId)), own(c, "vk_skip_layers", titleId), r));
        for (Profile.Option o : p.options) {
            String k = Recommend.OPTION + o.env;
            out.add(new Recommend.State(k, o.label, Recommend.onOff(gameOption(c, titleId, o.env)), own(c, "opt_" + o.env, titleId), r.get(k)));
        }
        return out;
    }
    private static Recommend.State state(String setting, String value, boolean own, java.util.Map<String, String> r) {
        String v = setting.equals(Recommend.DRIVER) && Recommend.SYSTEM.equals(value) ? "system" : value, rv = r.get(setting);
        if (setting.equals(Recommend.DRIVER) && Recommend.SYSTEM.equals(rv)) rv = "system";
        return new Recommend.State(setting, Recommend.label(setting), v, own, rv);
    }
    private static boolean own(Context c, String key, String titleId) { return of(c).contains(gameKey(key, titleId)); }

    /** The player picked Custom on the Recommended / Custom card of Game settings (kept per game, so it survives leaving the page, an app update and Prepare again: the card shows
     *  Custom while the player's own values for settings that have no recommendation stand); only Recommended (backToRecommended) and Reset to defaults clear it */
    static boolean customPicked(Context c, String titleId) { return of(c).getBoolean(gameKey("custom_card", titleId), false); }
    static void customPicked(Context c, String titleId, boolean on) { if (on) of(c).edit().putBoolean(gameKey("custom_card", titleId), true).commit(); else of(c).edit().remove(gameKey("custom_card", titleId)).commit(); }

    /** Game settings › Use recommended (the "Recommended for this phone" card): the game's own values of the settings that have a recommendation on this phone are removed, so they take it again; the rest stays */
    static void backToRecommended(Context c, String titleId) {
        SharedPreferences.Editor e = of(c).edit();
        e.remove(gameKey("custom_card", titleId));
        for (Recommend.State s : recStates(c, titleId))
            if (s.recommended != null) for (String k : Recommend.prefKeys(s.setting, dlssGame(titleId))) e.remove(gameKey(k, titleId));
        e.commit();
    }

    /** A recommended value's short name, as the player reads it (a changed row's "Recommended: …" line, a list's "Recommended (…)"): the preset's label, the driver's name
     *  without its version, the Upscaler's or Dynamic resolution's name as its list shows it, a cap in fps, On / Off */
    static String recName(Context c, String titleId, String setting, String v) {
        if (setting.equals(Recommend.RES_PRESET)) { ResPresets.Preset p = ResPresets.of(ResPresets.presets(Profile.of(titleId)), v); return p == null ? v : p.label; }
        if (setting.equals(Recommend.DRIVER)) {
            if (v.equals("system")) return "System";
            for (GpuDriver.Info i : GpuDriver.installed(c)) if (i.dir.getName().equals(v)) return i.label();
        }
        if (setting.equals(Recommend.RAM_SAVER)) return ramSaverNames()[Recommend.index(Recommend.RAM_LEVELS, v)];
        if (v.equals("on") || v.equals("off")) return v.equals("on") ? "On" : "Off";
        if (setting.equals(Recommend.UPSCALER)) {
            boolean dl = dlssGame(titleId);
            int i = Recommend.index(dl ? Recommend.DLSS_MODES : Recommend.UPSCALERS, v);
            String n = i < 0 ? v : (dl ? Tx.arr(R.array.arr_dlss_modes) : Tx.arr(R.array.arr_upscaler_modes))[i];
            return n.contains(" (") ? n.substring(0, n.indexOf(" (")) : n;
        }
        if (setting.equals(Recommend.DRS)) { int i = Recommend.index(Recommend.DRS_VALUES, v); return i < 0 ? v : DRS_NAMES[i]; }
        if (setting.equals(Recommend.FPS_CAP) && limited(titleId)) return paceLabel(titleId, Recommend.cap(v, true));
        if (setting.equals(Recommend.FPS_CAP)) return v.equals("own") ? "the game's own" : v + " fps";
        return v;
    }

    /** Dynamic resolution, for games whose profile has drs_ctl rows (the host steers them: probe.c drs_install): the range the render size moves in, as % of the window,
     *  always up to 100 %; {100, 100} is off: the full size and no upscaling. Stored as an index into DRS, the main screen's default then each game's own */
    static boolean drsGame(String titleId) { Profile p = Profile.of(titleId); return p != null && p.drs; }
    /** A game whose DLSS runs on the host's GSR2 stand-in (game.tsv dlss_standin): its Upscaler row in Game settings and the in-game panel offers the stand-in's modes, with Motion clarity and Temporal sharpness (GameUpscaler, DlssTune) */
    /** Whether this game's frame limit only paces the presents (game.tsv fps_limit_present): the cap screens add PRESENT_ONLY_NOTE() */
    static boolean presentOnly(String titleId) { Profile p = Profile.of(titleId); return p != null && p.presentOnly; }
    static String PRESENT_ONLY_NOTE() { return Tx.s(R.string.game_present_only_note); }
    static boolean dlssGame(String titleId) { Profile p = Profile.of(titleId); return p != null && p.dlss; }
    static final int[][] DRS = {{100, 100}, {80, 100}, {70, 100}, {60, 100}, {50, 100}, {40, 100}, {30, 100}};   // 30 %: the game's rate table stops at 3x (640x360 at 1080p)
    static final String[] DRS_NAMES = {"Off", "80%", "70%", "60%", "50%", "40%", "30%"};   // the lowest render size, as % of the window (always up to 100 %)
    static final int DRS_DEFAULT = 5;   // 40-100 %
    static int drs(Context c) { int v = of(c).getInt("drs2", DRS_DEFAULT); return v >= 0 && v < DRS.length ? v : DRS_DEFAULT; }
    static void drsDefault(Context c, int v) { of(c).edit().putInt("drs2", v).commit(); }
    static boolean ownDrs(Context c, String titleId) { return of(c).contains(gameKey("drs2", titleId)); }
    static int drs(Context c, String titleId) {
        int r = Recommend.index(Recommend.DRS_VALUES, rec(c, titleId, Recommend.DRS)), d = r >= 0 ? r : drs(c);   // the recommended range before the main screen's
        int v = of(c).getInt(gameKey("drs2", titleId), d);
        return v >= 0 && v < DRS.length ? v : d;
    }
    /** null removes the game's own choice */
    static void drs(Context c, String titleId, Integer v) {
        if (v == null) of(c).edit().remove(gameKey("drs2", titleId)).commit(); else of(c).edit().putInt(gameKey("drs2", titleId), v).commit();
    }

    /** The game's window size: its own choice, else the default (defaultWindow) */
    static String gameWindow(Context c, String titleId) { return of(c).getString(gameKey("window", titleId), defaultWindow(c, titleId)); }
    /** A game's default window size: the main screen's when the player chose one there, else its profile's android_window (a workaround for one game, game.tsv), else Phone 1080p */
    static String defaultWindow(Context c, String titleId) {
        if (of(c).contains("window")) return window(c);
        Profile p = Profile.of(titleId);
        return p != null && java.util.Arrays.asList(WINDOWS).contains(p.window) ? p.window : WINDOW_DEFAULT;
    }
    /** null: back to the default */
    static void gameWindow(Context c, String titleId, String v) { put(c, gameKey("window", titleId), v); }
    static boolean ownWindow(Context c, String titleId) { return of(c).contains(gameKey("window", titleId)); }

    /** Resolution (a game whose profile has res_preset rows: ResPresets): the stored preset id or ResPresets.ADVANCED, "" when the player chose neither. null: back to the default */
    static String resPreset(Context c, String titleId) { return of(c).getString(gameKey("res_preset", titleId), ""); }
    static void resPreset(Context c, String titleId, String v) { put(c, gameKey("res_preset", titleId), v); }
    /**
     * The Resolution choice in force for a game with presets: a preset id or ResPresets.ADVANCED; "" for a game without presets. Nothing stored: the preset that the choices
     * from before the presets match (the game's own Game resolution or the main screen's, and Scene resolution: ResPresets.current), the profile's default without them
     */
    static String resolutionChoice(Context c, String titleId) {
        Profile p = Profile.of(titleId);
        java.util.List<ResPresets.Preset> ps = ResPresets.presets(p);
        if (ps.isEmpty()) return "";
        boolean legacy = ownWindow(c, titleId) || of(c).contains("window") || !sceneRes(c, titleId).isEmpty();
        String stored = ResPresets.mapStored(ps, p.presetFrom, resPreset(c, titleId)), r = rec(c, titleId, Recommend.RES_PRESET);
        if (stored.isEmpty() && !ownResolution(c, titleId) && ResPresets.of(ps, r) != null) stored = r;   // nothing of the game's own: the recommended preset, before the main screen's window
        return ResPresets.current(ps, p, SceneRes.presets(p), stored, legacy, gameWindow(c, titleId), sceneRes(c, titleId));
    }
    /**
     * Tester rows (Settings › Help › Tester settings, off by default): the launcher rows that only testers need. For a game with Resolution presets they are the Advanced choice with
     * its Window and 3D scene rows and the Dynamic resolution slider (simpleRes); a player sees Resolution's presets alone (and the Upscaler, which every game shows). What is stored keeps applying either way
     */
    static boolean testerRows(Context c) { return of(c).getBoolean("tester_rows", false); }
    static void testerRows(Context c, boolean on) { of(c).edit().putBoolean("tester_rows", on).commit(); }
    /** Whether a game shows the simple Resolution only: its profile has Resolution presets and the tester rows are off */
    static boolean simpleRes(Context c, String titleId) { return !testerRows(c) && !ResPresets.presets(Profile.of(titleId)).isEmpty(); }
    /** Whether the player chose this game's Resolution: a preset or Advanced, or (from before the presets) its own window or 3D scene */
    static boolean ownResolution(Context c, String titleId) {
        return !resPreset(c, titleId).isEmpty() || ownWindow(c, titleId) || !sceneRes(c, titleId).isEmpty();
    }
    /** The window the game starts with: its Resolution preset's, else (Advanced, or a game without presets) Game resolution's (gameWindow) */
    static String startWindow(Context c, String titleId) {
        return ResPresets.window(ResPresets.presets(Profile.of(titleId)), resolutionChoice(c, titleId), gameWindow(c, titleId));
    }
    /** The 3D scene overlay the game starts with, by its name in the pack's scene_res rows ("" for the game's own palette): its preset's, else (Advanced, or a game without presets) Advanced › 3D scene's */
    static String startScene(Context c, String titleId) {
        java.util.List<ResPresets.Preset> ps = ResPresets.presets(Profile.of(titleId));
        return ps.isEmpty() ? sceneRes(c, titleId) : ResPresets.scene(ps, resolutionChoice(c, titleId), sceneRes(c, titleId));
    }

    /**
     * Resolution, Upscaling quality and Graphics quality of a game whose profile has a render_cfg row (Profile.renderCfg): the output in "window" (the Game resolution key, so
     * an older choice carries over), the render scale in "render_pct" and the graphics quality in "gfx_quality" (1 quality, 0 performance), each per game. Read through
     * Profile.renderSetting (the lazy migration of an older Game resolution value); a pick writes all three
     */
    static Profile.Render render(Context c, Profile p, String titleId) {
        return p.renderSetting(gameWindow(c, titleId), of(c).getInt(gameKey("render_pct", titleId), -1), of(c).getInt(gameKey("gfx_quality", titleId), -1));
    }
    static void render(Context c, String titleId, Profile.Render r) {
        of(c).edit().putString(gameKey("window", titleId), r.out).putInt(gameKey("render_pct", titleId), r.pct).putInt(gameKey("gfx_quality", titleId), r.quality ? 1 : 0).commit();
    }
    /** The device class of the host's render target pool choice (vka_low_ram: MemTotal 12 GiB or less; ActivityManager's totalMem is MemTotal) */
    static boolean lowRam(Context c) {
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return true;
        android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(m);
        return m.totalMem <= (12L << 30);
    }

    /**
     * The frame rate cap (the in-game panel): -1 = not set (the game profile's fps_target), 0 = the game's own, else 15, 20, 30 or 60. DM_FPS_TARGET for the host at
     * start, and Native.fpsCapSet while the game runs. A DM_FPS_TARGET line in env.txt overrides it for a run. 40 and 45 are no longer offered (they did not hold):
     * a stored 40 or 45 reads as the next lower cap (capOf), so an older install keeps a working choice.
     */
    static final int[] FPS_CAPS = {0, 60, 30, 20, 15};
    /** A stored cap as one of FPS_CAPS: -1 and 0 as they are, else the highest offered cap at or below it (45 → 30), the game's own when none is */
    static int capOf(int v) {
        if (v <= 0) return v;
        int best = 0;
        for (int k : FPS_CAPS) if (k > 0 && k <= v && k > best) best = k;
        return best;
    }
    static boolean hasFpsLocker(String id) { return "010015100B514000".equalsIgnoreCase(id) || "010093C0215B4000".equalsIgnoreCase(id); }
    static boolean fpsLocker(Context c, String id) {
        return hasFpsLocker(id) && of(c).getBoolean(gameKey("fps_locker", id), false);
    }
    static void fpsLocker(Context c, String id, boolean on) {
        of(c).edit().putBoolean(gameKey("fps_locker", id), on).apply();
    }
    static int fpsCap(Context c) { return capOf(of(c).getInt("fps_cap", -1)); }
    static void fpsCap(Context c, int v) { of(c).edit().putInt("fps_cap", v).commit(); }
    /** The game's cap: its own (set in its Game settings or its in-game panel), else the recommended one, else the default */
    static int fpsCap(Context c, String titleId) { Integer r = limited(titleId) ? null : recCap(c, titleId); return capOf(of(c).getInt(gameKey("fps_cap", titleId), r != null ? r : fpsCap(c))); }
    /** Whether the game starts with a cap chosen for it, its own or the recommended one (a limited game passes DM_FPS_LIMIT only then: GameActivity) */
    static boolean chosenFpsCap(Context c, String titleId) { return ownFpsCap(c, titleId) || recCap(c, titleId) != null; }

    /**
     * Whether the host found that this game picks its own frame rate (its cap status reports no rate it can hold: Native.fpsCapStatus rates 0), as the last run
     * saw it: its Game settings and its in-game panel then show no cap choices, which would do nothing. Written by GameActivity and the panel while the game runs.
     */
    static boolean ownRate(Context c, String titleId) { return of(c).getBoolean(gameKey("own_rate", titleId), false); }
    static void ownRate(Context c, String titleId, boolean v) { if (ownRate(c, titleId) != v) of(c).edit().putBoolean(gameKey("own_rate", titleId), v).commit(); }
    /** null: back to the default */
    static void fpsCap(Context c, String titleId, Integer v) {
        if (v == null) of(c).edit().remove(gameKey("fps_cap", titleId)).commit();
        else of(c).edit().putInt(gameKey("fps_cap", titleId), v).commit();
    }
    static boolean ownFpsCap(Context c, String titleId) { return of(c).contains(gameKey("fps_cap", titleId)); }

    /** Pause on return (per game, on by default): the game's screen coming back from the background shows it paused, suspended until a tap (GameActivity.onStart) */
    /** Game settings › Controls › Motion sensitivity: how far the phone's gyro turns the game's aim, a step of MOTION_PCT (100 % = the real turn, as on a console); DM_MOTION_SENS, always
     *  passed (default 50 %: a held phone is heavier and less steady than a Switch); stored as the percentage, so the steps can change */
    static final int[] MOTION_PCT = {10, 20, 30, 40, 50, 60, 75, 100, 125, 150};
    static final String[] MOTION_NAMES = {"10%", "20%", "30%", "40%", "50%", "60%", "75%", "100%", "125%", "150%"};
    static final int MOTION_DEFAULT = 4;
    static boolean ownMotionSens(Context c, String titleId) { return of(c).contains(gameKey("motion_pct", titleId)); }
    static int motionSens(Context c, String titleId) {
        int pct = of(c).getInt(gameKey("motion_pct", titleId), MOTION_PCT[MOTION_DEFAULT]);
        int best = MOTION_DEFAULT;
        for (int i = 0; i < MOTION_PCT.length; i++) if (Math.abs(MOTION_PCT[i] - pct) < Math.abs(MOTION_PCT[best] - pct)) best = i;
        return best;
    }
    static float motionFactor(Context c, String titleId) { return MOTION_PCT[motionSens(c, titleId)] / 100f; }
    /** null removes the game's own choice */
    static void motionSens(Context c, String titleId, Integer v) {
        if (v == null) of(c).edit().remove(gameKey("motion_pct", titleId)).commit(); else of(c).edit().putInt(gameKey("motion_pct", titleId), MOTION_PCT[v]).commit();
    }
    static boolean gpuDiagnostics(Context c, String titleId) { return of(c).getBoolean(gameKey("gpu_diagnostics", titleId), false); }
    static void gpuDiagnostics(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("gpu_diagnostics", titleId), on).commit(); }
    static boolean pauseOnReturn(Context c, String titleId) { return of(c).getBoolean(gameKey("pause_return", titleId), true); }
    static void pauseOnReturn(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("pause_return", titleId), on).commit(); }
    /** Game settings › Skip hidden layers (experimental), for a game whose profile names such layers (game.tsv skip_layers): draws of those pixel shaders are
     *  dropped (DM_VK_SKIP_FS). Off by default: the layers were judged hidden by eye in a few places only */
    static boolean skipLayersGame(String titleId) { Profile p = Profile.of(titleId); return p != null && !p.skipLayers.isEmpty(); }
    static String skipLayersKeys(String titleId) { Profile p = Profile.of(titleId); return p == null ? "" : p.skipLayers; }
    static boolean skipLayers(Context c, String titleId) { return of(c).getBoolean(gameKey("vk_skip_layers", titleId), Recommend.bool(rec(c, titleId, Recommend.SKIP_LAYERS), false)); }
    static void skipLayers(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("vk_skip_layers", titleId), on).commit(); }
    /** Game settings › Cheats (Experimental), for a game whose profile has cheat files (Profile.cheats): off by default; while off the launcher passes no DM_CHEATS and the
     *  in-game panel has no Cheats section (Cheats.env, Cheats.panel). Reset to defaults turns it off; the toggles below stay */
    /** The mods the player turned off for a game (Mods.encodeOff); a mod not listed is on */
    static java.util.Set<String> modsOff(Context c, String titleId) { return Mods.decodeOff(of(c).getString(gameKey("mods_off", titleId), "")); }
    static void modOff(Context c, String titleId, String name, boolean off) {
        java.util.Set<String> s = modsOff(c, titleId);
        if (off) s.add(name); else s.remove(name);
        of(c).edit().putString(gameKey("mods_off", titleId), Mods.encodeOff(s)).commit();
    }
    static boolean cheatsGame(String titleId) { Profile p = Profile.of(titleId); return p != null && p.cheats; }
    static boolean cheats(Context c, String titleId) { return of(c).getBoolean(gameKey("cheats", titleId), false); }
    static void cheats(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("cheats", titleId), on).commit(); }
    /** The cheats turned on in the in-game panel, by key (Cheats.Entry.key), kept per game and written into &lt;build&gt;.enabled before each start (Cheats.install) */
    static java.util.Set<String> cheatsOn(Context c, String titleId) { return Cheats.decodeOn(of(c).getString(gameKey("cheats_on", titleId), "")); }
    static void cheatsOn(Context c, String titleId, java.util.Set<String> on) { of(c).edit().putString(gameKey("cheats_on", titleId), Cheats.encodeOn(on)).commit(); }
    static void cheatOn(Context c, String titleId, String key, boolean on) {
        java.util.Set<String> s = cheatsOn(c, titleId);
        if (on) s.add(key); else s.remove(key);
        cheatsOn(c, titleId, s);
    }
    /** Game settings › Instanced draws (DM_VK_INSTANCE): runs of draws that repeat one mesh drawn as one instanced draw. Off by default (a GPU loss on Adreno 830 with Turnip, open) */
    static boolean instancedDraws(Context c, String titleId) { return of(c).getBoolean(gameKey("vk_instance", titleId), false); }
    static void instancedDraws(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("vk_instance", titleId), on).commit(); }
    /** Game settings › Background pipelines (DM_VK_PSO_ASYNC=2), on by default (a game's recommend row can say off): a pipeline the cache doesn't have yet is made on two
     *  background threads and its draws are skipped until it is there, so a first sight gives a brief pop-in instead of a frame wait (Bananza's heaviest area with an empty
     *  cache: worst frame 8.1 s → 3.7 s). A pass into a texture the game keeps and mesh pipelines still wait (vka_pso.c). Off, only blended effects and run-time layer
     *  programs come late (DM_VK_PSO_ASYNC_BLEND, DM_VK_PSO_ASYNC_LAYER) and every other new pipeline stops the frame while it is made */
    static boolean psoAsync(Context c, String titleId) { return of(c).getBoolean(gameKey("vk_pso_async", titleId), Recommend.bool(rec(c, titleId, Recommend.PSO_ASYNC), true)); }
    static void psoAsync(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("vk_pso_async", titleId), on).commit(); }
    static boolean predictPipelines(Context c, String titleId) {
        String value = AdvancedSettings.effective(c, "DM_VK_PREDICT", titleId);
        return value == null ? Recommend.bool(rec(c, titleId, Recommend.PREDICT_PIPELINES), false) : "1".equals(value);
    }
    static void predictPipelines(Context c, String titleId, boolean on) {
        boolean recommended = Recommend.bool(rec(c, titleId, Recommend.PREDICT_PIPELINES), false);
        AdvancedSettings.set(c, "DM_VK_PREDICT", titleId, on ? "1" : recommended ? "0" : null);
    }
    /**
     * RAM saver (per game, off by default): DM_VK_RAM_SAVER=1 trims the Vulkan texture cache to keep the process under 70% of the phone's RAM, with one background
     * compile in play. Lines in env.txt or the game's own lines win.
     */
    static boolean ramSaver(Context c, String titleId) { return ramSaverLevel(c, titleId) > 0; }
    /** 0 Off, 1 On, 2 Strong (DM_VK_RAM_SAVER=2: also softest textures, fewer pipelines made ahead). "ram_saver_level"
     *  holds the player's choice; an older stored switch ("ram_saver2") is On or Off as it was, never Strong. Never set: ramSaverDefault */
    static int ramSaverLevel(Context c, String titleId) {
        strongMoved(c, titleId);
        SharedPreferences p = of(c);
        if (p.contains(gameKey("ram_saver_level", titleId))) return Math.max(0, Math.min(2, p.getInt(gameKey("ram_saver_level", titleId), 0)));
        if (p.contains(gameKey("ram_saver2", titleId))) return p.getBoolean(gameKey("ram_saver2", titleId), false) ? 1 : 0;
        return ramSaverDefault(c, titleId);
    }
    static boolean ownRamSaver(Context c, String titleId) { return of(c).contains(gameKey("ram_saver_level", titleId)) || of(c).contains(gameKey("ram_saver2", titleId)); }
    /** v null: back to the default */
    static void ramSaverLevel(Context c, String titleId, Integer v) {
        SharedPreferences.Editor e = of(c).edit().remove(gameKey("ram_saver2", titleId));
        if (v == null) e.remove(gameKey("ram_saver_level", titleId)); else e.putInt(gameKey("ram_saver_level", titleId), v);
        e.commit();
    }
    /** Off, unless the game's profile asks for it (game.tsv ram_saver on: Ocarina of Time): then Strong on a device of 8 GB or less (MemTotal at most 9 GiB), On on one of 12 GB.
     * A matching recommend row (Recommend.RAM_SAVER: off, on or strong) wins over the memory size on every device (e.g. Mario Kart World Strong on an Adreno 740). */
    static int ramSaverDefault(Context c, String titleId) {
        Profile pr = Profile.of(titleId);
        if (pr == null || !pr.ramSaver) return 0;
        int lv = Recommend.index(Recommend.RAM_LEVELS, rec(c, titleId, Recommend.RAM_SAVER));
        if (lv >= 0) return lv;
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return 0;
        android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(m);
        return m.totalMem <= (9L << 30) ? 2 : m.totalMem <= (12L << 30) ? 1 : 0;
    }
    static String[] ramSaverNames() { return new String[] {Tx.s(R.string.game_ram_saver_off), Tx.s(R.string.game_ram_saver_on), Tx.s(R.string.game_ram_saver_strong)}; }
    /** Until 2026-12-09 RAM saver had two switches. "ram_saver" is not carried over (soft textures, the part that helped, are everyone's default now); Strong
     *  ("ram_saver_strong") becomes RAM saver on with Texture detail Softest, once */
    private static void strongMoved(Context c, String titleId) {
        String k = gameKey("ram_saver_strong", titleId);
        if (!of(c).contains(k)) return;
        boolean strong = of(c).getBoolean(k, false);
        SharedPreferences.Editor e = of(c).edit().remove(k);
        if (strong && !of(c).contains(gameKey("ram_saver2", titleId))) e.putBoolean(gameKey("ram_saver2", titleId), true);
        e.commit();
        if (strong && !ownTexDetail(c, titleId)) texDetail(c, titleId, 2);
    }
    /**
     * Texture detail (per game; the Advanced rows DM_VK_TEX_SOFT and DM_VK_TEX_SOFT_LEVELS hold it, also set on the Advanced page and by the fix finder): 0 Full (DM_VK_TEX_SOFT=0), 1 Softer (soft textures,
     * one level left out), 2 Softest (DM_VK_TEX_SOFT_LEVELS=2; 3 from the Advanced row shows as Softest too). Unset: the profile's, texDetailDefault
     */
    static int texDetail(Context c, String titleId) {
        strongMoved(c, titleId);   // (the game page shows this row before RAM saver's)
        String on = AdvancedSettings.effective(c, "DM_VK_TEX_SOFT", titleId);
        if (on == null ? texDetailDefault(titleId) == 0 : "0".equals(on)) return 0;
        String lv = AdvancedSettings.effective(c, "DM_VK_TEX_SOFT_LEVELS", titleId);
        return lv != null && !"1".equals(lv) ? 2 : 1;   // (2 or 3 levels show as Softest)
    }
    /** Full, or Softer for a profile with tex_soft on (Ocarina of Time, Mario Kart World): what the host does with no DM_VK_TEX_SOFT line */
    static int texDetailDefault(String titleId) { Profile p = Profile.of(titleId); return p != null && p.texSoft ? 1 : 0; }
    static boolean ownTexDetail(Context c, String titleId) { return AdvancedSettings.own(c, "DM_VK_TEX_SOFT", titleId) != null || AdvancedSettings.own(c, "DM_VK_TEX_SOFT_LEVELS", titleId) != null; }
    /** null: the profile's default (texDetailDefault) */
    static void texDetail(Context c, String titleId, Integer v) {
        AdvancedSettings.set(c, "DM_VK_TEX_SOFT", titleId, v == null ? null : v == 0 ? "0" : "1");
        AdvancedSettings.set(c, "DM_VK_TEX_SOFT_LEVELS", titleId, v == null || v == 0 ? null : String.valueOf(v));
    }
    static String[] texDetailNames() { return new String[] {Tx.s(R.string.game_texture_full), Tx.s(R.string.game_softer), Tx.s(R.string.game_texture_softest)}; }
    /** Game settings › Classic render passes (DM_VK_CLASSIC_RP): VkRenderPasses with imageless framebuffers instead of dynamic rendering. Off by default (a GPU loss on Adreno 830 with Turnip, open) */
    static boolean classicPasses(Context c, String titleId) { return of(c).getBoolean(gameKey("vk_classic_rp", titleId), false); }
    static void classicPasses(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("vk_classic_rp", titleId), on).commit(); }
    /**
     * Game settings › Speed › Keep GPU clock up (DM_VK_ADPF_SPAN_ANY=1): the performance hint session's reports measure each frame against the game's shortest
     * period whenever any GPU clock floor is on, so a system that caps the GPU from the reports (a host-DCVS Adreno) does not walk the cap down in a menu and keep it there.
     * Off by default: the GPU stays at a higher clock in menus for every game, so the phone runs warmer (docs/reference/frame-rate.md "The GPU stays at a low clock after a menu")
     */
    static boolean keepGpuUp(Context c, String titleId) { return of(c).getBoolean(gameKey("vk_adpf_span_any", titleId), Recommend.bool(rec(c, titleId, Recommend.KEEP_GPU_UP), false)); }
    static void keepGpuUp(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("vk_adpf_span_any", titleId), on).commit(); }
    static boolean skipQueryWaits(Context c, String titleId) { return of(c).getBoolean(gameKey("skip_query_waits", titleId), Recommend.bool(rec(c, titleId, Recommend.SKIP_QUERY_WAITS), false)); }
    static void skipQueryWaits(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("skip_query_waits", titleId), on).commit(); }

    /** Game settings › Fast FP16 shader math (TU_DEBUG=fp16, FD_MESA_DEBUG=fp16: Mesa reads them, the host reads no DM_ switch): native 16-bit half-precision ALU instructions on Turnip. Off by default */
    static boolean fp16(Context c, String titleId) { return of(c).getBoolean(gameKey("vk_fp16", titleId), false); }
    static void fp16(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("vk_fp16", titleId), on).commit(); }

    /**
     * The game's own environment lines (KEY=VALUE, one a line; its Game settings), given to the host after the launcher's settings and env.txt, so they win for
     * this game; env-&lt;title ID&gt;.txt in the app's folder (adb) comes after them. "" = none
     */
    /** GPU timing (Game settings): "segment" or "submission" passed to the host as DM_NVN_GPU_TS, null for the game's default (its profile's gpu_timestamps) */
    static String gpuTs(Context c, String titleId) { return of(c).getString(gameKey("gpu_ts", titleId), null); }
    static void gpuTs(Context c, String titleId, String mode) { put(c, gameKey("gpu_ts", titleId), mode); }

    /** Whether the launcher takes the adb control commands of the intents that start it (AdbControl: add a game, start Prepare, install or pick a GPU driver, export or
     *  import a pack; android/TESTING.md): a test build always; a play or release build only while Settings › Help › ADB control (debug) is on, off by default */
    static boolean adbControl(Context c) { return AdbControl.allowed(BuildConfig.NX_PLAY, of(c).getBoolean("adb_control", false)); }
    static void adbControl(Context c, boolean on) { of(c).edit().putBoolean("adb_control", on).commit(); }

    /** Keep the screen on while a game is prepared (Settings › System, on by default): Home keeps it on while the job runs and its card shows (Ondevice) */
    static boolean keepScreenPreparing(Context c) { return of(c).getBoolean("keep_screen_preparing", true); }
    static void keepScreenPreparing(Context c, boolean on) { of(c).edit().putBoolean("keep_screen_preparing", on).commit(); }

    /** Game language (Game settings): a console language code (GameLanguage.CODES) passed as DM_LANG, null for the phone's language (the default) */
    static String gameLang(Context c, String titleId) { return of(c).getString(gameKey("lang", titleId), null); }
    static void gameLang(Context c, String titleId, String code) { put(c, gameKey("lang", titleId), code); }

    /** The optional shader update's row (GameSettings) was dismissed for this game at this shader library version (BuildConfig.NX_DMSH_VK_CHAIN): it comes back with the next version */
    static boolean shaderUpdateDismissed(Context c, String titleId, String chain) { return chain.equals(of(c).getString(gameKey("shader_update_dismissed", titleId), "")); }
    static void dismissShaderUpdate(Context c, String titleId, String chain) { put(c, gameKey("shader_update_dismissed", titleId), chain); }
    /** The folded row opened again (GameSettings: a tap on "Shaders: built while playing") */
    static void undismissShaderUpdate(Context c, String titleId) { put(c, gameKey("shader_update_dismissed", titleId), null); }

    static String gameEnv(Context c, String titleId) { return of(c).getString(gameKey("env", titleId), ""); }

    /**
     * Game settings › Shaders while playing (on by default; the game page's shaders row and its Advanced section; Settings › Advanced links DM_VK_LAYER here): off gives
     * the host DM_VK_LAYER=0 (GameActivity), so nothing is built while the game runs, and a game with no shader library is then held back from Play as before (Shaders needed)
     */
    static boolean layerBuild(Context c, String titleId) { return of(c).getBoolean(gameKey("layer_build", titleId), true); }
    static void layerBuild(Context c, String titleId, boolean on) { of(c).edit().putBoolean(gameKey("layer_build", titleId), on).commit(); }

    /** The game's own lines as the shader layer's rules read them (ShaderLibs.layerCovers): with DM_VK_LAYER=0 added while {@link #layerBuild} is off */
    static String layerEnv(Context c, String titleId) {
        String e = gameEnv(c, titleId);
        return layerBuild(c, titleId) ? e : (e.isEmpty() ? "" : e + "\n") + "DM_VK_LAYER=0";
    }

    /** The one-time explanation at the first start of a game that builds its shaders as it plays (MainActivity.launch) was shown */
    static boolean layerExplained(Context c, String titleId) { return of(c).getBoolean(gameKey("layer_explained", titleId), false); }
    static void markLayerExplained(Context c, String titleId) { of(c).edit().putBoolean(gameKey("layer_explained", titleId), true).commit(); }
    static void gameEnv(Context c, String titleId, String text) { put(c, gameKey("env", titleId), text == null || text.trim().isEmpty() ? null : text.trim()); }

    private static void put(Context c, String key, String v) {
        if (v == null) of(c).edit().remove(key).commit();
        else of(c).edit().putString(key, v).commit();
    }

    /**
     * The user clock the next game start gets: "YYYY-MM-DDTHH:MM[:SS]" (the host's DM_TIME), "" = the phone's clock. A DM_TIME or
     * DM_TIME_OFFSET line in env.txt still wins for a run; DM_FIXED_TIME= overrides both (deterministic replays).
     */
    static String timeOverride(Context c) { return of(c).getString("time_override", ""); }
    static void timeOverride(Context c, String v) { put(c, "time_override", v == null || v.isEmpty() ? null : v); }

    /**
     * Folders the user picked (main screen, Folders…), as /storage paths; null = the default. Kept in the app's preferences, so an APK update keeps them (an
     * uninstall does not). "pack_<title ID>": the game's pack folder (pack.tsv and shaders/; default the app's packs/<id> when it holds one, else
     * <game>/../<id>-work/android-pack, Pack.find; the older single-game "pack" key is still read when it holds a pack of that title, Folders.packFor);
     * "save_<title ID>": the game's save folder, given to the host as DM_SAVE (default the app's saves/<id>, AppStorage.save).
     */
    static String folder(Context c, String key) { return of(c).getString("folder_" + key, null); }
    static void folder(Context c, String key, String path) { of(c).edit().putString("folder_" + key, path).commit(); }

    /**
     * The default save folder of versions up to 0.1.0, on shared storage: <Switch2 root>/saves/<id> for the play app, saves-test/<id> for the others, the root
     * being the folder that holds the game folder or the .nup. The default is now the app's own saves/<id> (AppStorage.save); a save found here is copied in once
     * (SaveMigrate, GameActivity.saveDir), and this folder is never changed
     */
    static java.io.File oldSaveDefault(java.io.File game, String id) {
        return new java.io.File(game.getAbsoluteFile().getParentFile(), (BuildConfig.NX_PLAY ? "saves/" : "saves-test/") + id);
    }

    /** The old default save folder whose save was copied into app storage (SaveMigrate), null when none was. Written by the game's process (GameActivity) */
    static String migratedFrom(Context c, String titleId) { return of(c).getString(gameKey("save_migrated", titleId), null); }
    static void migratedFrom(Context c, String titleId, String path) { put(c, gameKey("save_migrated", titleId), path); }

    /** Where a game's save backups go (SaveStore): <Switch2 root>/save-backups/<id>, the root being the game folder's parent, for the play and the test app alike
     *  (each backup's manifest says which save folder it came from) */
    static java.io.File backupsDir(java.io.File game, String id) {
        return new java.io.File(game.getAbsoluteFile().getParentFile(), "save-backups/" + id);
    }

    /**
     * Which build a log or a screenshot came from. Play and release apps: "Asterwake 1.0.6 · 1a50bdafabd2" (the app name, the version up to its "-", the commit);
     * test app: "Asterwake test · int@6a6448d" (the branch without "android-", the commit). "+dirty" follows the commit when the
     * tree had changes. The play app adds " · official" when the release key signed the APK, else " · unofficial build" (Signer). The main screen shows it and it
     * is the first line of every game log ("[nxlaunch] build ...").
     */
    static String buildTag(Context ctx) {
        if ("dev.asterwake.android".equals(ctx.getPackageName()))
            return ctx.getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME + " · " + BuildConfig.NX_COMMIT;
        return Signer.tag(Signer.buildTag(ctx.getString(R.string.app_name), BuildConfig.NX_PLAY, buildId()), BuildConfig.NX_PLAY, signers(ctx));
    }

    private static String[] signers;

    /** The SHA-256 of each certificate that signed this APK (its current signers, not past ones of a rotated key), read once; empty when it cannot be read */
    static synchronized String[] signers(Context ctx) {
        if (signers != null) return signers;
        try {
            android.content.pm.SigningInfo si = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
            android.content.pm.Signature[] sig = si == null ? new android.content.pm.Signature[0] : si.getApkContentsSigners();
            String[] h = new String[sig.length];
            for (int i = 0; i < sig.length; i++) h[i] = Signer.sha256(sig[i].toByteArray());
            signers = h;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            signers = new String[0];
        }
        return signers;
    }

    /** Which key signed this APK, for logs and reports: the signer's SHA-256, first 16 hex digits */
    static String signerId(Context ctx) { return Signer.shortId(signers(ctx)); }

    /** The build identifier alone (Signer.buildId): "launcher-2@4a15067", "0.1 · 6a6448d". Home shows it under its title (the build tag would not fit a phone's width) */
    static String buildId() {
        return Signer.buildId(BuildConfig.NX_PLAY, BuildConfig.VERSION_NAME, BuildConfig.NX_COMMIT, BuildConfig.NX_DIRTY, BuildConfig.NX_BRANCH);
    }

    /** This build's kind (BuildKind.of on BuildConfig): preview, hotfix, critical, major, or "" for a test build */
    static String buildKind() { return BuildKind.of(BuildConfig.VERSION_NAME, BuildConfig.NX_RELEASE_KIND); }
    /** Game settings › Aspect ratio, for a game whose profile has a variant labelled w:h (Profile.aspectVariant; a native 4:3 mod): the label chosen ("4:3"), null = as
     *  shipped (16:9). GameActivity passes DM_PATCH_VARIANT=<variant> and DM_VK_PICTURE_ASPECT=<label>; the pack holds both versions (pack_android.py rewrite_variants) */
    static String aspect(Context c, String titleId) { return of(c).getString(gameKey("aspect", titleId), null); }
    static void aspect(Context c, String titleId, String label) { put(c, gameKey("aspect", titleId), label); }

    // ---- Look: theme, background, UI sounds (Settings › Appearance) ----
    static final String[] THEME_NAMES = {"Follow the system", "Light", "Dark"};
    static final String[] BACKGROUND_NAMES = {"Bananas", "Plain", "My picture"};
    /** The launcher's theme: 0 follows the system, 1 light, 2 dark (NxApp.applyTheme) */
    static int theme(Context c) { return of(c).getInt("ui_theme", 0); }
    static void theme(Context c, int v) { of(c).edit().putInt("ui_theme", v).commit(); }
    /** The launcher's background: 0 drifting bananas (the default), 1 plain, 2 the user's picture (UiLook.backgroundFile) */
    static int background(Context c) { return of(c).getInt("ui_background", 0); }
    static void background(Context c, int v) { of(c).edit().putInt("ui_background", v).commit(); }
    /** The launcher's click and focus sounds (UiSound); on by default */
    static boolean uiSounds(Context c) { return of(c).getBoolean("ui_sounds", true); }
    static void uiSounds(Context c, boolean on) { of(c).edit().putBoolean("ui_sounds", on).commit(); }
    /** Settings › Play with other apps' sound (GameActivity.hostSetup, AudioFocus): false (the default) = a game asks for the audio focus, so its start pauses music or a
     *  video; true = no focus, the game plays beside them and only a phone call interrupts its sound. Read at the game's start */
    static boolean mixAudio(Context c) { return of(c).getBoolean("mix_audio", false); }
    static void mixAudio(Context c, boolean on) { of(c).edit().putBoolean("mix_audio", on).commit(); }
    static boolean uiHaptics(Context c) { return of(c).getBoolean("ui_haptics", true); }
    static void uiHaptics(Context c, boolean on) { of(c).edit().putBoolean("ui_haptics", on).commit(); }

    static long playedMs(Context c, String titleId) { return open(c, "play_time").getLong(titleId, 0); }
    static void addPlayedMs(Context c, String titleId, long ms) {
        SharedPreferences time = open(c, "play_time");
        time.edit().putLong(titleId, time.getLong(titleId, 0) + ms).commit();
    }
    /** Test builds: Home shows sample games (MainActivity.refreshDemo) */
    static boolean demoGames(Context c) { return of(c).getBoolean("demo_games", false); }
    static void demoGames(Context c, boolean on) { of(c).edit().putBoolean("demo_games", on).commit(); }
}
