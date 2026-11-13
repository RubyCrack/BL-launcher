package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.Downloads
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DiagnosticMediaStoreExportTest {
    private val context = RuntimeEnvironment.getApplication()
    private val source = File(context.cacheDir, "canbus_recording.txt").apply { writeText("new report") }
    private val provider = Provider(context.cacheDir).apply {
        attachInfo(this@DiagnosticMediaStoreExportTest.context, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", this)
        add(source.name, pending = false).file.writeText("old report")
    }

    @Test fun incompleteCopyKeepsPublishedRowAndDiscardsPendingRow() {
        val invalid = object : File(source.path) {
            override fun length(): Long = source.length() + 1
        }

        assertFalse(DiagnosticLogStorage.export(context, invalid).success)
        assertEquals("old report", provider.items.values.single().file.readText())
        assertEquals(0, provider.publishAttempts)
    }

    @Test fun rejectedPublicationRestoresOldNameAndKeepsVerifiedBytes() {
        provider.rejectPublish = true

        assertFalse(DiagnosticLogStorage.export(context, source).success)
        val old = provider.items.values.single()
        assertEquals(source.name, old.name)
        assertEquals("old report", old.file.readText())
        assertFalse(old.pending)
    }

    @Test fun ignoredPendingUpdateDoesNotDeletePreviousCopy() {
        provider.keepPending = true

        assertFalse(DiagnosticLogStorage.export(context, source).success)
        val old = provider.items.values.single()
        assertEquals(source.name, old.name)
        assertEquals("old report", old.file.readText())
    }

    @Test fun retentionFailureLeavesVerifiedReplacementPublished() {
        provider.failRetention = true

        val result = DiagnosticLogStorage.export(context, source)
        assertTrue(result.message, result.verified)
        val exported = provider.items.values.single()
        assertEquals(source.name, exported.name)
        assertEquals("new report", exported.file.readText())
        assertFalse(exported.pending)
    }

    private class Provider(private val directory: File) : ContentProvider() {
        data class Item(val file: File, var name: String, var pending: Boolean)

        val items = linkedMapOf<Long, Item>()
        private var nextId = 1L
        var rejectPublish = false
        var keepPending = false
        var failRetention = false
        var publishAttempts = 0
            private set

        fun add(name: String, pending: Boolean): Item {
            val id = nextId++
            return Item(File(directory, "media-$id").apply { createNewFile() }, name, pending)
                .also { items[id] = it }
        }

        override fun onCreate() = true
        override fun getType(uri: Uri) = "text/plain"

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?
        ): MatrixCursor {
            val columns = requireNotNull(projection)
            if (failRetention && sortOrder != null) throw IllegalStateException("Retention unavailable")
            val selected = when {
                uri != Downloads.EXTERNAL_CONTENT_URI -> items.filterKeys { it == ContentUris.parseId(uri) }
                selectionArgs?.size == 2 -> items.filterValues { !it.pending && it.name == selectionArgs[1] }
                else -> items.filterValues { !it.pending }
            }
            return MatrixCursor(columns).apply {
                selected.forEach { (id, item) ->
                    addRow(columns.map { column ->
                        when (column) {
                            Downloads._ID -> id
                            Downloads.DISPLAY_NAME -> item.name
                            Downloads.SIZE -> item.file.length()
                            Downloads.IS_PENDING -> if (item.pending) 1 else 0
                            Downloads.DATE_ADDED -> id
                            else -> error("Unexpected column $column")
                        }
                    })
                }
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val data = requireNotNull(values)
            add(data.getAsString(Downloads.DISPLAY_NAME), data.getAsInteger(Downloads.IS_PENDING) == 1)
            return ContentUris.withAppendedId(uri, nextId - 1)
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            val id = ContentUris.parseId(uri)
            val item = items.getValue(id)
            val data = requireNotNull(values)
            if (data.getAsInteger(Downloads.IS_PENDING) == 0) {
                publishAttempts++
                if (rejectPublish) return 0
                if (!keepPending) item.pending = false
            }
            data.getAsString(Downloads.DISPLAY_NAME)?.let { name ->
                check(items.none { (otherId, other) -> otherId != id && other.name == name })
                item.name = name
            }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
            val ids = if (uri == Downloads.EXTERNAL_CONTENT_URI) {
                items.filterValues { it.name == requireNotNull(args)[1] }.keys.toList()
            } else {
                listOf(ContentUris.parseId(uri))
            }
            return ids.count { id -> items.remove(id)?.file?.delete() == true }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(items.getValue(ContentUris.parseId(uri)).file, ParcelFileDescriptor.parseMode(mode))
    }
}
