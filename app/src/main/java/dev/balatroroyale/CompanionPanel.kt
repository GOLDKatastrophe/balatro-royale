// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.balatroroyale.Ui.dp
import dev.balatroroyale.Ui.secondaryButton
import dev.balatroroyale.steam.SyncStatus
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * The second screen on dual-screen devices (the AYN Thor's lower display):
 * run info (ante, hands, money, poker hand levels, jokers and consumables
 * with their descriptions) and a corner menu (Steam Cloud status, sync, speed, quit).
 *
 * The game patch sends a JSON snapshot of the run over UDP on loopback to
 * the port this panel writes to save/Balatro/royale_companion_port; the
 * buttons send commands back through [Bridge]. The panel window never takes
 * focus, so the controller keeps driving the game on the main screen.
 *
 * Lives in the game's process and is created before the engine starts, so
 * the port file exists by the time the game boots.
 */
class CompanionPanel(private val activity: Activity) {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private var socket: DatagramSocket? = null
    private var presentation: Screen? = null
    private var lastSnapshot: JSONObject? = null
    private var lastRaw: String? = null
    private var note: String? = null
    private var stopped = false
    /** False while the game is in the background: the second screen belongs to whatever is in front then. */
    private var foreground = true

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = showIfWanted()
        override fun onDisplayRemoved(displayId: Int) {
            if (presentation?.display?.displayId == displayId) dismiss()
        }
        override fun onDisplayChanged(displayId: Int) {}
    }

    private fun portFile() = File(Game.saveDir(activity), PORT_FILE)

    /** Opens the socket and writes the port file. Call before the engine starts. */
    fun start() {
        val s = runCatching {
            DatagramSocket(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0))
        }.getOrElse { Log.w(TAG, "companion: no socket", it); return }
        socket = s
        portFile().apply { parentFile?.mkdirs() }.writeText(s.localPort.toString())
        Thread({ receive(s) }, "companion-rx").apply { isDaemon = true }.start()
        displays.registerDisplayListener(displayListener, main)
    }

    /** Shows the panel on a presentation display, if there is one. */
    fun show() {
        foreground = true
        showIfWanted()
    }

    /**
     * The player pressed a button or touched the game. Browsing the shop or a
     * menu changes nothing in the run info, so without this the panel would
     * dim while someone is actively playing. Main thread only; cheap per event.
     */
    fun userActivity() {
        presentation?.wake()
    }

    /** The game went to the background (Home, app switcher): give the second screen back. */
    fun hide() {
        foreground = false
        dismiss()
    }

    private fun showIfWanted() {
        if (stopped || !foreground || presentation != null) return
        val display = displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY } ?: return
        val p = Screen(display)
        runCatching { p.show() }.onFailure {
            Log.w(TAG, "companion: could not show on display ${display.displayId}", it)
            return
        }
        presentation = p
        Log.i(TAG, "companion panel on display ${display.displayId} (${display.name})")
    }

    private fun dismiss() {
        presentation?.let { runCatching { it.dismiss() } }
        presentation = null
    }

    fun stop() {
        stopped = true
        displays.unregisterDisplayListener(displayListener)
        dismiss()
        socket?.close()
        portFile().delete()
        io.shutdownNow()
    }

    private fun receive(s: DatagramSocket) {
        val buf = ByteArray(1 shl 16)
        while (!s.isClosed) {
            val packet = DatagramPacket(buf, buf.size)
            try {
                s.receive(packet)
            } catch (e: Exception) {
                break
            }
            val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
            main.post {
                if (text.startsWith("{")) {
                    // The game resends an unchanged snapshot every few seconds; only real changes wake a dimmed panel.
                    if (text != lastRaw) presentation?.wake()
                    lastRaw = text
                    runCatching { JSONObject(text) }.onSuccess { lastSnapshot = it; presentation?.render() }
                        .onFailure { Log.w(TAG, "companion: bad snapshot", it) }
                } else if (text.startsWith("toast|") || text.startsWith("status|")) {
                    // toast: something the player asked for (wakes a dimmed panel); status: background news.
                    val time = DateUtils.formatDateTime(activity, System.currentTimeMillis(), DateUtils.FORMAT_SHOW_TIME)
                    note = text.substringAfter('|') + " · " + time
                    if (text.startsWith("toast|")) presentation?.wake()
                    presentation?.render()
                }
            }
        }
    }

    private fun send(kind: String, text: String = "") {
        if (!stopped) io.execute { Bridge.sendToGame(activity, kind, text) }
    }

    private inner class Screen(display: Display) : Presentation(activity, display) {
        private val look = Settings(activity)

        /**
         * The panel's own context, scaled up: the Thor's lower screen is small
         * and dense (1240x1080 at 2.3x is only ~540x470 dp), so 1:1 sizes read
         * tiny there.
         */
        private val ui: Context by lazy {
            val base = getContext()
            val cfg = android.content.res.Configuration(base.resources.configuration)
            val size = Settings.LARGER_TEXT[look.panelLarger].second
            cfg.densityDpi = (cfg.densityDpi * scaleFor(base.resources.displayMetrics) * size).toInt()
            android.view.ContextThemeWrapper(base, base.theme).apply { applyOverrideConfiguration(cfg) }
        }

        private lateinit var header: LinearLayout
        /** Vouchers along the bottom, from the left: they change least often. */
        private lateinit var voucherRow: FlowRow
        private var morePill: TextView? = null
        private lateinit var leftCol: LinearLayout
        private lateinit var rightCol: LinearLayout
        private lateinit var cloudStatus: TextView
        /** The pop-up behind the corner button: cloud status, Sync now, speed, quit. */
        private lateinit var menu: View
        private lateinit var speedButton: TextView
        /** The menu's two pages: the main one, and Settings (the game's Graphics options). */
        private lateinit var mainPage: LinearLayout
        private lateinit var gfxPage: LinearLayout
        private val gfxButtons = HashMap<String, TextView>()
        /** Graphics settings as last set here or reported by the game. */
        private var gfx = Gfx(true, true, 70, false, false, false, false, 50)
        private lateinit var gfxScroll: ScrollView
        private lateinit var quitButton: TextView
        private var dim: View? = null
        private var crt: CrtOverlay? = null
        private var swirl: SwirlView? = null
        private var cardColumns = 1
        private lateinit var columns: View
        private var leftScroll: View? = null
        private var rightScroll: View? = null
        /**
         * Text grows to fill the panel while there's room (early in a run)
         * and shrinks back as cards arrive: 1 = normal, [FILL_MIN] to [FILL_START].
         */
        private var fill = 1f
        /** Each column sizes on its own: [fill] for the hands column, then the cards column. */
        private val fills = FILL_START.copyOf()
        /** The draw pile's own size on top of its column's: it gives way once the column's text is as small as it goes. */
        private var gridScale = 1f
        /** Per column, a fill that overflowed for the current snapshot; don't grow back to it. */
        private val ceilings = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE)
        private var lastChange = System.currentTimeMillis()
        private val dimCheck = object : Runnable {
            override fun run() {
                val d = dim ?: return
                if (d.visibility != View.VISIBLE && System.currentTimeMillis() - lastChange >= DIM_AFTER_MS) {
                    d.alpha = 0f
                    d.visibility = View.VISIBLE
                    d.animate().alpha(1f).setDuration(600).withEndAction { swirl?.paused = true }.start()
                }
                main.postDelayed(this, 5000)
            }
        }

        /** Something new happened (game change, note, touch): undim and restart the clock. */
        fun wake() {
            lastChange = System.currentTimeMillis()
            dim?.let { if (it.visibility == View.VISIBLE) { it.animate().cancel(); it.visibility = View.GONE; swirl?.paused = false } }
        }
        private var quitArmed = false
        private val disarm = Runnable { quitArmed = false; quitButton.text = Strings.t("Quit to launcher") }

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val c = ui
            header = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            leftCol = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            rightCol = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            voucherRow = FlowRow(c, c.dp(5), c.dp(3), maxRows = 2, centred = false).apply {
                visibility = View.GONE
                // Ends clear of the corner menu button.
                setPadding(0, c.dp(6), c.dp(46), 0)
            }

            // Room at the end to scroll past the corner menu button.
            fun scroll(child: View) = ScrollView(c).apply {
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                setPadding(0, 0, 0, c.dp(34))
                addView(child)
            }
            // Cards per row follow the width the card column really gets
            // (at least 130 dp per card, up to [CARDS_PER_ROW]).
            rightCol.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or_, _ ->
                if (r - l == or_ - ol) return@addOnLayoutChangeListener
                val cols = ((r - l) / c.resources.displayMetrics.density / CARD_MIN_DP).toInt().coerceIn(1, 3)
                if (cols != cardColumns) { cardColumns = cols; v.post { render() } }
            }
            val metrics = c.resources.displayMetrics
            val handsMode = look.panelHandsShown
            val compact = handsMode == Settings.HANDS_COMPACT
            columns = if (handsMode == Settings.HANDS_OFF) {
                scroll(rightCol).also { rightScroll = it }
            } else if (metrics.widthPixels >= metrics.heightPixels) {
                // Landscape (the Thor's lower screen): hands beside cards.
                LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    // Fills the screen so the draw pile can take the spare height;
                    // no room kept for the menu button, which is on the right.
                    addView(scroll(leftCol).also { leftScroll = it; (it as ScrollView).isFillViewport = true; it.setPadding(0, 0, 0, 0) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = c.dp(8) })
                    addView(scroll(rightCol).also { rightScroll = it }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                }
            } else {
                // Portrait second screens: one scrolling column, cards first.
                scroll(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(rightCol)
                    addView(leftCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(6) })
                })
            }

            speedButton = c.secondaryButton("Speed") { cycleSpeed() }
            quitButton = c.secondaryButton("Quit to launcher", Ui.RED) { quit() }
            val syncButton = c.secondaryButton("Sync now", Ui.BLUE) {
                SyncReceiver.requestPush(activity, 0, true)
                note = Strings.t("Syncing with Steam Cloud…")
                render()
            }
            cloudStatus = text("", 12f, Ui.TEXT_DIM).apply {
                maxLines = 2
                setPadding(c.dp(4), 0, c.dp(4), c.dp(6))
            }
            val card = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(c.dp(10), c.dp(10), c.dp(10), c.dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = c.dp(14).toFloat()
                    setColor(0xF2141A2E.toInt())
                    setStroke(c.dp(1), 0x33FFFFFF)
                }
                isClickable = true // taps on the card don't close it
                fun LinearLayout.menuButton(b: TextView, lp: LinearLayout.LayoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) {
                    b.isFocusable = false
                    b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    b.setPadding(c.dp(14), c.dp(9), c.dp(14), c.dp(9))
                    addView(b, lp.apply { topMargin = c.dp(6) })
                }
                mainPage = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(cloudStatus)
                    val settingsButton = c.secondaryButton("Settings", Ui.TEXT) { showGfx(true) }
                    for (b in listOf(syncButton, speedButton, settingsButton, quitButton)) menuButton(b)
                }
                gfxPage = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text("Graphics", 12f, Ui.TEXT_DIM).apply { setPadding(c.dp(4), 0, c.dp(4), 0) })
                    fun toggle(key: String) = c.secondaryButton("", Ui.TEXT) { toggleGfx(key) }.also { gfxButtons[key] = it; menuButton(it) }
                    toggle("shadows")
                    toggle("smoothing")
                    fun stepper(key: String) = addView(LinearLayout(c).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        val minus = c.secondaryButton("\u2212", Ui.TEXT) { stepGfx(key, -10) }
                        val plus = c.secondaryButton("+", Ui.TEXT) { stepGfx(key, 10) }
                        val label = text("", 14f, Ui.TEXT, bold = true).also { it.gravity = Gravity.CENTER; gfxButtons[key] = it }
                        for (b in listOf(minus, plus)) {
                            b.isFocusable = false
                            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            b.setPadding(0, c.dp(9), 0, c.dp(9))
                        }
                        addView(minus, LinearLayout.LayoutParams(c.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
                        addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(plus, LinearLayout.LayoutParams(c.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(6) })
                    stepper("crt")
                    toggle("bloom")
                    toggle("simple")
                    addView(text("Accessibility", 12f, Ui.TEXT_DIM).apply { setPadding(c.dp(4), c.dp(10), c.dp(4), 0) })
                    toggle("contrast")
                    toggle("motion")
                    stepper("shake")
                    menuButton(c.secondaryButton("Back", Ui.TEXT_DIM) { showGfx(false) })
                }
                gfxScroll = ScrollView(c).apply {
                    visibility = View.GONE
                    isVerticalScrollBarEnabled = false
                    addView(gfxPage)
                }
                addView(mainPage)
                addView(gfxScroll)
            }
            menu = FrameLayout(c).apply {
                visibility = View.GONE
                setBackgroundColor(0x66000000)
                isClickable = true
                setOnClickListener { showMenu(false) }
                addView(card, FrameLayout.LayoutParams(c.dp(220), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                    setMargins(0, c.dp(10), c.dp(10), c.dp(54))
                })
            }
            val menuButton = c.secondaryButton("\u22EF", Ui.TEXT) { showMenu(menu.visibility != View.VISIBLE) }.apply {
                isFocusable = false
                contentDescription = Strings.t("Menu")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setPadding(0, 0, 0, 0)
            }

            val content = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(c.dp(10), c.dp(8), c.dp(10), c.dp(20))
                // Keep the buttons clear of the gesture bar / nav buttons
                // the second screen may have. The AYN Thor's lower screen
                // draws a gesture pill without reporting it as an inset, so
                // always leave room for one.
                setOnApplyWindowInsetsListener { v, insets ->
                    @Suppress("DEPRECATION")
                    v.setPadding(c.dp(10) + insets.systemWindowInsetLeft, c.dp(8) + insets.systemWindowInsetTop,
                        c.dp(10) + insets.systemWindowInsetRight,
                        maxOf(c.dp(20), c.dp(8) + insets.systemWindowInsetBottom, insets.mandatorySystemGestureInsets.bottom))
                    insets
                }
                addView(header)
                addView(columns, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(voucherRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                // After each layout: grow or shrink the text to fit (see [fill]).
                viewTreeObserver.addOnGlobalLayoutListener { fit() }
            }
            setContentView(FrameLayout(c).apply {
                // A few frames a second is plenty for a slow swirl on a screen
                // you glance at; it stops entirely while dimmed.
                addView(SwirlView(c, Themes.get(look.theme), 8, look.movingBackground).also { swirl = it })
                // Most panel text sits straight on the swirl, not on a card.
                addView(View(c).apply { setBackgroundColor(0x33000000) })
                addView(content)
                if (look.panelCrt) addView(CrtOverlay(c).also { crt = it })
                addView(menu)
                addView(menuButton, FrameLayout.LayoutParams(c.dp(40), c.dp(40), Gravity.BOTTOM or Gravity.END).apply {
                    setMargins(0, 0, c.dp(10), c.dp(10))
                })
                if (look.panelDim) {
                    // Covers the panel when dimmed; the first tap only wakes it.
                    dim = View(c).apply {
                        setBackgroundColor(0xD9000000.toInt())
                        visibility = View.GONE
                        isClickable = true
                        setOnClickListener { wake() }
                    }
                    addView(dim)
                    main.postDelayed(dimCheck, 5000)
                }
            })
            render()
        }

        override fun onStop() {
            main.removeCallbacks(dimCheck)
            main.removeCallbacks(disarm)
            super.onStop()
        }

        private fun showMenu(show: Boolean) {
            menu.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) showGfx(false)
            if (!show && quitArmed) { main.removeCallbacks(disarm); disarm.run() }
            if (show) render()
        }

        private fun showGfx(show: Boolean) {
            if (!::gfxPage.isInitialized) return
            if (show) {
                lastSnapshot?.optJSONObject("gfx")?.let { gfx = Gfx.from(it) }
                gfx = gfx.copy(simple = look.simpleShader)
                renderGfx()
            }
            gfxScroll.visibility = if (show) View.VISIBLE else View.GONE
            if (show) gfxScroll.scrollTo(0, 0)
            mainPage.visibility = if (show) View.GONE else View.VISIBLE
        }

        /** Changes take effect in the game straight away, as in its own Graphics menu. */
        private fun toggleGfx(key: String) {
            gfx = when (key) {
                "shadows" -> gfx.copy(shadows = !gfx.shadows).also { send("gfx", "shadows=" + Ui.onOff(it.shadows)) }
                "smoothing" -> gfx.copy(smoothing = !gfx.smoothing).also { send("gfx", "smoothing=" + (if (it.smoothing) 2 else 1)) }
                "bloom" -> gfx.copy(bloom = !gfx.bloom).also { send("gfx", "bloom=" + (if (it.bloom) 2 else 1)) }
                "contrast" -> gfx.copy(contrast = !gfx.contrast).also { send("gfx", "contrast=" + (if (it.contrast) 1 else 0)) }
                "motion" -> gfx.copy(motion = !gfx.motion).also { send("gfx", "motion=" + (if (it.motion) 1 else 0)) }
                "simple" -> gfx.copy(simple = !gfx.simple).also {
                    look.simpleShader = it.simple // kept for the next start too
                    send("gfx", "simple=" + (if (it.simple) 1 else 0))
                }
                else -> gfx
            }
            renderGfx()
        }

        private fun stepGfx(key: String, by: Int) {
            val cur = if (key == "crt") gfx.crt else gfx.shake
            val next = ((cur + by) / 10 * 10).coerceIn(0, 100)
            if (next == cur) return
            gfx = if (key == "crt") gfx.copy(crt = next) else gfx.copy(shake = next)
            send("gfx", "$key=$next")
            renderGfx()
        }

        private fun renderGfx() {
            fun set(key: String, label: String, on: Boolean) {
                val b = gfxButtons[key] ?: return
                b.text = "${Strings.t(label)}: ${Ui.onOff(on)}"
                b.setTextColor(if (on) Ui.GOLD else Ui.TEXT_DIM)
            }
            set("shadows", "Shadows", gfx.shadows)
            set("smoothing", "Pixel smoothing", gfx.smoothing)
            set("bloom", "CRT bloom", gfx.bloom)
            set("simple", "Simple shader", gfx.simple)
            set("contrast", "High contrast", gfx.contrast)
            set("motion", "Reduced motion", gfx.motion)
            gfxButtons["crt"]?.text = if (gfx.crt <= 0) Strings.t("CRT Off") else "CRT ${gfx.crt}"
            gfxButtons["shake"]?.text = if (gfx.shake <= 0) Strings.t("Shake Off") else "${Strings.t("Shake")} ${gfx.shake}"
            crt?.strength = gfx.crt / 100f
        }

        private fun speeds() = listOf(0.5, 1.0, 2.0, 4.0, 8.0, 16.0)
        private fun speedLabel(v: Double) = if (v == Math.floor(v)) "${v.toInt()}" else "$v"

        private fun cycleSpeed() {
            val cur = lastSnapshot?.optDouble("speed", 1.0) ?: 1.0
            val list = speeds()
            val next = list.firstOrNull { it > cur + 1e-6 } ?: list.first()
            send("speed", speedLabel(next))
            speedButton.text = Strings.t("Speed %s×", speedLabel(next))
        }

        private fun quit() {
            if (!quitArmed) {
                quitArmed = true
                quitButton.text = Strings.t("Tap again")
                main.postDelayed(disarm, 3000)
                return
            }
            main.removeCallbacks(disarm)
            send("quit")
        }

        fun render() {
            if (!::header.isInitialized) return
            val snap = lastSnapshot
            // Follow the game's own CRT slider (Settings > Graphics, 0-100).
            if (snap != null && snap.has("crt")) crt?.strength = (snap.optDouble("crt", 70.0) / 100.0).toFloat()
            speedButton.text = Strings.t("Speed %s×", speedLabel(snap?.optDouble("speed", 1.0) ?: 1.0))
            val last = SyncStatus.lastOk(activity)
            val now = System.currentTimeMillis()
            val cloud = note ?: Mods.cloudNote(activity) ?: when {
                last <= 0 -> Strings.t("Steam Cloud: not synced yet")
                now - last < DateUtils.MINUTE_IN_MILLIS -> Strings.t("Steam Cloud: synced just now")
                else -> Strings.t("Steam Cloud: synced %s", Strings.ago(last))
            }
            cloudStatus.text = cloud
            cloudStatus.setTextColor(if (cloud.contains("unreachable") || cloud.contains("无法连接")) Ui.RED else Ui.TEXT_DIM)
            header.removeAllViews(); leftCol.removeAllViews(); rightCol.removeAllViews()
            val idle = snap == null || snap.optString("stage") != "run"
            // Idle: the message in the middle of the screen; in a run the
            // header is empty and the columns take the whole panel.
            columns.visibility = if (idle) View.GONE else View.VISIBLE
            header.gravity = Gravity.CENTER
            header.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                if (idle) 0 else ViewGroup.LayoutParams.WRAP_CONTENT, if (idle) 1f else 0f)
            if (idle) {
                voucherRow.visibility = View.GONE
                fill = 1f; FILL_START.copyInto(fills)
                renderIdle(snap)
                return
            }
            // The hands column's text size, unless it shares the cards' scroll.
            fill = if (leftScroll != null) fills[0] else fills[1]
            renderHands(snap.optJSONArray("hands"), snap.optInt("royal_flushes"))
            renderDraw(snap.optJSONArray("draw"))
            fill = fills[1]
            renderCards(snap.optJSONArray("jokers"), snap.optInt("joker_limit", 5), null)
            renderCards(snap.optJSONArray("consumables"), snap.optInt("consumable_limit", 2), CONSUMABLE, gap = true)
            renderVouchers(snap.optJSONArray("vouchers"))
        }

        /**
         * Vouchers along the bottom as pills, names only, from the left and
         * wrapping, at most 2 rows ("+N more" past that). Owning both tiers
         * shows one pill with the upgrade's name ("Nacho Tong", not "Grabber"). Nothing at all when there are none.
         */
        private fun renderVouchers(vouchers: JSONArray?) {
            val c = ui
            voucherRow.removeAllViews()
            // "v_grabber|Grabber"; older patches sent just the name.
            val owned = (0 until (vouchers?.length() ?: 0)).map { vouchers!!.optString(it).split('|', limit = 2) }
                .associate { if (it.size == 2) it[0] to it[1] else it[0] to it[0] }
            val shown = mutableListOf<String>()
            val done = HashSet<String>()
            for ((key, name) in owned) {
                if (key in done) continue
                val tier = VOUCHERS.firstOrNull { key == it.base || key == it.upgrade }
                if (tier != null && tier.base in owned && tier.upgrade in owned) {
                    done += tier.base; done += tier.upgrade
                    shown += owned[tier.upgrade]!!
                } else shown += name
            }
            for (label in shown) {
                val name = SpannableStringBuilder(label)
                name.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                name.setSpan(ForegroundColorSpan(Ui.TEXT), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                voucherRow.addView(pill(c, name))
            }
            // One "+N more" pill kept across renders: its count is only set when it changes.
            if (shown.isNotEmpty()) voucherRow.addView(morePill ?: pill(c, Strings.t("+%s more", 0)).also { morePill = it })
            voucherRow.more = morePill.takeIf { shown.isNotEmpty() }
            voucherRow.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        }

        private fun pill(c: Context, label: CharSequence) = TextView(c).apply {
            text = label
            setTextColor(Ui.TEXT_DIM)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            setPadding(c.dp(8), c.dp(2), c.dp(8), c.dp(2))
            background = GradientDrawable().apply {
                cornerRadius = c.dp(20).toFloat()
                setColor(0x1FFFFFFF)
                setStroke(c.dp(1), 0x22FFFFFF)
            }
        }

        private var fitFor: String? = null
        /** A resize is waiting for its render; measuring now would see the old sizes. */
        private var refitting = false

        /**
         * Grows each column's text while it has room to spare and shrinks it
         * when it overflows, so a full hands column doesn't shrink the jokers.
         * A size that overflowed isn't tried again until the game sends
         * something new.
         */
        private fun fit() {
            val r = rightScroll
            if (refitting || columns.visibility != View.VISIBLE || r == null || r.height == 0) return
            if (fitFor != lastRaw) { fitFor = lastRaw; ceilings.fill(Float.MAX_VALUE); gridScale = 1f }
            fun used(col: ViewGroup, scroll: View): Float {
                // What the content needs: the draw pile's stretch doesn't count.
                var h = 0
                for (i in 0 until col.childCount) {
                    val v = col.getChildAt(i)
                    if (v.visibility == View.GONE) continue
                    val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
                    h += (if (v is DeckGrid) v.natural else v.height) + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
                }
                return h.toFloat() / (scroll.height - scroll.paddingTop - scroll.paddingBottom).coerceAtLeast(1)
            }
            val step = 0.05f
            var changed = false
            for ((i, pair) in listOf(leftCol to leftScroll, rightCol to r).withIndex()) {
                val scroll = pair.second ?: continue
                val need = used(pair.first, scroll)
                val f = fills[i]
                val hasGrid = (0 until pair.first.childCount).any { pair.first.getChildAt(it) is DeckGrid }
                if (hasGrid && need > 1f && f <= FILL_MIN + 0.001f && gridScale > GRID_MIN) {
                    gridScale = maxOf(GRID_MIN, gridScale - step)
                    changed = true
                    continue
                }
                fills[i] = when {
                    need > 1f && f > FILL_MIN -> { ceilings[i] = f; maxOf(FILL_MIN, f - step) }
                    need * (f + step) / f < 0.92f && f + step <= minOf(FILL_START[i], ceilings[i]) + 0.001f -> f + step
                    else -> f
                }
                if (fills[i] != f) changed = true
            }
            if (changed) {
                refitting = true
                main.post { refitting = false; render() }
            }
        }

        private fun renderIdle(snap: JSONObject?) {
            val c = ui
            header.addView(android.widget.ImageView(c).apply {
                setImageDrawable(runCatching { activity.packageManager.getApplicationIcon(activity.packageName) }.getOrNull())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(c.dp(72), c.dp(72)).apply { bottomMargin = c.dp(10); gravity = Gravity.CENTER_HORIZONTAL })
            header.addView(text("Balatro Royale", 26f, Ui.GOLD, bold = true).apply { gravity = Gravity.CENTER })
            val msg = when {
                snap == null -> "Waiting for the game…"
                snap.optString("stage") == "error" -> Strings.t("Run info unavailable: %s", snap.optString("error"))
                else -> "Start or continue a run on the main screen.\nRun info shows up here."
            }
            header.addView(text(msg, 14f, Ui.TEXT_DIM).apply {
                gravity = Gravity.CENTER
                setPadding(0, c.dp(16), 0, 0)
            })
        }

        /** What's left to draw: how many of each card, by rank and suit (see [DeckGrid]). */
        private fun renderDraw(draw: JSONArray?) {
            // Large text and up: no room for the grid and its rows.
            if (draw == null || look.panelLarger >= Settings.LARGER_LARGE) return
            val counts = HashMap<String, Int>()
            for (i in 0 until draw.length()) {
                // "S14|glass|Red|foil" (enhancement, seal, edition); older patches sent just "S14".
                val card = draw.optString(i).substringBefore('|')
                if (card != "X") counts[card] = (counts[card] ?: 0) + 1
            }
            val col = if (look.panelHandsShown == Settings.HANDS_OFF) rightCol else leftCol
            // Takes whatever height the column has spare (see [DeckGrid]).
            col.addView(DeckGrid(ui, counts, fill * gridScale), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = ui.dp(8) })
        }

        private fun renderHands(hands: JSONArray?, royals: Int = 0) {
            if (look.panelHandsShown == Settings.HANDS_OFF) return
            val compact = look.panelHandsShown == Settings.HANDS_COMPACT
            // No title or column labels: chips x mult and the played count explain themselves.
            if (hands == null) return
            val star = Ui.GOLD
            val c = ui
            val mostPlayed = (0 until hands.length()).mapNotNull { hands.optJSONObject(it) }
                .maxByOrNull { it.optInt("played") }?.takeIf { it.optInt("played") > 0 }?.optString("name")
            // The game scores a royal flush as a Straight Flush; once one has
            // been played this run it gets its own crowned row above it, with
            // the same level, chips and mult and its own count.
            val rows = mutableListOf<Pair<JSONObject, Boolean>>()
            for (i in 0 until hands.length()) {
                val h = hands.optJSONObject(i) ?: continue
                if (royals > 0 && h.optString("key") == "Straight Flush") {
                    rows += JSONObject(h.toString()).put("played", royals).put("name", "Royal Flush") to true
                }
                rows += h to false
            }
            for ((h, royal) in rows) {
                val top = !royal && h.optString("name") == mostPlayed
                val row = LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(c.dp(4), c.dp(2), c.dp(4), c.dp(2))
                }
                val level = h.optInt("level", 1)
                row.addView(text("${level}", 11f, if (level > 1) Ui.GOLD else Ui.TEXT_FAINT, bold = true).apply {
                    minWidth = c.dp(16)
                })
                val secret = h.optString("key") in SECRET_HANDS
                val label = when {
                    royal -> "Royal Flush \uD83D\uDC51"
                    secret -> shortHand(h.optString("name")) + " \u2726"
                    else -> shortHand(h.optString("name"))
                }
                row.addView(text(label, 12f, when {
                    top || royal -> star
                    secret -> SECRET
                    else -> Color.WHITE
                }, bold = top || royal || secret).apply {
                    maxLines = 1
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                // Times played this run.
                row.addView(text((h.optInt("played").takeIf { it > 0 }?.toString() ?: "") + if (top) "★" else "", 11f, if (top) star else Ui.TEXT_FAINT).apply {
                    gravity = Gravity.END
                    minWidth = c.dp(34)
                    setPadding(0, 0, c.dp(6), 0)
                })
                if (!compact) {
                    row.addView(chipBox(num(h.opt("chips")), CHIPS))
                    row.addView(text("×", 11f, Ui.TEXT_FAINT).apply { setPadding(c.dp(3), 0, c.dp(3), 0) })
                    row.addView(chipBox(num(h.opt("mult")), MULT))
                }
                leftCol.addView(row)
            }
        }

        /**
         * Jokers or consumables, with no title: open slots show as a dashed
         * "+N" tile after the cards, and consumables have a purple [edge].
         */
        private fun renderCards(list: JSONArray?, limit: Int, edge: Int?, gap: Boolean = false) {
            val count = list?.length() ?: 0
            val c = ui
            val boxes = mutableListOf<View>()
            for (i in 0 until count) {
                val card = list!!.optJSONObject(i) ?: continue
                val box = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        cornerRadius = c.dp(8).toFloat()
                        setColor(0x1AFFFFFF)
                        setStroke(c.dp(1), if (card.optBoolean("debuffed")) Ui.RED else edge?.let { it and 0x99FFFFFF.toInt() } ?: 0x22FFFFFF)
                    }
                    setPadding(c.dp(6), c.dp(4), c.dp(6), c.dp(5))
                }
                val name = SpannableStringBuilder(card.optString("name"))
                val edition = card.optString("edition").takeIf { it.isNotEmpty() && it != "false" }
                if (edition != null) {
                    name.append("  " + edition.replaceFirstChar { it.uppercase() },
                        ForegroundColorSpan(editionColor(edition)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (card.optBoolean("debuffed")) {
                    name.append("  " + Strings.t("Debuffed"), ForegroundColorSpan(Ui.RED), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                // Name and description on the same line: the bold name already
                // sets it apart, and the card stays short.
                name.setSpan(ForegroundColorSpan(Color.WHITE), 0, card.optString("name").length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                name.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                name.setSpan(android.text.style.RelativeSizeSpan(13f / 11.5f), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val desc = card.optJSONArray("desc")
                if (desc != null && look.panelDescriptions) {
                    val d = SpannableStringBuilder(description(desc))
                    for (i in d.indices) if (d[i] == '\n') d.replace(i, i + 1, " ")
                    name.append("   ").append(d)
                }
                box.addView(WholeWordText(c).apply {
                    text = name
                    setTextColor(Ui.TEXT_DIM)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * fill)
                })
                boxes += box
            }
            val open = limit - count
            val tile = if (open <= 0) null else text("+$open", 13f, (edge ?: Ui.TEXT) and 0x80FFFFFF.toInt(), bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = c.dp(30)
                val slotName = if (edge == null) Strings.t("joker") else Strings.t("consumable")
                contentDescription = if (open > 1) Strings.t("%s open %s slots", open, slotName)
                    else Strings.t("%s open %s slot", open, slotName)
                background = GradientDrawable().apply {
                    cornerRadius = c.dp(8).toFloat()
                    setStroke(c.dp(1), (edge ?: Ui.TEXT) and 0x55FFFFFF, c.dp(4).toFloat(), c.dp(3).toFloat())
                }
            }
            tile?.let { boxes += it }
            if (gap && boxes.isNotEmpty()) rightCol.addView(View(c), LinearLayout.LayoutParams(1, c.dp(4)))
            // Wide, short cards side by side, each only as tall as its own
            // text; the "+N" tile matches the card beside it.
            val perRow = minOf(cardColumns, CARDS_PER_ROW)
            for (rowStart in boxes.indices step perRow) {
                val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
                for (j in 0 until perRow) {
                    val v = boxes.getOrNull(rowStart + j) ?: View(c)
                    // The tile takes the height of a card beside it; alone, its own.
                    val stretch = v === tile && rowStart != boxes.lastIndex
                    row.addView(v, LinearLayout.LayoutParams(0, if (stretch) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (j > 0) marginStart = c.dp(4)
                    })
                }
                rightCol.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = c.dp(4)
                })
            }
        }

        /** Lines of [text, colour, background] segments, as the game sends them. */
        private fun description(lines: JSONArray): CharSequence {
            val sb = SpannableStringBuilder()
            for (l in 0 until lines.length()) {
                val line = lines.optJSONArray(l) ?: continue
                if (l > 0) sb.append("\n")
                for (p in 0 until line.length()) {
                    val seg = line.optJSONArray(p) ?: continue
                    val start = sb.length
                    sb.append(seg.optString(0))
                    val end = sb.length
                    if (end == start) continue
                    val bg = seg.optString(2).let { parseColor(it) }
                    val fg = seg.optString(1).let { parseColor(it) }?.let { readable(it) }
                    if (bg != null) {
                        sb.setSpan(BackgroundColorSpan(bg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(ForegroundColorSpan(Color.WHITE), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else if (fg != null) {
                        sb.setSpan(ForegroundColorSpan(fg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            return sb
        }

        private fun chipBox(t: String, color: Int) = text(t, 11f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            minWidth = ui.dp(26)
            background = GradientDrawable().apply { cornerRadius = ui.dp(4).toFloat(); setColor(color) }
            setPadding(ui.dp(4), 0, ui.dp(4), 0)
        }

        private fun text(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(ui).apply {
            text = Strings.t(t)
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * fill)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
    }

    /**
     * The deck tracker: how many of each card are left in the draw pile, ranks
     * A to 2 across and a row per suit, with each rank's and each suit's total.
     * It takes the width of the rows above it.
     */
    private class DeckGrid(
        context: Context,
        private val counts: Map<String, Int>,
        private val scale: Float,
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val sp = context.resources.displayMetrics.scaledDensity
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textAlign = android.graphics.Paint.Align.CENTER
        }
        /** The height the grid needs; anything above it is spare room the column gave it. */
        var natural = 0
            private set
        private val minRow get() = paint.textSize * 1.75f
        /** Rank letters with how many of each are left underneath. */
        private val headerH get() = paint.textSize * 2.3f
        private val band = android.graphics.RectF()
        private val bandPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        /** Cards left of [suit] and [rank] (2..14). */
        private fun n(suit: String, rank: Int) = counts["$suit$rank"] ?: 0

        init {
            val left = SUITS.sumOf { (k, _, _) -> (2..14).sumOf { n(k, it) } }
            contentDescription = Strings.t("Draw pile: %s cards", left)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val parent = parent as? ViewGroup
            val widest = (0 until (parent?.childCount ?: 0)).map { parent!!.getChildAt(it) }
                .filter { it !== this && it.visibility != View.GONE }.maxOfOrNull { it.measuredWidth } ?: 0
            // At least wide enough to read (about 14 dp a column): with
            // Compact hands that widens the hands column a little.
            val min = (15.5f * 14 * d + 4 * d).toInt()
            val w = maxOf(if (widest > 0) widest else View.MeasureSpec.getSize(widthMeasureSpec), min)
            // 13 ranks plus the suit and its count: as big as fits, up to 13 sp.
            val cell = (w - 4 * d) / 15.5f
            paint.textSize = minOf(13 * sp * scale, cell * 0.74f)
            natural = (headerH + SUITS.size * minRow + 2 * d).toInt()
            // Stretched by the column's spare height (layout weight), up to
            // twice its own: taller rows, more room for the marks.
            val h = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.EXACTLY)
                View.MeasureSpec.getSize(heightMeasureSpec).coerceIn(natural, natural * 2) else natural
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val size = paint.textSize
            val cell = (width - 4 * d) / 15.5f
            val head = headerH
            val rowH = (height - head - 2 * d) / SUITS.size
            fun base() = -(paint.descent() + paint.ascent()) / 2
            fun colX(i: Int) = 2 * d + cell * (2.9f + i) // rank columns, A first
            val ranks = (14 downTo 2).toList()

            // Header: each rank, and how many of it are left across all suits.
            // The corner holds the whole pile.
            val total = SUITS.sumOf { (k, _, _) -> ranks.sumOf { n(k, it) } }
            val letterY = head * 0.34f
            val countY = head * 0.74f
            for ((i, rank) in ranks.withIndex()) {
                val all = SUITS.sumOf { (k, _, _) -> n(k, rank) }
                paint.textSize = size * 0.9f
                paint.color = if (all == 0) 0x2EFFFFFF else Ui.TEXT
                canvas.drawText(RANKS[rank - 2], colX(i), letterY + base(), paint)
                paint.textSize = size * 0.8f
                paint.color = if (all == 0) 0x2EFFFFFF else Ui.TEXT_DIM
                canvas.drawText("$all", colX(i), countY + base(), paint)
            }
            paint.textSize = size * 0.8f
            paint.color = Ui.TEXT_FAINT
            canvas.drawText("$total", 2 * d + cell * 1.65f, countY + base(), paint)

            // One band per suit: its symbol and count, then how many of each rank.
            for ((row, suit) in SUITS.withIndex()) {
                val (key, symbol, color) = suit
                val top = head + row * rowH
                val cy = top + rowH / 2
                bandPaint.color = (color and 0x00FFFFFF) or 0x1A000000
                band.set(2 * d, top + rowH * 0.1f, width - 2 * d, top + rowH * 0.9f)
                canvas.drawRoundRect(band, rowH * 0.4f, rowH * 0.4f, bandPaint)

                val left = ranks.sumOf { n(key, it) }
                paint.textSize = size
                paint.color = color
                canvas.drawText(symbol, 2 * d + cell * 0.65f, cy + base(), paint)
                paint.color = if (left == 0) 0x2EFFFFFF else Ui.TEXT_DIM
                canvas.drawText("$left", 2 * d + cell * 1.65f, cy + base(), paint)
                for ((i, rank) in ranks.withIndex()) {
                    val c = n(key, rank)
                    paint.color = if (c == 0) 0x2EFFFFFF else color
                    canvas.drawText(if (c == 0) "·" else "$c", colX(i), cy + base(), paint)
                }
            }
            paint.textSize = size
        }

        companion object {
            val RANKS = listOf("2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K", "A")
            // The game's suit colours, lightened to read on the dark panel.
            val SUITS = listOf(
                Triple("S", "\u2660\uFE0E", 0xFFA99CFF.toInt()),
                Triple("H", "\u2665\uFE0E", 0xFFFF6B86.toInt()),
                Triple("C", "\u2663\uFE0E", 0xFF5CC8B0.toInt()),
                Triple("D", "\u2666\uFE0E", 0xFFFFA05A.toInt()),
            )
        }
    }

    /** Text that gets smaller rather than split a word across lines (narrow cards). */
    private class WholeWordText(context: Context) : TextView(context) {
        private var wanted = 0f

        override fun setTextSize(unit: Int, size: Float) {
            super.setTextSize(unit, size)
            wanted = textSize
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val room = MeasureSpec.getSize(widthMeasureSpec) - totalPaddingLeft - totalPaddingRight
            if (wanted > 0 && room > 0 && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                // Sized for the biggest, boldest span (a card's name), so that one fits too.
                val boost = (text as? Spanned)?.let { t -> t.getSpans(0, t.length, android.text.style.RelativeSizeSpan::class.java).maxOfOrNull { it.sizeChange } } ?: 1f
                val p = android.text.TextPaint(paint).apply { textSize = wanted * maxOf(1f, boost); typeface = Typeface.DEFAULT_BOLD }
                val longest = text.split(' ', '\n').maxOfOrNull { p.measureText(it) } ?: 0f
                val size = if (longest > room) wanted * room / longest * 0.98f else wanted
                if (size != textSize) super.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /**
     * Children in rows, wrapping when the next one doesn't fit, each row
     * centred or (with [centred] off) from the left. Past [maxRows], text
     * children switch to their short form (their tag), e.g. a voucher's
     * name without its effect; if that still doesn't fit, the last ones
     * give way to [more], which reads "+N more".
     */
    private class FlowRow(
        context: Context,
        private val gapX: Int,
        private val gapY: Int,
        private val maxRows: Int,
        private val centred: Boolean = true,
    ) : ViewGroup(context) {
        /** The "+N more" pill: a child of this row, kept out of the flow until needed. */
        var more: TextView? = null
        private var moreLabel = ""
        private val rows = mutableListOf<List<View>>()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val items = (0 until childCount).map { getChildAt(it) }.filter { it !== more && it.visibility != GONE }
            flow(widthMeasureSpec, items)
            // Short forms too when rows run over, or when one item alone is wider than the row.
            val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val tooWide = items.any { v ->
                v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                v.measuredWidth > room
            }
            if (rows.size > maxRows || tooWide) {
                for (v in items) {
                    val t = v as? TextView ?: continue
                    val short = t.tag as? CharSequence ?: continue
                    if (t.text != short) t.text = short
                }
                flow(widthMeasureSpec, items)
            }
            val m = more ?: return
            var cut = 0
            // Measured with the pill's current text. A parent can measure this
            // row more than once a layout at different widths, so the count is
            // only set after layout (see [onLayout]), from the final measure.
            while (rows.size > maxRows && cut < items.size) {
                cut++
                flow(widthMeasureSpec, items.dropLast(cut) + m)
            }
            moreLabel = Strings.t("+%s more", cut)
        }

        private fun flow(widthMeasureSpec: Int, items: List<View>) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val room = width - paddingLeft - paddingRight
            rows.clear()
            var row = mutableListOf<View>(); var used = 0; var height = paddingTop + paddingBottom; var rowH = 0
            for (v in items) {
                v.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                val w = v.measuredWidth + if (row.isEmpty()) 0 else gapX
                if (row.isNotEmpty() && used + w > room) {
                    rows += row; height += rowH + gapY
                    row = mutableListOf(); used = 0; rowH = 0
                }
                row += v; used += v.measuredWidth + if (row.size > 1) gapX else 0; rowH = maxOf(rowH, v.measuredHeight)
            }
            if (row.isNotEmpty()) { rows += row; height += rowH }
            setMeasuredDimension(width, if (items.isEmpty()) 0 else height)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            more?.let { m -> if (m in rows.flatten() && m.text.toString() != moreLabel) post { m.text = moreLabel } }
            val placed = rows.flatten().toSet()
            // Children left out of the flow (cut for "+N more", or the pill itself) get no room.
            for (i in 0 until childCount) getChildAt(i).let { if (it !in placed) it.layout(0, 0, 0, 0) }
            var y = paddingTop
            val room = width - paddingLeft - paddingRight
            for (row in rows) {
                val total = row.sumOf { it.measuredWidth } + gapX * (row.size - 1)
                var x = paddingLeft + if (centred) (room - total) / 2 else 0
                val h = row.maxOf { it.measuredHeight }
                for (v in row) {
                    v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
                    x += v.measuredWidth + gapX
                }
                y += h + gapY
            }
        }
    }

    /**
     * Scanlines plus darker corners over the panel, as strong as the game's
     * CRT slider ([strength] 0-1, the game's default is 0.7). The lines are
     * sized to the screen's density so they read as scanlines rather than a
     * faint hairline texture on a sharp screen.
     */
    private class CrtOverlay(context: Context) : View(context) {
        var strength = 0.7f
            set(v) {
                val c = v.coerceIn(0f, 1f)
                if (c == field) return
                field = c
                rebuild()
                invalidate()
            }
        private val lines = android.graphics.Paint()
        private val vignette = android.graphics.Paint()

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            rebuild()
        }

        private fun rebuild() {
            // One line every ~1.5 dp: dark band, then a lit band.
            val period = maxOf(3, (resources.displayMetrics.density * 1.5f).toInt())
            val dark = maxOf(1, period / 2)
            val alpha = (strength * 150).toInt().coerceIn(0, 255)
            val bmp = android.graphics.Bitmap.createBitmap(1, period, android.graphics.Bitmap.Config.ARGB_8888)
            for (y in 0 until period) bmp.setPixel(0, y, if (y >= period - dark) alpha shl 24 else 0)
            lines.shader = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
            if (width > 0) makeVignette(width, height)
        }

        private fun makeVignette(w: Int, h: Int) {
            val r = Math.hypot(w / 2.0, h / 2.0).toFloat()
            val edge = ((strength * 200).toInt().coerceIn(0, 255)) shl 24
            vignette.shader = android.graphics.RadialGradient(w / 2f, h / 2f, r,
                intArrayOf(0x00000000, 0x00000000, edge), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = makeVignette(w, h)

        override fun onDraw(canvas: android.graphics.Canvas) {
            if (strength <= 0f) return
            canvas.drawPaint(lines)
            canvas.drawPaint(vignette)
        }
    }

    companion object {
        private const val TAG = "BalatroSteam"
        private const val DIM_AFTER_MS = 60_000L
        const val PORT_FILE = "royale_companion_port"
        /**
         * Size the panel to the screen rather than to its density: the
         * layout is designed for about 360 dp on the short side. The Thor's
         * lower screen (1080 px at 2.3x, 468 dp) comes out at 1.3x; a small
         * 480 px screen shrinks a little to fit; a TV or monitor (connected
         * displays count as second screens too) grows, up to 2x.
         */
        private fun scaleFor(m: android.util.DisplayMetrics): Float {
            val shortDp = minOf(m.widthPixels, m.heightPixels) / m.density
            return (shortDp / 360f).coerceIn(0.85f, 2f)
        }

        fun portFile(ctx: Context) = File(Game.saveDir(ctx), PORT_FILE)

        private fun parseColor(s: String?): Int? =
            if (s == null || !s.startsWith("#")) null else runCatching { Color.parseColor(s) }.getOrNull()

        /** Game text colours are picked for light card backgrounds; lift the dark ones. */
        private fun readable(c: Int): Int {
            val hsv = FloatArray(3)
            Color.colorToHSV(c, hsv)
            if (hsv[2] < 0.55f) hsv[2] = if (hsv[1] < 0.2f) 0.75f else 0.85f
            return Color.HSVToColor(hsv)
        }

        private fun editionColor(e: String) = when (e) {
            "foil" -> 0xFF8FC9FF.toInt()
            "holo" -> 0xFFFF8FA8.toInt()
            "polychrome" -> 0xFFC5A3FF.toInt()
            "negative" -> 0xFFB0B0B0.toInt()
            else -> Ui.TEXT_DIM
        }

        private const val CARD_MIN_DP = 130f

        /** The game's Graphics settings, as the panel's Settings page shows them. */
        private data class Gfx(val shadows: Boolean, val smoothing: Boolean, val crt: Int, val bloom: Boolean, val simple: Boolean,
                               val contrast: Boolean, val motion: Boolean, val shake: Int) {
            companion object {
                fun from(j: JSONObject) = Gfx(j.optBoolean("shadows", true), j.optBoolean("smoothing", true),
                    j.optDouble("crt", 70.0).roundToInt(), j.optBoolean("bloom", false), j.optBoolean("simple", false),
                    j.optBoolean("contrast", false), j.optBoolean("motion", false), j.optDouble("shake", 50.0).roundToInt())
            }
        }

        /** A voucher and its upgrade: owning both shows one pill, named for the upgrade. */
        private class VoucherTier(val base: String, val upgrade: String)

        private val VOUCHERS = listOf(
            VoucherTier("v_overstock_norm", "v_overstock_plus"),
            VoucherTier("v_clearance_sale", "v_liquidation"),
            VoucherTier("v_hone", "v_glow_up"),
            VoucherTier("v_reroll_surplus", "v_reroll_glut"),
            VoucherTier("v_crystal_ball", "v_omen_globe"),
            VoucherTier("v_telescope", "v_observatory"),
            VoucherTier("v_grabber", "v_nacho_tong"),
            VoucherTier("v_wasteful", "v_recyclomancy"),
            VoucherTier("v_tarot_merchant", "v_tarot_tycoon"),
            VoucherTier("v_planet_merchant", "v_planet_tycoon"),
            VoucherTier("v_seed_money", "v_money_tree"),
            VoucherTier("v_blank", "v_antimatter"),
            VoucherTier("v_magic_trick", "v_illusion"),
            VoucherTier("v_hieroglyph", "v_petroglyph"),
            VoucherTier("v_directors_cut", "v_retcon"),
            VoucherTier("v_paint_brush", "v_palette"),
        )

        private const val CARDS_PER_ROW = 1
        /**
         * Most a column's text grows: the hands column stays a little
         * smaller than normal, the cards column at normal. Either shrinks
         * (down to [FILL_MIN]) when it overflows, e.g. hidden hands showing up.
         */
        private val FILL_START = floatArrayOf(0.95f, 1f)
        private const val FILL_MIN = 0.85f
        private const val GRID_MIN = 0.7f
        /** Hands the game hides until first played; marked with a ✦ once they show up. */
        private val SECRET_HANDS = setOf("Five of a Kind", "Flush House", "Flush Five")
        private const val SECRET = 0xFFD9A8FF.toInt()
        /** The game's own chips blue and mult red, brighter than the launcher's pastels. */
        private const val CHIPS = 0xFF009DFF.toInt()
        private const val MULT = 0xFFFE5F55.toInt()
        private const val CONSUMABLE = 0xFFC786FF.toInt()

        /** Hand names short enough that the hands column never truncates them. */
        private fun shortHand(name: String) = when (name) {
            "Straight Flush" -> "Str. Flush"
            "Three of a Kind" -> "3 of a Kind"
            "Four of a Kind" -> "4 of a Kind"
            "Five of a Kind" -> "5 of a Kind"
            else -> name
        }

        /** Numbers as the game sends them: integers plain, big ones (as strings) as they are. */
        private fun num(v: Any?): String = when (v) {
            null, JSONObject.NULL -> "0"
            is Int, is Long -> String.format("%,d", (v as Number).toLong())
            is Double -> if (v == Math.floor(v) && Math.abs(v) < 1e15) String.format("%,d", v.toLong()) else String.format("%.3g", v)
            else -> v.toString()
        }
    }
}
