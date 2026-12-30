// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale;

import android.content.Intent;
import android.os.Bundle;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowManager;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.love2d.android.GameActivity;

/**
 * The engine, in its own ":game" process. Beyond stock GameActivity it:
 *
 *  1. Boots the installed game directly from private storage. Stock
 *     GameActivity would ask for READ_EXTERNAL_STORAGE before opening any
 *     file:// path, which this app neither needs nor declares.
 *  2. Asks for a Steam Cloud push when the game goes to the background or
 *     exits, and while playing whenever a save file settles.
 *  3. Launching the app while the game runs just brings it forward. Stock
 *     onNewIntent restarts the engine, which would throw away the live game.
 *  4. Ends its process when the game quits, and brings the launcher back.
 *     LÖVE cannot start a second time inside a process ("Failed to initialize
 *     filesystem: already initialized"), which is why the engine has a
 *     process of its own: the launcher survives the game.
 *  5. Picks the display mode: highest refresh rate, or 60 Hz to save power.
 *  6. Shows the companion panel on a second screen (see CompanionPanel).
 *
 * Written in Java because it touches GameActivity's protected static field.
 */
public class BalatroActivity extends GameActivity {
    private static final String TAG = "BalatroSteam";
    public static final String EXTRA_GAME_PATH = "dev.balatroroyale.GAME_PATH";

    /** Quiet time after the last save write before pushing. */
    private static final long PUSH_SETTLE_MS = 20_000;

    /** False on the bounce-to-setup path, where nothing was started. */
    private boolean booted;

    /** Run info and tools on a second screen, when the device has one. */
    private CompanionPanel companion;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<FileObserver> saveWatchers = new ArrayList<>();
    private final Runnable pushNow = () -> SyncReceiver.requestPush(getApplicationContext(), 0);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (getIntent() == null || getIntent().getStringExtra(EXTRA_GAME_PATH) == null) {
            // Restored or started without going through the launcher (and so
            // without the cloud pull): go back through it.
            Log.i(TAG, "started without a game path; routing through the launcher");
            super.onCreate(savedInstanceState);
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        ensureSaveParentDir();
        booted = true;
        Strings.INSTANCE.init(this);
        Settings settings = new Settings(this);
        if (settings.getMods() && Mods.INSTANCE.getSupported()) {
            // Lovely starts with the first Lua state only when this is set,
            // so it has to be in place before the engine starts.
            java.io.File mods = Mods.INSTANCE.dir(this);
            mods.mkdirs();
            try {
                android.system.Os.setenv("LOVELY_MOD_DIR", mods.getAbsolutePath(), true);
                Log.i(TAG, "mods on: " + mods);
            } catch (android.system.ErrnoException e) {
                Log.w(TAG, "couldn't turn mods on", e);
            }
        }
        if (settings.getCompanion()) {
            // Before the engine starts, so the game finds the panel's port.
            companion = new CompanionPanel(this);
            companion.start();
        }
        super.onCreate(savedInstanceState);
        chooseDisplayMode(settings.getCap60());
        watchSaves();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        if (booted) {
            Log.i(TAG, "already running; resuming instead of restarting the engine");
            return;
        }
        super.onNewIntent(intent);
    }

    @Override
    protected void handleIntent(Intent intent) {
        String path = intent != null ? intent.getStringExtra(EXTRA_GAME_PATH) : null;
        if (path != null && new File(path).isFile()) {
            gamePath = path;
            storagePermissionUnnecessary = true;
            Log.i(TAG, "booting " + path);
            return;
        }
        super.handleIntent(intent);
    }

    private boolean launcherShown;

