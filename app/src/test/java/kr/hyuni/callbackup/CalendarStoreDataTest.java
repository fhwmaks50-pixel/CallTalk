package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

public class CalendarStoreDataTest {
  static JSONObject record(String txt, String audio, String title, String date, String time, String status, long at)
      throws Exception {
    CalendarEvent e = new CalendarEvent(title, date, time, 60, "", "", "high", false);
    return new JSONObject()
        .put("txt", txt)
        .put("audio", audio)
        .put("status", status)
        .put("eventId", 0)
        .put("at", at)
        .put("event", e.toJson());
  }

  @Test
  public void parseRecoversFromGarbageAndSerializes() {
    JSONObject empty = CalendarStoreData.parse("not json");
    assertNotNull(empty.optJSONObject("calls"));
    assertNotNull(empty.optJSONArray("created"));
    JSONObject round = CalendarStoreData.parse(CalendarStoreData.serialize(empty));
    assertNotNull(round.optJSONObject("calls"));
    assertEquals(0, CalendarStoreData.countByStatus(round, CalendarStoreData.STATUS_SUGGESTED));
  }

  @Test
  public void callKeyPrefersTxtIdThenAudioName() {
    assertEquals("t:abc123", CalendarStoreData.callKey("abc123", "file.m4a"));
    assertEquals("a:file.m4a", CalendarStoreData.callKey("", "File.m4a"));
    assertEquals("", CalendarStoreData.callKey(null, ""));
    assertEquals("file", CalendarStoreData.stem("file.m4a"));
    assertEquals("noext", CalendarStoreData.stem("noext"));
  }

  @Test
  public void putAndFindByTxtOrAudioOrStem() throws Exception {
    JSONObject root = CalendarStoreData.empty();
    CalendarStoreData.putCall(root, "t:txt1", record("txt1", "통화 261229_1900.m4a", "치과", "2026-12-30", "10:00", "suggested", 100));
    JSONObject byTxt = CalendarStoreData.find(root, "txt1", "");
    assertNotNull(byTxt);
    assertEquals("치과", byTxt.getJSONObject("event").getString("title"));
    assertNotNull(CalendarStoreData.find(root, "", "통화 261229_1900.m4a"));
    assertNotNull(CalendarStoreData.find(root, "", "통화 261229_1900")); // 확장자 없는 이름도 매칭
    assertNull(CalendarStoreData.find(root, "other", "other.m4a"));
    // 전사 id가 있으면 다른 전사 id로 같은 파일명을 잘못 잇지 않는다.
    assertNull(CalendarStoreData.find(root, "other-txt", "통화 261229_1900.m4a"));
  }

  @Test
  public void setStatusClearsEventIdWithZeroAndKeepsFirstSeenTime() throws Exception {
    JSONObject root = CalendarStoreData.empty();
    CalendarStoreData.putCall(root, "t:1", record("1", "a.m4a", "치과", "2026-12-30", "10:00", "suggested", 100));
    CalendarStoreData.setStatus(root, "t:1", "registered", 55);
    assertEquals(55, CalendarStoreData.calls(root).optJSONObject("t:1").getLong("eventId"));
    assertEquals(100, CalendarStoreData.calls(root).optJSONObject("t:1").getLong("at"));
    CalendarStoreData.setStatus(root, "t:1", "ignored", 0);
    assertEquals(0, CalendarStoreData.calls(root).optJSONObject("t:1").getLong("eventId"));
    assertEquals("ignored", CalendarStoreData.calls(root).optJSONObject("t:1").getString("status"));
    assertNotNull(CalendarStoreData.calls(root).optJSONObject("t:1").opt("updatedAt"));
    // 지웠다가 다시 확인 대기로 돌려도 최초 감지 시각은 그대로다.
    CalendarStoreData.setStatus(root, "t:1", "suggested", 0);
    assertEquals(100, CalendarStoreData.calls(root).optJSONObject("t:1").getLong("at"));
  }

