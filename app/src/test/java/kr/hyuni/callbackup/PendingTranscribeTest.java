package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class PendingTranscribeTest {
  @Test
  public void encodeParseRoundTripAndSignature() {
    List<PendingTranscribe.Item> items =
        Arrays.asList(
            new PendingTranscribe.Item("k1", "통화 민수_261224_083304.m4a", 1000L),
            new PendingTranscribe.Item("k2", "통화 약국_261224_102920.m4a", 2000L));
    String json = PendingTranscribe.encode(items);
    List<PendingTranscribe.Item> back = PendingTranscribe.parse(json);
    assertEquals(2, back.size());
    assertEquals("k1", back.get(0).key);
    assertEquals("통화 민수_261224_083304.m4a", back.get(0).name);
    assertEquals(1000L, back.get(0).at);
    assertEquals("k1,k2", PendingTranscribe.signature(back));
    assertEquals("", PendingTranscribe.signature(Collections.emptyList()));
    assertTrue(PendingTranscribe.parse("not json").isEmpty());
    assertTrue(PendingTranscribe.parse(null).isEmpty());
    // 빈 항목은 저장·표시하지 않는다.
    assertTrue(PendingTranscribe.parse(PendingTranscribe.encode(Arrays.asList(
        new PendingTranscribe.Item("", "x", 1L), new PendingTranscribe.Item("k", "", 1L)))).isEmpty());
  }

  @Test
  public void staleEntriesExpireAfterThirtyMinutes() {
    long now = 10_000_000L;
    String json =
        PendingTranscribe.encode(
            Arrays.asList(
                new PendingTranscribe.Item("fresh", "통화 엄마_261224_120000.m4a", now - 1000L),
                new PendingTranscribe.Item(
                    "old", "통화 아빠_261224_080000.m4a", now - PendingTranscribe.STALE_MS - 1)));
    List<PendingTranscribe.Item> out = PendingTranscribe.fresh(json, now);
    assertEquals(1, out.size());
    assertEquals("fresh", out.get(0).key);
  }

  @Test
  public void subtitleLooksLikeOneLineSummaryWithNameOrCount() {
    List<PendingTranscribe.Item> one =
        Collections.singletonList(
            new PendingTranscribe.Item("k1", "통화 민수_261224_083304.m4a", 1L));
    assertEquals(
        "민수 · 통화 민수_261224_083304.m4a", PendingTranscribe.subtitle(one));
    List<PendingTranscribe.Item> many =
        Arrays.asList(
            new PendingTranscribe.Item("k1", "통화 민수_261224_083304.m4a", 2L),
            new PendingTranscribe.Item("k2", "통화 약국_261224_102920.m4a", 1L));
    assertEquals("민수 외 1건", PendingTranscribe.subtitle(many));
    assertEquals("", PendingTranscribe.subtitle(Collections.emptyList()));
    assertTrue(PendingTranscribe.MESSAGE.contains("대화록을 작성 중"));
  }
}
