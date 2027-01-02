package dev.bongballe.semanticfilemanager.bugreport

import android.content.Intent
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.base.AppConfig
import dev.bongballe.libs.model.IndexProgress
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import logcat.LogcatLogger
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BugReportCollectorAndExporterTest {

  @Test
  fun formatBugReportLog_includesSectionsAndHandlesUnavailableLogcat() {
    val metadata = BugReportMetadata(
      timestampIso = "2026-12-28T08:00:00Z",
      applicationId = "dev.bongballe.semanticfilemanager.dev",
      versionName = "1.0",
      versionCode = 1,
      buildType = "debug",
      manufacturer = "Google",
      model = "Pixel 9",
      androidRelease = "16",
      sdkInt = 36,
      abis = "arm64-v8a",
      ramMb = 12288,
      hasAllFilesAccess = true,
      indexProgressSummary = "Completed(indexed=12, skipped=3, removed=0)",
    )

    val formattedWithNote = BugReportCollector.formatBugReportLog(
      metadata = metadata,
      note = "Search returned no results after sync.",
      appLogs = listOf("2026-12-28 08:00:00.000 I/App: Ready"),
      systemLogcat = SystemLogcatResult.Unavailable("permission denied"),
      performanceSummary = "Frames: total=10, janky=2 (20.0%)\nMemory: jvmHeap=40/256 MB, nativeHeap=12 MB",
    )

    assertThat(formattedWithNote).contains("=== Semantic File Manager Debug Bug Report ===")
    assertThat(formattedWithNote).contains("User Notes:\nSearch returned no results after sync.")
    assertThat(formattedWithNote).contains("App: dev.bongballe.semanticfilemanager.dev v1.0 (1) buildType=debug")
    assertThat(formattedWithNote).contains("allFilesAccess=true, indexProgress=")
    assertThat(formattedWithNote).contains("=== Frame Performance Summary ===")
    assertThat(formattedWithNote).contains("Frames: total=10, janky=2 (20.0%)")
    assertThat(formattedWithNote).contains("=== In-App Log Buffer (1 entries) ===")
    assertThat(formattedWithNote).contains("=== System Logcat (unavailable) ===")
    assertThat(formattedWithNote).contains("permission denied")

    val formattedWithoutNote = BugReportCollector.formatBugReportLog(
      metadata = metadata,
      note = "   ",
      appLogs = emptyList(),
      systemLogcat = SystemLogcatResult.Captured(listOf("12-28 08:00:00.000 D/Test: hi")),
    )
    assertThat(formattedWithoutNote).doesNotContain("User Notes:")
    assertThat(formattedWithoutNote).doesNotContain("=== Frame Performance Summary ===")
    assertThat(formattedWithoutNote).contains("=== System Logcat (1 lines) ===")
  }

  @Test
  fun collectDraft_usesInjectedAppConfigAndInMemoryLogger(): Unit = runBlocking {
    val context = RuntimeEnvironment.getApplication()
    val logger = InMemoryLogcatLogger(clockMillis = { 1_700_000_000_000L })
    logger.log(LogPriority.INFO, "MainActivity", "Launched")
    val config = FakeAppConfig(
      isDebug = true,
      applicationId = "dev.bongballe.custom.dev",
      buildType = "debug",
      versionName = "2.3.4",
      versionCode = 42,
    )

    val draft = BugReportCollector.collectDraft(
      context = context,
      appConfig = config,
      inMemoryLogger = logger,
      indexProgress = IndexProgress.Indexing(processedCount = 3, totalCount = 10),
      screenshot = CapturedScreenshot(pngBytes = byteArrayOf(1, 2, 3), widthPx = 1080, heightPx = 2400),
      ioContext = Dispatchers.Unconfined,
      nowInstant = Instant.parse("2026-12-28T08:15:30Z"),
      allFilesAccessChecker = { true },
    )

    assertThat(draft.reportId).isEqualTo("20261228-081530")
    assertThat(draft.screenshotFileName).isEqualTo("sfm-bug-20261228-081530-screenshot.png")
    assertThat(draft.logFileName).isEqualTo("sfm-bug-20261228-081530-logcat.txt")
    assertThat(draft.metadata.applicationId).isEqualTo("dev.bongballe.custom.dev")
    assertThat(draft.metadata.versionName).isEqualTo("2.3.4")
    assertThat(draft.metadata.versionCode).isEqualTo(42)
    assertThat(draft.metadata.indexProgressSummary).isEqualTo("Indexing(3/10)")
    assertThat(draft.appLogLines).hasSize(1)
    assertThat(draft.logPreviewLines.single()).contains("MainActivity")
    assertThat(draft.baseLogBytes).isGreaterThan(0L)
  }

  @Test
  fun collectDraft_runsOnInjectedIoContext(): Unit = runBlocking {
    val mainThreadName = Thread.currentThread().name
    val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "sfm-bugreport-io-test")
    }
    val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    try {
      val context = RuntimeEnvironment.getApplication()
      val logger = InMemoryLogcatLogger(clockMillis = { 1_700_000_000_000L })
      logger.log(LogPriority.INFO, "MainActivity", "Launched")
      var checkerThread = ""
      val draft = BugReportCollector.collectDraft(
        context = context,
        appConfig = FakeAppConfig(
          isDebug = true,
          applicationId = "dev.bongballe.custom.dev",
          buildType = "debug",
          versionName = "1.0",
          versionCode = 1,
        ),
        inMemoryLogger = logger,
        indexProgress = IndexProgress.Idle,
        screenshot = null,
        ioContext = workerDispatcher,
        nowInstant = Instant.parse("2026-12-28T08:15:30Z"),
        allFilesAccessChecker = {
          checkerThread = Thread.currentThread().name
          true
        },
      )

      assertThat(checkerThread).startsWith("sfm-bugreport-io-test")
      assertThat(checkerThread).isNotEqualTo(mainThreadName)
      val expectedBytes = BugReportCollector.formatBugReportLog(
        metadata = draft.metadata,
        note = "",
        appLogs = draft.appLogLines,
        systemLogcat = draft.systemLogcat,
      ).toByteArray(Charsets.UTF_8).size.toLong()
      assertThat(draft.baseLogBytes).isEqualTo(expectedBytes)
    } finally {
      workerDispatcher.close()
      workerExecutor.shutdownNow()
    }
  }

  @Test
  fun saveToDownloads_writesSelectedAttachmentsAndPropagatesErrors(): Unit = runBlocking {
    val context = RuntimeEnvironment.getApplication()
    val destination = InMemoryDownloadsDestination()
    val exporter = BugReportExporter(
      context = context,
      ioContext = Dispatchers.Unconfined,
      downloadsDestination = destination,
    )
    val draft = sampleDraft()

    val both = exporter.saveToDownloads(draft, note = "Broken row", includeScreenshot = true, includeLogs = true)
    assertThat(both.directoryLabel).isEqualTo("Downloads/TestReports")
    assertThat(both.savedFileNames).containsExactly(draft.screenshotFileName, draft.logFileName).inOrder()
    assertThat(destination.files[draft.screenshotFileName]).isEqualTo(draft.screenshot!!.pngBytes)
    assertThat(destination.files[draft.logFileName]!!.decodeToString()).contains("Broken row")

    destination.files.clear()
    val logsOnly = exporter.saveToDownloads(draft, note = "Logs only", includeScreenshot = false, includeLogs = true)
    assertThat(logsOnly.savedFileNames).containsExactly(draft.logFileName)

    destination.failWrite = true
    assertThrows(IOException::class.java) {
      runBlocking {
        exporter.saveToDownloads(draft, note = "fail", includeScreenshot = true, includeLogs = false)
      }
    }
  }

  @Test
  fun prepareShareFiles_writesFilesPrunesOldReportsAndBuildsShareIntent(): Unit = runBlocking {
    val context = RuntimeEnvironment.getApplication()
    val cacheRoot = File(context.cacheDir, BugReportExporter.CACHE_SUBDIR).apply { deleteRecursively() }
    val exporter = BugReportExporter(context = context, ioContext = Dispatchers.Unconfined)

    // Pre-populate 6 older report folders so pruning retains only 5 total after adding the new one.
    repeat(6) { idx ->
      File(cacheRoot, "20261201-00000$idx").apply {
        mkdirs()
        setLastModified(1_000L + idx * 100L)
      }
    }

    val draft = sampleDraft()
    val files = exporter.prepareShareFiles(draft, note = "Share note", includeScreenshot = true, includeLogs = true)

    assertThat(files).hasSize(2)
    assertThat(files.map { it.name }).containsExactly(draft.screenshotFileName, draft.logFileName).inOrder()
    assertThat(cacheRoot.listFiles()?.count { it.isDirectory }).isEqualTo(BugReportExporter.MAX_CACHED_REPORTS)

    val chooser = exporter.createShareIntent(files = files, note = "Share note")
    assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
    @Suppress("DEPRECATION")
    val inner = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
    assertThat(inner?.action).isEqualTo(Intent.ACTION_SEND_MULTIPLE)
    assertThat(inner?.flags?.and(Intent.FLAG_GRANT_READ_URI_PERMISSION)).isNotEqualTo(0)
    assertThat(inner?.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo("Share note")
  }

  @Test
  fun mediaStoreDownloadsDestination_setsPendingWritesBytesAndCleansUpOnError() {
    val context = RuntimeEnvironment.getApplication()
    val backingDir = File(context.cacheDir, "fake_mediastore").apply {
      deleteRecursively()
      mkdirs()
    }
    val provider = FakeMediaStoreProvider(backingDir)
    val info = android.content.pm.ProviderInfo().apply {
      authority = android.provider.MediaStore.AUTHORITY
      exported = false
    }
    provider.attachInfo(context, info)
    org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
      android.provider.MediaStore.AUTHORITY,
      provider,
    )

    val destination = MediaStoreDownloadsDestination(context = context, subdir = "TestReports")
    val payload = "logcat payload".toByteArray(Charsets.UTF_8)
    destination.writeFile(fileName = "sfm-bug-1-logcat.txt", mimeType = "text/plain", bytes = payload)

    assertThat(provider.insertedValues).hasSize(1)
    val inserted = provider.insertedValues.single()
    assertThat(inserted.getAsString(android.provider.MediaStore.MediaColumns.DISPLAY_NAME))
      .isEqualTo("sfm-bug-1-logcat.txt")
    assertThat(inserted.getAsString(android.provider.MediaStore.MediaColumns.MIME_TYPE))
      .isEqualTo("text/plain")
    assertThat(inserted.getAsString(android.provider.MediaStore.MediaColumns.RELATIVE_PATH))
      .isEqualTo("${android.os.Environment.DIRECTORY_DOWNLOADS}/TestReports")
    assertThat(inserted.getAsInteger(android.provider.MediaStore.MediaColumns.IS_PENDING)).isEqualTo(1)
    assertThat(provider.pendingValuesById[1]).isEqualTo(0)
    assertThat(File(backingDir, "1").readBytes()).isEqualTo(payload)

    provider.failOpenFile = true
    assertThrows(IOException::class.java) {
      destination.writeFile(fileName = "sfm-bug-2-logcat.txt", mimeType = "text/plain", bytes = payload)
    }
    assertThat(provider.deletedIds).containsExactly(2)
  }

  private class FakeMediaStoreProvider(private val backingDir: File) : android.content.ContentProvider() {
    private var nextId = 1
    val insertedValues = mutableListOf<android.content.ContentValues>()
    val pendingValuesById = mutableMapOf<Int, Int>()
    val deletedIds = mutableListOf<Int>()
    var failOpenFile = false

    override fun onCreate(): Boolean = true

    override fun insert(
      uri: android.net.Uri,
      values: android.content.ContentValues?,
    ): android.net.Uri {
      val id = nextId++
      val copy = android.content.ContentValues(values)
      insertedValues.add(copy)
      copy.getAsInteger(android.provider.MediaStore.MediaColumns.IS_PENDING)?.let { pendingValuesById[id] = it }
      return android.net.Uri.withAppendedPath(uri, id.toString())
    }

    override fun openFile(
      uri: android.net.Uri,
      mode: String,
    ): android.os.ParcelFileDescriptor {
      if (failOpenFile) throw java.io.FileNotFoundException("Simulated openOutputStream failure")
      val id = uri.lastPathSegment ?: "0"
      val file = File(backingDir, id)
      return android.os.ParcelFileDescriptor.open(
        file,
        android.os.ParcelFileDescriptor.MODE_READ_WRITE or
          android.os.ParcelFileDescriptor.MODE_CREATE or
          android.os.ParcelFileDescriptor.MODE_TRUNCATE,
      )
    }

    override fun update(
      uri: android.net.Uri,
      values: android.content.ContentValues?,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int {
      val id = uri.lastPathSegment?.toIntOrNull() ?: return 0
      values?.getAsInteger(android.provider.MediaStore.MediaColumns.IS_PENDING)?.let { pendingValuesById[id] = it }
      return 1
    }

    override fun delete(
      uri: android.net.Uri,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int {
      val id = uri.lastPathSegment?.toIntOrNull() ?: return 0
      deletedIds.add(id)
      File(backingDir, id.toString()).delete()
      return 1
    }

    override fun query(
      uri: android.net.Uri,
      projection: Array<out String>?,
      selection: String?,
      selectionArgs: Array<out String>?,
      sortOrder: String?,
    ): android.database.Cursor? = null

    override fun getType(uri: android.net.Uri): String? = null
  }

  @Test
  fun saveToDownloads_continuesOnAppScopeWhenCallerScopeCancelsMidWrite(): Unit = runBlocking {
    val context = RuntimeEnvironment.getApplication()
    val writtenFiles = ConcurrentHashMap<String, ByteArray>()
    val writeStarted = CountDownLatch(1)
    val allowWriteToFinish = CountDownLatch(1)
    val destination = object : DownloadsDestination {
      override val directoryLabel: String = "Downloads/TestReports"
      override fun writeFile(fileName: String, mimeType: String, bytes: ByteArray) {
        writeStarted.countDown()
        check(allowWriteToFinish.await(5, TimeUnit.SECONDS)) { "Timed out waiting to finish write" }
        writtenFiles[fileName] = bytes
      }
    }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val callerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val host = DebugBugReportHost(
        context = context,
        appConfig = FakeAppConfig(
          isDebug = true,
          applicationId = "dev.bongballe.semanticfilemanager.dev",
          buildType = "debug",
          versionName = "1.0",
          versionCode = 1,
        ),
        ioContext = Dispatchers.IO,
        appScope = appScope,
        exporter = BugReportExporter(
          context = context,
          ioContext = Dispatchers.IO,
          downloadsDestination = destination,
        ),
      )
      val draft = sampleDraft()
      val saveJob = host.saveDraftToDownloads(
        draft = draft,
        note = "Rotate mid-save",
        includeScreenshot = true,
        includeLogs = true,
      )
      val callerJob = callerScope.launch { saveJob.await() }

      assertThat(writeStarted.await(5, TimeUnit.SECONDS)).isTrue()
      callerScope.cancel()
      callerJob.join()
      assertThat(callerJob.isCancelled).isTrue()

      allowWriteToFinish.countDown()
      val result = saveJob.await()
      assertThat(result.savedFileNames)
        .containsExactly(draft.screenshotFileName, draft.logFileName)
        .inOrder()
      assertThat(writtenFiles.keys).containsExactly(draft.screenshotFileName, draft.logFileName)
    } finally {
      allowWriteToFinish.countDown()
      callerScope.cancel()
      appScope.cancel()
    }
  }

  private fun sampleDraft(): BugReportDraft = BugReportDraft(
    reportId = "20261228-090000",
    screenshotFileName = "sfm-bug-20261228-090000-screenshot.png",
    logFileName = "sfm-bug-20261228-090000-logcat.txt",
    screenshot = CapturedScreenshot(pngBytes = byteArrayOf(9, 8, 7, 6), widthPx = 412, heightPx = 915),
    metadata = BugReportMetadata(
      timestampIso = "2026-12-28T09:00:00Z",
      applicationId = "dev.bongballe.semanticfilemanager.dev",
      versionName = "1.0",
      versionCode = 1,
      buildType = "debug",
      manufacturer = "Google",
      model = "Pixel 9",
      androidRelease = "16",
      sdkInt = 36,
      abis = "arm64-v8a",
      ramMb = 12288,
      hasAllFilesAccess = true,
      indexProgressSummary = "Idle",
    ),
    appLogLines = listOf("2026-12-28 09:00:00.000 I/App: Boot"),
    systemLogcat = SystemLogcatResult.Captured(listOf("12-28 09:00:00.000 D/Sys: ok")),
    logPreviewLines = listOf("2026-12-28 09:00:00.000 I/App: Boot"),
  )

  private class InMemoryDownloadsDestination : DownloadsDestination {
    override val directoryLabel: String = "Downloads/TestReports"
    val files = linkedMapOf<String, ByteArray>()
    var failWrite = false

    override fun writeFile(fileName: String, mimeType: String, bytes: ByteArray) {
      if (failWrite) throw IOException("Simulated disk full")
      files[fileName] = bytes
    }
  }

  @Test
  fun installOnAppStartup_registersLoggerWhenDebugToolsEnabledOnly(): Unit = runBlocking {
    val context = RuntimeEnvironment.getApplication()
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    LogcatLogger.uninstall()
    LogcatLogger.loggers.clear()
    try {
      val internalHost = DebugBugReportHost(
        context = context,
        appConfig = FakeAppConfig(
          isDebug = false,
          isDebugToolsEnabled = true,
          applicationId = "dev.bongballe.semanticfilemanager",
          buildType = "internal",
          versionName = "1.0",
          versionCode = 1,
        ),
        ioContext = Dispatchers.IO,
        appScope = appScope,
        exporter = BugReportExporter(
          context = context,
          ioContext = Dispatchers.IO,
          downloadsDestination = InMemoryDownloadsDestination(),
        ),
      )

      internalHost.installOnAppStartup()
      assertThat(LogcatLogger.isInstalled).isTrue()
      assertThat(LogcatLogger.loggers.any { it is InMemoryLogcatLogger }).isTrue()

      LogcatLogger.uninstall()
      LogcatLogger.loggers.clear()

      val releaseHost = DebugBugReportHost(
        context = context,
        appConfig = FakeAppConfig(
          isDebug = false,
          isDebugToolsEnabled = false,
          applicationId = "dev.bongballe.semanticfilemanager",
          buildType = "release",
          versionName = "1.0",
          versionCode = 1,
        ),
        ioContext = Dispatchers.IO,
        appScope = appScope,
        exporter = BugReportExporter(
          context = context,
          ioContext = Dispatchers.IO,
          downloadsDestination = InMemoryDownloadsDestination(),
        ),
      )

      releaseHost.installOnAppStartup()
      assertThat(LogcatLogger.isInstalled).isFalse()
      assertThat(LogcatLogger.loggers).isEmpty()
    } finally {
      appScope.cancel()
      LogcatLogger.uninstall()
      LogcatLogger.loggers.clear()
    }
  }

  private data class FakeAppConfig(
    override val isDebug: Boolean,
    override val isDebugToolsEnabled: Boolean = isDebug,
    override val applicationId: String,
    override val buildType: String,
    override val versionName: String,
    override val versionCode: Int,
  ) : AppConfig
}
