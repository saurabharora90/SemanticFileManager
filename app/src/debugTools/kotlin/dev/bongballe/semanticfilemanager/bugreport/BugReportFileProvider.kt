package dev.bongballe.semanticfilemanager.bugreport

import androidx.core.content.FileProvider

/** Debug-only [FileProvider] subclass so it coexists cleanly with the app's main provider. */
class BugReportFileProvider : FileProvider()
