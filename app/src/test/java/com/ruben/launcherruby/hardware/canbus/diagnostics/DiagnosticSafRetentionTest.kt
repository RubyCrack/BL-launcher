package com.ruben.launcherruby.hardware.canbus.diagnostics

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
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
        provider.add(source.name, 0L)
        repeat(10) { provider.add("performance_old_$it.txt", 100L + it) }
        val tree = DocumentsContract.buildTreeDocumentUri("test.exports", "root")

        val result = DiagnosticLogStorage.export(context, source,
            DiagnosticLogStorage.TreeDestinationStatus(tree, true, "Test folder"))

        assertTrue(result.message, result.success && result.verified)
        assertEquals(DiagnosticExportDestination.PREFERRED, result.destination)
        assertEquals(source.readText(), provider.documents.getValue(source.name).first.readText())
        assertEquals(10, provider.documents.size)
        assertFalse(provider.documents.containsKey("performance_old_0.txt"))
    }

    @Test fun missingSizeMetadataDoesNotRejectReadableUsbCopy() {
        val (provider, source, tree) = exportFixture()
        provider.omitSize = true

        val result = export(source, tree)

        assertTrue(result.message, result.syncedToPreferred)
        assertEquals(source.readText(), provider.documents.getValue(source.name).first.readText())
        assertTrue(result.message.contains("USB de prueba"))
    }

    @Test fun listingFailureAfterVerificationDoesNotBlockExportOrCheckpointCleanup() {
        val (provider, source, tree) = exportFixture()
        provider.failRetention = true

        val result = export(source, tree)

        assertTrue(result.message, result.syncedToPreferred)
        assertEquals(source.readText(), provider.documents.getValue(source.name).first.readText())
        val context = RuntimeEnvironment.getApplication()
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        DiagnosticLogStorage.setExportFolder(context, tree)
        assertTrue(DiagnosticLogStorage.preferredTreeStatus(context)?.available == true)
        DiagnosticLogStorage.deleteCheckpointCopies(context, autosaveNameFor(source.name), result)
    }

    @Test fun interruptedWriteRemovesOnlyNewDocumentAndKeepsSourceForRetry() {
        val (provider, source, tree) = exportFixture()
        provider.failWrite = true

        val result = export(source, tree)

        assertFalse(result.syncedToPreferred)
        assertFalse(provider.documents.containsKey(source.name))
        assertEquals("complete recording", source.readText())

        provider.failWrite = false
        assertTrue(export(source, tree).syncedToPreferred)
        assertEquals(source.readText(), provider.documents.getValue(source.name).first.readText())
    }

    @Test fun replacementWriteFailurePreservesThePreviousCopy() {
        val (provider, source, tree) = exportFixture()
        val previous = provider.add(source.name, 0L)
        provider.failWrite = true

        assertFalse(export(source, tree).syncedToPreferred)
        assertEquals("old report", previous.readText())
        assertEquals(setOf(source.name), provider.documents.keys)
    }

    @Test fun exportNeverReplacesDirectoryMatchingTheDestinationName() {
        val (provider, source, tree) = exportFixture()
        val directory = provider.addDirectory(source.name)
        val nested = File(directory, "keep.txt").apply { writeText("keep me") }

        export(source, tree)

        assertTrue(directory.isDirectory)
        assertEquals("keep me", nested.readText())
    }

    @Test fun checkpointCleanupNeverDeletesDirectoryMatchingTheCheckpointName() {
        val (provider, _, tree) = exportFixture()
        val context = RuntimeEnvironment.getApplication()
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        DiagnosticLogStorage.setExportFolder(context, tree)
        assertTrue(DiagnosticLogStorage.preferredTreeStatus(context)?.available == true)
        val directory = provider.addDirectory("checkpoint.txt")
        val nested = File(directory, "keep.txt").apply { writeText("keep me") }

        DiagnosticLogStorage.deleteCheckpointCopies(
            context, "checkpoint.txt",
            DiagnosticExportResult(true, true, DiagnosticExportDestination.PREFERRED, false, true, "ok")
        )

        assertTrue(directory.isDirectory)
        assertEquals("keep me", nested.readText())
    }

    @Test fun retentionNeverDeletesDirectoryNamedLikeCanLog() {
        val (provider, source, tree) = exportFixture()
        val directory = provider.addDirectory("canbus_directory.txt")
        val nested = File(directory, "keep.txt").apply { writeText("keep me") }
        repeat(95) { provider.add("canbus_old_$it.txt", it.toLong()) }

        assertTrue(export(source, tree).syncedToPreferred)

        assertTrue(directory.isDirectory)
        assertEquals("keep me", nested.readText())
    }

    @Test fun failedPublishRestoresThePreviousCopy() {
        val (provider, source, tree) = exportFixture()
        provider.add(source.name, 0L)
        provider.failPublish = true

        assertFalse(export(source, tree).syncedToPreferred)
        assertEquals("old report", provider.documents.getValue(source.name).first.readText())
        assertEquals(setOf(source.name), provider.documents.keys)

        provider.failPublish = false
        assertTrue(export(source, tree).syncedToPreferred)
        assertEquals(source.readText(), provider.documents.getValue(source.name).first.readText())
        assertEquals(setOf(source.name), provider.documents.keys)
    }

    @Test fun providerWithoutRenameLeavesTheExistingDocumentUntouched() {
        val (provider, source, tree) = exportFixture()
        val previous = provider.add(source.name, 0L)
        provider.rejectRename = true

        assertFalse(export(source, tree).syncedToPreferred)
        assertEquals("old report", previous.readText())
        assertEquals(setOf(source.name), provider.documents.keys)
    }

    @Test fun failedRestoreKeepsThePreviousBytesInTheBackupDocument() {
        val (provider, source, tree) = exportFixture()
        provider.add(source.name, 0L)
        provider.failPublish = true
        provider.failRestore = true

        assertFalse(export(source, tree).syncedToPreferred)
        val backup = provider.documents.entries.single()
        assertTrue(backup.key.startsWith("blackbird-backup-"))
        assertEquals("old report", backup.value.first.readText())
    }

    private fun exportFixture(): Triple<Provider, File, Uri> {
        val context = RuntimeEnvironment.getApplication()
        val provider = Provider(File(context.cacheDir, "saf-export").apply { mkdirs() })
        provider.attachInfo(context, ProviderInfo().apply { authority = "test.exports" })
        ShadowContentResolver.registerProviderInternal("test.exports", provider)
        val source = File(context.cacheDir, "canbus_recording.txt").apply { writeText("complete recording") }
        return Triple(provider, source, DocumentsContract.buildTreeDocumentUri("test.exports", "root"))
    }

    private fun export(source: File, tree: Uri): DiagnosticExportResult = DiagnosticLogStorage.export(
        RuntimeEnvironment.getApplication(), source, DiagnosticLogStorage.TreeDestinationStatus(tree, true, "USB de prueba")
    )

    private class Provider(private val directory: File) : ContentProvider() {
        val documents = linkedMapOf<String, Pair<File, Long>>()
        var omitSize = false
        var failRetention = false
        var failWrite = false
        var failPublish = false
        var failRestore = false
        var rejectRename = false
        private var openedForWrite = false
        fun add(name: String, modified: Long): File = File(directory, name).apply {
            writeText("old report")
            documents[name] = this to modified
        }
        fun addDirectory(name: String): File = File(directory, name).apply {
            mkdirs()
            documents[name] = this to 0L
        }
        override fun onCreate() = true
        override fun getType(uri: Uri) = "text/plain"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): MatrixCursor {
            val columns = requireNotNull(projection)
            if (failRetention && openedForWrite && uri.pathSegments.last() == "children") {
                throw IllegalStateException("Cannot list USB files")
            }
            val cursor = MatrixCursor(columns)
            if (uri.pathSegments.last() == "root") {
                cursor.addRow(columns.map { column -> when (column) {
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME -> "USB de prueba"
                    DocumentsContract.Document.COLUMN_MIME_TYPE -> DocumentsContract.Document.MIME_TYPE_DIR
                    else -> null
                } })
                return cursor
            }
            val selected = if (uri.pathSegments.last() == "children") documents.entries
                else documents.filterKeys { it == DocumentsContract.getDocumentId(uri) }.entries
            selected.forEach { (name, item) ->
                cursor.addRow(columns.map { column -> when (column) {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID -> name
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME -> name
                    DocumentsContract.Document.COLUMN_MIME_TYPE -> if (item.first.isDirectory)
                        DocumentsContract.Document.MIME_TYPE_DIR else "text/plain"
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED -> item.second
                    DocumentsContract.Document.COLUMN_SIZE -> item.first.length().takeUnless { omitSize }
                    else -> null
                } })
            }
            return cursor
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = documents.getValue(DocumentsContract.getDocumentId(uri)).first
            if (mode != "r" && failWrite) {
                file.writeText("partial")
                throw java.io.FileNotFoundException("USB removed")
            }
            if (mode != "r") openedForWrite = true
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle = when (method) {
            "android:createDocument" -> {
                val name = requireNotNull(extras?.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
                val parent = requireNotNull(extras?.getParcelable<Uri>("uri"))
                add(name, 0L)
                Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(parent, name)) }
            }
            "android:renameDocument" -> {
                val uri = requireNotNull(extras?.getParcelable<Uri>("uri"))
                val name = requireNotNull(extras.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
                val oldName = DocumentsContract.getDocumentId(uri)
                val (file, modified) = documents.getValue(oldName)
                check(name !in documents)
                if (rejectRename || (failRestore && oldName.startsWith("blackbird-backup-")) ||
                    (failPublish && file.readText() == "complete recording")
                ) {
                    throw java.io.FileNotFoundException("USB cannot publish")
                }
                val renamed = File(directory, name)
                check(file.renameTo(renamed))
                documents.remove(oldName)
                documents[name] = renamed to modified
                Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, name)) }
            }
            "android:deleteDocument" -> {
                val uri = requireNotNull(extras?.getParcelable<Uri>("uri"))
                documents.remove(DocumentsContract.getDocumentId(uri))?.first?.deleteRecursively()
                Bundle()
            }
            else -> error("Unexpected call $method")
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("unused")
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("unused")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = error("unused")
    }
}
