package com.majkeylab.seliadocs.backup

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.util.JsonWriter
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.majkeylab.seliadocs.pdf.PdfSandboxClient
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.editor.ImageImporter
import com.majkeylab.seliadocs.editor.animatedGifFixture
import com.majkeylab.seliadocs.editor.decodeOrientedImage
import com.majkeylab.seliadocs.editor.stillBmpFixture
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.io.StringWriter
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupValidatorTest {
    private lateinit var stagingRoot: File
    private lateinit var pdfSandbox: PdfSandboxClient

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        stagingRoot = File(context.cacheDir, "backup-validation-${System.nanoTime()}")
        pdfSandbox = PdfSandboxClient(context)
    }

    @After
    fun tearDown() {
        stagingRoot.deleteRecursively()
    }

    @Test
    fun validArchiveStagesAndIndexesRecords() = runTest {
        val validator = validator()

        validator.validate(ByteArrayInputStream(validArchive())).use { backup ->
            assertEquals(1, backup.manifest.notebookCount)
            assertEquals(setOf("notebook"), backup.index.notebookIds)
            assertEquals(setOf("page"), backup.index.pageIds)
        }

        assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun parentAndAbsolutePathsAreRejected() = runTest {
        assertFailure<BackupFailure.InvalidPath>(archive(listOf("../outside" to byteArrayOf(1))))
        assertFailure<BackupFailure.InvalidPath>(archive(listOf("/absolute" to byteArrayOf(1))))
    }

    @Test
    fun directoryEntriesContainingPayloadAreRejected() = runTest {
        val content = validContent()
        val checksums = checksumBytes(content.associate { it.first to sha256(it.second) })
        val validator = BackupValidator(
            stagingRoot,
            pdfSandbox::inspect,
            maxEntryBytes = 1024,
            maxExtractedBytes = { 8 * 1024L },
        )

        for (payload in listOf(byteArrayOf(1), ByteArray(4 * 1024))) {
            assertFailure<BackupFailure.Malformed>(
                archive(listOf("assets/" to payload) + content + ("checksums.json" to checksums)),
                validator,
            )
        }
    }

    @Test
    fun emptyDirectoryEntriesRemainSupported() = runTest {
        val content = validContent()
        val checksums = checksumBytes(content.associate { it.first to sha256(it.second) })
        val bytes = archive(listOf("assets/" to byteArrayOf()) + content + ("checksums.json" to checksums))

        validator().validate(ByteArrayInputStream(bytes)).use { backup ->
            assertEquals(setOf("page"), backup.index.pageIds)
        }
        assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun unknownAndDeepDirectoryEntriesAreRejected() = runTest {
        val content = validContent()
        val checksums = checksumBytes(content.associate { it.first to sha256(it.second) })

        for (directory in listOf("unknown/", "nested/".repeat(64), "assets/nested/")) {
            assertFailure<BackupFailure.InvalidPath>(
                archive(listOf(directory to byteArrayOf()) + content + ("checksums.json" to checksums)),
            )
        }
    }

    @Test
    fun duplicateResolvedPathIsRejected() = runTest {
        assertFailure<BackupFailure.DuplicateEntry>(
            archive(
                listOf(
                    "assets/asset.bin" to byteArrayOf(1),
                    "assets//asset.bin" to byteArrayOf(2),
                ),
            ),
        )
    }

    @Test
    fun wrongChecksumIsRejected() = runTest {
        val entries = validContent()
        val checksums = entries.associate { it.first to sha256(it.second) }.toMutableMap()
        checksums["records.jsonl"] = "0".repeat(64)

        assertFailure<BackupFailure.ChecksumMismatch>(
            archive(entries + ("checksums.json" to checksumBytes(checksums))),
        )
    }

    @Test
    fun manifestAndChecksumsHaveDedicatedByteLimits() = runTest {
        val validator =
            BackupValidator(
                stagingRoot,
                pdfSandbox::inspect,
                maxEntryBytes = Long.MAX_VALUE,
                maxExtractedBytes = { Long.MAX_VALUE },
            )

        assertFailure<BackupFailure.LimitExceeded>(
            archive(listOf("manifest.json" to ByteArray(1024 * 1024 + 1))),
            validator,
        )
        assertFailure<BackupFailure.LimitExceeded>(
            archive(listOf("checksums.json" to ByteArray(1024 * 1024 + 1))),
            validator,
        )
    }

    @Test
    fun unsafeChecksumEntryNameIsRejected() = runTest {
        val entries = validContent()
        val checksums = entries.associate { it.first to sha256(it.second) }.toMutableMap()
        checksums["../outside"] = "0".repeat(64)

        assertFailure<BackupFailure.InvalidPath>(
            archive(entries + ("checksums.json" to checksumBytes(checksums))),
        )
    }

    @Test
    fun oversizedChecksumEntryNameIsRejected() = runTest {
        val entries = validContent()
        val checksums = entries.associate { it.first to sha256(it.second) }.toMutableMap()
        checksums["x".repeat(1025)] = "0".repeat(64)

        assertFailure<BackupFailure.LimitExceeded>(
            archive(entries + ("checksums.json" to checksumBytes(checksums))),
        )
    }

    @Test
    fun malformedChecksumHashIsRejected() = runTest {
        val entries = validContent()
        val checksums = entries.associate { it.first to sha256(it.second) }.toMutableMap()
        checksums["records.jsonl"] = "0".repeat(63)

        assertFailure<BackupFailure.Malformed>(
            archive(entries + ("checksums.json" to checksumBytes(checksums))),
        )
    }

    @Test
    fun unsupportedVersionIsRejected() = runTest {
        val manifest =
            """{"formatVersion":${BACKUP_FORMAT_VERSION + 1},"appVersion":"test","exportedAt":1,"notebookCount":1,"pageCount":1,"assetCount":0}"""
                .toByteArray()
        val records = validRecords()

        assertFailure<BackupFailure.UnsupportedVersion>(archiveWithChecksums(manifest, records))
    }

    @Test
    fun foreignKeyMismatchIsRejected() = runTest {
        val records = records(BackupPage("page", "missing", 0, "GRID", 595, 842))
        val manifest = manifestBytes(notebooks = 0, pages = 1, assets = 0)

        assertFailure<BackupFailure.InvalidRelationship>(archiveWithChecksums(manifest, records))
    }

    @Test
    fun pageCannotReferenceChapterFromAnotherNotebook() = runTest {
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(2, "test", 1L, 2, 2, 0, setOf("editable", "chapters")),
        )
        val records =
            records(
                notebook(),
                notebook().copy(id = "notebook-b", title = "Biology"),
                BackupChapter("chapter-b", "notebook-b", "Cells", 0xFF3156D9.toInt(), 0),
                page().copy(chapterId = "chapter-b"),
                page().copy(id = "page-b", notebookId = "notebook-b"),
            )

        assertFailure<BackupFailure.InvalidRelationship>(
            archiveWithChecksums(manifestOutput.toString().toByteArray(), records),
        )
    }

    @Test
    fun pdfPageCannotReferenceSourceFromAnotherNotebook() = runTest {
        val pdf = testPdf(1)
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(3, "test", 1L, 2, 2, 1, setOf("editable", "assets", "pdf-sources")),
        )
        val content =
            listOf(
                "manifest.json" to manifestOutput.toString().toByteArray(),
                "records.jsonl" to
                    records(
                        notebook(),
                        notebook().copy(id = "notebook-b", title = "Biology"),
                        BackupPdfSource(
                            "source-b",
                            "notebook-b",
                            "source.pdf",
                            "Source.pdf",
                            1,
                            pdf.size.toLong(),
                            sha256(pdf),
                            1L,
                        ),
                        page().copy(pageMode = "PDF", pdfSourceId = "source-b", pdfPageIndex = 0),
                        page().copy(id = "page-b", notebookId = "notebook-b"),
                    ),
                "assets/source.pdf" to pdf,
            )

        assertFailure<BackupFailure.InvalidRelationship>(
            archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) }))),
        )
    }

    @Test
    fun missingReferencedAssetIsRejected() = runTest {
        val records =
            records(
                notebook(),
                page(),
                BackupElement(
                    "element",
                    "page",
                    0,
                    "IMAGE",
                    0f,
                    0f,
                    20f,
                    20f,
                    0f,
                    null,
                    "missing.png",
                    null,
                    null,
                    null,
                ),
            )
        val manifest = manifestBytes(notebooks = 1, pages = 1, assets = 1)

        assertFailure<BackupFailure.MissingAsset>(archiveWithChecksums(manifest, records))
    }

    @Test
    fun pdfBackupAllowsDeletedAndDuplicatedSourcePages() = runTest {
        val pdf = testPdf(3)
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(
                formatVersion = 3,
                appVersion = "test",
                exportedAt = 1L,
                notebookCount = 1,
                pageCount = 2,
                assetCount = 1,
                featureFlags = setOf("editable", "assets", "pdf-sources"),
            ),
        )
        val content =
            listOf(
                "manifest.json" to manifestOutput.toString().toByteArray(),
                "records.jsonl" to
                    records(
                        notebook(),
                        BackupPdfSource(
                            "source",
                            "notebook",
                            "source.pdf",
                            "Source.pdf",
                            3,
                            pdf.size.toLong(),
                            sha256(pdf),
                            1L,
                        ),
                        BackupPage(
                            "page-1",
                            "notebook",
                            0,
                            "BLANK",
                            595,
                            842,
                            pageMode = "PDF",
                            pdfSourceId = "source",
                            pdfPageIndex = 1,
                        ),
                        BackupPage(
                            "page-2",
                            "notebook",
                            1,
                            "BLANK",
                            595,
                            842,
                            pageMode = "PDF",
                            pdfSourceId = "source",
                            pdfPageIndex = 1,
                        ),
                    ),
                "assets/source.pdf" to pdf,
            )
        val bytes = archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) })))

        validator().validate(ByteArrayInputStream(bytes)).use { backup ->
            assertEquals(setOf("page-1", "page-2"), backup.index.pageIds)
        }
    }

    @Test
    fun corruptInkIsRejectedBeforeRestore() = runTest {
        val records =
            records(
                notebook(),
                page(),
                BackupStroke(
                    "stroke",
                    "page",
                    0,
                    "PRESSURE_PEN",
                    0xFF000000.toInt(),
                    3f,
                    0.1f,
                    byteArrayOf(1, 2, 3),
                ),
            )

        assertFailure<BackupFailure.InvalidRelationship>(
            archiveWithChecksums(manifestBytes(1, 1, 0), records),
        )
    }

    @Test
    fun validInkFanoutIsRejectedBeforeThePageCanBePersisted() = runTest {
        val payload = validTestStrokePayload()
        val strokes = List(10) { index -> BackupStroke(
            "stroke-$index", "page", index, payload.brushKind, payload.colorArgb, payload.size, payload.epsilon, payload.inputs,
        ) }
        assertFailure<BackupFailure.LimitExceeded>(
            archiveWithChecksums(manifestBytes(1, 1, 0), records(notebook(), page(), *strokes.toTypedArray())),
            BackupValidator(stagingRoot, pdfSandbox::inspect, heapBytes = 64 * 1024),
        )
    }

    @Test
    fun repeatedImageElementsChargeEveryPreviewAllocation() = runTest {
        // Each preview keeps 64 x 64 x 4 bytes, so three fit into 48 KiB and the fourth does not.
        val images = List(4) { index -> BackupElement(
            "image-$index", "page", index, "IMAGE", 0f, 0f, 20f, 10f, 0f, null, "image.png", null, null, null,
        ) }
        val content = listOf(
            "manifest.json" to manifestBytes(1, 1, 1),
            "records.jsonl" to records(notebook(), page(), *images.toTypedArray()),
            "assets/image.png" to testPng(0xFFFF0000.toInt(), size = 64),
        )
        assertFailure<BackupFailure.LimitExceeded>(
            archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) }))),
            BackupValidator(stagingRoot, pdfSandbox::inspect, heapBytes = 48 * 1024),
        )
    }

    @Test
    fun individuallyValidTitlesCannotExhaustLibraryMetadata() = runTest {
        assertFailure<BackupFailure.LimitExceeded>(
            archiveWithChecksums(manifestBytes(1, 1, 0), records(notebook().copy(title = "x".repeat(100_000)), page())),
            BackupValidator(stagingRoot, pdfSandbox::inspect, heapBytes = 1024 * 1024),
        )
    }

    @Test
    fun corruptReferencedImageIsRejectedBeforeRestore() = runTest {
        val image = byteArrayOf(1, 2, 3)
        val content =
            listOf(
                "manifest.json" to manifestBytes(1, 1, 1),
                "records.jsonl" to
                    records(
                        notebook(),
                        page(),
                        BackupElement(
                            "image",
                            "page",
                            0,
                            "IMAGE",
                            0f,
                            0f,
                            20f,
                            20f,
                            0f,
                            null,
                            "image.png",
                            null,
                            null,
                            null,
                        ),
                    ),
                "assets/image.png" to image,
            )

        assertFailure<BackupFailure.InvalidRelationship>(
            archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) }))),
        )
    }

    @Test
    fun importedBmpAndAnimatedGifValidateWithBytesAndStillPixelsPreserved() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inputRoot = File(stagingRoot, "image-inputs").apply { mkdirs() }
        val importer = ImageImporter(context.contentResolver, AssetStore(File(inputRoot, "stored")))
        try {
            for ((extension, bytes) in listOf("bmp" to stillBmpFixture(), "gif" to animatedGifFixture())) {
                val original = File(inputRoot, "image.$extension").apply { writeBytes(bytes) }
                val asset = importer.importImage(Uri.fromFile(original)).getOrThrow()
                val content = listOf(
                    "manifest.json" to manifestBytes(1, 1, 1),
                    "records.jsonl" to records(notebook(), page(), BackupElement(
                        "image", "page", 0, "IMAGE", 0f, 0f, 20f, 10f, 0f, null, asset.id, null, null, null,
                    )),
                    "assets/${asset.id}" to asset.file.readBytes(),
                )
                val backupBytes = archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) })))
                validator().validate(ByteArrayInputStream(backupBytes)).use { backup ->
                    assertEquals(setOf(asset.id), backup.index.assetIds)
                    val restored = backup.assetFiles.getValue(asset.id)
                    assertArrayEquals(bytes, restored.readBytes())
                    val bitmap = decodeOrientedImage(restored, 1)
                    try {
                        assertEquals(Color.RED, bitmap.getPixel(0, 0))
                        assertEquals(Color.BLUE, bitmap.getPixel(1, 0))
                    } finally {
                        bitmap.recycle()
                    }
                }
                val corrupt = content.map { (name, data) ->
                    name to if (name == "assets/${asset.id}") bytes.copyOf(if (extension == "bmp") 54 else 19) else data
                }
                val failure = runCatching {
                    validator().validate(ByteArrayInputStream(archive(corrupt + ("checksums.json" to checksumBytes(corrupt.associate { it.first to sha256(it.second) })))))
                }.exceptionOrNull()
                assertTrue("Corrupt $extension must fail before restore", failure is BackupFailure.InvalidRelationship)
            }
        } finally {
            inputRoot.deleteRecursively()
        }
        assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun multiplePageTextBlocksAreRejected() = runTest {
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(2, "test", 1L, 1, 1, 0, setOf("editable", "page-text")),
        )
        val records =
            records(
                notebook(),
                page(),
                BackupBlock("first", "page", 0, "PARAGRAPH", "First", false, 0, "START", null),
                BackupBlock("second", "page", 1, "PARAGRAPH", "Second", false, 0, "START", null),
            )

        assertFailure<BackupFailure.InvalidRelationship>(
            archiveWithChecksums(manifestOutput.toString().toByteArray(), records),
        )
    }

    @Test
    fun recordsBeforeTheirPageKeepBoundsAndTextFitValidation() = runTest {
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(3, "test", 1L, 1, 1, 0, setOf("editable", "page-text")),
        )
        val manifest = manifestOutput.toString().toByteArray()
        val element = BackupElement(
            "element", "page", 0, "TEXT", 0f, 0f, 20f, 20f, 0f, "Label", null, null, null, null,
        )
        val line = BackupElement(
            "element", "page", 0, "SHAPE", -45f, 200f, 100f, 24f, 90f, null, null, "LINE", null, null,
        )
        val block = BackupBlock("block", "page", 0, "PARAGRAPH", "Notes", false, 0, "START", null)
        val cases = listOf(
            records(element, block, page(), notebook()) to null,
            records(element.copy(x = 600f), block, page(), notebook()) to "elementBounds:element",
            // Another device's font can make stored text taller than the page. That must not cost the whole library.
            records(element, block.copy(text = "Line\n".repeat(100)), page(), notebook()) to null,
            // Lines drawn next to an edge kept an empty touch area outside the page before 0.11.0.
            records(line, block, page(), notebook()) to null,
            records(line.copy(x = -80f), block, page(), notebook()) to "elementBounds:element",
        )

        for ((content, expectedFailure) in cases) {
            val failure = runCatching {
                validator().validate(ByteArrayInputStream(archiveWithChecksums(manifest, content))).use { backup ->
                    assertEquals(setOf("element"), backup.index.elementIds)
                    assertEquals(setOf("block"), backup.index.blockIds)
                }
            }.exceptionOrNull()
            if (expectedFailure == null) {
                assertNull(failure)
            } else {
                assertTrue("Expected $expectedFailure, got $failure", failure is BackupFailure.InvalidRelationship)
                assertEquals(expectedFailure, (failure as BackupFailure.InvalidRelationship).field)
            }
            assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun v1PartlyOffPageElementRemainsCompatible() = runTest {
        val records =
            records(
                notebook(),
                page(),
                BackupElement(
                    "legacy",
                    "page",
                    0,
                    "TEXT",
                    40f,
                    -12f,
                    120f,
                    24f,
                    0f,
                    "Legacy label",
                    null,
                    null,
                    null,
                    null,
                ),
            )

        validator().validate(ByteArrayInputStream(archiveWithChecksums(manifestBytes(1, 1, 0), records))).close()
    }

    @Test
    fun malformedPdfAssetIsRejectedBeforeRestore() = runTest {
        val pdf = "%PDF-not-a-document".toByteArray()
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(3, "test", 1L, 1, 1, 1, setOf("editable", "assets", "pdf-sources")),
        )
        val content =
            listOf(
                "manifest.json" to manifestOutput.toString().toByteArray(),
                "records.jsonl" to
                    records(
                        notebook(),
                        BackupPdfSource(
                            "source",
                            "notebook",
                            "source.pdf",
                            "Source.pdf",
                            1,
                            pdf.size.toLong(),
                            sha256(pdf),
                            1L,
                        ),
                        BackupPage(
                            "pdf-page",
                            "notebook",
                            0,
                            "BLANK",
                            595,
                            842,
                            pageMode = "PDF",
                            pdfSourceId = "source",
                            pdfPageIndex = 0,
                        ),
                    ),
                "assets/source.pdf" to pdf,
            )

        assertFailure<BackupFailure.InvalidRelationship>(
            archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) }))),
        )
    }

    @Test
    fun pdfInspectionCancellationPropagatesAndCleansStaging() = runTest {
        val pdf = testPdf(1)
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(3, "test", 1L, 1, 1, 1, setOf("editable", "assets", "pdf-sources")),
        )
        val content = listOf(
            "manifest.json" to manifestOutput.toString().toByteArray(),
            "records.jsonl" to records(
                notebook(),
                BackupPdfSource("source", "notebook", "source.pdf", "Source.pdf", 1, pdf.size.toLong(), sha256(pdf), 1L),
                page().copy(pageMode = "PDF", pdfSourceId = "source", pdfPageIndex = 0),
            ),
            "assets/source.pdf" to pdf,
        )
        val bytes = archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) })))
        val cancellation = CancellationException("PDF inspection cancelled")
        val validator = BackupValidator(stagingRoot, inspectPdf = { throw cancellation })

        val failure = runCatching {
            validator.validate(ByteArrayInputStream(bytes)).close()
        }.exceptionOrNull()

        assertSame(cancellation, failure)
        assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun entryAndTotalExtractionLimitsAreEnforced() = runTest {
        val bytes = validArchive()
        assertFailure<BackupFailure.LimitExceeded>(
            bytes,
            BackupValidator(
                stagingRoot,
                pdfSandbox::inspect,
                maxEntryBytes = 10,
                maxExtractedBytes = { Long.MAX_VALUE },
            ),
        )
        assertFailure<BackupFailure.LimitExceeded>(
            bytes,
            BackupValidator(
                stagingRoot,
                pdfSandbox::inspect,
                maxEntryBytes = Long.MAX_VALUE,
                maxExtractedBytes = { 10 },
            ),
        )
    }

    @Test
    fun recordLimitIsEnforced() = runTest {
        val manifestOutput = StringWriter()
        BackupJson.writeManifest(
            manifestOutput,
            BackupManifest(2, "test", 1L, 1, 1, 0, setOf("editable", "chapters")),
        )
        val records =
            records(
                notebook(),
                BackupChapter("chapter", "notebook", "Main", 0xFF3156D9.toInt(), 0),
                page(),
            )

        assertFailure<BackupFailure.LimitExceeded>(
            archiveWithChecksums(manifestOutput.toString().toByteArray(), records),
            BackupValidator(stagingRoot, pdfSandbox::inspect, maxRecords = 2),
        )
    }

    @Test
    fun interruptedStreamIsRejectedAndCleaned() = runTest {
        val failure =
            runCatching {
                    validator().validate(FailingInputStream(validArchive(), failAfter = 80))
                }
                .exceptionOrNull()

        assertTrue(failure is BackupFailure)
        assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
    }

    private fun validator() =
        BackupValidator(
            stagingRoot = stagingRoot,
            inspectPdf = pdfSandbox::inspect,
            maxEntryBytes = 1024 * 1024,
            maxExtractedBytes = { 4L * 1024 * 1024 },
        )

    private suspend inline fun <reified T : BackupFailure> assertFailure(
        bytes: ByteArray,
        validator: BackupValidator = validator(),
    ) {
        val failure = runCatching { validator.validate(ByteArrayInputStream(bytes)) }.exceptionOrNull()
        assertTrue("Expected ${T::class.java.simpleName}, got $failure", failure is T)
        assertTrue(stagingRoot.listFiles().orEmpty().isEmpty())
    }

    private fun validArchive(): ByteArray {
        val content = validContent()
        return archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) })))
    }

    private fun validContent(): List<Pair<String, ByteArray>> =
        listOf(
            "manifest.json" to manifestBytes(notebooks = 1, pages = 1, assets = 0),
            "records.jsonl" to validRecords(),
        )

    private fun validRecords(): ByteArray = records(notebook(), page())

    private fun notebook() =
        BackupNotebook(
            "notebook",
            "Physics",
            "PERIWINKLE",
            "SOLID",
            "GRID",
            "PORTRAIT",
            false,
            false,
            1L,
            1L,
            null,
        )

    private fun page() = BackupPage("page", "notebook", 0, "GRID", 595, 842)

    private fun manifestBytes(notebooks: Int, pages: Int, assets: Int): ByteArray {
        val output = StringWriter()
        BackupJson.writeManifest(
            output,
            BackupManifest(1, "test", 1L, notebooks, pages, assets),
        )
        return output.toString().toByteArray()
    }

    private fun records(vararg records: BackupRecord): ByteArray {
        val output = StringWriter()
        records.forEach { BackupJson.writeRecord(output, it) }
        return output.toString().toByteArray()
    }

    private fun archiveWithChecksums(manifest: ByteArray, records: ByteArray): ByteArray {
        val content = listOf("manifest.json" to manifest, "records.jsonl" to records)
        return archive(content + ("checksums.json" to checksumBytes(content.associate { it.first to sha256(it.second) })))
    }

    private fun checksumBytes(checksums: Map<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        JsonWriter(OutputStreamWriter(output, Charsets.UTF_8)).use { writer ->
            writer.beginObject()
            writer.name("algorithm").value("SHA-256")
            writer.name("entries").beginObject()
            checksums.forEach { (name, hash) -> writer.name(name).value(hash) }
            writer.endObject()
            writer.endObject()
        }
        return output.toByteArray()
    }

    private fun archive(entries: List<Pair<String, ByteArray>>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class FailingInputStream(
        private val bytes: ByteArray,
        private val failAfter: Int,
    ) : InputStream() {
        private var index = 0

        override fun read(): Int {
            if (index >= failAfter) throw IOException("Interrupted")
            return if (index >= bytes.size) -1 else bytes[index++].toInt() and 0xff
        }
    }
}
