package dev.bongballe.semanticfilemanager.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bongballe.semanticfilemanager.SemanticFileManagerApp

class InsightDismissReceiver internal constructor(private val handlerResolver: (Context) -> InsightDismissHandler?) :
  BroadcastReceiver() {
  constructor() : this({ (it.applicationContext as? SemanticFileManagerApp)?.appGraph?.insightDismissHandler })

  override fun onReceive(context: Context, intent: Intent) {
    val insightIds = InsightDeepLinkCodec.parseDismissInsightIds(intent)
    if (insightIds.isEmpty()) return

    val pendingResult = goAsync()
    val handler = handlerResolver(context)
    if (handler == null) {
      pendingResult?.finish()
      return
    }
    handler.handleSwipeDismiss(insightIds) {
      pendingResult?.finish()
    }
  }
}
