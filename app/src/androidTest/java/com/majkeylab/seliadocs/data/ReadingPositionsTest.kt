package com.majkeylab.seliadocs.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadingPositionsTest {
    @Test
    fun theLatestPageOfEachNotebookSurvivesRecreation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "positions-${System.nanoTime()}.preferences_pb")
        val firstJob = SupervisorJob()
        val secondJob = SupervisorJob()
        try {
            val firstScope = CoroutineScope(firstJob + Dispatchers.IO)
            val store = PreferenceDataStoreFactory.create(scope = firstScope) { file }
            val first = ReadingPositions(store, firstScope)
            first.load()
            assertNull(first.pageFor("physics"))
            repeat(20) { first.remember("physics", "page-$it") }
            first.remember("biology", "cells")
            first.remember("deleted", "gone")
            first.forget("deleted")
            assertEquals("page-19", first.pageFor("physics"))
            val expected = mapOf<String, Any>("physics" to "page-19", "biology" to "cells")
            withTimeout(10_000) {
                store.data.first { stored -> stored.asMap().mapKeys { it.key.name } == expected }
            }
            firstJob.cancelAndJoin()

            val secondScope = CoroutineScope(secondJob + Dispatchers.IO)
            val reopened =
                ReadingPositions(PreferenceDataStoreFactory.create(scope = secondScope) { file }, secondScope)
            // A page opened before the file is read is newer than the stored one.
            reopened.remember("biology", "enzymes")
            reopened.load()
            assertEquals("page-19", reopened.pageFor("physics"))
            assertEquals("enzymes", reopened.pageFor("biology"))
            assertNull(reopened.pageFor("deleted"))
        } finally {
            firstJob.cancelAndJoin()
            secondJob.cancelAndJoin()
            file.delete()
        }
    }
}
