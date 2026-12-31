package dev.bongballe.semanticfilemanager.ui.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class FloatingDockScrollStateTest {

  private fun FloatingDockScrollState.dispatchScroll(
    preY: Float,
    consumedY: Float,
    availableY: Float = preY - consumedY,
    preX: Float = 0f,
    consumedX: Float = 0f,
    availableX: Float = preX - consumedX,
  ) {
    val preOffset = nestedScrollConnection.onPreScroll(
      available = Offset(x = preX, y = preY),
      source = NestedScrollSource.UserInput,
    )
    assertThat(preOffset).isEqualTo(Offset.Zero)
    val postOffset = nestedScrollConnection.onPostScroll(
      consumed = Offset(x = consumedX, y = consumedY),
      available = Offset(x = availableX, y = availableY),
      source = NestedScrollSource.UserInput,
    )
    assertThat(postOffset).isEqualTo(Offset.Zero)
  }

  @Test
  fun collapsesAndExpandsOnlyAfterReachingThresholds() {
    val state = FloatingDockScrollState(collapseThresholdPx = 48f, expandThresholdPx = 32f)

    state.dispatchScroll(preY = -30f, consumedY = -30f)
    assertThat(state.isCollapsed).isFalse()

    state.dispatchScroll(preY = -18f, consumedY = -18f)
    assertThat(state.isCollapsed).isTrue()

    state.dispatchScroll(preY = 20f, consumedY = 20f)
    assertThat(state.isCollapsed).isTrue()

    state.dispatchScroll(preY = 12f, consumedY = 12f)
    assertThat(state.isCollapsed).isFalse()
  }

  @Test
  fun oppositeDirectionScrollResetsAccumulatedDelta() {
    val state = FloatingDockScrollState(collapseThresholdPx = 48f, expandThresholdPx = 32f)

    state.dispatchScroll(preY = -40f, consumedY = -40f)
    state.dispatchScroll(preY = 4f, consumedY = 4f)
    state.dispatchScroll(preY = -40f, consumedY = -40f)
    assertThat(state.isCollapsed).isFalse()

    state.dispatchScroll(preY = -10f, consumedY = -10f)
    assertThat(state.isCollapsed).isTrue()
  }

  @Test
  fun nonScrollableOverscrollDoesNotCollapse() {
    val state = FloatingDockScrollState(collapseThresholdPx = 48f, expandThresholdPx = 32f)

    state.dispatchScroll(preY = -100f, consumedY = 0f, availableY = -100f)
    assertThat(state.isCollapsed).isFalse()
  }

  @Test
  fun childPreScrollConsumerCollapsesAndExpandsDock() {
    val state = FloatingDockScrollState(collapseThresholdPx = 48f, expandThresholdPx = 32f)

    state.dispatchScroll(preY = -60f, consumedY = 0f, availableY = 0f)
    assertThat(state.isCollapsed).isTrue()

    state.dispatchScroll(preY = 40f, consumedY = 0f, availableY = 0f)
    assertThat(state.isCollapsed).isFalse()
  }

  @Test
  fun horizontalScrollIsIgnored() {
    val state = FloatingDockScrollState(collapseThresholdPx = 48f, expandThresholdPx = 32f)

    state.dispatchScroll(preY = 0f, consumedY = 0f, preX = -200f, consumedX = -200f)
    assertThat(state.isCollapsed).isFalse()
  }

  @Test
  fun canCollapseFalsePreventsCollapsing() {
    val state = FloatingDockScrollState(
      collapseThresholdPx = 48f,
      expandThresholdPx = 32f,
      canCollapse = { false },
    )

    state.dispatchScroll(preY = -120f, consumedY = -120f)
    assertThat(state.isCollapsed).isFalse()

    state.collapse()
    assertThat(state.isCollapsed).isFalse()
  }

  @Test
  fun disabledStateIgnoresScrolls() {
    var enabled = false
    val state = FloatingDockScrollState(
      collapseThresholdPx = 48f,
      expandThresholdPx = 32f,
      isEnabled = { enabled },
    )

    state.dispatchScroll(preY = -120f, consumedY = -120f)
    assertThat(state.isCollapsed).isFalse()

    enabled = true
    state.dispatchScroll(preY = -120f, consumedY = -120f)
    assertThat(state.isCollapsed).isTrue()

    enabled = false
    state.dispatchScroll(preY = 120f, consumedY = 120f)
    assertThat(state.isCollapsed).isTrue()
  }

  @Test
  fun postFlingClearsPartialDeltaAndExpandResetsCollapsedState() {
    runBlocking {
      val state = FloatingDockScrollState(collapseThresholdPx = 48f, expandThresholdPx = 32f)

      state.dispatchScroll(preY = -40f, consumedY = -40f)
      val velocity = state.nestedScrollConnection.onPostFling(Velocity.Zero, Velocity.Zero)
      assertThat(velocity).isEqualTo(Velocity.Zero)

      state.dispatchScroll(preY = -16f, consumedY = -16f)
      assertThat(state.isCollapsed).isFalse()

      state.dispatchScroll(preY = -32f, consumedY = -32f)
      assertThat(state.isCollapsed).isTrue()

      state.expand()
      assertThat(state.isCollapsed).isFalse()
    }
  }
}
