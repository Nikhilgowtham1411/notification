package com.nikhil.notifdetective

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification
import org.json.JSONObject

class NotifListener : NotificationListenerService() {

    companion object {
        @Volatile
        var instance: NotifListener? = null
        const val FORCE_CHANNEL = "force_banner"
        const val PREFS = "prefs"
        const val KEY_FORCE = "force_repost"

        fun importanceName(i: Int): String = when (i) {
            0 -> "NONE"
            1 -> "MIN"
            2 -> "LOW"
            3 -> "DEFAULT"
            4 -> "HIGH"
            5 -> "MAX"
            else -> "?($i)"
        }

        fun removalName(r: Int): String = when (r) {
            1 -> "tapped"
            2 -> "swiped"
            3 -> "clear all"
            4 -> "error"
            5 -> "package changed"
            6 -> "user stopped app"
            7 -> "app banned"
            8 -> "APP cancelled it"
            9 -> "APP cancelled all"
            10 -> "listener cancelled"
            11 -> "listener cancelled all"
            12 -> "group summary cancelled"
            13 -> "group optimization"
            14 -> "app suspended"
            15 -> "profile off"
            16 -> "unautobundle"
            17 -> "channel banned"
            18 -> "snoozed"
            19 -> "timeout"
            20 -> "channel removed"
            21 -> "data cleared"
            22 -> "removed from recents"
            else -> "reason $r"
        }

        fun effectsName(mask: Int): String {
            if (mask == 0) return ""
            val names = ArrayList<String>()
            if (mask and 1 != 0) names.add("screen-off")
            if (mask and 2 != 0) names.add("screen-on")
            if (mask and 4 != 0) names.add("full-screen")
            if (mask and 8 != 0) names.add("lights")
            if (mask and 16 != 0) names.add("pop-up/peek")
            if (mask and 32 != 0) names.add("status-bar icon")
            if (mask and 64 != 0) names.add("badge")
            if (mask and 128 != 0) names.add("ambient")
            if (mask and 256 != 0) names.add("notification list/shade")
            return names.joinToString(", ")
        }
    }

    private val lastRepost = HashMap<String, Long>()

    override fun onListenerConnected() {
        instance = this
        sys("Listener connected")
        try {
            val rm = currentRanking
            activeNotifications?.forEach { handle(it, rm, "ACTIVE", -1) }
        } catch (_: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        instance = null
        sys("Listener DISCONNECTED (system or battery saver killed it)")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        handle(sbn, rankingMap, "POST", -1)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        handle(sbn, rankingMap, "REMOVED", reason)
    }

    private fun sys(msg: String) {
        val o = JSONObject()
        o.put("t", System.currentTimeMillis())
        o.put("ev", "SYSTEM")
        o.put("msg", msg)
        Store.add(applicationContext, o)
    }

    private fun appLabel(pkg: String): String {
        return try {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private fun handle(sbn: StatusBarNotification, rankingMap: RankingMap?, ev: String, reason: Int) {
        try {
            val n = sbn.notification
            val extras = n.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = (extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""

            var importance = -1
            var channel: NotificationChannel? = null
            var suppressed = 0
            var matches = true
            var suspended = false
            if (rankingMap != null) {
                val r = Ranking()
                if (rankingMap.getRanking(sbn.key, r)) {
                    importance = r.importance
                    channel = r.channel
                    suppressed = r.suppressedVisualEffects
                    matches = r.matchesInterruptionFilter()
                    suspended = r.isSuspended
                }
            }

            val o = JSONObject()
            val now = System.currentTimeMillis()
            o.put("t", now)
            o.put("ev", ev)
            o.put("pkg", sbn.packageName)
            o.put("app", appLabel(sbn.packageName))
            o.put("title", title)
            o.put("text", text)
            o.put("importance", importance)
            o.put("chId", channel?.id ?: n.channelId ?: "")
            o.put("chName", channel?.name?.toString() ?: "")
            o.put("chImportance", channel?.importance ?: -1)
            o.put("sound", channel?.sound != null)
            o.put("bypassDnd", channel?.canBypassDnd() ?: false)
            o.put("chLock", channel?.lockscreenVisibility ?: -1000)
            o.put("suppressed", suppressed)
            o.put("matchesFilter", matches)
            o.put("suspended", suspended)
            o.put("visibility", n.visibility)
            o.put("flags", n.flags)
            o.put("postTime", sbn.postTime)
            o.put("reason", reason)
            if (ev == "REMOVED") {
                o.put("lifetime", now - sbn.postTime)
            }
            Store.add(applicationContext, o)

            if (ev == "POST") {
                maybeRepost(sbn, title, text, importance)
            }
        } catch (e: Exception) {
            sys("Error handling notification: ${e.message}")
        }
    }

    private fun maybeRepost(sbn: StatusBarNotification, title: String, text: String, importance: Int) {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_FORCE, false)) return
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (importance in 0..2) return
        if (title.isEmpty() && text.isEmpty()) return

        val now = System.currentTimeMillis()
        val last = lastRepost[sbn.key] ?: 0L
        if (now - last < 1500) return
        lastRepost[sbn.key] = now
        if (lastRepost.size > 200) lastRepost.clear()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(FORCE_CHANNEL) == null) {
            val ch = NotificationChannel(FORCE_CHANNEL, "Forced pop-up copies", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
        val label = appLabel(sbn.packageName)
        val b = Notification.Builder(this, FORCE_CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle("$label: ${if (title.isNotEmpty()) title else "New notification"}")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
        n.contentIntent?.let { b.setContentIntent(it) }
        nm.notify(("force" + sbn.key).hashCode(), b.build())
    }
}
