package com.nikhil.notifdetective

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val bg = Color.parseColor("#0E1116")
    private val card = Color.parseColor("#1A1F27")
    private val cardBad = Color.parseColor("#3A1E22")
    private val fg = Color.parseColor("#E6EDF3")
    private val dim = Color.parseColor("#8B98A5")
    private val accent = Color.parseColor("#4C9AFF")

    private lateinit var statusView: TextView
    private lateinit var logBox: LinearLayout
    private lateinit var filterBtn: Button
    private var flaggedOnly = false
    private var lastSig = ""
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1500)
        }
    }
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundBg(color: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(14).toFloat()
        return g
    }

    private fun makeButton(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setTextColor(Color.WHITE)
        b.background = roundBg(accent)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(8)
        b.layoutParams = lp
        b.setOnClickListener { onClick() }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bg)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(40), dp(16), dp(32))
        scroll.addView(root)

        val title = TextView(this)
        title.text = "Notif Detective"
        title.textSize = 26f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(fg)
        root.addView(title)

        val sub = TextView(this)
        sub.text = "Finds which app makes a sound without showing a notification."
        sub.setTextColor(dim)
        sub.textSize = 13f
        root.addView(sub)

        statusView = TextView(this)
        statusView.setTextColor(fg)
        statusView.textSize = 14f
        statusView.setPadding(dp(14), dp(12), dp(14), dp(12))
        statusView.background = roundBg(card)
        val slp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        slp.topMargin = dp(14)
        statusView.layoutParams = slp
        root.addView(statusView)

        root.addView(makeButton("1. Give notification access (must)") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        root.addView(makeButton("2. Allow this app to post notifications") { requestPostPermission() })
        root.addView(makeButton("3. Stop battery restriction for this app") { requestBattery() })

        val sw = Switch(this)
        sw.text = "Force pop-up copy of every alerting notification"
        sw.setTextColor(fg)
        sw.isChecked = getSharedPreferences(NotifListener.PREFS, MODE_PRIVATE).getBoolean(NotifListener.KEY_FORCE, false)
        sw.setPadding(0, dp(14), 0, dp(6))
        sw.setOnCheckedChangeListener { _, on ->
            getSharedPreferences(NotifListener.PREFS, MODE_PRIVATE).edit().putBoolean(NotifListener.KEY_FORCE, on).apply()
        }
        root.addView(sw)

        val soundBtn = makeButton("\uD83D\uDD0A Sound just played! Which app?") { soundDetective() }
        soundBtn.background = roundBg(Color.parseColor("#D9534F"))
        root.addView(soundBtn)

        root.addView(makeButton("Test notification now") { postTest(0L) })
        root.addView(makeButton("Test in 10 sec (lock the screen now)") { postTest(10000L) })
        root.addView(makeButton("Open Do Not Disturb settings") {
            startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
        })

        val head = TextView(this)
        head.text = "Live log (newest first)"
        head.textSize = 18f
        head.setTypeface(null, Typeface.BOLD)
        head.setTextColor(fg)
        head.setPadding(0, dp(22), 0, dp(4))
        root.addView(head)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        filterBtn = Button(this)
        filterBtn.isAllCaps = false
        filterBtn.text = "Showing: ALL"
        filterBtn.setOnClickListener {
            flaggedOnly = !flaggedOnly
            filterBtn.text = if (flaggedOnly) "Showing: SUSPICIOUS only" else "Showing: ALL"
            lastSig = ""
            refresh()
        }
        val clr = Button(this)
        clr.isAllCaps = false
        clr.text = "Clear log"
        clr.setOnClickListener {
            Store.clear(this)
            lastSig = ""
            refresh()
        }
        val rlp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(filterBtn, rlp)
        row.addView(clr, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(row)

        logBox = LinearLayout(this)
        logBox.orientation = LinearLayout.VERTICAL
        root.addView(logBox)

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    // ---------- actions ----------

    private fun requestPostPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            i.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            startActivity(i)
        }
    }

    private fun requestBattery() {
        try {
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            i.data = Uri.parse("package:$packageName")
            startActivity(i)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun postTest(delayMs: Long) {
        val send = Runnable {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel("test_high") == null) {
                val ch = NotificationChannel("test_high", "Test (loud pop-up)", NotificationManager.IMPORTANCE_HIGH)
                ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                nm.createNotificationChannel(ch)
            }
            val n = Notification.Builder(this, "test_high")
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle("Test notification")
                .setContentText("If you can read this, notifications work. Time " + timeFmt.format(Date()))
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .build()
            nm.notify(777, n)
        }
        if (delayMs <= 0) {
            send.run()
        } else {
            Toast.makeText(this, "Lock the screen now. Test comes in 10 sec.", Toast.LENGTH_LONG).show()
            handler.postDelayed(send, delayMs)
        }
    }

    private fun soundDetective() {
        val now = System.currentTimeMillis()
        val recent = Store.snapshot(this).filter {
            it.optString("ev") == "POST" && now - it.optLong("t") <= 30000
        }.reversed()
        val msg = StringBuilder()
        if (recent.isEmpty()) {
            msg.append("No notification was posted in the last 30 seconds.\n\n")
            msg.append("So the sound is probably NOT a normal notification. It may be an app playing a sound directly ")
            msg.append("(alarm, call, game, system sound), or the Listener is not running (check status above).")
        } else {
            msg.append("Posted in the last 30 sec:\n\n")
            recent.forEach {
                val ago = (now - it.optLong("t")) / 1000
                msg.append("• ${it.optString("app")} (${it.optString("pkg")})\n")
                msg.append("   ${ago}s ago, ${NotifListener.importanceName(it.optInt("importance"))}")
                msg.append(if (it.optBoolean("sound")) ", has sound" else ", no channel sound")
                val why = reasons(it)
                if (why.isNotEmpty()) msg.append("\n   ⚠ ${why.joinToString("; ")}")
                msg.append("\n\n")
            }
        }
        AlertDialog.Builder(this).setTitle("Sound detective").setMessage(msg.toString())
            .setPositiveButton("OK", null).show()
    }

    // ---------- analysis ----------

    private fun reasons(o: JSONObject): List<String> {
        val r = ArrayList<String>()
        if (o.optString("ev") == "SYSTEM") return r
        val imp = o.optInt("importance", -1)
        if (imp in 0..2) r.add("importance ${NotifListener.importanceName(imp)}: no pop-up")
        val sup = o.optInt("suppressed")
        if (sup != 0) r.add("Do Not Disturb hides: " + NotifListener.effectsName(sup))
        if (!o.optBoolean("matchesFilter", true)) r.add("blocked by Do Not Disturb filter")
        if (o.optBoolean("suspended")) r.add("app is suspended")
        if (o.optInt("chLock", -1000) == -1 || o.optInt("visibility") == -1) r.add("hidden on lock screen")
        if (o.optString("ev") == "REMOVED") {
            val life = o.optLong("lifetime", -1)
            val reason = o.optInt("reason")
            if (life in 0..3000 && (reason == 8 || reason == 9)) r.add("app deleted it after ${life}ms")
        }
        return r
    }

    private fun isSuspicious(o: JSONObject): Boolean {
        if (o.optString("ev") == "SYSTEM") return true
        return reasons(o).isNotEmpty()
    }

    private fun refresh() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val granted = try {
            nm.isNotificationListenerAccessGranted(ComponentName(this, NotifListener::class.java))
        } catch (_: Exception) {
            false
        }
        val sb = StringBuilder()
        sb.append(if (granted) "✅" else "❌").append(" Notification access: ").append(if (granted) "ON" else "OFF (tap button 1)").append("\n")
        sb.append(if (NotifListener.instance != null) "✅" else "❌").append(" Listener running: ")
            .append(if (NotifListener.instance != null) "yes" else "no").append("\n")
        sb.append(if (nm.areNotificationsEnabled()) "✅" else "❌").append(" This app can post: ")
            .append(if (nm.areNotificationsEnabled()) "yes" else "no (tap button 2)").append("\n")
        sb.append(if (pm.isIgnoringBatteryOptimizations(packageName)) "✅" else "⚠️").append(" Battery unrestricted: ")
            .append(if (pm.isIgnoringBatteryOptimizations(packageName)) "yes" else "no (tap button 3)").append("\n")
        val f = nm.currentInterruptionFilter
        val fname = when (f) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "OFF (all allowed)"
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "ON: priority only"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "ON: total silence"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "ON: alarms only"
            else -> "unknown"
        }
        sb.append(if (f == NotificationManager.INTERRUPTION_FILTER_ALL) "✅" else "⚠️").append(" Do Not Disturb: ").append(fname).append("\n")
        val pol = try {
            nm.notificationPolicy.suppressedVisualEffects
        } catch (_: Exception) {
            0
        }
        if (pol != 0) {
            sb.append("⚠️ DND policy hides: ").append(NotifListener.effectsName(pol)).append("\n")
        }
        statusView.text = sb.toString().trimEnd()

        val all = Store.snapshot(this).reversed()
        val list = if (flaggedOnly) all.filter { isSuspicious(it) } else all
        val shown = list.take(80)
        val sig = "${all.size}|${shown.size}|${if (shown.isNotEmpty()) shown[0].optLong("t") else 0}|$flaggedOnly"
        if (sig == lastSig) return
        lastSig = sig
        logBox.removeAllViews()
        if (shown.isEmpty()) {
            val t = TextView(this)
            t.text = if (granted) "Nothing yet. Wait for a notification, or press a Test button." else "Give notification access first (button 1)."
            t.setTextColor(dim)
            t.setPadding(0, dp(12), 0, 0)
            logBox.addView(t)
            return
        }
        shown.forEach { logBox.addView(entryView(it)) }
    }

    private fun entryView(o: JSONObject): View {
        val tv = TextView(this)
        val ev = o.optString("ev")
        val time = timeFmt.format(Date(o.optLong("t")))
        val sb = StringBuilder()
        if (ev == "SYSTEM") {
            sb.append("$time  ⚙ ${o.optString("msg")}")
        } else {
            sb.append("$time  $ev  ${o.optString("app")}\n")
            sb.append(o.optString("pkg")).append("\n")
            val t = o.optString("title")
            val x = o.optString("text")
            if (t.isNotEmpty() || x.isNotEmpty()) sb.append("“").append(t).append("” ").append(x.take(80)).append("\n")
            sb.append("channel: ").append(o.optString("chName").ifEmpty { o.optString("chId") })
            sb.append("  •  ").append(NotifListener.importanceName(o.optInt("importance")))
            sb.append("  •  sound: ").append(if (o.optBoolean("sound")) "yes" else "no")
            if (ev == "REMOVED") {
                sb.append("\nremoved: ").append(NotifListener.removalName(o.optInt("reason")))
                sb.append(" after ").append(o.optLong("lifetime") / 1000).append("s")
            }
            val why = reasons(o)
            why.forEach { sb.append("\n⚠ ").append(it) }
        }
        tv.text = sb.toString()
        tv.textSize = 12.5f
        tv.setTextColor(fg)
        tv.setPadding(dp(12), dp(10), dp(12), dp(10))
        tv.background = roundBg(if (isSuspicious(o) && ev != "SYSTEM") cardBad else card)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(8)
        tv.layoutParams = lp
        tv.gravity = Gravity.START
        val pkg = o.optString("pkg")
        if (pkg.isNotEmpty()) {
            tv.setOnClickListener {
                try {
                    val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    i.putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                    startActivity(i)
                } catch (_: Exception) {
                }
            }
        }
        return tv
    }
}
