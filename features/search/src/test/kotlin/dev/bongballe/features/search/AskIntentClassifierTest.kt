package dev.bongballe.features.search

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AskIntentClassifierTest {

  @Test
  fun shortKeywordsAndFilenames_returnFalse() {
    assertThat(AskIntentClassifier.isAskIntent("lease", isCollectionScoped = false)).isFalse()
    assertThat(AskIntentClassifier.isAskIntent("tax 2026", isCollectionScoped = false)).isFalse()
    assertThat(AskIntentClassifier.isAskIntent("statefarm policy", isCollectionScoped = false)).isFalse()
    assertThat(AskIntentClassifier.isAskIntent("lease_2027.pdf", isCollectionScoped = false)).isFalse()
    assertThat(AskIntentClassifier.isAskIntent("hi", isCollectionScoped = false)).isFalse()
  }

  @Test
  fun questionMarks_returnTrueAcrossScripts() {
    assertThat(AskIntentClassifier.isAskIntent("espresso?", isCollectionScoped = false)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("¿cuándo vence?", isCollectionScoped = false)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("何时到期؟", isCollectionScoped = false)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("いつ？", isCollectionScoped = false)).isTrue()
  }

  @Test
  fun questionLessEnglishQueriesAndCommands_returnTrue() {
    assertThat(AskIntentClassifier.isAskIntent("when does my lease expire", isCollectionScoped = false)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("how much deductible", isCollectionScoped = false)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("summarize lease", isCollectionScoped = false)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("summarize lease_2027.pdf", isCollectionScoped = false)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("compare 2025 2026", isCollectionScoped = false)).isTrue()
  }

  @Test
  fun multilingualNaturalLanguageWithoutQuestionMark_returnsTrue() {
    assertThat(
      AskIntentClassifier.isAskIntent("wann läuft mein mietvertrag ab", isCollectionScoped = false),
    ).isTrue()
    assertThat(
      AskIntentClassifier.isAskIntent("मेरा किराया अनुबंध कब समाप्त होगा", isCollectionScoped = false),
    ).isTrue()
    assertThat(
      AskIntentClassifier.isAskIntent("賃貸契約の更新日はいつですか", isCollectionScoped = false),
    ).isTrue()
    assertThat(
      AskIntentClassifier.isAskIntent("2026年 賃貸契約の更新日はいつですか", isCollectionScoped = false),
    ).isTrue()
    assertThat(
      AskIntentClassifier.isAskIntent("lease 更新日はいつですか", isCollectionScoped = false),
    ).isTrue()
  }

  @Test
  fun collectionScopedQuery_returnsTrueWhenLongEnough() {
    assertThat(AskIntentClassifier.isAskIntent("espresso", isCollectionScoped = true)).isTrue()
    assertThat(AskIntentClassifier.isAskIntent("hi", isCollectionScoped = true)).isFalse()
  }
}
