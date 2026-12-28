package kr.hyuni.callbackup;

import java.time.*;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

// 통화 전사문에서 약속 한 건을 뽑아내는 프롬프트와 응답 파서(v1.2.6). 순수 자바.
// 한국어 상대 날짜는 반드시 통화 녹음 일시(기준일)를 anchor 로 삼아 해석한다.
final class CalendarExtract {
  private CalendarExtract() {}

  // 기준일: 파일 이름의 녹음 일시 → 없으면 녹음 파일 시각(recordedMs) → 없으면 지금.
  static LocalDate anchorOf(String audioName, long recordedMs) {
    String name = audioName == null ? "" : audioName;
    long fallback = recordedMs > 0 ? recordedMs : System.currentTimeMillis();
    long ms;
    if (Transcript.DATE.matcher(name).find()) ms = Transcript.date(name, fallback);
    else ms = fallback;
    return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate();
  }

  static String systemPrompt(LocalDate anchor) {
    String today = anchor == null ? "" : anchor.toString() + " (" + CalendarDates.weekdayName(anchor) + "요일)";
    return "너는 통화 전사문에서 '개인 약속' 한 건만 뽑는 도우미다.\n"
        + "기준일(통화가 녹음된 날): " + today + ". 이 날짜를 오늘로 삼아 '내일', '모레', '다음 주 월요일' 같은 상대 날짜를 계산한다.\n"
        + "설명이나 코드 펜스 없이 JSON 객체 하나만 출력한다.\n"
        + "{\"title\":\"짧은 약속 이름\",\"date\":\"YYYY-MM-DD 또는 통화에 나온 날짜 표현 그대로\",\"dateText\":\"통화에서 말한 날짜 표현 그대로(없으면 빈 문자열)\",\"startTime\":\"HH:MM 또는 null\",\"durationMin\":60,\"location\":\"\",\"memo\":\"\",\"confidence\":\"high|medium|low\",\"isStoreReservation\":true|false}\n"
        + "규칙:\n"
        + "- 개인적인 약속(만나기, 식사, 병원, 미용, 미팅, 데이트, 방문, 행사 등)이 없으면 {\"title\":\"\",\"date\":\"\"} 만 출력한다.\n"
        + "- 한 통화에서 가장 중요한 약속 하나만 고른다.\n"
        + "- 날짜가 없거나 '다음에', '언젠가', '나중에'처럼 모호하면 date와 dateText를 비우고 confidence는 low로 둔다.\n"
        + "- date는 기준일로 계산한 YYYY-MM-DD. dateText에는 통화에서 들린 날짜 표현을 그대로 적는다(예: 내일, 모레, 다음 주 월요일, 1월 5일).\n"
        + "- startTime은 24시간제 HH:MM. 시간이 없거나 '오전쯤'처럼 모호하면 null.\n"
        + "- durationMin은 통화에 길이가 있으면 그 값(분), 없으면 60.\n"
        + "- location은 장소 이름, memo는 통화에서 나온 약속 관련 메모(한 줄).\n"
        + "- isStoreReservation: 가게·매장에 대한 예약·주문 통화(손님 예약, 인원수, 테이블·룸, 예약 문의·변경, 웨이팅, 배달·픽업 예약 등)면 true. 개인 약속이면 false.\n"
        + "- confidence: 날짜와 시간이 모두 분명하면 high. 날짜는 있지만 시간이 없거나 표현이 조금 불확실하면 medium. 날짜가 모호하거나 추정이면 low.\n"
        + "- title은 20자 이내의 짧은 이름(예: 치과 예약, 저녁 약속).";
  }

  // AI 응답에서 첫 약속 후보를 꺼낸다. 약속이 없거나 형식이 깨졌으면 null.
  static CalendarEvent parse(String reply, LocalDate anchor) {
    if (reply == null) return null;
    String body = reply.trim();
    if (body.isEmpty() || "null".equalsIgnoreCase(body)) return null;
    JSONObject obj = firstObject(body);
    if (obj == null) return null;
    if (obj.has("events")) {
      JSONArray arr = obj.optJSONArray("events");
      if (arr == null || arr.length() == 0) return null;
      obj = arr.optJSONObject(0);
    }
    CalendarEvent raw = CalendarEvent.fromJson(obj);
    if (raw == null) return null;

    String dateText = obj.optString("dateText", "").trim();
    // 통화에서 날짜를 모호하게 말했거나(언젠가·나중에) 정정·복수로 말했으면(모레 말고 내일)
    // 인공지능이 채운 날짜를 믿지 않고 날짜 없음·낮은 확신으로 둔다.
    if (CalendarDates.isAmbiguous(dateText)) return undated(raw);
    LocalDate resolved = CalendarDates.resolve(dateText, anchor);
    if (resolved == null && raw.hasDate()) resolved = raw.parsedDate();
    if (resolved == null) resolved = CalendarDates.resolve(raw.date, anchor);
    if (resolved == null) return undated(raw);
    String iso = resolved.toString();
    // 숫자(date)로만 줬든 상대 표현(dateText)으로만 줬든, 해석된 날짜가 있으면 신뢰하고
    // 상대 표현은 기준일(anchor)로 이미 정확히 다시 계산했으므로 원래 확신도를 그대로 둔다.
    CalendarEvent out = raw.withDate(iso);
    return out;
  }

  private static CalendarEvent undated(CalendarEvent raw) {
    return new CalendarEvent(
        raw.title,
        "",
        raw.startTime,
        raw.durationMin,
        raw.location,
        raw.memo,
        CalendarEvent.LOW,
        raw.isStoreReservation,
        raw.storeKnown);
  }

  // 응답에서 첫 JSON 객체(또는 배열의 첫 객체)를 찾는다. 코드 펜스·설명 문장이 섞여도 괜찮다.
  // 단, 첫 '{'/'[' 부터의 구조가 깨졌으면 그 안쪽 객체를 주워 쓰지 않고 null 을 돌려준다.
  static JSONObject firstObject(String reply) {
    if (reply == null) return null;
    String text = reply.replace("```json", "```").replace("```JSON", "```");
    int fence = text.indexOf("```");
    if (fence >= 0) {
      int close = text.indexOf("```", fence + 3);
      if (close > fence) text = text.substring(fence + 3, close);
    }
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch == '{') {
        String candidate = sliceBalanced(text, i, '{', '}');
        if (candidate == null) return null;
        try {
          return new JSONObject(candidate);
        } catch (Exception e) {
          return null;
        }
      } else if (ch == '[') {
        String candidate = sliceBalanced(text, i, '[', ']');
        if (candidate == null) return null;
        try {
          JSONArray arr = new JSONArray(candidate);
          return arr.length() > 0 ? arr.optJSONObject(0) : null;
        } catch (Exception e) {
          return null;
        }
      }
    }
    return null;
  }

  private static String sliceBalanced(String s, int start, char open, char close) {
    int depth = 0;
    boolean inString = false, escape = false;
    for (int i = start; i < s.length(); i++) {
      char c = s.charAt(i);
      if (inString) {
        if (escape) escape = false;
        else if (c == '\\') escape = true;
        else if (c == '"') inString = false;
        continue;
      }
      if (c == '"') inString = true;
      else if (c == open) depth++;
      else if (c == close) {
        depth--;
        if (depth == 0) return s.substring(start, i + 1);
      }
    }
    return null;
  }
}
