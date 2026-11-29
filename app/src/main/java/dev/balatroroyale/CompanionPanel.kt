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

/**
 * The second screen on dual-screen devices (the AYN Thor's lower display):
 * run info (blind, score, money, poker hand levels, jokers and consumables
 * with their descriptions) and launcher tools (pause, sync, speed, quit).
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
        /** The chosen accent, or null for each section's own colour. */
        private val accent: Int? = Settings.PANEL_ACCENTS.getOrNull(look.panelAccent)?.second?.takeIf { it != 0 }
        private fun accentOr(c: Int) = accent ?: c

        /**
         * The panel's own context, scaled up: the Thor's lower screen is small
         * and dense (1240x1080 at 2.3x is only ~540x470 dp), so 1:1 sizes read
         * tiny there.
         */
        private val ui: Context by lazy {
            val base = getContext()
            val cfg = android.content.res.Configuration(base.resources.configuration)
            val size = Settings.PANEL_SIZES.getOrNull(look.panelSize)?.second ?: 1f
            cfg.densityDpi = (cfg.densityDpi * scaleFor(base.resources.displayMetrics) * size).toInt()
            android.view.ContextThemeWrapper(base, base.theme).apply { applyOverrideConfiguration(cfg) }
        }

        private lateinit var header: LinearLayout
        private lateinit var leftCol: LinearLayout
        private lateinit var rightCol: LinearLayout
        private lateinit var status: TextView
        private lateinit var speedButton: TextView
        private lateinit var quitButton: TextView
        private var dim: View? = null
        private var crt: CrtOverlay? = null
        private var swirl: SwirlView? = null
        private var cardColumns = 1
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
        private val disarm = Runnable { quitArmed = false; quitButton.text = "Quit to launcher" }

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val c = ui
            header = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            leftCol = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            rightCol = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            status = text("", 12f, Ui.TEXT_FAINT).apply { gravity = Gravity.CENTER }

            fun scroll(child: View) = ScrollView(c).apply {
                isVerticalScrollBarEnabled = false
                addView(child)
            }
            // Cards per row follow the width the card column really gets
            // (about 100 dp per card, up to 3), so a smaller text size or a
            // bigger second screen fits more side by side.
            rightCol.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or_, _ ->
                if (r - l == or_ - ol) return@addOnLayoutChangeListener
                val cols = ((r - l) / c.resources.displayMetrics.density / CARD_MIN_DP).toInt().coerceIn(1, 3)
                if (cols != cardColumns) { cardColumns = cols; v.post { render() } }
            }
            val metrics = c.resources.displayMetrics
            val handsMode = look.panelHands
            val compact = handsMode == Settings.HANDS_COMPACT
            val columns: View = if (handsMode == Settings.HANDS_OFF) {
                scroll(rightCol)
            } else if (metrics.widthPixels >= metrics.heightPixels) {
                // Landscape (the Thor's lower screen): hands beside cards.
                LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(scroll(leftCol), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = c.dp(8) })
                    addView(scroll(rightCol), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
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
            val tools = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                for ((i, b) in listOf(
                    c.secondaryButton("Pause", Ui.GOLD) { send("pause") },
                    c.secondaryButton("Sync now", Ui.BLUE) {
                        SyncReceiver.requestPush(activity, 0, true)
                        note = "Syncing with Steam Cloud…"
                        render()
                    },
                    speedButton,
                    quitButton,
                ).withIndex()) {
                    b.isFocusable = false
                    b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    b.maxLines = 1
                    b.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, TypedValue.COMPLEX_UNIT_SP)
                    b.setPadding(c.dp(6), c.dp(10), c.dp(6), c.dp(10))
                    addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, if (i == 3) 1.4f else 1f).apply {
                        if (i > 0) marginStart = c.dp(6)
                    })
                }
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
                addView(columns, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = c.dp(6) })
                addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(4) })
                addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(4) })
            }
            setContentView(FrameLayout(c).apply {
                // A few frames a second is plenty for a slow swirl on a screen
                // you glance at; it stops entirely while dimmed.
                addView(SwirlView(c, Themes.get(look.theme), 8, look.movingBackground).also { swirl = it })
                // Most panel text sits straight on the swirl, not on a card.
                addView(View(c).apply { setBackgroundColor(0x33000000) })
                addView(content)
                if (look.panelCrt) addView(CrtOverlay(c).also { crt = it })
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

        private fun speeds() = listOf(0.5, 1.0, 2.0, 4.0, 8.0, 16.0)
        private fun speedLabel(v: Double) = if (v == Math.floor(v)) "${v.toInt()}" else "$v"

        private fun cycleSpeed() {
            val cur = lastSnapshot?.optDouble("speed", 1.0) ?: 1.0
            val list = speeds()
            val next = list.firstOrNull { it > cur + 1e-6 } ?: list.first()
            send("speed", speedLabel(next))
            speedButton.text = "Speed ${speedLabel(next)}×"
        }

        private fun quit() {
            if (!quitArmed) {
                quitArmed = true
                quitButton.text = "Tap again to quit"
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
            speedButton.text = "Speed ${speedLabel(snap?.optDouble("speed", 1.0) ?: 1.0)}×"
            val last = SyncStatus.lastOk(activity)
            val now = System.currentTimeMillis()
            status.text = note ?: Mods.cloudNote(activity) ?: when {
                last <= 0 -> ""
                now - last < DateUtils.MINUTE_IN_MILLIS -> "Steam Cloud: synced just now"
                else -> "Steam Cloud: last synced " + DateUtils.getRelativeTimeSpanString(last, now, DateUtils.MINUTE_IN_MILLIS)
            }
            header.removeAllViews(); leftCol.removeAllViews(); rightCol.removeAllViews()
            if (snap == null || snap.optString("stage") != "run") {
                renderIdle(snap)
                return
            }
            renderHeader(snap)
            renderHands(snap.optJSONArray("hands"), snap.optInt("royal_flushes"))
            renderCards("Jokers", snap.optJSONArray("jokers"), snap.optInt("joker_limit", 5), Ui.BLUE)
            renderCards("Consumables", snap.optJSONArray("consumables"), snap.optInt("consumable_limit", 2), 0xFFC786FF.toInt())
            val vouchers = snap.optJSONArray("vouchers")
            if (vouchers != null && vouchers.length() > 0) {
                rightCol.addView(title("Vouchers", Ui.GREEN))
                rightCol.addView(text((0 until vouchers.length()).joinToString(" · ") { vouchers.optString(it) }, 12f, Ui.TEXT_DIM))
            }
        }

        private fun renderIdle(snap: JSONObject?) {
            val c = ui
            header.addView(text("Balatro Royale", 26f, accentOr(Ui.GOLD), bold = true).apply { gravity = Gravity.CENTER })
            val msg = when {
                snap == null -> "Waiting for the game…"
                snap.optString("stage") == "error" -> "Run info unavailable: ${snap.optString("error")}"
                else -> "Start or continue a run on the main screen.\nRun info shows up here."
            }
            header.addView(text(msg, 14f, Ui.TEXT_DIM).apply {
                gravity = Gravity.CENTER
                setPadding(0, c.dp(16), 0, 0)
            })
        }

        /**
         * One line of run details. The blind only appears while one is being
         * played (score / target, plus the boss's name), and money sits at
         * the end of the same line.
         */
        private fun renderHeader(s: JSONObject) {
            val c = ui
            val blind = s.optJSONObject("blind")
            val stats = SpannableStringBuilder()
            fun stat(label: String, value: String, color: Int) {
                if (stats.isNotEmpty()) stats.append("   ")
                if (label.isNotEmpty()) stats.append("$label ", ForegroundColorSpan(Ui.TEXT_FAINT), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                stats.append(value, ForegroundColorSpan(color), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (blind != null) {
                val name = blind.optString("name")
                if (blind.optBoolean("boss") && name.isNotEmpty()) {
                    val color = parseColor(blind.optString("colour")) ?: Ui.RED
                    val start = stats.length
                    stats.append(" $name ")
                    stats.setSpan(BackgroundColorSpan(color), start, stats.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    stats.setSpan(ForegroundColorSpan(Color.WHITE), start, stats.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                stat("Score", "${num(s.opt("chips"))}/${num(blind.opt("chips"))}", Color.WHITE)
            }
            stat("Ante", "${s.optInt("ante")}/${s.optInt("win_ante", 8)}", Color.WHITE)
            stat("Round", "${s.optInt("round")}", Color.WHITE)
            stat("Hands", "${s.optInt("hands_left")}", CHIPS)
            stat("Discards", "${s.optInt("discards_left")}", MULT)
            stat("Deck", "${s.optInt("deck")}/${s.optInt("deck_total")}", Color.WHITE)
            stat("", "$" + num(s.opt("dollars")), Ui.GOLD)
            header.addView(TextView(c).apply {
                text = stats
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                // Shrinks to fit rather than wrapping when the score gets long.
                setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, TypedValue.COMPLEX_UNIT_SP)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(22)))
        }

        private fun renderHands(hands: JSONArray?, royals: Int = 0) {
            if (look.panelHands == Settings.HANDS_OFF) return
            val compact = look.panelHands == Settings.HANDS_COMPACT
            leftCol.addView(title("Poker hands", Ui.GOLD))
            if (hands == null) return
            val star = accentOr(Ui.GOLD)
            val c = ui
            // Column labels, lined up with the rows below.
            leftCol.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(c.dp(4), 0, c.dp(4), c.dp(1))
                addView(text("Lvl", 9f, Ui.TEXT_FAINT).apply { minWidth = c.dp(16) })
                addView(text("Hand", 9f, Ui.TEXT_FAINT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(text("Played", 9f, Ui.TEXT_FAINT).apply {
                    gravity = Gravity.END
                    minWidth = c.dp(34)
                    setPadding(0, 0, c.dp(6), 0)
                })
                if (!compact) addView(text("Chips × Mult", 9f, Ui.TEXT_FAINT).apply {
                    gravity = Gravity.CENTER
                    minWidth = c.dp(66)
                })
            })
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

        private fun renderCards(label: String, list: JSONArray?, limit: Int, accent: Int) {
            val count = list?.length() ?: 0
            rightCol.addView(title("$label  $count/$limit", accent))
            if (list == null || count == 0) {
                rightCol.addView(text("None", 12f, Ui.TEXT_FAINT).apply { setPadding(ui.dp(4), 0, 0, ui.dp(4)) })
                return
            }
            val c = ui
            val boxes = mutableListOf<View>()
            for (i in 0 until count) {
                val card = list.optJSONObject(i) ?: continue
                val box = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        cornerRadius = c.dp(8).toFloat()
                        setColor(0x1AFFFFFF)
                        setStroke(c.dp(1), if (card.optBoolean("debuffed")) Ui.RED else 0x22FFFFFF)
                    }
                    setPadding(c.dp(8), c.dp(4), c.dp(8), c.dp(5))
                }
                val name = SpannableStringBuilder(card.optString("name"))
                val edition = card.optString("edition").takeIf { it.isNotEmpty() && it != "false" }
                if (edition != null) {
                    name.append("  " + edition.replaceFirstChar { it.uppercase() },
                        ForegroundColorSpan(editionColor(edition)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (card.optBoolean("debuffed")) {
                    name.append("  Debuffed", ForegroundColorSpan(Ui.RED), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                box.addView(TextView(c).apply {
                    text = name
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                })
                val desc = card.optJSONArray("desc")
                if (desc != null && look.panelDescriptions) box.addView(TextView(c).apply {
                    text = description(desc)
                    setTextColor(Ui.TEXT_DIM)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                })
                boxes += box
            }
            // Side by side when the column has room: 1 per row beside full
            // poker hands, 2 beside compact hands, 3 with hands off.
            val perRow = cardColumns
            for (rowStart in boxes.indices step perRow) {
                val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
                for (j in 0 until perRow) {
                    val v = boxes.getOrNull(rowStart + j) ?: View(c)
                    row.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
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

        private fun title(t: String, color: Int) = LinearLayout(ui).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(2), ui.dp(4), 0, ui.dp(4))
            addView(View(ui).apply {
                background = GradientDrawable().apply { cornerRadius = ui.dp(2).toFloat(); setColor(accentOr(color)) }
            }, LinearLayout.LayoutParams(ui.dp(3), ui.dp(12)))
            addView(text(t.uppercase(), 11f, Ui.TEXT_DIM, bold = true).apply {
                letterSpacing = 0.1f
                setPadding(ui.dp(6), 0, 0, 0)
            })
        }

        private fun chipBox(t: String, color: Int) = text(t, 11f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            minWidth = ui.dp(26)
            background = GradientDrawable().apply { cornerRadius = ui.dp(4).toFloat(); setColor(color) }
            setPadding(ui.dp(4), 0, ui.dp(4), 0)
        }

        private fun text(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(ui).apply {
            text = t
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            if (bold) typeface = Typeface.DEFAULT_BOLD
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

        private const val CARD_MIN_DP = 100f
        /** Hands the game hides until first played; marked with a ✦ once they show up. */
        private val SECRET_HANDS = setOf("Five of a Kind", "Flush House", "Flush Five")
        private const val SECRET = 0xFFD9A8FF.toInt()
        /** The game's own chips blue and mult red, brighter than the launcher's pastels. */
        private const val CHIPS = 0xFF009DFF.toInt()
        private const val MULT = 0xFFFE5F55.toInt()

        /** Hand names short enough that the hands column never truncates them. */
        private fun shortHand(name: String) = when (name) {
            "Straight Flush" -> "Str. Flush"
            "Three of a Kind" -> "3 of a Kind"
            "Four of a Kind" -> "4 of a Kind"
            "Five of a Kind" -> "5 of a Kind"
            else -> name
        }

        private fun stateLabel(state: String) = when (state) {
            "SHOP" -> "Shop"
            "BLIND_SELECT" -> "Choose a blind"
            "ROUND_EVAL" -> "Cash out"
            "TAROT_PACK", "PLANET_PACK", "SPECTRAL_PACK", "STANDARD_PACK", "BUFFOON_PACK" -> "Booster pack"
            "GAME_OVER" -> "Game over"
            else -> "Run"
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
