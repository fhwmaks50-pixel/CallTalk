package kr.hyuni.callbackup;

import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;

// 한국어 상대 날짜를 정확히 해석하는 순수 도우미(v1.2.6).
// 기준일(anchor)은 통화 파일의 녹음 일시(파일 이름의 날짜)나 현재 날짜를 쓴다.
// 날짜가 없거나 "언젠가", "다음에"처럼 모호하면 null을 돌려준다(등록·자동 등록 금지).
final class CalendarDates {
  static final Pattern ISO = Pattern.compile("^(\\d{4})[-./](\\d{1,2})[-./](\\d{1,2})$");
  static final Pattern MD = Pattern.compile("^(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일(?:\\s*([월화수목금토일])요일)?$");
  static final Pattern MD_SLASH = Pattern.compile("^(\\d{1,2})[/.](\\d{1,2})$");
  static final Pattern WEEKDAY =
      Pattern.compile(
          "^(?:(이번|다음|담|다다음|다음다음)\\s*주\\s*)?(월|화|수|목|금|토|일)\\s*요일$");
  static final Pattern DAYS_AFTER = Pattern.compile("^(\\d{1,3})\\s*일\\s*(?:후|뒤|이후)$");
  static final Pattern DAYS_BEFORE = Pattern.compile("^(\\d{1,3})\\s*일\\s*(?:전|이전)$");
  static final String[] WEEK = {"월", "화", "수", "목", "금", "토", "일"};
  // 모호하거나 정정·복수 날짜를 말하는 표현. 이게 섞이면 날짜를 확정하지 않는다.
  static final String[] AMBIGUOUS = {
    "언젠가", "언제", "나중에", "나중", "다음에", "조만간", "가까운", "이따가", "이따", "훗날", "주말쯤", "쯤",
    "말고", "아니", "이나"
  };

  private CalendarDates() {}

  // "언젠가", "모레 말고 내일" 처럼 날짜를 하나로 정할 수 없는 표현인지.
  static boolean isAmbiguous(String text) {
    if (text == null) return false;
    String s = text.replace("\ufeff", "").replaceAll("\\s+", "").trim();
    if (s.isEmpty()) return false;
    for (String a : AMBIGUOUS) if (s.contains(a)) return true;
    return false;
  }

