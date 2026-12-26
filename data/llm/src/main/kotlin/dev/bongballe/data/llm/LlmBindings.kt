package dev.bongballe.data.llm

import android.content.Context
import dev.bongballe.libs.base.DispatcherType
import dev.bongballe.libs.base.qualifier.WithDispatcherType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.CoroutineContext

@ContributesTo(AppScope::class)
@BindingContainer
object LlmBindings {

  @Provides
  @SingleIn(AppScope::class)
  fun provideOnDeviceLlmService(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ): OnDeviceLlmService =
    DefaultOnDeviceLlmService(
      engine = MlKitPromptLlmEngine(DeviceCapabilityChecker(context)),
      ioContext = ioContext,
    )
}
