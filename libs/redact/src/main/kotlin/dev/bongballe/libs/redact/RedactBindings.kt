package dev.bongballe.libs.redact

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(AppScope::class)
@BindingContainer
object RedactBindings {

  @Provides
  @SingleIn(AppScope::class)
  fun providePiiEntityDetector(context: Context): PiiEntityDetector =
    CompositePiiEntityDetector(
      regexDetector = RegexPiiEntityDetector(),
      systemEntityClassifier = AndroidTextEntityClassifier(context),
    )
}
