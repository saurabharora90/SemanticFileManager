package dev.bongballe.libs.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.bongballe.libs.screenshot.BongBalleRoborazziRule
import dev.bongballe.libs.screenshot.setContentWithTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h420dp-xhdpi")
class SfmGroupedListTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun supportsRowClickAndSwitchToggle() {
    var rowClicks = 0
    var toggledValue: Boolean? = null

    composeTestRule.setContentWithTheme {
      SfmGroupedCard {
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Index inspector") },
          supportingContent = { SfmGroupedItemDefaults.SupportingText("1,482 files") },
          trailingContent = { SfmGroupedItemDefaults.Chevron() },
          onClick = { rowClicks++ },
        )
        SfmGroupedCardDefaults.Divider()
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("OCR for screenshots") },
          trailingContent = {
            SfmGroupedItemDefaults.Switch(
              checked = false,
              onCheckedChange = { toggledValue = it },
            )
          },
        )
      }
    }

    composeTestRule.onNodeWithText("Index inspector").performClick()
    assertThat(rowClicks).isEqualTo(1)

    composeTestRule.onNode(isToggleable()).assertIsOff().performClick()
    assertThat(toggledValue).isTrue()
  }

  @Test
  fun checkedSwitchReportsOn() {
    composeTestRule.setContentWithTheme {
      SfmGroupedCard {
        SfmGroupedItem(
          headlineContent = { SfmGroupedItemDefaults.Headline("Overnight enrichment") },
          trailingContent = {
            SfmGroupedItemDefaults.Switch(
              checked = true,
              onCheckedChange = {},
            )
          },
        )
      }
    }

    composeTestRule.onNode(isToggleable()).assertIsOn()
  }

  @Test
  fun grouped_card_variants() {
    composeTestRule.setContentWithTheme {
      val colors = MaterialTheme.colorScheme
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SfmSectionHeader(title = { SfmSectionHeaderDefaults.Title("On-device intelligence") })
        SfmGroupedCard {
          SfmGroupedItem(
            leadingContent = {
              SfmGroupedItemDefaults.Icon(iconRes = R.drawable.ic_design_sparkle)
            },
            headlineContent = { SfmGroupedItemDefaults.Headline("Local AI model") },
            supportingContent = { SfmGroupedItemDefaults.SupportingText("Gemini Nano · Ready") },
            trailingContent = { SfmGroupedItemDefaults.Chevron() },
            onClick = {},
          )
          SfmGroupedCardDefaults.Divider()
          SfmGroupedItem(
            headlineContent = { SfmGroupedItemDefaults.Headline("OCR for screenshots & scans") },
            trailingContent = {
              SfmGroupedItemDefaults.Switch(checked = true, onCheckedChange = {})
            },
          )
          SfmGroupedCardDefaults.Divider()
          SfmGroupedItem(
            headlineContent = { SfmGroupedItemDefaults.Headline("Smart collection names") },
            supportingContent = { SfmGroupedItemDefaults.SupportingText("Improve auto-named collections") },
            trailingContent = {
              SfmGroupedItemDefaults.Switch(checked = false, onCheckedChange = {})
            },
          )
          SfmGroupedCardDefaults.Divider()
          SfmGroupedItem(
            leadingContent = {
              SfmGroupedItemDefaults.Icon(
                iconRes = R.drawable.ic_design_close,
                tint = colors.error,
              )
            },
            headlineContent = {
              SfmGroupedItemDefaults.Headline("Wipe AI index", color = colors.error)
            },
            onClick = {},
          )
        }
      }
    }

    composeTestRule.onRoot().captureRoboImage()
  }

  @Test
  fun itemShape_roundsOuterEdgesOnly() {
    val density = Density(density = 1f)
    val size = Size(width = 100f, height = 60f)

    val single = SfmGroupedCardDefaults.itemShape(index = 0, count = 1, outerCorner = 20.dp, innerCorner = 4.dp)
    assertThat(single.topStart.toPx(size, density)).isEqualTo(20f)
    assertThat(single.topEnd.toPx(size, density)).isEqualTo(20f)
    assertThat(single.bottomStart.toPx(size, density)).isEqualTo(20f)
    assertThat(single.bottomEnd.toPx(size, density)).isEqualTo(20f)

    val first = SfmGroupedCardDefaults.itemShape(index = 0, count = 3, outerCorner = 20.dp, innerCorner = 4.dp)
    assertThat(first.topStart.toPx(size, density)).isEqualTo(20f)
    assertThat(first.topEnd.toPx(size, density)).isEqualTo(20f)
    assertThat(first.bottomStart.toPx(size, density)).isEqualTo(4f)
    assertThat(first.bottomEnd.toPx(size, density)).isEqualTo(4f)

    val middle = SfmGroupedCardDefaults.itemShape(index = 1, count = 3, outerCorner = 20.dp, innerCorner = 4.dp)
    assertThat(middle.topStart.toPx(size, density)).isEqualTo(4f)
    assertThat(middle.topEnd.toPx(size, density)).isEqualTo(4f)
    assertThat(middle.bottomStart.toPx(size, density)).isEqualTo(4f)
    assertThat(middle.bottomEnd.toPx(size, density)).isEqualTo(4f)

    val last = SfmGroupedCardDefaults.itemShape(index = 2, count = 3, outerCorner = 20.dp, innerCorner = 4.dp)
    assertThat(last.topStart.toPx(size, density)).isEqualTo(4f)
    assertThat(last.topEnd.toPx(size, density)).isEqualTo(4f)
    assertThat(last.bottomStart.toPx(size, density)).isEqualTo(20f)
    assertThat(last.bottomEnd.toPx(size, density)).isEqualTo(20f)
  }
}
