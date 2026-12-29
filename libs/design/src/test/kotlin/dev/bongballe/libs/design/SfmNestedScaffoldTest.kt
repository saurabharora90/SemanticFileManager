package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class SfmNestedScaffoldTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun nestedScaffold_compoundsOuterBottomBarAndKeepsInnerSnackbarAboveIt() {
    var innerPadding by mutableStateOf(PaddingValues(0.dp))
    var outerBottomBarTop = 0f
    var innerSnackbarBottom = 0f

    composeTestRule.setContentWithTheme {
      SfmNestedScaffold(
        contentWindowInsets = WindowInsets(bottom = 16.dp),
        bottomBar = {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(64.dp)
              .onGloballyPositioned { coords ->
                outerBottomBarTop = coords.boundsInRoot().top
              },
          )
        },
      ) {
        SfmNestedScaffold(
          contentWindowInsets = WindowInsets(bottom = 16.dp),
          snackbarHost = {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .onGloballyPositioned { coords ->
                  innerSnackbarBottom = coords.boundsInRoot().bottom
                },
            ) {
              Text("Saved")
            }
          },
        ) { padding ->
          innerPadding = padding
          Box(modifier = Modifier.fillMaxSize())
        }
      }
    }

    composeTestRule.waitForIdle()
    assertThat(innerPadding.calculateBottomPadding().value).isAtLeast(64f)
    assertThat(innerSnackbarBottom).isGreaterThan(0f)
    assertThat(outerBottomBarTop).isGreaterThan(0f)
    assertThat(innerSnackbarBottom).isAtMost(outerBottomBarTop + 1f)
  }
}
