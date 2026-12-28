package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.time.LocalDate;
import org.junit.Test;

public class CalendarExtractTest {
  static final LocalDate ANCHOR = LocalDate.of(2026, 12, 29); // 화요일

  @Test
  public void anchorComesFromRecordingFileNameOrNow() {
    LocalDate a = CalendarExtract.anchorOf("통화녹음 261229_193000.m4a", 0L);
    assertEquals(LocalDate.of(2026, 12, 29), a);
    LocalDate b = CalendarExtract.anchorOf("음성 20261225_080000.m4a", 0L);
    assertEquals(LocalDate.of(2026, 12, 25), b);
    // 날짜가 없는 이름이면 now 기준.
    LocalDate fallback = LocalDate.of(2027, 3, 4);
    assertEquals(fallback, CalendarExtract.anchorOf("녹음_없음.m4a", java.time.LocalDateTime.of(2027, 3, 4, 9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()));
  }

  @Test
  public void promptCarriesAnchorDate() {
    String p = CalendarExtract.systemPrompt(ANCHOR);
    assertTrue(p.contains("2026-12-29"));
    assertTrue(p.contains("화요일"));
    assertTrue(p.contains("isStoreReservation"));
    assertTrue(p.contains("dateText"));
    assertTrue(p.contains("confidence"));
  }

  @Test
  public void parsesFencedJsonAndKeepsFields() {
    String reply =
        "결과입니다.\n```json\n"
            + "{\"title\":\"치과 예약\",\"date\":\"2026-12-30\",\"dateText\":\"내일\",\"startTime\":\"7:00\","
            + "\"durationMin\":40,\"location\":\"연세치과\",\"memo\":\"보험증 챙기기\",\"confidence\":\"HIGH\",\"isStoreReservation\":false}\n```";
    CalendarEvent e = CalendarExtract.parse(reply, ANCHOR);
    assertNotNull(e);
    assertEquals("치과 예약", e.title);
    assertEquals("2026-12-30", e.date);
    assertEquals("07:00", e.startTime);
    assertEquals(40, e.durationMin);
    assertEquals("연세치과", e.location);
    assertEquals("보험증 챙기기", e.memo);
    assertEquals(CalendarEvent.HIGH, e.confidence);
    assertFalse(e.isStoreReservation);
  }

  @Test
  public void relativeDateTextIsResolvedAgainstAnchorNotModelArithmetic() {
    // 모델이 기준일을 잘못 계산해 date를 틀리게 줘도, 통화에 나온 표현(dateText)을 기준일로 다시 계산한다.
    String reply =
        "{\"title\":\"저녁 약속\",\"date\":\"2027-01-02\",\"dateText\":\"내일\",\"startTime\":\"19:00\",\"confidence\":\"high\",\"isStoreReservation\":false}";
    CalendarEvent e = CalendarExtract.parse(reply, ANCHOR);
    assertEquals("2026-12-30", e.date);

    String nextWeek =
        "{\"title\":\"회의\",\"date\":\"\",\"dateText\":\"다음 주 월요일\",\"startTime\":\"10:00\",\"confidence\":\"high\",\"isStoreReservation\":false}";
    assertEquals("2027-01-04", CalendarExtract.parse(nextWeek, ANCHOR).date);

    String onlyDate =
        "{\"title\":\"병원\",\"date\":\"모레\",\"dateText\":\"\",\"startTime\":null,\"confidence\":\"medium\",\"isStoreReservation\":false}";
    CalendarEvent m = CalendarExtract.parse(onlyDate, ANCHOR);
    assertEquals("2026-12-31", m.date);
    assertNull(m.startTime);
    assertEquals(CalendarEvent.MEDIUM, m.confidence);
  }

  @Test
  public void missingOrAmbiguousDateIsForcedLowAndUndated() {
    String missing =
        "{\"title\":\"술 한잔\",\"date\":\"\",\"dateText\":\"\",\"startTime\":\"20:00\",\"confidence\":\"high\",\"isStoreReservation\":false}";
    CalendarEvent e = CalendarExtract.parse(missing, ANCHOR);
    assertNotNull(e);
    assertEquals("", e.date);
    assertEquals(CalendarEvent.LOW, e.confidence);
    assertFalse(e.hasDate());

    String vague =
        "{\"title\":\"만나기\",\"date\":\"언젠가\",\"dateText\":\"언젠가\",\"startTime\":null,\"confidence\":\"high\",\"isStoreReservation\":false}";
    CalendarEvent v = CalendarExtract.parse(vague, ANCHOR);
    assertEquals("", v.date);
    assertEquals(CalendarEvent.LOW, v.confidence);

    String invalidIso =
        "{\"title\":\"약속\",\"date\":\"2026-02-30\",\"dateText\":\"\",\"startTime\":null,\"confidence\":\"high\",\"isStoreReservation\":false}";
    CalendarEvent iv = CalendarExtract.parse(invalidIso, ANCHOR);
    assertEquals("", iv.date);
    assertEquals(CalendarEvent.LOW, iv.confidence);
  }

  @Test
  public void ambiguousSpokenDateBeatsModelComputedDate() {
    // 통화에서 "언젠가"라고 했는데 모델이 날짜를 지어내도 믿지 않는다.
    String reply =
        "{\"title\":\"술 한잔\",\"date\":\"2027-01-02\",\"dateText\":\"언젠가\",\"startTime\":\"20:00\",\"confidence\":\"high\",\"isStoreReservation\":false}";
    CalendarEvent e = CalendarExtract.parse(reply, ANCHOR);
    assertNotNull(e);
    assertEquals("", e.date);
    assertEquals(CalendarEvent.LOW, e.confidence);
    // "모레 말고 내일" 처럼 정정한 표현도 날짜를 확정하지 않는다.
    String corrected =
        "{\"title\":\"만나기\",\"date\":\"2026-12-31\",\"dateText\":\"모레 말고 내일\",\"startTime\":\"19:00\",\"confidence\":\"high\",\"isStoreReservation\":false}";
    CalendarEvent c = CalendarExtract.parse(corrected, ANCHOR);
    assertEquals("", c.date);
    assertEquals(CalendarEvent.LOW, c.confidence);
  }

  @Test
  public void brokenOuterJsonIsNotSalvagedFromInnerObject() {
    // 첫 구조가 깨져 있으면 그 안의 멀쩡한 객체를 주워 자동 등록하지 않는다.
    String broken =
        "{\"events\": [{\"title\":\"치과\",\"date\":\"2026-12-30\",\"startTime\":\"10:00\",\"confidence\":\"high\",\"isStoreReservation\":false}";
    assertNull(CalendarExtract.parse(broken, ANCHOR));
  }

  @Test
  public void recordedTimestampIsAnchorWhenFileNameHasNoDate() {
    LocalDate day = LocalDate.of(2026, 12, 20);
    long ms = day.atTime(15, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
    assertEquals(day, CalendarExtract.anchorOf("녹음_파일.m4a", ms));
    // 파일 이름에 날짜가 있으면 파일 이름 날짜가 우선한다.
    assertEquals(LocalDate.of(2026, 12, 29), CalendarExtract.anchorOf("통화녹음 261229_193000.m4a", ms));
  }

  @Test
  public void noEventRepliesReturnNull() {
    assertNull(CalendarExtract.parse("{\"title\":\"\",\"date\":\"\"}", ANCHOR));
    assertNull(CalendarExtract.parse("{\"title\":\"\",\"date\":\"\",\"dateText\":\"\"}", ANCHOR));
    assertNull(CalendarExtract.parse("null", ANCHOR));
    assertNull(CalendarExtract.parse("", ANCHOR));
    assertNull(CalendarExtract.parse("약속이 없습니다.", ANCHOR));
    assertNull(CalendarExtract.parse("{\"events\":[]}", ANCHOR));
    assertNull(CalendarExtract.parse("{broken json", ANCHOR));
  }

  @Test
  public void acceptsEventsWrapperArrayAndProse() {
    String wrapped =
        "{\"events\":[{\"title\":\"치과\",\"date\":\"2026-12-30\",\"dateText\":\"내일\",\"startTime\":\"10:00\",\"confidence\":\"high\",\"isStoreReservation\":false},{\"title\":\"두번째\",\"date\":\"2027-01-01\"}]}";
    assertEquals("치과", CalendarExtract.parse(wrapped, ANCHOR).title);

    String array =
        "[{\"title\":\"미용실\",\"date\":\"2026-12-31\",\"dateText\":\"모레\",\"startTime\":\"15:00\",\"confidence\":\"high\",\"isStoreReservation\":false}]";
    assertEquals("미용실", CalendarExtract.parse(array, ANCHOR).title);

    String prose =
        "통화에서 약속을 찾았어요: {\"title\":\"저녁\",\"date\":\"2026-12-30\",\"startTime\":null,\"confidence\":\"medium\",\"isStoreReservation\":false} 이상입니다.";
    assertEquals("저녁", CalendarExtract.parse(prose, ANCHOR).title);
  }

  @Test
  public void storeReservationFlagIsPreserved() {
    String reply =
        "{\"title\":\"7시 4명 예약\",\"date\":\"2026-12-30\",\"dateText\":\"내일\",\"startTime\":\"19:00\",\"confidence\":\"high\",\"isStoreReservation\":true}";
    CalendarEvent e = CalendarExtract.parse(reply, ANCHOR);
    assertTrue(e.isStoreReservation);
    // 기본 토글(제외 ON)에서는 등록 대상이 아니다.
    assertEquals(CalendarPolicy.ACT_NONE, CalendarPolicy.decide(e, "auto", true, ANCHOR));
  }

  @Test
  public void braceInsideStringDoesNotBreakParsing() {
    String reply =
        "{\"title\":\"약속 {중요}\",\"date\":\"2026-12-30\",\"dateText\":\"내일\",\"startTime\":null,\"confidence\":\"medium\",\"isStoreReservation\":false}";
    CalendarEvent e = CalendarExtract.parse(reply, ANCHOR);
    assertNotNull(e);
    assertEquals("약속 {중요}", e.title);
  }
}