  @Test
  public void removeCallDropsTheRecord() throws Exception {
    JSONObject root = CalendarStoreData.empty();
    CalendarStoreData.putCall(root, "t:1", record("1", "a.m4a", "치과", "2026-12-30", "10:00", "registered", 100));
    assertNotNull(CalendarStoreData.removeCall(root, "t:1"));
    assertNull(CalendarStoreData.find(root, "1", ""));
    assertNull(CalendarStoreData.removeCall(root, "t:1"));
  }

  @Test
  public void terminalStatusIsNotOverwrittenByReExtraction() throws Exception {
    JSONObject root = CalendarStoreData.empty();
    CalendarStoreData.putCall(root, "t:1", record("1", "a.m4a", "치과", "2026-12-30", "10:00", "suggested", 100));
    CalendarStoreData.setStatus(root, "t:1", "registered", 77);
    JSONObject again = CalendarStoreData.putCall(root, "t:1", record("1", "a.m4a", "다른 제목", "2027-01-02", "11:00", "suggested", 200));
    assertEquals("registered", again.getString("status"));
    assertEquals(77, again.getLong("eventId"));
    assertEquals("치과", CalendarStoreData.calls(root).getJSONObject("t:1").getJSONObject("event").getString("title"));
  }

  @Test
  public void suggestedStatusCanBeRefreshed() throws Exception {
    JSONObject root = CalendarStoreData.empty();
    CalendarStoreData.putCall(root, "t:1", record("1", "a.m4a", "치과", "2026-12-30", "10:00", "suggested", 100));
    CalendarStoreData.putCall(root, "t:1", record("1", "a.m4a", "치과2", "2026-12-31", "11:00", "suggested", 200));
    assertEquals("치과2", CalendarStoreData.find(root, "1", "").getJSONObject("event").getString("title"));
  }

  @Test
  public void createdLedgerPreventsDuplicatesAndCanBeForgotten() {
    JSONObject root = CalendarStoreData.empty();
    String key = CalendarDedupe.recordKey("t:1", "2026-12-30|10:00|치과");
    assertFalse(CalendarStoreData.isCreated(root, key));
    CalendarStoreData.addCreated(root, key, 1000);
    CalendarStoreData.addCreated(root, key, 2000); // 중복 추가 방지
    assertTrue(CalendarStoreData.isCreated(root, key));
    assertEquals(1, CalendarStoreData.created(root).length());
    CalendarStoreData.forgetCreated(root, key);
    assertFalse(CalendarStoreData.isCreated(root, key));
    assertEquals(0, CalendarStoreData.created(root).length());
  }

  @Test
  public void createdLedgerIsCapped() {
    JSONObject root = CalendarStoreData.empty();
    for (int i = 0; i < CalendarStoreData.MAX_CREATED + 5; i++)
      CalendarStoreData.addCreated(root, "k" + i, i);
    assertEquals(CalendarStoreData.MAX_CREATED, CalendarStoreData.created(root).length());
    assertFalse(CalendarStoreData.isCreated(root, "k0"));
    assertTrue(CalendarStoreData.isCreated(root, "k" + (CalendarStoreData.MAX_CREATED + 4)));
  }

  @Test
  public void countsAndLatest() throws Exception {
    JSONObject root = CalendarStoreData.empty();
    CalendarStoreData.putCall(root, "t:1", record("1", "a.m4a", "A", "2026-12-30", "10:00", "suggested", 100));
    CalendarStoreData.putCall(root, "t:2", record("2", "b.m4a", "B", "2026-12-30", "11:00", "registered", 300));
    CalendarStoreData.putCall(root, "t:3", record("3", "c.m4a", "C", "2026-12-30", "12:00", "ignored", 200));
    assertEquals(1, CalendarStoreData.countByStatus(root, "suggested"));
    assertEquals(1, CalendarStoreData.countByStatus(root, "registered"));
    assertEquals(1, CalendarStoreData.countByStatus(root, "ignored"));
    JSONObject latest = CalendarStoreData.latest(root);
    assertEquals("B", latest.getJSONObject("event").getString("title"));
    assertEquals("", CalendarStoreData.findKey(root, "missing", ""));
  }
}
