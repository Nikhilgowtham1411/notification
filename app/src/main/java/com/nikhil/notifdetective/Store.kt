package com.nikhil.notifdetective

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Tiny in-process log of notification events, persisted as JSON lines. */
object Store {
    private const val MAX = 400
    private val lock = Any()
    private val items = ArrayList<JSONObject>()
    private var loaded = false
    private var file: File? = null

    private fun ensure(ctx: Context) {
        if (loaded) return
        val f = File(ctx.applicationContext.filesDir, "log.jsonl")
        file = f
        if (f.exists()) {
            try {
                f.readLines().forEach { line ->
                    try {
                        items.add(JSONObject(line))
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }
        loaded = true
    }

    fun add(ctx: Context, o: JSONObject) {
        synchronized(lock) {
            ensure(ctx)
            items.add(o)
            try {
                file?.appendText(o.toString() + "\n")
            } catch (_: Exception) {
            }
            if (items.size > MAX + 50) {
                val keep = ArrayList(items.takeLast(MAX))
                items.clear()
                items.addAll(keep)
                try {
                    file?.writeText(items.joinToString("\n") { it.toString() } + "\n")
                } catch (_: Exception) {
                }
            }
        }
    }

    fun snapshot(ctx: Context): List<JSONObject> {
        synchronized(lock) {
            ensure(ctx)
            return ArrayList(items)
        }
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            ensure(ctx)
            items.clear()
            try {
                file?.writeText("")
            } catch (_: Exception) {
            }
        }
    }
}
