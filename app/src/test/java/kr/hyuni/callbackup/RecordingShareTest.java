package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class RecordingShareTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  static long at(int y, int mo, int d, int h, int mi) {
    java.util.Calendar c = java.util.Calendar.getInstance();
    c.clear();
    c.set(y, mo - 1, d, h, mi, 0);
    return c.getTimeInMillis();
  }

  @Test
  public void composeTextJoinsOnlySelectedSections() {
    String all =
        RecordingShare.composeText(
            "12/23 현장 녹음",
            "2026.12.23 15:30 · 5분 2초",
            "핵심 한 문장",
            Arrays.asList("첫째", "둘째"),
            "중심 주제",
            Arrays.asList("가지1", "가지2"),
            "요약: 핵심\n----\n[00:01] 나: 안녕");
    assertTrue(all.startsWith("[12/23 현장 녹음] 2026.12.23 15:30 · 5분 2초"));
    assertTrue(all.contains("■ 한 줄 요약\n핵심 한 문장"));
    assertTrue(all.contains("■ 전체 브리핑\n• 첫째\n• 둘째"));
    assertTrue(all.contains("■ 마인드맵\n중심: 중심 주제\n- 가지1\n- 가지2"));
    assertTrue(all.contains("■ 전사본\n요약: 핵심"));

    // 요약만 고르면 다른 항목은 들어가지 않는다.
    String only = RecordingShare.composeText("제목", "2026.12.23 15:30", "한 줄", null, "", null, "");
    assertEquals("[제목] 2026.12.23 15:30\n\n■ 한 줄 요약\n한 줄", only);
    assertFalse(only.contains("브리핑"));
    assertFalse(only.contains("마인드맵"));
    assertFalse(only.contains("전사본"));

    // 아무것도 없으면 빈 문자열.
    assertEquals("", RecordingShare.composeText("", "", "", null, "", null, ""));
  }

  @Test
  public void fileBaseIsSafeAndReadable() {
    long t = at(2026, 12, 23, 15, 30);
    String base = RecordingShare.fileBase("12/23 현장 녹음", t);
    assertEquals("20261223_1530_12_23_현장_녹음", base);
    assertFalse(base.contains("/"));
    assertFalse(base.contains(":"));
    assertEquals("20261223_1530_녹음", RecordingShare.fileBase("   ", t));
    String longTitle = RecordingShare.fileBase("가나다라마바사아자차카타파하가나다라마바사아자차카타파하", t);
    assertTrue(longTitle.substring("20261223_1530_".length()).length() <= 24);
  }

  @Test
  public void durationTextReadsKoreanUnits() {
    assertEquals("45초", RecordingShare.durationText(45_000));
    assertEquals("5분 2초", RecordingShare.durationText(302_000));
    assertEquals("1시간 2분", RecordingShare.durationText(3_720_000));
    assertEquals("0초", RecordingShare.durationText(-5));
  }

  @Test
  public void cleanupOldDeletesOnlyStaleShareFiles() throws Exception {
    File dir = tmp.newFolder("share");
    File old = new File(dir, "old.png");
    File fresh = new File(dir, "fresh.png");
    assertTrue(old.createNewFile());
    assertTrue(fresh.createNewFile());
    long now = 1_800_000_000_000L;
    assertTrue(old.setLastModified(now - 25L * 60 * 60 * 1000));
    assertTrue(fresh.setLastModified(now - 60L * 1000));
    assertEquals(1, RecordingShare.cleanupOld(dir, now));
    assertFalse(old.exists());
    assertTrue(fresh.exists());
    assertEquals(0, RecordingShare.cleanupOld(dir, now));
    assertEquals(0, RecordingShare.cleanupOld(new File(dir, "missing"), now));
  }

  @Test
  public void composeTextIncludesMeetingAndInterviewSections() {
    java.util.List<Briefing.Qa> qa =
        Arrays.asList(
            new Briefing.Qa("자기소개", "3년 일했어요"), new Briefing.Qa("주말", "가능"));
    String text =
        RecordingShare.composeText(
            "12/23 회의",
            "2026.12.23 15:30",
            "요약",
            Arrays.asList("핵심1"),
            "중심",
            Arrays.asList("가지1"),
            Arrays.asList("민수", "박 사장님"),
            Arrays.asList("안건1"),
            Arrays.asList("결정1"),
            Arrays.asList("할 일1"),
            qa,
            "전사본");
    assertTrue(
        text.contains(
            "■ 회의록\n참석자: 민수, 박 사장님\n안건\n• 안건1\n결정사항\n• 결정1\n할 일\n• 할 일1"));
    assertTrue(text.contains("■ 인터뷰\nQ1. 자기소개\nA1. 3년 일했어요\n\nQ2. 주말\nA2. 가능"));
    // 고르지 않은 항목(빈 값)은 들어가지 않는다.
    String none =
        RecordingShare.composeText(
            "제목", "", "", null, "", null, null, null, null, null, null, null);
    assertEquals("[제목]", none);
    // 회의록만 고르면 인터뷰·전사본은 빠진다.
    String meetingOnly =
        RecordingShare.composeText(
            "제목", "", "", null, "", null, Arrays.asList("민수"), null, null, null, null, null);
    assertTrue(meetingOnly.contains("■ 회의록\n참석자: 민수"));
    assertFalse(meetingOnly.contains("인터뷰"));
  }

  @Test
  public void anySelectedReflectsCheckboxState() {
    assertFalse(RecordingShare.anySelected(null));
    assertFalse(RecordingShare.anySelected(new boolean[] {false, false, false, false, false}));
    assertTrue(RecordingShare.anySelected(new boolean[] {false, true, false, false, false}));
    assertTrue(
        RecordingShare.anySelected(new boolean[] {false, false, false, false, false, true, false}));
    assertEquals(Collections.singletonList("a").size(), 1);
  }
}
