package dev.bongballe.semanticfilemanager.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bongballe.semanticfilemanager.SemanticFileManagerApp

class InsightDismissReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val insightIds = InsightDeepLinkCodec.parseDismissInsightIds(intent)
    if (insightIds.isEmpty()) return

    val pendingResult = goAsync()
    val handler = (context.applicationContext as? SemanticFileManagerApp)?.appGraph?.insightDismissHandler
    if (handler == null) {
      pendingResult?.finish()
      return
    }
    handler.handleSwipeDismiss(insightIds) {
      pendingResult?.finish()
    }
  }
}
