package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class SpeakerNamesTest {
  static final String RAW =
      "요약: 매장 회의\n"
          + Transcript.SEPARATOR_LINE
          + "\n[00:01] 나: 오늘 매장 회의 시작할게요\n"
          + "[00:05] 사장님: 네\n"
          + "[00:09] 상대: 주문은 다 됐어요\n";

  @Test
  public void readsSpeakersInOrderTheySpeak() {
    Transcript t = new Transcript(RAW);
    assertEquals(Arrays.asList("나", "사장님", "상대"), Transcript.speakerLabels(t));
    assertEquals(3, Transcript.speakerCount(t));
    assertEquals(Arrays.asList("나", "사장님", "상대"), SpeakerNames.orderedSpeakers(t));
  }

  @Test
  public void orderedSpeakersPutsMeFirst() {
    Transcript t = new Transcript("[00:01] 상대: 네\n[00:03] 나: 감사합니다\n");
    assertEquals(Arrays.asList("나", "상대"), SpeakerNames.orderedSpeakers(t));
    assertEquals(2, SpeakerNames.count(t));
  }

  @Test
  public void putStoresTrimsAndClears() {
    Map<String, String> m = new LinkedHashMap<>();
    SpeakerNames.put(m, "화자 1", " 사장님 ");
    assertEquals("사장님", m.get("화자 1"));
    // 기본 라벨과 같거나 빈 이름이면 지정 해제
    SpeakerNames.put(m, "화자 1", "화자 1");
    assertFalse(m.containsKey("화자 1"));
    SpeakerNames.put(m, "화자 2", "  ");
    assertFalse(m.containsKey("화자 2"));
    SpeakerNames.put(m, "화자 2", String.join("", Collections.nCopies(30, "가")));
    assertEquals(20, m.get("화자 2").length());
  }

  @Test
  public void groupSpeakerLabelsAreRecognized() {
    assertTrue(Transcript.isGroupSpeaker("화자 1"));
    assertTrue(Transcript.isGroupSpeaker("화자 2"));
    assertTrue(Transcript.isGroupSpeaker("화자3"));
    assertFalse(Transcript.isGroupSpeaker("상대"));
    assertFalse(Transcript.isGroupSpeaker("나"));
    assertFalse(Transcript.isGroupSpeaker(""));
  }
}
