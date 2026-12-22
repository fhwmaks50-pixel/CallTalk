package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class TranscriptEditTest {
  @Test
  public void stripsCallRecorderPrefixes() {
    assertEquals("민수❤️", Transcript.stripCallPrefix("통화 민수❤️"));
    assertEquals("김대표님", Transcript.stripCallPrefix("통화 김대표님"));
    assertEquals("홍길동", Transcript.stripCallPrefix("통화 녹음 홍길동"));
    assertEquals("홍길동", Transcript.stripCallPrefix("통화녹음 홍길동"));
    assertEquals("0800000000", Transcript.stripCallPrefix("통화 0800000000"));
    assertEquals("엄마", Transcript.stripCallPrefix("음성 녹음 엄마"));
    assertEquals("엄마", Transcript.stripCallPrefix("Call recording 엄마"));
    assertEquals("민수❤️", Transcript.stripCallPrefix("통화 녹음 통화 민수❤️"));
    assertEquals("민수❤️", Transcript.stripCallPrefix("민수❤️"));
    assertEquals("통화", Transcript.stripCallPrefix("통화"));
    assertEquals("", Transcript.stripCallPrefix(null));
  }

  @Test
  public void contactStripsPrefixWithoutTouchingFileNames() {
    assertEquals("민수❤️", Transcript.contact("통화 민수❤️_241031_172354.txt"));
    assertEquals("홍길동", Transcript.contact("통화 녹음 홍길동_261221_213023.m4a.txt"));
    assertEquals("0800000000", Transcript.contact("통화 0800000000_250101_090000.txt"));
    // The file name itself is untouched by display helpers.
    assertEquals(
        "통화 민수❤️_241031_172354", Transcript.stem("통화 민수❤️_241031_172354.txt"));
  }

  @Test
  public void flipSpeakerTogglesOnlyThatBubble() {
    String raw =
        "요약: 인사\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 안녕\n[00:05] 상대: 네\n[00:07] 나: 좋아\n";
    String once = Transcript.flipSpeaker(raw, 1);
    Transcript t = new Transcript(once);
    assertEquals("나", t.lines.get(1).who);
    assertEquals("안녕", t.lines.get(0).body);
    assertEquals("좋아", t.lines.get(2).body);
    assertTrue(once.contains("[00:05] 나: 네"));
    // Flipping back restores the exact original bytes.
    assertEquals(raw, Transcript.flipSpeaker(once, 1));
    assertEquals(raw, Transcript.flipSpeaker(raw, 99));
    assertEquals(raw, Transcript.flipSpeaker(raw, -1));
    // 나 flips to 상대.
    assertTrue(Transcript.flipSpeaker(raw, 0).contains("[00:01] 상대: 안녕"));
  }

  @Test
  public void flipSpeakerMakesTimelessLineMine() {
    String raw = "일반 줄글\n[00:02] 나: 안녕";
    String flipped = Transcript.flipSpeaker(raw, 0);
    assertEquals(raw.replace("일반 줄글", "나: 일반 줄글"), flipped);
  }

  @Test
  public void addLineInsertsAtTimestampOrder() {
    String raw =
        "요약: 예약\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 여보세요\n[00:20] 나: 고맙습니다\n";
    String added = Transcript.addLine(raw, 10000, "상대", "네, 예약 확인이요");
    assertEquals(
        "요약: 예약\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 여보세요\n[00:10] 상대: 네, 예약 확인이요\n[00:20] 나: 고맙습니다\n",
        added);
    Transcript t = new Transcript(added);
    assertEquals(3, t.lines.size());
    assertEquals("네, 예약 확인이요", t.lines.get(1).body);
    assertEquals(10000, t.lines.get(1).ms);
    assertTrue(Continuous.formatted(added));
  }

  @Test
  public void addLineAppendsAtEndAndKeepsLineEndings() {
    String raw = "[00:01] 나: 안녕\r\n[00:05] 상대: 네";
    String added = Transcript.addLine(raw, 9000, "나", "잘 들어\r\n둘째 줄");
    assertEquals(raw + "\r\n[00:09] 나: 잘 들어 둘째 줄", added);
    assertEquals("[00:00] 상대: 메모", Transcript.addLine("", 0, "상대", "메모"));
    assertEquals(raw, Transcript.addLine(raw, 1000, "나", "   "));
  }

  @Test
  public void parseStampFormats() {
    assertEquals(65000, Transcript.parseStamp("01:05"));
    assertEquals(65000, Transcript.parseStamp(" 1:05 "));
    assertEquals(65000, Transcript.parseStamp("[01:05]"));
    assertEquals(42000, Transcript.parseStamp("42"));
    assertEquals(0, Transcript.parseStamp(""));
    assertEquals(0, Transcript.parseStamp(null));
    assertEquals(-1, Transcript.parseStamp("1:75"));
    assertEquals(-1, Transcript.parseStamp("abc"));
  }

  @Test
  public void lineAtFindsClosestTimestamp() {
    Transcript t = new Transcript("[00:01] 나: 가\n[00:10] 상대: 나\n[00:20] 나: 다");
    assertEquals(0, Transcript.lineAt(t, 0));
    assertEquals(1, Transcript.lineAt(t, 12000));
    assertEquals(2, Transcript.lineAt(t, 99000));
    assertEquals(-1, Transcript.lineAt(t, -1));
    assertEquals(-1, Transcript.lineAt(new Transcript("줄글만"), 1000));
  }

  @Test
  public void dialogueRebuildsLines() {
    Transcript t =
        new Transcript("요약: 인사\n" + Transcript.SEPARATOR_LINE + "\n[00:01] 나: 안녕\n[00:05] 상대: 네");
    assertEquals("[00:01] 나: 안녕\n[00:05] 상대: 네", Transcript.dialogue(t));
  }
}
