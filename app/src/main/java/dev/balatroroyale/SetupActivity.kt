// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.balatroroyale.Ui.dp
import dev.balatroroyale.Ui.field
import dev.balatroroyale.Ui.primaryButton
import dev.balatroroyale.Ui.row
import dev.balatroroyale.Ui.secondaryButton
import dev.balatroroyale.Ui.section
import dev.balatroroyale.Ui.text
import dev.balatroroyale.steam.CloudSaves
import dev.balatroroyale.steam.SteamDownload
import dev.balatroroyale.steam.SteamSession
import dev.balatroroyale.steam.SyncStatus
import dev.balatroroyale.steam.TokenStore
import `in`.dragonbra.javasteam.enums.EResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The launcher (main process; the game runs in ":game"). Home shows Play and
 * the tools: Steam Cloud, the installed game, saves, settings. Other screens
 * (download, sign-in, sync, confirmations) replace home and Back returns to it.
 *
 * The class keeps its old name: home-screen shortcuts point at it.
 */
class SetupActivity : ComponentActivity() {
    private val tag = "BalatroSteam"
    private lateinit var content: FrameLayout
    private lateinit var swirl: SwirlView
    private var job: Job? = null
    private var onHome = false
    private val prefs by lazy { getSharedPreferences("setup", MODE_PRIVATE) }
    private val tokens by lazy { TokenStore(this) }
    private val settings by lazy { Settings(this) }

    /** Set while a confirm press is turning touch mode off; see dispatchKeyEvent. */
    private var confirmDownInTouchMode = false
    private var leftScrollView: ScrollView? = null
    private var rightScrollView: ScrollView? = null
    private var pendingLeftAnchor: Pair<Int, Int>? = null
    private var pendingRightAnchor: Pair<Int, Int>? = null
    private var languageChip: TextView? = null

