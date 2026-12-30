// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Profile(val id: String, name: String) {
    var title by mutableStateOf(name)
    val tabs = mutableStateListOf<Tab>()
    var current by mutableStateOf<Tab?>(null)
    val pins = mutableStateListOf<String>().also { it.addAll(defaultPins) }
    companion object {
        val defaultPins = listOf("https://www.wikipedia.org/", "https://www.openstreetmap.org/",
            "https://www.gutenberg.org/", "https://www.nasa.gov/")
    }
    val bookmarks = mutableStateListOf<String>()
    val history = mutableStateListOf<String>()
}

/** Private, versioned store. Only the retirement journal survives profile deletion. */
class Catalog private constructor(context: Context) {
    companion object {
        @Volatile private var shared: Catalog? = null
        fun get(context: Context): Catalog = shared ?: synchronized(this) {
            shared ?: Catalog(context.applicationContext).also { shared = it }
        }
    }
    private val prefs = context.getSharedPreferences("ribat.profiles", Context.MODE_PRIVATE)
    private val legacy = mapOf("DEFAULT" to "Default", "A" to "Work", "B" to "Personal")
    val profiles = mutableStateListOf<Profile>()
    private val retired = prefs.getStringSet("retired", emptySet()).orEmpty().toList().takeLast(512).toMutableSet()
    val pending = prefs.getStringSet("pending", emptySet()).orEmpty().toMutableSet()

    init {
        val saved = prefs.getString("profiles.v1", null)
        val recovered = runCatching {
            val rows = JSONArray(requireNotNull(saved))
            val loaded = List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val id = row.getString("id")
                val title = row.getString("title")
                require(valid(id) && title.isNotBlank())
                Profile(id, title).apply {
                    if (prefs.contains("pins.$id")) {
                        pins.clear()
                        pins.addAll(read("pins", id).take(24))
                    }
                    history.addAll(read("history", id).take(250))
                    bookmarks.addAll(read("bookmarks", id))
                }
            }
            require(loaded.isNotEmpty() && loaded.distinctBy { it.id }.size == loaded.size)
            loaded
        }.getOrNull()
        if (recovered != null) profiles.addAll(recovered)
        else {
            // Never attach an orphaned context to a freshly seeded profile.
            for ((key, title) in legacy) {
                val id = prefs.getString(key, null)?.takeIf { saved == null && valid(it) }
                profiles.add(Profile(id ?: fresh(), title))
            }
            if (saved != null) {
                val edit = prefs.edit()
                for (key in prefs.all.keys.filter { it.startsWith("pins.") || it.startsWith("history.") || it.startsWith("bookmarks.") }) {
                    val id = key.substringAfter('.')
                    if (valid(id)) pending.add(id)
                    edit.remove(key)
                }
                check(edit.putStringSet("pending", pending.toSet()).commit())
            }
        }
        persist()
    }

    private fun valid(id: String) = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false) &&
        id !in retired && id !in pending && profiles.none { it.id == id }

    private fun read(kind: String, id: String): List<String> = runCatching {
        val rows = JSONArray(prefs.getString("$kind.$id", "[]"))
        List(rows.length()) { rows.getString(it) }
    }.getOrElse {
        check(prefs.edit().remove("$kind.$id").commit())
        emptyList()
    }

    private fun fresh(): String = generateSequence { UUID.randomUUID().toString() }.first(::valid)

    // The catalog must be durable before dispatching context deletion. Check commit's result.
    private fun persist(removed: String? = null) {
        val rows = JSONArray()
        profiles.forEach { rows.put(JSONObject().put("id", it.id).put("title", it.title)) }
        val edit = prefs.edit().putString("profiles.v1", rows.toString())
            .putStringSet("retired", retired.toSet()).putStringSet("pending", pending.toSet())
        legacy.keys.forEach { edit.remove(it) }
        if (removed != null) edit.remove("pins.$removed").remove("history.$removed").remove("bookmarks.$removed")
        check(edit.commit())
    }

    fun create(title: String) = Profile(fresh(), title).also {
        profiles.add(it)
        persist()
    }

    fun rename(profile: Profile, title: String) {
        profile.title = title
        persist()
    }

    fun retire(profile: Profile, replace: Boolean) {
        require(profile.tabs.isEmpty() && (replace || profiles.size > 1))
        val position = profiles.indexOf(profile)
        profiles.removeAt(position)
        retired.add(profile.id)
        while (retired.size > 512) retired.remove(retired.first())
        pending.add(profile.id)
        profile.history.clear()
        profile.current = null
        profile.pins.clear()
        profile.bookmarks.clear()
        if (replace) profiles.add(position, Profile(fresh(), profile.title))
        persist(profile.id)
    }

    fun cleared(id: String) {
        pending.remove(id)
        check(prefs.edit().putStringSet("pending", pending.toSet()).commit())
    }

    fun visit(profile: Profile, url: String) {
        if (profile.history.firstOrNull() == url) return
        profile.history.remove(url)
        profile.history.add(0, url)
        if (profile.history.size > 250) profile.history.removeAt(250)
        check(prefs.edit().putString("history.${profile.id}", JSONArray(profile.history).toString()).commit())
    }

    fun pin(profile: Profile, url: String) {
        if (!profile.pins.remove(url) && profile.pins.size < 24) profile.pins.add(url)
        check(prefs.edit().putString("pins.${profile.id}", JSONArray(profile.pins).toString()).commit())
    }

    fun bookmark(profile: Profile, url: String) {
        if (!profile.bookmarks.remove(url)) profile.bookmarks.add(0, url)
        check(prefs.edit().putString("bookmarks.${profile.id}", JSONArray(profile.bookmarks).toString()).commit())
    }
}