  // "2026-12-30" / "2026.12.30" / "2026/12/30" → LocalDate. 없거나 형식이 틀리면 null.
  static LocalDate parseIso(String text) {
    if (text == null) return null;
    Matcher m = ISO.matcher(text.trim());
    if (!m.matches()) return null;
    try {
      return LocalDate.of(
          Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    } catch (Exception e) {
      return null;
    }
  }

  // 월요일=0 … 일요일=6.
  static int weekdayIndex(LocalDate d) {
    return d.getDayOfWeek().getValue() - 1;
  }

  static String weekdayName(LocalDate d) {
    return WEEK[weekdayIndex(d)];
  }

  // 한국어 상대·절대 표현을 기준일 기준으로 해석한다. 모호하거나 알 수 없으면 null.
  static LocalDate resolve(String text, LocalDate anchor) {
    if (text == null || anchor == null) return null;
    String s = text.replace("\ufeff", "").replaceAll("\\s+", "").trim();
    if (s.isEmpty()) return null;
    LocalDate iso = parseIso(s);
    if (iso != null) return iso;
    for (String a : AMBIGUOUS) if (s.contains(a)) return null;
    // "내일 저녁", "다음 주 월요일에"처럼 하루 중 때나 조사가 붙어 있어도 날짜만 꺼낸다.
    s =
        s.replaceAll("(아침|점심|저녁|밤|오전|오후|새벽|한낮|낮|무렵|경)", "")
            .replaceAll("(까지|부터|안에|에)$", "");
    iso = parseIso(s);
    if (iso != null) return iso;

    // 월·일 절대 표현(연도가 없으면 기준 연도, 반년 넘게 지난 날짜는 내년으로 본다).
    Matcher md = MD.matcher(s);
    boolean slash = false;
    if (!md.matches()) {
      md = MD_SLASH.matcher(s);
      slash = true;
    }
    if (md.matches()) {
      int month = Integer.parseInt(md.group(1)), day = Integer.parseInt(md.group(2));
      if (month < 1 || month > 12 || day < 1 || day > 31) return null;
      int year = anchor.getYear();
      LocalDate d;
      try {
        d = LocalDate.of(year, month, day);
      } catch (Exception invalid) {
        return null;
      }
      if (d.isBefore(anchor) && anchor.toEpochDay() - d.toEpochDay() > 180) {
        try {
          d = LocalDate.of(year + 1, month, day);
        } catch (Exception invalid) {
          return null;
        }
      }
      // "1월 5일 월요일"처럼 요일까지 말했는데 계산한 날짜의 요일과 다르면 확인 대상(모호)으로 둔다.
      if (!slash && md.groupCount() >= 3 && md.group(3) != null && !md.group(3).equals(weekdayName(d)))
        return null;
      return d;
    }

    // 요일 표현: "내일이 월요일" 같은 문장이 아니라 "다음 주 월요일"·"월요일" 형태를 본다.
    Matcher wd = WEEKDAY.matcher(s);
    if (wd.matches()) {
      int target = Arrays.asList(WEEK).indexOf(wd.group(2));
      if (target < 0) return null;
      String prefix = wd.group(1) == null ? "" : wd.group(1);
      int weeks;
      if (prefix.startsWith("다다음") || "다음다음".equals(prefix)) weeks = 2;
      else if ("다음".equals(prefix) || "담".equals(prefix)) weeks = 1;
      else if ("이번".equals(prefix)) weeks = 0;
      else {
        // "월요일"처럼 주 표시가 없으면 기준일 기준 다음으로 오는 그 요일(같은 요일이면 7일 뒤).
        int delta = (target - weekdayIndex(anchor) + 7) % 7;
        if (delta == 0) delta = 7;
        return anchor.plusDays(delta);
      }
      LocalDate monday = anchor.minusDays(weekdayIndex(anchor));
      return monday.plusWeeks(weeks).plusDays(target);
    }

    // 주말: 이번 주 토요일 / 다음 주 토요일.
    if (s.matches("^(?:(이번|다음|담)주)?주말$")) {
      int addWeeks = s.startsWith("다음") || s.startsWith("담") ? 1 : 0;
      LocalDate monday = anchor.minusDays(weekdayIndex(anchor));
      LocalDate sat = monday.plusWeeks(addWeeks).plusDays(5);
      if (addWeeks == 0 && sat.isBefore(anchor)) sat = sat.plusWeeks(1);
      return sat;
    }

    Matcher after = DAYS_AFTER.matcher(s);
    if (after.matches()) return anchor.plusDays(Integer.parseInt(after.group(1)));
    Matcher before = DAYS_BEFORE.matcher(s);
    if (before.matches()) return anchor.minusDays(Integer.parseInt(before.group(1)));

    if (s.contains("글피")) return anchor.plusDays(3);
    if (s.contains("모레")) return anchor.plusDays(2);
    if (s.contains("내일")) return anchor.plusDays(1);
    if (s.contains("오늘")) return anchor;
    if (s.contains("그저께")) return anchor.minusDays(2);
    if (s.contains("그제")) return anchor.minusDays(2);
    if (s.contains("어제")) return anchor.minusDays(1);
    if (s.contains("이틀후") || s.contains("이틀뒤")) return anchor.plusDays(2);
    if (s.contains("사흘후") || s.contains("사흘뒤")) return anchor.plusDays(3);
    if (s.contains("나흘후") || s.contains("나흘뒤")) return anchor.plusDays(4);
    return null;
  }

  // "12월 30일 (수)" · 해가 다르면 "2027년 1월 3일 (일)".
  static String formatKorean(LocalDate d, LocalDate anchor) {
    if (d == null) return "";
    String base = d.getMonthValue() + "월 " + d.getDayOfMonth() + "일 (" + weekdayName(d) + ")";
    if (anchor != null && anchor.getYear() != d.getYear()) return d.getYear() + "년 " + base;
    return base;
  }
}
