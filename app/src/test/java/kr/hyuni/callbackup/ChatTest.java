package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.time.*;
import java.util.*;
import org.junit.Test;

public class ChatTest {
  @Test
  public void samsung() {
    String name = "통화 녹음 테스트 번호_261221_213023.m4a.txt";
    assertEquals("테스트 번호", Transcript.contact(name));
    assertEquals(
        LocalDateTime.of(2026, 12, 21, 21, 30, 23),
        LocalDateTime.ofInstant(
            Instant.ofEpochMilli(Transcript.date(name, 0)), ZoneId.systemDefault()));
  }

  @Test
  public void dateFallback() {
    assertEquals(37, Transcript.date("010_261332_252300.txt", 37));
  }

  @Test
  public void colab() {
    assertEquals(Transcript.stem("A.m4a"), Transcript.stem("A.txt"));
    assertEquals("A", Transcript.stem("A.M4A.TXT"));
  }

  @Test
  public void ambiguity() {
    List<String> ids = Arrays.asList("aa", "ab");
    assertEquals("", Transcript.pair(ids, ""));
    assertEquals("ab", Transcript.pair(ids, "ab"));
    assertEquals("", Transcript.pair(ids, "ac"));
    assertEquals("", Transcript.pair(null, "aa"));
  }

  @Test
  public void single() {
    assertEquals("aa", Transcript.pair(Collections.singletonList("aa"), ""));
    assertEquals("", Transcript.pair(Collections.singletonList("aa"), "xx"));
  }

  @Test
  public void minutes() {
    Transcript t = new Transcript("[101:15] 나: 안녕\n[101:18] 상대: 응");
    assertEquals(6075000, t.lines.get(0).ms);
    assertTrue(t.lines.get(0).me());
    assertFalse(t.lines.get(1).me());
  }

  @Test
  public void preserve() {
    String raw = "\ufeff[00:05] 상대: 예\r\n\r\n나: 안녕\n";
    Transcript t = new Transcript(raw);
    assertEquals(raw.replace("예", "아니요"), t.edit(0, "아니요", false));
    assertEquals(raw.replace("나:", "상대:"), t.edit(1, "안녕", true));
  }

  @Test
  public void plain() {
    Transcript t = new Transcript("주소: 경남\n[00:70] 미상\n일반 줄글");
    assertEquals(3, t.lines.size());
    assertEquals("주소: 경남", t.lines.get(0).body);
    assertEquals(-1, t.lines.get(1).ms);
    assertEquals("주소: 경남\n[00:70] 미상\n나: 일반 줄글", t.edit(2, "일반 줄글", true));
  }

  @Test
  public void occurrence() {
    assertEquals(Arrays.asList(0, 4, 8), Transcript.offsets("ABC Abc abc", "abc"));
    assertTrue(Transcript.offsets("안녕", "").isEmpty());
  }

  @Test
  public void retry() {
    assertTrue(Continuous.transientError(new IOException(new java.net.SocketException())));
    assertTrue(Continuous.transientError(new IOException("HTTP 401")));
    assertFalse(Continuous.transientError(new IOException("proof")));
  }

  @Test
  public void models() {
    assertTrue(Continuous.fallback("Gemini 429"));
    assertFalse(Continuous.fallback("Gemini 403"));
    assertFalse(Continuous.fallback("HTTP 429"));
    assertTrue(Continuous.transientError(new IOException("Gemini 503")));
  }

  @Test
  public void format() {
    assertTrue(Continuous.formatted("[00:00] 나: 여보세요\n[00:05] 상대: 네"));
    assertFalse(Continuous.formatted("안녕하세요"));
    assertFalse(Continuous.formatted("[00:82] 나: 안녕"));
    assertFalse(Continuous.formatted(""));
  }
}
