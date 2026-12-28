package kr.hyuni.callbackup;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;

// 통화에서 뽑은 약속 후보 한 건(v1.2.6). 순수 자바 모델이라 단위 테스트로 바로 검증한다.
// {title, date(YYYY-MM-DD), startTime(HH:MM or null), durationMin(기본 60), location, memo,
//  confidence(high|medium|low), isStoreReservation(bool)}
final class CalendarEvent {
  static final String HIGH = "high", MEDIUM = "medium", LOW = "low";
  static final int DEFAULT_DURATION_MIN = 60;
  static final String DEFAULT_TITLE = "약속";
  static final Pattern CLOCK = Pattern.compile("^(\\d{1,2}):(\\d{2})(?::\\d{2})?$");

  final String title, date, startTime, location, memo, confidence;
  final int durationMin;
  final boolean isStoreReservation;

  CalendarEvent(
      String title,
      String date,
      String startTime,
      int durationMin,
      String location,
      String memo,
      String confidence,
      boolean isStoreReservation) {
    this.title = title == null ? "" : title.trim();
    this.date = date == null ? "" : date.trim();
    this.startTime = normalizeClock(startTime);
    this.durationMin = normalizeDuration(durationMin);
    this.location = location == null ? "" : location.trim();
    this.memo = memo == null ? "" : memo.trim();
    this.confidence = normalizeConfidence(confidence);
    this.isStoreReservation = isStoreReservation;
  }

  static int normalizeDuration(int min) {
    if (min <= 0) return DEFAULT_DURATION_MIN;
    if (min < 5) return 5;
    if (min > 720) return 720;
    return min;
  }

  static String normalizeConfidence(String c) {
    String s = c == null ? "" : c.trim().toLowerCase(Locale.ROOT);
    if (HIGH.equals(s) || MEDIUM.equals(s)) return s;
    return LOW;
  }

  // "7:00" → "07:00", "19:00:00" → "19:00". 비었거나 형식이 틀리면 null(시간 미정).
  static String normalizeClock(String time) {
    if (time == null) return null;
    String s = time.trim();
    if (s.isEmpty() || "null".equalsIgnoreCase(s) || "-".equals(s)) return null;
    Matcher m = CLOCK.matcher(s);
    if (!m.matches()) return null;
    int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
    if (h < 0 || h > 23 || min < 0 || min > 59) return null;
    return String.format(Locale.ROOT, "%02d:%02d", h, min);
  }

  // AI JSON 응답 한 건을 모델로. 제목·날짜가 모두 비면 '약속 없음'으로 보고 null.
  static CalendarEvent fromJson(JSONObject o) {
    if (o == null) return null;
    String rawTitle = text(o, "title");
    String rawDate = text(o, "date");
    String dateText = text(o, "dateText");
    if (rawTitle.isEmpty() && rawDate.isEmpty() && dateText.isEmpty()) return null;
    String title = rawTitle.isEmpty() ? DEFAULT_TITLE : rawTitle;
    String rawTime = text(o, "startTime");
    if (rawTime.isEmpty()) rawTime = text(o, "time");
    int duration = DEFAULT_DURATION_MIN;
    try {
      if (o.has("durationMin") && !o.isNull("durationMin"))
        duration = Integer.parseInt(text(o, "durationMin"));
    } catch (Exception ignored) {
    }
    boolean store = false;
    try {
      store = o.optBoolean("isStoreReservation", false);
    } catch (Exception ignored) {
    }
    return new CalendarEvent(
        title,
        rawDate,
        rawTime,
        duration,
        text(o, "location"),
        text(o, "memo"),
        text(o, "confidence"),
        store);
  }

  private static String text(JSONObject o, String key) {
    if (!o.has(key) || o.isNull(key)) return "";
    String v = String.valueOf(o.opt(key));
    if (v == null) return "";
    v = v.trim();
    return "null".equalsIgnoreCase(v) ? "" : v;
  }

  JSONObject toJson() {
    try {
      return new JSONObject()
          .put("title", title)
          .put("date", date)
          .put("startTime", startTime == null ? JSONObject.NULL : startTime)
          .put("durationMin", durationMin)
          .put("location", location)
          .put("memo", memo)
          .put("confidence", confidence)
          .put("isStoreReservation", isStoreReservation);
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  // 날짜·시간이 검증 가능한 YYYY-MM-DD 인지.
  LocalDate parsedDate() {
    return CalendarDates.parseIso(date);
  }

  boolean hasDate() {
    return parsedDate() != null;
  }

  boolean hasTime() {
    return startTime != null;
  }

  boolean isHigh() {
    return HIGH.equals(confidence);
  }

  // 중복 비교용 제목: 소문자, 공백·문장부호 제거.
  static String normalizeTitle(String s) {
    if (s == null) return "";
    String n = s.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}·~'\"“”‘’?!.,]", "");
    return n.replaceAll("[^0-9a-z가-힣]", "");
  }

  String normalizedTitle() {
    return normalizeTitle(title);
  }

  // 같은 날짜·시각·제목이면 같은 약속으로 본다.
  String dedupeIdentity() {
    return date + "|" + (startTime == null ? "" : startTime) + "|" + normalizedTitle();
  }

  String confidenceLabel() {
    if (HIGH.equals(confidence)) return "확신도 높음";
    if (MEDIUM.equals(confidence)) return "확신도 보통";
    return "확신도 낮음";
  }

  // "12월 30일 (수) 19:00" / "12월 30일 (수) 시간 미정".
  String displayWhen(LocalDate anchor) {
    LocalDate d = parsedDate();
    String day = d == null ? (date.isEmpty() ? "날짜 미정" : date) : CalendarDates.formatKorean(d, anchor);
    return startTime == null ? day + " 시간 미정" : day + " " + startTime;
  }

  String displayLine(LocalDate anchor) {
    return "📅 " + title + " · " + displayWhen(anchor);
  }

  CalendarEvent withConfidence(String c) {
    return new CalendarEvent(title, date, startTime, durationMin, location, memo, c, isStoreReservation);
  }

  CalendarEvent withDate(String isoDate) {
    return new CalendarEvent(title, isoDate, startTime, durationMin, location, memo, confidence, isStoreReservation);
  }
}
