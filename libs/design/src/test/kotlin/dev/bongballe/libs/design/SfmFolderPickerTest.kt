package dev.bongballe.libs.design

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
class SfmFolderPickerTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @get:Rule
  val roborazziRule = BongBalleRoborazziRule()

  @Test
  fun supportsNavigationOpeningConfirmAndDismiss() {
    var navigatedUp = 0
    var openedKey: String? = null
    var confirmed = 0
    var dismissed = 0
    val folders = listOf(
      SfmFolderPickerItem(key = "Documents/Taxes", name = "Taxes"),
      SfmFolderPickerItem(key = "Documents/Work", name = "Work"),
    )

    composeTestRule.setContentWithTheme {
      SfmFolderPickerContent(
        title = { SfmFolderPickerDefaults.Title("Choose folder") },
        breadcrumbText = "Storage / Documents",
        canNavigateUp = true,
        onNavigateUp = { navigatedUp++ },
        folders = folders,
        onOpenFolder = { openedKey = it.key },
        dismissAction = {
          SfmFolderPickerDefaults.DismissButton(text = "Cancel", onClick = { dismissed++ })
        },
        confirmAction = {
          SfmFolderPickerDefaults.ConfirmButton(text = "Select here", onClick = { confirmed++ })
        },
      )
    }

    composeTestRule.onNodeWithText("Choose folder").assertIsDisplayed()
    composeTestRule.onNodeWithContentDescription("Parent folder").performClick()
    composeTestRule.onNodeWithText("Taxes").performClick()
    composeTestRule.onNodeWithText("Select here").performClick()
    composeTestRule.onNodeWithText("Cancel").performClick()

    assertThat(navigatedUp).isEqualTo(1)
    assertThat(openedKey).isEqualTo("Documents/Taxes")
    assertThat(confirmed).isEqualTo(1)
    assertThat(dismissed).isEqualTo(1)
  }

  @Test
  fun folder_picker_content() {
    composeTestRule.setContentWithTheme {
      SfmFolderPickerContent(
        title = { SfmFolderPickerDefaults.Title("Exclude folder") },
        breadcrumbText = "Storage / DCIM",
        canNavigateUp = true,
        onNavigateUp = {},
        folders = listOf(
          SfmFolderPickerItem(key = "DCIM/Camera", name = "Camera"),
          SfmFolderPickerItem(key = "DCIM/Private", name = "Private"),
          SfmFolderPickerItem(key = "DCIM/Screenshots", name = "Screenshots"),
        ),
        onOpenFolder = {},
        dismissAction = {
          SfmFolderPickerDefaults.DismissButton(text = "Cancel", onClick = {})
        },
        confirmAction = {
          SfmFolderPickerDefaults.ConfirmButton(text = "Exclude this folder", onClick = {})
        },
      )
    }

    composeTestRule.onRoot().captureRoboImage()
  }
}
