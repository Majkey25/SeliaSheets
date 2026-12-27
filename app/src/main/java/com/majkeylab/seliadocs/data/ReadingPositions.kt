package com.majkeylab.seliadocs.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Remembers the page each notebook was last open on.
 *
 * Positions belong to this device. They stay out of the library database and its backups, so a lost file only
 * means that notebooks open on their first page.
 */
internal class ReadingPositions(
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val pages = ConcurrentHashMap<String, String>()

    /** Opening a notebook before the stored positions are read would replace its position with the first page. */
    @Volatile
    var loaded = false
        private set

    suspend fun load() {
        if (loaded) return
        try {
            store.data.first().asMap().forEach { (key, page) ->
                if (page is String) pages.putIfAbsent(key.name, page)
            }
        } catch (failure: IOException) {
            Log.w(TAG, "Could not read the last open pages", failure)
        }
        loaded = true
    }

    fun pageFor(notebookId: String): String? = pages[notebookId]

    fun remember(notebookId: String, pageId: String) {
        if (pages.put(notebookId, pageId) != pageId) save(notebookId)
    }

    fun forget(notebookId: String) {
        if (pages.remove(notebookId) != null) save(notebookId)
    }

    private fun save(notebookId: String) {
        scope.launch {
            try {
                store.edit { preferences ->
                    val key = stringPreferencesKey(notebookId)
                    // Read the position here, so the last of several quick page turns is the one that stays.
                    val page = pages[notebookId]
                    if (page == null) {
                        preferences.remove(key)
                    } else {
                        preferences[key] = page
                    }
                }
            } catch (failure: IOException) {
                Log.w(TAG, "Could not save the last open page", failure)
            }
        }
    }

    companion object {
        private const val TAG = "ReadingPositions"

        @Volatile
        private var instance: ReadingPositions? = null

        fun create(context: Context): ReadingPositions =
            instance
                ?: synchronized(this) {
                    instance
                        ?: ReadingPositions(
                                PreferenceDataStoreFactory.create(
                                    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                                ) {
                                    context.applicationContext.preferencesDataStoreFile("reading_positions")
                                },
                            )
                            .also { instance = it }
                }
    }
}
