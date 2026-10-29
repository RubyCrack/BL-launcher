package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DiagnosticSafRetentionTest {
    @Test fun currentExportSurvivesProviderTimestampZeroAtQuota() {
        val context = RuntimeEnvironment.getApplication()
        val directory = File(context.cacheDir, "saf-retention").apply { mkdirs() }
        val provider = Provider(directory)
        provider.attachInfo(context, ProviderInfo().apply { authority = "test.exports" })
        ShadowContentResolver.registerProviderInternal("test.exports", provider)
        val source = File(context.cacheDir, "performance_current.txt").apply { writeText("current report") }
        val current = provider.add(source.name, 0L)
        repeat(10) { provider.add("performance_old_$it.txt", 100L + it) }
        val tree = DocumentsContract.buildTreeDocumentUri("test.exports", "root")

        val result = DiagnosticLogStorage.export(context, source,
            DiagnosticLogStorage.TreeDestinationStatus(tree, true, "Test folder"))

        assertTrue(result.message, result.success && result.verified)
        assertEquals(DiagnosticExportDestination.PREFERRED, result.destination)
        assertTrue("Verified export must still exist after retention", current.exists())
        assertEquals(source.readText(), current.readText())
        assertEquals(10, provider.documents.size)
        assertFalse(provider.documents.containsKey("performance_old_0.txt"))
    }

    private class Provider(private val directory: File) : ContentProvider() {
        val documents = linkedMapOf<String, Pair<File, Long>>()
        fun add(name: String, modified: Long): File = File(directory, name).apply {
            writeText("old report")
            documents[name] = this to modified
        }
        override fun onCreate() = true
        override fun getType(uri: Uri) = "text/plain"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): MatrixCursor {
            val columns = requireNotNull(projection)
            val cursor = MatrixCursor(columns)
            val selected = if (uri.pathSegments.last() == "children") documents.entries
                else documents.filterKeys { it == DocumentsContract.getDocumentId(uri) }.entries
            selected.forEach { (name, item) ->
                cursor.addRow(columns.map { column -> when (column) {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID -> name
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME -> name
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED -> item.second
                    DocumentsContract.Document.COLUMN_SIZE -> item.first.length()
                    else -> null
                } })
            }
            return cursor
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(documents.getValue(DocumentsContract.getDocumentId(uri)).first,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE)
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            check(method == "android:deleteDocument")
            val uri = requireNotNull(extras?.getParcelable<Uri>("uri"))
            documents.remove(DocumentsContract.getDocumentId(uri))?.first?.delete()
            return Bundle()
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("unused")
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("unused")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = error("unused")
    }
}