    /**
     * The game quit (Balatro's Quit, the pause menu's Quit to Launcher, or
     * Back from the main menu): show the launcher right away. Waiting for
     * onDestroy costs over a second of teardown on a blank screen.
     */
    private void showLauncher() {
        if (launcherShown) return;
        launcherShown = true;
        startActivity(new Intent(this, SetupActivity.class)
                .putExtra(SetupActivity.EXTRA_FROM_GAME, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    // Any button or touch in the game counts as activity for the panel's
    // dimming, even when it changes nothing the panel shows.
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (companion != null) companion.userActivity();
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (companion != null) companion.userActivity();
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (companion != null) companion.userActivity();
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (companion != null) companion.show();
    }

    @Override
    protected void onStop() {
        // Home or another app in front: the panel would otherwise stay on the
        // second screen over whatever that app (or the home screen) shows there.
        if (companion != null) companion.hide();
        super.onStop();
    }

    /**
     * SDL asks for an orientation when it creates the window, and for a
     * resizable window (the game patch makes it resizable so the canvas
     * matches the screen) it asks for FULL_SENSOR: the game then turns to
     * portrait when the device does. Keep the manifest's landscape instead.
     */
    @Override
    public void setRequestedOrientation(int requestedOrientation) {
        Log.i(TAG, "ignoring requested orientation " + requestedOrientation + "; staying landscape");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (booted && isFinishing()) showLauncher();
        if (booted) {
            handler.removeCallbacks(pushNow);
            SyncReceiver.requestPush(getApplicationContext());
        }
    }

    @Override
    protected void onDestroy() {
        if (!booted) {
            super.onDestroy();
            return;
        }
        for (FileObserver o : saveWatchers) o.stopWatching();
        if (companion != null) companion.stop();
        handler.removeCallbacks(pushNow);
        SyncReceiver.requestPush(getApplicationContext());
        Bridge.INSTANCE.portFile(this).delete();
        if (isFinishing()) showLauncher();
        super.onDestroy();
        Process.killProcess(Process.myPid());
    }

    /**
     * Push while playing too, not only on pause: Balatro writes save.jkr
     * after every round and shop. Debounced so a burst of writes is one push.
     */
    private void watchSaves() {
        File root = Game.INSTANCE.saveDir(this);
        List<File> dirs = new ArrayList<>();
        dirs.add(root);
        for (int i = 1; i <= 3; i++) dirs.add(new File(root, String.valueOf(i)));
        for (File dir : dirs) {
            if (!dir.isDirectory() && !dir.mkdirs()) continue;
            FileObserver o = new FileObserver(dir.getPath(), FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO) {
                @Override
                public void onEvent(int event, String name) {
                    if (name == null || !name.endsWith(".jkr") || name.equals("settings.jkr")) return;
                    handler.removeCallbacks(pushNow);
                    handler.postDelayed(pushNow, PUSH_SETTLE_MS);
                }
            };
            o.startWatching();
            saveWatchers.add(o);
        }
    }

    /** Same resolution, highest refresh rate (or the one closest to 60 Hz). */
    @SuppressWarnings("deprecation")
    private void chooseDisplayMode(boolean cap60) {
        try {
            Display d = getWindowManager().getDefaultDisplay();
            Display.Mode cur = d.getMode();
            Display.Mode best = null;
            for (Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() != cur.getPhysicalWidth() || m.getPhysicalHeight() != cur.getPhysicalHeight()) continue;
                if (best == null) { best = m; continue; }
                float r = m.getRefreshRate(), b = best.getRefreshRate();
                boolean better = cap60 ? Math.abs(r - 60f) < Math.abs(b - 60f) : r > b;
                if (better) best = m;
            }
            if (best != null) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = best.getModeId();
                lp.preferredRefreshRate = best.getRefreshRate();
                getWindow().setAttributes(lp);
                Log.i(TAG, "display mode " + best.getRefreshRate() + " Hz");
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "could not choose a display mode", e);
        }
    }

    /**
     * LÖVE creates save/<identity> with a non-recursive mkdir. Make sure the
     * "save" parent exists so a fresh install can always save.
     */
    private void ensureSaveParentDir() {
        File dir = Game.INSTANCE.saveDir(this).getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "could not create " + dir);
        }
    }
}
