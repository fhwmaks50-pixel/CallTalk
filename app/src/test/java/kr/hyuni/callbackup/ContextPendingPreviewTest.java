package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ContextPendingPreviewTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void parsesMinuteSecondTimestampFromProposalText() {
    assertEquals(7000L, ContextPending.timestampMs("[00:07] 나: 따리 누를게?"));
    assertEquals(754000L, ContextPending.timestampMs("원문 [12:34] 뒤"));
    assertEquals(65000L, ContextPending.timestampMs("[01:05] 상대: 어."));
    assertEquals(-1L, ContextPending.timestampMs("시각 없는 제안"));
    assertEquals(-1L, ContextPending.timestampMs(""));
    assertEquals(-1L, ContextPending.timestampMs(null));
  }

  @Test
  public void parsesHourMinuteSecondTimestamp() {
    assertEquals(3725000L, ContextPending.timestampMs("[1:02:05] 나: ..."));
    assertEquals(3600000L, ContextPending.timestampMs("[01:00:00] 상대: ..."));
  }

  @Test
  public void ignoresMalformedTimestamps() {
    assertEquals(-1L, ContextPending.timestampMs("[aa:bb]"));
    assertEquals(-1L, ContextPending.timestampMs("[00:99]"));
    assertEquals(-1L, ContextPending.timestampMs("[00:07"));
  }

  @Test
  public void previewStartsOneSecondBeforeAndNeverBelowZero() {
    assertEquals(6000L, ContextPending.previewStartMs("[00:07] 나: 따리", ""));
    assertEquals(0L, ContextPending.previewStartMs("[00:00] 나: 음.", ""));
    assertEquals(0L, ContextPending.previewStartMs("[00:00:00] 나: 음.", ""));
  }

  @Test
  public void fallsBackToAfterWhenBeforeHasNoTimestamp() {
    assertEquals(8000L, ContextPending.previewStartMs("따리 누를게?", "[00:09] 나: 따 끊을게?"));
    // before에 시각이 있으면 after보다 before를 먼저 쓴다.
    assertEquals(6000L, ContextPending.previewStartMs("[00:07] 나: 따리", "[00:20] 나: 따"));
    assertEquals(-1L, ContextPending.previewStartMs("따리", "따 끊을게?"));
    assertEquals(-1L, ContextPending.previewStartMs(null, null));
  }

  @Test
  public void buttonTextShowsTimestampOrNullWhenMissing() {
    assertEquals("▶ 00:07 듣기", ContextPending.previewButtonText("[00:07] 나: 따리", ""));
    assertEquals("▶ 00:09 듣기", ContextPending.previewButtonText("따리", "[00:09] 나: 따"));
    assertEquals("▶ 12:34 듣기", ContextPending.previewButtonText("원문 [12:34] 뒤", ""));
    assertNull(ContextPending.previewButtonText("따리", "따 끊을게?"));
  }

  @Test
  public void pruneRemovesSuggestionsWhoseOriginalTextIsGone() throws Exception {
    File f = new File(tmp.getRoot(), ContextPending.FILE);
    List<ContextCorrect.Change> changes =
        Arrays.asList(
            new ContextCorrect.Change("[00:07] 나: 따리 누를게?", "[00:07] 나: 따 끊을게?", "오인식", true),
            new ContextCorrect.Change(
                "[00:01] 상대: 어, 지금 가고 있어.",
                "[00:01] 상대: 어, 지금 가고 있어요.",
                "말끝",
                true));
    assertTrue(ContextPending.add(f, "call-1", "서방", changes, 1000L));
    assertTrue(
        ContextPending.add(
            f,
            "call-2",
            "엄마",
            Collections.singletonList(new ContextCorrect.Change("엄마", "어머니", "", true)),
            2000L));
    String raw =
        "요약: 통화\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 상대: 어, 지금 가고 있어.\n[00:07] 나: 따리 누를게?";
    assertFalse(ContextPending.prune(f, "call-1", raw));
    assertEquals(2, ContextPending.forCall(f, "call-1").size());

    String edited =
        "요약: 통화\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 상대: 어, 지금 가고 있어.\n[00:07] 나: 따 끊을게?";
    assertTrue(ContextPending.prune(f, "call-1", edited));
    List<ContextPending.Item> left = ContextPending.forCall(f, "call-1");
    assertEquals(1, left.size());
    assertEquals("[00:01] 상대: 어, 지금 가고 있어.", left.get(0).before);
    // 다른 통화의 제안은 그대로 둔다.
    assertEquals(1, ContextPending.forCall(f, "call-2").size());
    // 이미 정리된 뒤에는 다시 바뀌지 않는다.
    assertFalse(ContextPending.prune(f, "call-1", edited));
  }
}
