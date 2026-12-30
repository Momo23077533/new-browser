// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.content.Context
import androidx.core.content.edit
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
    val bookmarks = mutableStateListOf<String>()
    val history = mutableStateListOf<String>()
}

/** Private, versioned store. Only the retirement journal survives profile deletion. */
class Catalog(context: Context) {
    private val prefs = context.getSharedPreferences("ribat.profiles", Context.MODE_PRIVATE)
    private val legacy = mapOf("DEFAULT" to "Default", "A" to "Work", "B" to "Personal")
    val profiles = mutableStateListOf<Profile>()
    private val retired = prefs.getStringSet("retired", emptySet()).orEmpty().toMutableSet()
    val pending = prefs.getStringSet("pending", emptySet()).orEmpty().toMutableSet()

    init {
        val saved = prefs.getString("profiles.v1", null)
        if (saved == null) {
            for ((key, title) in legacy) profiles.add(Profile(prefs.getString(key, null) ?: fresh(), title))
            persist()
        } else {
            val rows = JSONArray(saved)
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val profile = Profile(row.getString("id"), row.getString("title"))
                require(profile.id !in retired && profiles.none { it.id == profile.id })
                profile.history.addAll(read("history", profile.id))
                profile.bookmarks.addAll(read("bookmarks", profile.id))
                profiles.add(profile)
            }
            require(profiles.isNotEmpty())
        }
    }

    private fun read(kind: String, id: String): List<String> {
        val rows = JSONArray(prefs.getString("$kind.$id", "[]"))
        return List(rows.length()) { rows.getString(it) }
    }

    private fun fresh(): String = generateSequence { UUID.randomUUID().toString() }
        .first { id -> id !in retired && profiles.none { it.id == id } }

    // The catalog must be durable before dispatching context deletion. Check commit's result.
    private fun persist(removed: String? = null) {
        val rows = JSONArray()
        profiles.forEach { rows.put(JSONObject().put("id", it.id).put("title", it.title)) }
        val edit = prefs.edit().putString("profiles.v1", rows.toString())
            .putStringSet("retired", retired.toSet()).putStringSet("pending", pending.toSet())
        legacy.keys.forEach { edit.remove(it) }
        if (removed != null) edit.remove("history.$removed").remove("bookmarks.$removed")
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
        pending.add(profile.id)
        profile.history.clear()
        profile.bookmarks.clear()
        if (replace) profiles.add(position, Profile(fresh(), profile.title))
        persist(profile.id)
    }

    fun cleared(id: String) {
        pending.remove(id)
        prefs.edit { putStringSet("pending", pending.toSet()) }
    }

    fun visit(profile: Profile, url: String) {
        if (profile.history.firstOrNull() == url) return
        profile.history.remove(url)
        profile.history.add(0, url)
        if (profile.history.size > 250) profile.history.removeAt(250)
        prefs.edit { putString("history.${profile.id}", JSONArray(profile.history).toString()) }
    }

    fun bookmark(profile: Profile, url: String) {
        if (!profile.bookmarks.remove(url)) profile.bookmarks.add(0, url)
        prefs.edit { putString("bookmarks.${profile.id}", JSONArray(profile.bookmarks).toString()) }
    }
}