    private val pickGame = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) installFromFile(uri) else showHome()
    }
    private val pickRestore = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) restoreSaves(uri) else showHome()
    }
    private val pickMod = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) installMod(uri) else showHome()
    }
    private val pickBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) backupSaves(uri) else showHome()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Strings.init(this)
        // The manifest's short "Royale" is for the icon grid; the app switcher gets the full name.
        @Suppress("DEPRECATION")
        setTaskDescription(android.app.ActivityManager.TaskDescription("Balatro Royale"))
        swirl = SwirlView(this, Themes.get(settings.theme), 30, settings.movingBackground)
        Themes.applyToSplash(this, settings.theme)
        lifecycleScope.launch(Dispatchers.IO) { Housekeeping.run(this@SetupActivity) }
        content = FrameLayout(this)
        setContentView(FrameLayout(this).apply {
            addView(swirl)
            addView(content)
        })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    onHome -> finish()
                    // Mid sync: let it finish, then show the launcher instead of the game.
                    pulling -> toLauncherAfterPull()
                    else -> { job?.cancel(); showHome() }
                }
            }
        })

        fromGame = intent.getBooleanExtra(EXTRA_FROM_GAME, false)
        when {
            // Icon tapped while the game runs: bring it back. Pulling saves
            // now would write under the live game. (Just after a quit the old
            // game process may still be dying, hence fromGame.)
            gameRunning() -> startGame(null)
            !fromGame && settings.startDirectly && Game.isInstalled(this) -> play()
            else -> showHome()
        }
    }

    /**
     * A pad's A and B work like Select and Back. Android maps them only
     * through a pad's key layout, which not every handheld ships. And the
     * first press in touch mode only leaves touch mode; a confirm press there
     * clicks the focused control too, so it never takes two presses.
     */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_DPAD_CENTER
            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
            else -> e.keyCode
        }
        val event = if (code == e.keyCode) e else KeyEvent(
            e.downTime, e.eventTime, e.action, code, e.repeatCount,
            e.metaState, e.deviceId, e.scanCode, e.flags, e.source,
        )
        // Text fields handle Enter themselves (next field, or submit).
        val confirm = (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) &&
            currentFocus !is EditText
        if (confirm && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && window.decorView.isInTouchMode) {
            confirmDownInTouchMode = true
        } else if (confirm && e.action == KeyEvent.ACTION_UP && confirmDownInTouchMode) {
            confirmDownInTouchMode = false
            currentFocus?.performClick()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // --- home -------------------------------------------------------------------

    private fun showHome() {
        job = null
        val installed = Game.isInstalled(this)
        val linked = tokens.load()
        val restoreLeft = pendingLeftAnchor
        val restoreRight = pendingRightAnchor
        pendingLeftAnchor = null
        pendingRightAnchor = null

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(16), dp(16), dp(16))
            val icon = if (resources.configuration.screenHeightDp < 420) 72 else 112
            addView(ImageView(context).apply { setImageResource(applicationInfo.icon) }, LinearLayout.LayoutParams(dp(icon), dp(icon)))
            addView(text("Balatro Royale", 30f, bold = true), lp(top = 8))
            // Game version and Steam account on their own lines: a long account name would wrap mid-line.
            addView(text(homeStatus(installed, linked?.accountName), 14f, Ui.TEXT_DIM).apply { setLineSpacing(0f, 1.15f) }, lp(top = 4))
        }
        val primary: View
        if (installed) {
            primary = primaryButton(if (gameRunning()) "Resume" else "Play") { play() }
            left.addView(primary, lp(match = true, top = 24))
        } else {
            primary = primaryButton("Download from Steam") {
                if (tokens.isLinked()) downloadFromSteam() else showQrSignIn(then = ::downloadFromSteam)
            }
            left.addView(primary, lp(match = true, top = 24))
            left.addView(text("Needs a Steam account that owns Balatro. About 55 MB.", 13f, Ui.TEXT_FAINT), lp(top = 6))
            left.addView(secondaryButton("Choose a file on this device") { pickGame.launch(arrayOf("*/*")) }, lp(match = true, top = 12))
            left.addView(text("Balatro.exe, a zip of Balatro.app, or Balatro.love.", 13f, Ui.TEXT_FAINT), lp(top = 6))
        }
        Updater.available(this)?.let { r ->
            left.addView(secondaryButton(t("Update to %s", r.version), Ui.GOLD) { showUpdate(r) }, lp(match = true, top = 12))
        }
        left.addView(secondaryButton("Exit", Ui.TEXT_DIM) { finishAndRemoveTask() }, lp(width = dp(140), top = 16))

        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(16), dp(24), dp(16))
            addView(cloudSection(linked?.accountName), lp(match = true))
            if (installed) addView(gameSection(linked != null), lp(match = true, top = 12))
            addView(savesSection(), lp(match = true, top = 12))
            addView(settingsSection(), lp(match = true, top = 12))
            if (installed) addView(graphicsSection(), lp(match = true, top = 12))
            if (hasSecondScreen()) addView(secondScreenSection(), lp(match = true, top = 12))
            if (installed || hasSecondScreen()) addView(accessibilitySection(installed), lp(match = true, top = 12))
            addView(modsSection(), lp(match = true, top = 12))
            addView(aboutSection(), lp(match = true, top = 12))
            addView(text(t("App version %s · plays your own copy of Balatro; contains no game data.", appVersion()), 12f, Ui.TEXT_FAINT), lp(match = true, top = 12))
        }
        val leftScroll = ScrollView(this).apply { isFillViewport = true; addView(left) }
        val rightScroll = ScrollView(this).apply { isFillViewport = true; addView(tools) }
        leftScrollView = leftScroll
        rightScrollView = rightScroll
        restoreLeft?.let { restoreScroll(leftScroll, it) }
        restoreRight?.let { restoreScroll(rightScroll, it) }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // Scrolls too: short landscape phones can't fit icon, title and buttons.
            addView(leftScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.42f))
            addView(rightScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.58f))
        }
        // Always-visible language switch: cycles Follow device / 简体中文 / English.
        val chip = secondaryButton(launcherLanguageLabel(), Ui.TEXT_DIM) { cycleLauncherLanguage() }.apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            contentDescription = t("Launcher language")
        }
        languageChip = chip
        val root = FrameLayout(this).apply {
            addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(chip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                setMargins(dp(14), dp(10), 0, 0)
            })
        }
        show(root, home = true, focus = primary)
        Updater.takeError(this)?.let { notice("Update didn't install", it) }
        if (Updater.due(this)) lifecycleScope.launch {
            val found = runCatching { Updater.check(this@SetupActivity) }
                .onFailure { Log.i(tag, "update check: ${it.message}") }.getOrNull()
            if (found != null && onHome) showHome()
        }
    }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""

    private fun launcherLanguageLabel(): String = when (settings.launcherLanguage) {
        Strings.ZH_CN -> "中文"
        Strings.EN -> "EN"
        else -> t("Follow device")
    }

    private fun cycleLauncherLanguage() {
        val order = listOf("", Strings.ZH_CN, Strings.EN)
        val next = order[(order.indexOf(settings.launcherLanguage).coerceAtLeast(0) + 1) % order.size]
        val before = Strings.current()
        settings.launcherLanguage = next
        Strings.init(this)
        if (Strings.current() == before) {
            // Same language (e.g. Follow device in Chinese -> 简体中文): only the
            // chip's label changes, so update it in place instead of rebuilding
            // the whole screen and flashing a frame.
            languageChip?.text = launcherLanguageLabel()
            return
        }
        pendingLeftAnchor = scrollAnchor(leftScrollView)
        pendingRightAnchor = scrollAnchor(rightScrollView)
        showHome()
    }

    /** The column child at the top of [scroll] and the offset inside it (language-independent anchor). */
    private fun scrollAnchor(scroll: ScrollView?): Pair<Int, Int>? {
        val column = scroll?.getChildAt(0) as? ViewGroup ?: return null
        val y = scroll.scrollY
        for (i in 0 until column.childCount) {
            val child = column.getChildAt(i)
            if (child.visibility == View.GONE) continue
            if (child.bottom > y) return i to (y - child.top)
        }
        return null
    }

    /** Scrolls [scroll] back to the child recorded by [scrollAnchor] once the new layout exists. */
    private fun restoreScroll(scroll: ScrollView, anchor: Pair<Int, Int>) {
        scroll.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val observer = scroll.viewTreeObserver
                if (!observer.isAlive) return
                observer.removeOnGlobalLayoutListener(this)
                val column = scroll.getChildAt(0) as? ViewGroup ?: return
                val child = column.getChildAt(anchor.first) ?: return
                scroll.scrollTo(0, (child.top + anchor.second).coerceAtLeast(0))
            }
        })
    }

    private fun homeStatus(installed: Boolean, account: String?): String {
        val game = if (installed) GameInstaller.installedVersion(this)?.let { t("Game version %s", it) } ?: t("Game installed") else t("Game not installed")
        return if (account != null) "$game\n" + t("Steam: %s", account) else game
    }

    private fun cloudSection(account: String?) = section("Steam Cloud", Ui.BLUE).apply {
        if (account == null) {
            addView(row("Sign in with Steam", "Keep runs and unlocks in sync with your PC and other devices.") {
                prefs.edit().putBoolean(KEY_CLOUD_ASKED, true).apply()
                showQrSignIn(then = ::showHome)
            }.first)
            return@apply
        }
        val last = SyncStatus.lastOk(this@SetupActivity)
        val detail = SyncStatus.lastError(this@SetupActivity)?.let { t("Last sync failed: %s", it) }
            ?: when {
                last <= 0 -> t("Not synced yet")
                System.currentTimeMillis() - last < DateUtils.MINUTE_IN_MILLIS -> t("Synced just now")
                else -> t("Last synced %s", Strings.ago(last))
            }
        addView(row("Sync now", Mods.cloudNote(this@SetupActivity) ?: detail) { syncNow() }.first)
        addView(row("Sync history", "Every upload and download, file by file, with what this device and the cloud had.") {
            showSyncHistory()
        }.first)
        val conflicts = SyncStatus.conflicts(this@SetupActivity)
        if (conflicts > 0) addView(row(
            if (conflicts == 1) t("1 conflicting save kept") else t("%s conflicting saves kept", conflicts),
            "When this device and the cloud both changed, the older copy was kept in the app's backups.",
            value = "Dismiss",
        ) { SyncStatus.clearConflicts(this@SetupActivity); showHome() }.first)
        addView(row(t("Sign out of %s", account), "Saves stay on this device.", titleColor = Ui.TEXT) {
            confirm("Sign out of Steam?", "Saves stay on this device. Cloud sync stops until you sign in again.", "Sign out") {
                tokens.clear()
                lifecycleScope.launch { SteamSession.disconnect() }
                showHome()
            }
        }.first)
    }

    private fun showSyncHistory() = task("Sync history") {
        val lines = dev.balatroroyale.steam.SyncLog.latest(this@SetupActivity, 120)
        addView(text("Newest first. \"device\", \"base\" and \"cloud\" are short fingerprints of each file: what's on this device, what it last synced, and what Steam Cloud had. Matching fingerprints mean identical files.",
            14f, Ui.TEXT_DIM, center = false), lp(width = readWidth(), top = 8))
        addView(text(if (lines.isEmpty()) t("Nothing synced yet.") else lines.joinToString("\n"), 12f, Ui.TEXT, center = false).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }, lp(width = readWidth(), top = 12))
        addView(primaryButton("Back") { showHome() }, lp(width = dp(240), top = 20))
    }

    private fun gameSection(linked: Boolean) = section("Game", Ui.GOLD).apply {
        if (linked) addView(row("Repair from Steam", "Download a fresh copy of the game. Saves are kept.") {
            downloadFromSteam()
        }.first)
        addView(row("Reinstall from a file", "Balatro.exe, a zip of Balatro.app, or Balatro.love.") {
            pickGame.launch(arrayOf("*/*"))
        }.first)
        addView(row("Re-apply Android fixes", "Rebuilds the app's patch in the installed game.") { repatch() }.first)
        addView(row("Delete game files", "Removes the installed game. Saves are kept.", titleColor = Ui.RED) {
            confirm("Delete the game files?", "Your saves stay. You can download or install the game again from here.", "Delete") {
                busy("Deleting…")
                lifecycleScope.launch { GameInstaller.uninstall(this@SetupActivity); showHome() }
            }
        }.first)
    }

    private fun savesSection() = section("Saves", Ui.GREEN).apply {
        val has = SaveTools.hasSaves(this@SetupActivity)
        if (has) addView(row("Back up saves to a file", "A zip of every profile and your settings.") {
            pickBackup.launch(SaveTools.suggestedName())
        }.first)
        addView(row("Restore saves from a file", "A backup from here, or a zip of %AppData%\\Balatro from a PC.") {
            pickRestore.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }.first)
        if (has) addView(row("Delete saves on this device", deleteDetail(), titleColor = Ui.RED) {
            confirm("Delete the saves on this device?", t("%s A copy is kept in the app's backups.", deleteDetail()), "Delete saves") {
                busy("Deleting…")
                lifecycleScope.launch { SaveTools.deleteLocal(this@SetupActivity); showHome() }
            }
        }.first)
    }

    private fun deleteDetail() =
        if (tokens.isLinked()) t("Steam Cloud keeps its copy; it comes back at the next sync.")
        else t("They are not in Steam Cloud, so this cannot be undone from here.")

    private fun settingsSection() = section("Settings", Ui.RED).apply {
        toggle("Open the game straight away", "Skip this screen on launch. Quitting the game still brings you here.",
            { settings.startDirectly }, { settings.startDirectly = it })
        toggle("Skip the intro", "Go straight to the title menu.", { settings.skipIntro }, { settings.skipIntro = it })
        toggle("B opens the pause menu", "During a run, B opens Options when no cards are selected and no menu is open.",
            { settings.bPausesGame }, { settings.bPausesGame = it })
        toggle("Sync messages in game", "Notes at startup and when you sync by hand. Automatic saves to the cloud stay quiet.",
            { settings.syncToasts }, { settings.syncToasts = it })
        toggle("Limit to 60 Hz", "Runs the screen at 60 Hz to save battery. Off: the display's highest rate.",
            { settings.cap60 }, { settings.cap60 = it })
        cycle("Theme", "Colours here and on the second screen. OLED black: true black, for OLED screens.",
            Themes.ALL.map { t(it.name) }, { settings.theme }, {
                settings.theme = it
                Themes.applyToSplash(this@SetupActivity, it)
                swirl.theme = Themes.get(it)
            })
        toggle("Moving background", "The swirl turns slowly. On the second screen it moves only a few times a second and stops while the screen is dimmed. Off: it stays still.",
            { settings.movingBackground }, {
                settings.movingBackground = it
                swirl.animate = it
            })
    }

    /** Balatro's own Options > Settings > Graphics, plus the simple shader. */
    private fun graphicsSection() = section("Graphics", Ui.BLUE).apply {
        val g = settings.graphics(this@SetupActivity)
        var shadows = g.shadows; var smoothing = g.smoothing; var crt = g.crt; var bloom = g.bloom
        toggle("Shadows", "Shadows under cards and buttons.", { shadows }, { shadows = it; settings.setGraphics(shadows = it) })
        toggle("Pixel art smoothing", "Smooths the pixel art. Off: sharp pixels.", { smoothing }, { smoothing = it; settings.setGraphics(smoothing = it) })
        lateinit var crtValue: TextView
        val (crtRow, v) = row("CRT", "The game's scanlines, screen curve and colour fringing. Steps through Off, 25, 50, 70 (the game's default) and 100.", value = crtLabel(crt)) {
            crt = CRT_STEPS.firstOrNull { it > crt } ?: 0
            settings.setGraphics(crt = crt)
            crtValue.text = crtLabel(crt)
        }
        crtValue = v
        v.setTextColor(Ui.GOLD)
        addView(crtRow)
        toggle("CRT bloom", "A glow around bright parts of the picture. Needs CRT above 0.", { bloom }, { bloom = it; settings.setGraphics(bloom = it) })
        toggle("Simple screen shader", "Fixes a black oval or half-black screen on some phones, such as Pixel 6 and later. Turns off the CRT effects above; otherwise the picture looks the same as CRT at 0.",
            { settings.simpleShader }, { settings.simpleShader = it })
        addView(text(
            if (hasSecondScreen()) t("The same settings as the game's Options > Settings > Graphics. Changes here apply the next time the game starts; while playing, use Settings in the second screen's ⋯ menu.")
            else t("The same settings as the game's Options > Settings > Graphics. Changes here apply the next time the game starts."),
            13f, Ui.TEXT_FAINT, center = false).apply {
            setPadding(dp(14), dp(4), dp(14), dp(8))
        })
    }

    private fun crtLabel(v: Int) = if (v <= 0) t("Off") else "$v"

    private fun secondScreenSection() = section("Second screen", Ui.GOLD).apply {
        toggle("Run info on the second screen",
            "Your poker hands, what's left to draw, and your jokers, consumables and vouchers. The \u22EF button has sync, speed and quit.",
            { settings.companion }, { settings.companion = it })
        cycle("Poker hands", "Full: levels, times played, chips and mult. Compact: no chips and mult, so cards get more of the width. Off: no hands; the draw pile sits above your cards.",
            Settings.PANEL_HANDS.map { t(it) }, { settings.panelHands }, { settings.panelHands = it })
        toggle("Card descriptions", "What each joker and consumable does. Off: names only, so more fit.",
            { settings.panelDescriptions }, { settings.panelDescriptions = it })
        toggle("Dim when idle", "Darkens the second screen after a minute with nothing new. A tap or any change in the game wakes it.",
            { settings.panelDim }, { settings.panelDim = it })
        toggle("CRT look", "Scanlines and darker corners, as strong as the game's own CRT setting.",
            { settings.panelCrt }, { settings.panelCrt = it })
        addView(text("Changes apply the next time the game starts. This section only appears when a second display is connected; on a phone with one screen the game plays as usual, in landscape, without the panel.", 13f, Ui.TEXT_FAINT, center = false).apply {
            setPadding(dp(14), dp(4), dp(14), dp(8))
        })
    }

    private fun accessibilitySection(installed: Boolean) = section("Accessibility", Ui.BLUE).apply {
        if (installed) {
            // The game's own options from Options > Settings > Game, sent at the next start.
            val g = settings.graphics(this@SetupActivity)
            var contrast = g.contrast; var motion = g.motion; var shake = g.shake
            toggle("High contrast cards", "Brighter, easier to tell apart suit colours.", { contrast }, { contrast = it; settings.setGraphics(contrast = it) })
            toggle("Reduced motion", "Less wobble, tilt and bouncing text, and no screenshake.", { motion }, { motion = it; settings.setGraphics(motion = it) })
            lateinit var shakeValue: TextView
            val (shakeRow, v) = row("Screenshake", "How much the screen shakes on big scores. Steps through Off, 25, 50 (the game's default), 75 and 100.", value = crtLabel(shake)) {
                shake = SHAKE_STEPS.firstOrNull { it > shake } ?: 0
                settings.setGraphics(shake = shake)
                shakeValue.text = crtLabel(shake)
            }
            shakeValue = v
            v.setTextColor(Ui.GOLD)
            addView(shakeRow)
        }
        if (hasSecondScreen()) cycle("Larger second-screen text",
            "Bigger text on the second screen. To make room, the draw pile is hidden, and Extra large also uses the Compact poker hands. Experimental: some layouts may not fit perfectly.",
            Settings.LARGER_TEXT.map { t(it.first) }, { settings.panelLarger }, { settings.panelLarger = it })
    }

    private fun aboutSection() = section("About", Ui.GREEN).apply {
        addView(row("Licences and credits", "Balatro Royale is free software under the GNU GPL. The projects it's built on, and their licences.") {
            showCredits()
        }.first)
        addView(row("Source code", SOURCE_URL.removePrefix("https://")) { openLink(SOURCE_URL) }.first)
        val update = Updater.available(this@SetupActivity)
        if (update != null) addView(row(t("Update to %s", update.version), t("You have %s. See what's new and install it.", appVersion()),
            titleColor = Ui.GOLD) { showUpdate(update) }.first)
        else addView(row("Check for updates", lastChecked()) { checkForUpdates() }.first)
        toggle("Check for updates automatically", "Once a day, from the project's GitHub releases. Nothing installs without asking you.",
            { Updater.isAuto(this@SetupActivity) }, { Updater.setAuto(this@SetupActivity, it) })
    }

    private fun lastChecked(): String {
        val checked = Updater.lastCheck(this)
        val whenText = if (checked <= 0) t("Not checked yet.") else t("Last checked %s.", Strings.ago(checked))
        return t("You have %s. %s", appVersion(), whenText)
    }

    private fun checkForUpdates() {
        busy("Checking for updates…")
        job = lifecycleScope.launch {
            try {
                val r = Updater.check(this@SetupActivity)
                if (r != null) showUpdate(r) else notice("You're up to date", t("Balatro Royale %s is the latest version.", appVersion()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice("Couldn't check for updates", e.message ?: "No connection to GitHub.")
            }
        }
    }

    private fun showUpdate(r: Updater.Release): Unit = task(t("Balatro Royale %s", r.version)) {
        val size = if (r.apkSize > 0) " · " + android.text.format.Formatter.formatShortFileSize(context, r.apkSize) else ""
        addView(text(t("You have %s%s", appVersion(), size), 14f, Ui.TEXT_DIM), lp(top = 4))
        if (r.notes.isNotBlank()) addView(text(Legal.plain(r.notes), 14f, Ui.TEXT, center = false).apply {
            setTextIsSelectable(true)
        }, lp(width = readWidth(), top = 12))
        addView(text("Your saves, game files and settings stay as they are.", 13f, Ui.TEXT_FAINT), lp(top = 12))
        addView(primaryButton("Download and install") { downloadUpdate(r) }, lp(width = dp(320), top = 16))
        addView(secondaryButton("Later") { showHome() }, lp(width = dp(320), top = 12))
    }

    private fun downloadUpdate(r: Updater.Release) {
        if (gameRunning()) {
            notice("Quit the game first", "Updating replaces the app, so the game has to be closed. Quit it from the pause menu, then try again.")
            return
        }
        lateinit var bar: ProgressBar
        lateinit var status: TextView
        task(t("Downloading %s", r.version)) {
            bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
            addView(bar, lp(width = dp(360), top = 16))
            status = text("Starting…", 14f, Ui.TEXT_DIM)
            addView(status, lp(top = 8))
            addView(secondaryButton("Cancel") { job?.cancel(); showHome() }, lp(width = dp(240), top = 16))
        }
        job?.cancel()
        job = lifecycleScope.launch {
            try {
                val apk = Updater.download(this@SetupActivity, r) { done, total ->
                    runOnUiThread {
                        if (total > 0) bar.progress = (done * 1000 / total).toInt()
                        val doneText = android.text.format.Formatter.formatShortFileSize(this@SetupActivity, done)
                        status.text = if (total > 0) t("%s of %s", doneText,
                            android.text.format.Formatter.formatShortFileSize(this@SetupActivity, total)) else doneText
                    }
                }
                installUpdate(r, apk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(tag, "update download failed", e)
                notice("Download failed", e.message ?: "No connection to GitHub.")
            }
        }
    }

    private fun installUpdate(r: Updater.Release, apk: java.io.File) {
        if (!Updater.canInstall(this)) {
            task("Allow updates") {
                addView(text("Android asks you, once, to let this app install its updates. In the settings that open, turn on \"Allow from this source\" for Royale, come back, and press Install.", 16f, Ui.TEXT_DIM), lp(width = dp(520), top = 8))
                addView(primaryButton("Open settings") {
                    runCatching {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    }
                }, lp(width = dp(320), top = 20))
                addView(secondaryButton("Install") { installUpdate(r, apk) }, lp(width = dp(320), top = 12))
                addView(secondaryButton("Later") { showHome() }, lp(width = dp(320), top = 12))
            }
            return
        }
        busy(t("Installing %s…", r.version))
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { Updater.install(this@SetupActivity, apk) }
                // Android shows its own confirmation; the app restarts on the new version.
                task(t("Installing %s", r.version)) {
                    addView(text("Confirm in Android's installer. Balatro Royale closes while it updates; open it again afterwards.",
                        16f, Ui.TEXT_DIM), lp(width = dp(520), top = 8))
                    addView(secondaryButton("Back") { showHome() }, lp(width = dp(240), top = 20))
                }
            } catch (e: Exception) {
                Log.w(tag, "update install failed", e)
                notice("Update didn't install", e.message ?: "Android's installer refused it.")
            }
        }
    }

    /** Width for long text: 720dp, or the screen less its margins on small screens. */
    private fun readWidth() = minOf(dp(720), resources.displayMetrics.widthPixels - dp(64))

    private fun openLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { notice("No browser", url) }
    }

    private fun legal(name: String): String =
        runCatching { assets.open("legal/$name").bufferedReader().use { it.readText() } }.getOrDefault("")

    private fun showCredits(): Unit = task("Licences and credits") {
        addView(text(Legal.plain(legal("NOTICE.md")), 14f, Ui.TEXT, center = false).apply {
            setTextIsSelectable(true)
        }, lp(width = readWidth(), top = 8))
        addView(text("Licence texts", 18f, bold = true), lp(top = 20))
        val files = listOf("LICENSE") + assets.list("legal/licenses").orEmpty().sorted().map { "licenses/$it" }
        val list = section("", Ui.GREEN)
        files.forEach { f ->
            val name = if (f == "LICENSE") "Balatro Royale: GNU GPL version 3" else Legal.title(f)
            list.addView(row(name, "") { showLicence(name, f) }.first)
        }
        addView(list, lp(width = readWidth(), top = 8))
        addView(primaryButton("Back") { showHome() }, lp(width = dp(240), top = 20))
    }

    private fun showLicence(name: String, file: String): Unit = task(name) {
        addView(text(legal(file), 12f, Ui.TEXT, center = false).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }, lp(width = readWidth(), top = 12))
        addView(primaryButton("Back") { showCredits() }, lp(width = dp(240), top = 20))
    }

    /** A row whose value steps through [options] on each press. */
    private fun LinearLayout.cycle(title: String, detail: String, options: List<String>, get: () -> Int, set: (Int) -> Unit) {
        lateinit var value: TextView
        val (r, v) = row(title, detail, value = options[get().coerceIn(options.indices)]) {
            set((get().coerceIn(options.indices) + 1) % options.size)
            value.text = options[get()]
        }
        value = v
        v.setTextColor(Ui.GOLD)
        addView(r)
    }

    private fun hasSecondScreen() = getSystemService(android.hardware.display.DisplayManager::class.java)
        .getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        .any { it.displayId != android.view.Display.DEFAULT_DISPLAY }

    private fun LinearLayout.toggle(title: String, detail: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        lateinit var value: TextView
        val (r, v) = row(title, detail, value = Ui.onOff(get())) {
            set(!get())
            value.text = Ui.onOff(get())
            value.setTextColor(if (get()) Ui.GOLD else Ui.TEXT_DIM)
        }
        value = v
        v.setTextColor(if (get()) Ui.GOLD else Ui.TEXT_DIM)
        addView(r)
    }

    private fun modsSection() = section("Mods", Ui.BLUE).apply {
        if (!Mods.supported) {
            addView(row("Not on this device", "Mods need a 64-bit Android device.", value = null, onClick = null).first)
            return@apply
        }
        addView(row("Load mods", "Starts Lovely, the standard Balatro mod loader, with the game. Off: the game runs as it came.",
            value = Ui.onOff(settings.mods)) { if (settings.mods) turnModsOff() else turnModsOn() }
            .also { it.second.setTextColor(if (settings.mods) Ui.GOLD else Ui.TEXT_DIM) }.first)
        if (tokens.isLinked()) addView(row("Steam Cloud with mods", "Whether saves sync while mods are on. Press to see what each choice risks.",
            value = CLOUD_CHOICES[settings.modsCloud.let { if (it < 0) Mods.CLOUD_PAUSE else it }]) {
            chooseModsCloud { showHome() }
        }.also { it.second.setTextColor(Ui.GOLD) }.first)
        addView(row("Add a mod from a zip", "Most mods start with Steamodded: download its zip, then add it here.") {
            pickMod.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }.first)
        addView(row("Get Steamodded", "Opens its releases page on GitHub. Steamodded and other mods are separate projects, not part of this app.") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(STEAMODDED_RELEASES))) }
                .onFailure { notice("No browser", t("Download it from %s on another device and copy the zip over.", STEAMODDED_RELEASES)) }
        }.first)
        for (name in Mods.installed(this@SetupActivity)) {
            addView(row(name, "Installed. Press to remove.", value = null) {
                confirm(t("Remove %s?", name), "Deletes this mod's folder. Saves are kept.", "Remove") {
                    runCatching { Mods.remove(this@SetupActivity, name) }
                    showHome()
                }
            }.first)
        }
        addView(text("Back up your saves before using mods: mods can change them. Start a new run after adding Steamodded; a run begun without it can crash when continued. Mods live in the game's Mods folder, as on a PC, and changes apply the next time the game starts. Mod folders are not synced to Steam Cloud or included in save backups.", 13f, Ui.TEXT_FAINT, center = false).apply {
            setPadding(dp(14), dp(4), dp(14), dp(8))
        })
    }

    private fun turnModsOn() {
        fun enable() {
            busy("Turning mods on…")
            lifecycleScope.launch {
                // A copy of the saves as they are, to go back to when mods are turned off.
                runCatching { withContext(Dispatchers.IO) { Mods.takeSnapshot(this@SetupActivity) } }
                    .onFailure { Log.w(tag, "couldn't keep a copy of the saves before mods", it) }
                settings.mods = true
                showHome()
            }
        }
        if (tokens.isLinked()) chooseModsCloud { enable() } else enable()
    }

    /** Asks what Steam Cloud should do while mods are on, with each choice's risks. */
    private fun chooseModsCloud(then: () -> Unit) = task("Steam Cloud while mods are on") {
        addView(text("Mods can't get your account blocked: Balatro has no anti-cheat, and Steam Cloud only stores your save files. What matters is whether modded saves should reach your other devices. Steamodded adds its own data to a profile as soon as the game opens with it, before you play anything.", 15f, Ui.TEXT_DIM, center = false), lp(width = dp(560), top = 8))
        val current = settings.modsCloud
        fun option(mode: Int, title: String, body: String) {
            val mark = if (mode == current) "✓  " else ""
            addView(secondaryButton(mark + t(title), if (mode == current) Ui.GOLD else Ui.TEXT) {
                settings.modsCloud = mode
                then()
            }, lp(width = dp(560), top = 20))
            addView(text(t(body), 14f, Ui.TEXT_DIM, center = false), lp(width = dp(560), top = 6))
        }
        option(Mods.CLOUD_PAUSE, "Pause sync while mods are on (recommended)",
            "Nothing goes to or comes from Steam Cloud while mods are on, so your PC keeps your saves as they were.\nRisks: progress made with mods is only on this device, with no cloud copy if it's lost or reset. Anything you play on another device meanwhile doesn't arrive here until mods are off. When you turn mods off you choose: keep what mods changed (it then syncs) or go back to your saves from before mods.")
        option(Mods.CLOUD_SKIP_3, "Don't sync profile 3",
            "Profiles 1 and 2 keep syncing; profile 3 stays on this device while mods are on. Play modded runs in profile 3 (the Profile button on the title screen).\nRisks: the game opens on the last profile you used, and Steamodded changes whichever profile is open, so opening profile 1 or 2 with mods on sends those changes to the cloud. Profile 3 has no cloud copy while mods are on, and starts syncing again (over the cloud's profile 3) once mods are off, unless you go back to your saves from before mods.")
        option(Mods.CLOUD_SYNC, "Keep syncing everything",
            "Saves sync as usual, including whatever mods change.\nRisks: a run started with modded jokers, decks or other mod content may crash when you press Continue on a device without the same mods. Modded unlocks and stats appear in your profile everywhere. Best when your PC has the same mods.")
        addView(secondaryButton("Cancel", Ui.TEXT_DIM) { showHome() }, lp(width = dp(300), top = 24))
    }

    private fun turnModsOff() {
        val since = Mods.snapshotTime(this) ?: run { settings.mods = false; showHome(); return }
        val linked = tokens.isLinked()
        task("Turn mods off") {
            addView(text(t("Your saves from before mods were kept on %s. Which saves do you want to play with now?",
                DateUtils.formatDateTime(this@SetupActivity, since, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)),
                15f, Ui.TEXT_DIM, center = false), lp(width = dp(560), top = 8))
            addView(secondaryButton("Keep my saves as they are") {
                Mods.dropSnapshot(this@SetupActivity)
                settings.mods = false
                showHome()
            }, lp(width = dp(560), top = 20))
            addView(text(if (linked) t("Everything mods changed stays, and goes to Steam Cloud at the next sync. A run started with mod content may crash when you continue it without mods; start a new run if it does.")
                else t("Everything mods changed stays. A run started with mod content may crash when you continue it without mods; start a new run if it does."),
                14f, Ui.TEXT_DIM, center = false), lp(width = dp(560), top = 6))
            addView(secondaryButton("Go back to my saves from before mods", Ui.RED) {
                if (gameRunning()) { notice("Quit the game first", "Close Balatro, then turn mods off again."); return@secondaryButton }
                busy("Restoring…")
                lifecycleScope.launch {
                    runCatching { withContext(Dispatchers.IO) { Mods.restoreSnapshot(this@SetupActivity) } }
                        .onSuccess { settings.mods = false; notice("Mods off", "Profiles 1 to 3 are back as they were before mods.") }
                        .onFailure { notice("Couldn't restore", it.message ?: "Your saves were left as they are.") }
                }
            }, lp(width = dp(560), top = 20))
            addView(text("Profiles 1 to 3 go back to how they were then. Everything played since is replaced; a copy of it is kept in the app's backups.", 14f, Ui.TEXT_DIM, center = false), lp(width = dp(560), top = 6))
            addView(secondaryButton("Cancel: leave mods on", Ui.TEXT_DIM) { showHome() }, lp(width = dp(300), top = 24))
        }
    }

    private fun installMod(uri: Uri) {
        busy("Adding mod…")
        lifecycleScope.launch {
            runCatching { withContext(Dispatchers.IO) { Mods.installZip(this@SetupActivity, uri) } }
                .onSuccess { notice("Mod added", t("%s is in the Mods folder.", it) + if (settings.mods) "" else " " + t("Turn on Load mods to use it.")) }
                .onFailure { notice("Couldn't add the mod", it.message ?: "That file could not be read.") }
        }
    }

    // --- playing ----------------------------------------------------------------

    private fun play() {
        when {
            gameRunning() -> startGame(null)
            tokens.isLinked() -> pullThenLaunch()
            !prefs.getBoolean(KEY_CLOUD_ASKED, false) -> showCloudOffer()
            else -> startGame(null)
        }
    }

    private fun showCloudOffer() = task("Steam Cloud saves") {
        addView(text("Sign in to Steam to keep your runs and unlocks in sync with your PC and other devices.", 17f, Ui.TEXT_DIM), lp(width = dp(520), top = 8))
        addView(primaryButton("Sign in with Steam") {
            prefs.edit().putBoolean(KEY_CLOUD_ASKED, true).apply()
            showQrSignIn(then = ::pullThenLaunch)
        }, lp(width = dp(360), top = 20))
        addView(secondaryButton("Play without cloud saves") {
            prefs.edit().putBoolean(KEY_CLOUD_ASKED, true).apply()
            startGame(null)
        }, lp(width = dp(360), top = 12))
    }

    private fun pullThenLaunch() {
        // Already syncing (a second Play press, or A and its key-up click
        // both landing): let the running sync finish.
        if (pulling) return
        Mods.cloudNote(this)?.let { if (Mods.syncedSlots(this).isEmpty()) return startGame(it) }
        pulling = true
        afterPullLauncher = false
        task("Syncing saves…") {
            addView(ProgressBar(context), lp(top = 12))
            addView(secondaryButton("Skip") { job?.cancel(); startGame(t("Cloud sync skipped")) }, lp(width = dp(240), top = 20))
            addView(secondaryButton("Go to launcher", Ui.TEXT_DIM) { toLauncherAfterPull() }.also { launcherButton = it }, lp(width = dp(240), top = 12))
        }
        job?.cancel()
        job = lifecycleScope.launch {
            // Offline or Steam unreachable: play with the saves on the device.
            // Anything left unsynced is pushed while playing or on pause.
            // Not runCatching: it would also catch this job's cancellation
            // (Skip, leaving the screen) and report that as being offline.
            val result = try {
                withTimeoutOrNull(PULL_TIMEOUT_MS) {
                    try {
                        Result.success(CloudSaves.pull(this@SetupActivity))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            } finally {
                pulling = false
            }
            val message = when {
                result == null -> t("Steam Cloud timed out; playing local saves")
                result.isFailure -> {
                    Log.w(tag, "cloud pull skipped", result.exceptionOrNull())
                    SyncStatus.recordError(this@SetupActivity, t("offline or Steam unreachable"))
                    t("Offline; playing local saves")
                }
                result.getOrThrow().downloaded > 0 -> t("Saves updated from Steam Cloud")
                else -> t("Steam Cloud saves up to date")
            }
            SteamSession.disconnect()
            if (afterPullLauncher) showHome() else startGame(message)
        }
    }

    private var pulling = false
    /** Set by "Go to launcher" (or Back) while syncing: the sync still finishes, then the launcher shows. */
    private var afterPullLauncher = false
    private var launcherButton: TextView? = null

    private fun toLauncherAfterPull() {
        afterPullLauncher = true
        launcherButton?.apply { text = t("Launcher after sync…"); isEnabled = false }
    }

    private fun startGame(message: String?) {
        if (isFinishing) return
        if (gameRunning()) return launchEngine()
        busy("Starting…")
        lifecycleScope.launch {
            runCatching { settings.writeGameConfig(this@SetupActivity, message) }
                .onFailure { Log.w(tag, "could not write the game config", it) }
            runCatching { GameInstaller.ensurePatched(this@SetupActivity) }
                .onFailure { Log.w(tag, "could not patch the game; starting it unpatched", it) }
            launchEngine()
        }
    }

    private fun launchEngine() {
        startActivity(
            Intent(this, BalatroActivity::class.java)
                .putExtra(BalatroActivity.EXTRA_GAME_PATH, Game.gameFile(this).absolutePath)
        )
        finish()
    }

    // --- tools ------------------------------------------------------------------

    private fun syncNow() {
        task("Syncing saves…") { addView(ProgressBar(context), lp(top = 12)) }
        job = lifecycleScope.launch {
            val r = runCatching {
                val down = CloudSaves.pull(this@SetupActivity)
                val up = CloudSaves.push(this@SetupActivity)
                down to up
            }
            SteamSession.disconnect()
            r.onFailure {
                Log.w(tag, "sync failed", it)
                SyncStatus.recordError(this@SetupActivity, it.message ?: t("Steam unreachable"))
            }
            showHome()
        }
    }

    private fun repatch() {
        busy("Applying fixes…")
        lifecycleScope.launch {
            runCatching { GameInstaller.ensurePatched(this@SetupActivity, force = true) }
                .onSuccess { notice("Android fixes applied", "The installed game has the current patch.") }
                .onFailure { notice("Could not apply the fixes", it.message ?: "Try reinstalling the game.") }
        }
    }

    private fun backupSaves(uri: Uri) {
        busy("Backing up…")
        lifecycleScope.launch {
            runCatching { SaveTools.exportTo(this@SetupActivity, uri) }
                .onSuccess { notice("Saves backed up", "Your profiles and settings are in the zip you chose.") }
                .onFailure { notice("Backup failed", it.message ?: "Could not write the file.") }
        }
    }

    private fun restoreSaves(uri: Uri) {
        confirm(
            "Restore these saves?",
            if (tokens.isLinked()) t("They replace the saves on this device (a copy of the current ones is kept). They go to Steam Cloud at the next sync.")
            else t("They replace the saves on this device (a copy of the current ones is kept)."),
            "Restore",
        ) {
            busy("Restoring…")
            lifecycleScope.launch {
                runCatching { SaveTools.importFrom(this@SetupActivity, uri) }
                    .onSuccess { notice("Saves restored", if (it == 1) t("1 file restored.") else t("%s files restored.", it)) }
                    .onFailure { notice("Restore failed", it.message ?: "That file could not be read.") }
            }
        }
    }

    // --- getting the game -------------------------------------------------------

    private fun installFromFile(uri: Uri) {
        busy("Installing…")
        job = lifecycleScope.launch {
            runCatching { GameInstaller.installFromUri(this@SetupActivity, uri) }
                .onSuccess { showHome() }
                .onFailure { notice("Couldn't install that file", it.message ?: "That file could not be installed.") }
        }
    }

    private fun downloadFromSteam() {
        lateinit var bar: ProgressBar
        lateinit var status: TextView
        task("Downloading Balatro") {
            bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
            addView(bar, lp(width = dp(420), top = 16))
            status = text("Connecting to Steam…", 14f, Ui.TEXT_DIM)
            addView(status, lp(top = 8))
            addView(secondaryButton("Cancel") { job?.cancel(); showHome() }, lp(width = dp(240), top = 20))
        }
        job?.cancel()
        job = lifecycleScope.launch {
            try {
                SteamDownload.downloadAndInstall(this@SetupActivity) { fraction, message ->
                    runOnUiThread {
                        if (fraction >= 0f) bar.progress = (fraction * 1000).toInt()
                        status.text = message
                    }
                }
                prefs.edit().putBoolean(KEY_CLOUD_ASKED, true).apply() // signed in already
                showHome()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(tag, "Steam download failed", e)
                notice("Download failed", e.message ?: "The download failed.")
            }
        }
    }

    // --- Steam sign-in ----------------------------------------------------------

    private fun showQrSignIn(then: () -> Unit) {
        lateinit var qr: ImageView
        lateinit var status: TextView
        // Landscape handhelds are short: keep the code, status and Cancel on screen.
        val size = minOf(dp(220), resources.displayMetrics.heightPixels / 2)
        task("Sign in with Steam") {
            addView(text("In the Steam app on your phone: Steam Guard → Scan a QR code.", 14f, Ui.TEXT_DIM), lp(top = 4))
            qr = ImageView(context).apply { setBackgroundColor(Color.WHITE) }
            addView(qr, lp(width = size, height = size, top = 12))
            status = text("Getting a code from Steam…", 14f, Ui.TEXT_DIM)
            addView(status, lp(top = 8))
            addView(buttonPair(
                secondaryButton("No second device? Use your password") { job?.cancel(); showPasswordSignIn(then) },
                secondaryButton("Cancel") { job?.cancel(); showHome() },
            ), lp(top = 12))
        }
        job?.cancel()
        job = lifecycleScope.launch {
            try {
                SteamSession.qrLogin().collect { ev ->
                    when (ev) {
                        is SteamSession.QrEvent.Challenge -> {
                            qr.setImageBitmap(qrBitmap(ev.url, size))
                            status.text = t("Waiting for you to approve…")
                        }
                        is SteamSession.QrEvent.Authenticated -> {
                            status.text = t("Signed in as %s", ev.accountName)
                            tokens.save(ev.accountName, ev.refreshToken)
                            SteamSession.logOn(ev.accountName, ev.refreshToken)
                            then()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(tag, "QR sign-in failed", e)
                task("Sign-in didn't finish") {
                    addView(text(e.message ?: "The code expired or was declined.", 15f, Ui.RED), lp(top = 8))
                    addView(primaryButton("Try again") { showQrSignIn(then) }, lp(width = dp(300), top = 20))
                    addView(secondaryButton("Back") { showHome() }, lp(width = dp(300), top = 12))
                }
            }
        }
    }

    /**
     * For players whose Steam app is on this device: it can't scan a code on
     * its own screen. See SteamSession.passwordLogin for what happens to the
     * password; docs/steam-sign-in.md explains it to players.
     */
    private fun showPasswordSignIn(then: () -> Unit, account: String = "", error: String? = null) {
        lateinit var name: EditText
        lateinit var pass: EditText
        fun submit() {
            val user = name.text.toString().trim()
            val pw = pass.text.toString()
            pass.text.clear()
            if (user.isEmpty() || pw.isEmpty()) {
                showPasswordSignIn(then, user, "Enter your Steam account name and password.")
                return
            }
            busy("Signing in…")
            secure()
            job?.cancel()
            job = lifecycleScope.launch {
                try {
                    val ev = SteamSession.passwordLogin(user, pw, guardPrompts())
                    busy("Signing in…")
                    tokens.save(ev.accountName, ev.refreshToken)
                    SteamSession.logOn(ev.accountName, ev.refreshToken)
                    then()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The result code only: nothing typed ever reaches the log.
                    Log.w(tag, "Password sign-in failed: ${SteamSession.authResult(e) ?: e.javaClass.simpleName}")
                    showPasswordSignIn(then, user, signInError(e))
                }
            }
        }
        task("Sign in with your password") {
            addView(text(PASSWORD_PROMISE, 14f, Ui.TEXT_DIM), lp(width = dp(560), top = 4))
            if (error != null) addView(text(error, 15f, Ui.RED), lp(width = dp(560), top = 10))
            name = field("Steam account name").apply {
                setText(account)
                imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                setOnEditorActionListener { _, _, ev -> if (ev == null || ev.action == KeyEvent.ACTION_UP) pass.requestFocus(); true }
            }
            addView(name, lp(width = dp(360), top = 14))
            pass = field("Password", password = true).apply {
                imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                setOnEditorActionListener { _, _, ev -> if (ev == null || ev.action == KeyEvent.ACTION_UP) submit(); true }
            }
            addView(pass, lp(width = dp(360), top = 10))
            addView(buttonPair(
                primaryButton("Sign in") { submit() },
                secondaryButton("Back") { showQrSignIn(then) },
            ), lp(top = 16))
            addView(secondaryButton("How your password is handled", Ui.TEXT_DIM) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SIGN_IN_DOC))) }
            }, lp(top = 10))
        }
        secure()
        (if (account.isEmpty()) name else pass).requestFocus()
    }

    /** Steam Guard steps after the password, shown as screens of their own. */
    private fun guardPrompts() = object : SteamSession.GuardPrompts {
        override suspend fun approveInApp(useCode: (suspend (String) -> Boolean)?) = withContext(Dispatchers.Main) {
            task("Approve in the Steam app") {
                addView(text("Steam sent a sign-in request to the Steam app. Open it and tap Approve; this screen moves on by itself.", 15f, Ui.TEXT_DIM), lp(width = dp(520), top = 6))
                addView(ProgressBar(context), lp(top = 10))
                val cancel = secondaryButton("Cancel") { job?.cancel(); showHome() }
                if (useCode == null) {
                    addView(cancel, lp(width = dp(240), top = 12))
                    return@task
                }
                addView(text("Or type the Steam Guard code the app shows:", 14f, Ui.TEXT_DIM), lp(top = 10))
                val code = field("Code", numeric = true)
                val status = text("", 14f, Ui.TEXT_DIM)
                fun go() {
                    val c = code.text.toString().trim()
                    if (c.isEmpty()) return
                    status.setTextColor(Ui.TEXT_DIM)
                    status.text = t("Checking…")
                    lifecycleScope.launch {
                        val ok = runCatching { useCode(c) }
                        if (ok.getOrNull() == true) {
                            status.text = t("Code accepted. Signing in…")
                        } else {
                            status.setTextColor(Ui.RED)
                            status.text = ok.exceptionOrNull()?.let { signInError(it) } ?: t("That code didn't work. Try the one showing now.")
                        }
                    }
                }
                code.setOnEditorActionListener { _, _, ev -> if (ev == null || ev.action == KeyEvent.ACTION_UP) go(); true }
                addView(code, lp(width = dp(200), top = 6))
                addView(status, lp(top = 4))
                addView(buttonPair(secondaryButton("Use code") { go() }, cancel), lp(top = 8))
            }
            secure()
        }

        override suspend fun deviceCode(previousWrong: Boolean) = askCode(
            "Enter your Steam Guard code",
            "Open the Steam app and type the code from its Steam Guard tab.",
            previousWrong,
        )

        override suspend fun emailCode(emailHint: String, previousWrong: Boolean) = askCode(
            "Check your email",
            t("Steam emailed a code to %s. Type it here.", emailHint.ifBlank { t("your account's email address") }),
            previousWrong,
        )
    }

    private suspend fun askCode(title: String, message: String, wrong: Boolean): String = withContext(Dispatchers.Main) {
        val answer = CompletableDeferred<String>()
        lateinit var code: EditText
        fun go() {
            val c = code.text.toString().trim()
            if (c.isEmpty()) return
            answer.complete(c)
            busy("Checking the code…")
            secure()
        }
        task(title) {
            addView(text(message, 15f, Ui.TEXT_DIM), lp(width = dp(520), top = 6))
            if (wrong) addView(text("That code didn't work. Try again.", 15f, Ui.RED), lp(top = 8))
            code = field("Code", numeric = true).apply {
                imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                setOnEditorActionListener { _, _, ev -> if (ev == null || ev.action == KeyEvent.ACTION_UP) go(); true }
            }
            addView(code, lp(width = dp(200), top = 12))
            addView(buttonPair(
                primaryButton("Continue") { go() },
                secondaryButton("Cancel") { job?.cancel(); showHome() },
            ), lp(top = 16))
        }
        secure()
        code.requestFocus()
        answer.await()
    }

    private fun signInError(e: Throwable): String = when (SteamSession.authResult(e)) {
        EResult.InvalidPassword ->
            t("That account name or password isn't right. Steam wants your account name here, not your email address.")
        EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle ->
            t("Steam has paused sign-ins for this account after too many tries. Wait a while, then try again.")
        EResult.TwoFactorCodeMismatch, EResult.InvalidLoginAuthCode -> t("That code didn't work.")
        EResult.Fail, EResult.Expired, EResult.FileNotFound -> t("The sign-in was declined or timed out. Try again.")
        else -> t("Steam couldn't sign you in (%s).", e.message ?: t("no reason given"))
    }

    /** Sign-in screens are kept out of screenshots, screen recording and the recent-apps preview. */
    private fun secure() = window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

    /** Two buttons side by side, or stacked on narrow screens. */
    private fun buttonPair(a: View, b: View) = LinearLayout(this).apply {
        val wide = resources.configuration.screenWidthDp >= 600
        orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(a, LinearLayout.LayoutParams(if (wide) ViewGroup.LayoutParams.WRAP_CONTENT else dp(300), ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(b, LinearLayout.LayoutParams(if (wide) ViewGroup.LayoutParams.WRAP_CONTENT else dp(300), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (wide) leftMargin = dp(12) else topMargin = dp(12)
        })
    }

    // --- screens ----------------------------------------------------------------

    private fun show(v: View, home: Boolean, focus: View?) {
        onHome = home
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) // sign-in screens set it again
        content.removeAllViews()
        content.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        v.post { (focus ?: firstFocusable(v))?.requestFocus() }
    }

    /** A centred single-purpose screen (download, sign-in, confirmations...). */
    private inline fun task(title: String, build: LinearLayout.() -> Unit) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            // Wrap, not match: in a wrapping column a matching title would
            // shrink to the widest other child (just a spinner on busy screens).
            addView(text(title, 26f, bold = true), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            build()
        }
        show(ScrollView(this).apply {
            isFillViewport = true
            addView(FrameLayout(context).apply {
                addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            })
        }, home = false, focus = null)
    }

    /**
     * Opened by the game as it quit: its process is still on its way out for a
     * moment, so it doesn't count as running.
     */
    private var fromGame = false

    private fun gameRunning() = !fromGame && GameProcess.isRunning(this)

    private fun busy(title: String) = task(title) { addView(ProgressBar(context), lp(top = 16)) }

    private fun notice(title: String, message: String) = task(title) {
        addView(text(message, 16f, Ui.TEXT_DIM), lp(width = dp(520), top = 8))
        addView(primaryButton("OK") { showHome() }, lp(width = dp(240), top = 20))
    }

    private fun confirm(title: String, message: String, action: String, onConfirm: () -> Unit) = task(title) {
        addView(text(message, 16f, Ui.TEXT_DIM), lp(width = dp(520), top = 8))
        // Cancel first, so a stray A press never confirms something destructive.
        addView(secondaryButton("Cancel") { showHome() }, lp(width = dp(300), top = 20))
        addView(secondaryButton(action, Ui.RED) { onConfirm() }, lp(width = dp(300), top = 12))
    }

    private fun firstFocusable(v: View): View? = when {
        v.isFocusable && v.visibility == View.VISIBLE -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { firstFocusable(v.getChildAt(it)) }
        else -> null
    }

    private fun lp(width: Int = ViewGroup.LayoutParams.WRAP_CONTENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
                   top: Int = 0, match: Boolean = false) =
        LinearLayout.LayoutParams(if (match) ViewGroup.LayoutParams.MATCH_PARENT else width, height).apply {
            topMargin = dp(top)
            gravity = Gravity.CENTER_HORIZONTAL
        }

    private fun qrBitmap(content: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    companion object {
        private val CRT_STEPS = listOf(0, 25, 50, 70, 100)
        private val SHAKE_STEPS = listOf(0, 25, 50, 75, 100)
        const val EXTRA_FROM_GAME = "dev.balatroroyale.FROM_GAME"
        private const val KEY_CLOUD_ASKED = "cloud_asked"
        private const val PULL_TIMEOUT_MS = 20_000L
        private val CLOUD_CHOICES = listOf("Syncing", "Paused", "Not profile 3")
        private const val STEAMODDED_RELEASES = "https://github.com/Steamodded/smods/releases"
        private const val SOURCE_URL = "https://github.com/GOLDKatastrophe/balatro-royale"
        private const val SIGN_IN_DOC = "$SOURCE_URL/blob/main/docs/steam-sign-in.md"
        private const val PASSWORD_PROMISE =
            "Your password goes only to Steam. Balatro Royale encrypts it with Steam's own key, sends it, and forgets it: it is never saved, logged or sent anywhere else. Steam then gives back the same sign-in a QR code would, kept locked in this device's secure storage. You can sign out here or from Steam at any time."
    }
}
