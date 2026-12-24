package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class ContinuousRelaxTest {
  @Test
  public void normalizesUnknownSpeakerLabelsInsteadOfDroppingAll() {
    String raw =
        "요약: 예약 문의\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 여보세요\n"
            + "[00:03] 상담원: 네 고객센터입니다\n"
            + "[00:07] 어머니: 아들 뭐해\n"
            + "[00:09] Speaker 1: 안녕하세요\n"
            + "[00:11] Speaker 2: 감사합니다\n"
            + "[00:13] 상대방: 네\n";
    String out = Continuous.normalizeSpeakers(raw);
    assertTrue(out.contains("[00:01] 나: 여보세요"));
    assertTrue(out.contains("[00:03] 상대: 네 고객센터입니다"));
    assertTrue(out.contains("[00:07] 상대: 아들 뭐해"));
    assertTrue(out.contains("[00:09] 화자 1: 안녕하세요"));
    assertTrue(out.contains("[00:11] 화자 2: 감사합니다"));
    assertTrue(out.contains("[00:13] 상대: 네"));
    assertTrue(Continuous.formatted(out));
    List<String> labels = Transcript.speakerLabels(new Transcript(out));
    for (String label : labels) {
      assertTrue(
          label,
          label.equals("나") || label.equals("상대") || Transcript.isGroupSpeaker(label));
    }
  }

  @Test
  public void relaxedFormattedStillBlocksEmptyAndUnstampedLines() {
    assertTrue(
        Continuous.formatted("[00:01] 상담원: 안녕하세요\n[00:03] 나: 네"));
    assertFalse(Continuous.formatted(""));
    assertFalse(Continuous.formatted("안녕하세요"));
    assertFalse(Continuous.formatted("[00:01] 나: ")); // 빈 대사
    assertFalse(Continuous.formatted("[00:01] : 라벨 없음")); // 화자 라벨 없음
    assertFalse(Continuous.formatted("[00:82] 나: 잘못된 시각"));
    assertFalse(Continuous.formatted("요약: 인사\n" + Transcript.SEPARATOR_LINE)); // 대사 없음
  }

  @Test
  public void maxTokensPartialIsAcceptedOnlyWhenBodyIsSubstantial() {
    assertTrue(Continuous.finishAccepted("STOP"));
    assertTrue(Continuous.finishAccepted("MAX_TOKENS"));
    assertFalse(Continuous.finishAccepted("SAFETY"));
    assertFalse(Continuous.finishAccepted(""));
    String longPartial =
        "요약: 예약 확인\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 여보세요 오늘 저녁 예약 가능할까요\n"
            + "[00:05] 상대: 네 몇 시쯤으로 하실래요\n";
    assertTrue(Continuous.partialAllowed(longPartial));
    assertTrue(Continuous.dialogueChars(longPartial) >= Continuous.MIN_PARTIAL_DIALOGUE_CHARS);
    String tiny =
        "요약: 인사\n" + Transcript.SEPARATOR_LINE + "\n[00:01] 나: 네\n";
    assertFalse(Continuous.partialAllowed(tiny));
    assertFalse(Continuous.partialAllowed(""));
  }

  @Test
  public void partialNoteIsInsertedInHeaderWithoutTouchingDialogue() {
    String normalized =
        "요약: 예약 확인\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 여보세요 오늘 저녁 예약 가능할까요\n";
    String noted = Gemini.markPartial(normalized);
    assertTrue(noted.startsWith("요약: 예약 확인\n" + Gemini.PARTIAL_NOTE + "\n"));
    assertTrue(noted.contains(Transcript.SEPARATOR_LINE));
    assertTrue(noted.contains("[00:01] 나: 여보세요 오늘 저녁 예약 가능할까요"));
    Transcript t = new Transcript(noted);
    assertEquals("예약 확인", t.summary);
    assertEquals(1, t.lines.size());
  }
}
