package dev.bongballe.data.embedding

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(AppScope::class)
@BindingContainer
object EmbeddingBindings {

  @Provides
  @SingleIn(AppScope::class)
  fun provideTextEmbedder(): TextEmbedder =
    FallbackTextEmbedder(
      primary = MlKitGenAiEmbedder(),
      fallback = DeterministicHashEmbedder(),
    )
}
