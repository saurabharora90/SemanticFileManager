package dev.bongballe.data.files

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
object FilesBindings {

  @Provides
  @SingleIn(AppScope::class)
  fun provideFileStorageRepository(
    context: Context,
    @WithDispatcherType(DispatcherType.IO) ioContext: CoroutineContext,
  ): FileStorageRepository =
    DefaultFileStorageRepository(
      rootProvider = AndroidStorageRootProvider(context),
      fileHasher = FileHasher(),
      imageFingerprinter = AndroidBitmapImageFingerprinter(),
      ioContext = ioContext,
    )
}
