package kr.hyuni.callbackup;

import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;

final class Transcript {
  static final Pattern DATE = Pattern.compile("(?:^|[ _-])((?:20)?\\d{6})[ _-](\\d{6})(?!\\d)");
  static final Pattern STAMP = Pattern.compile("^\\[(\\d{1,5}):([0-5]\\d)\\]\\s*");
  static final Pattern WHO = Pattern.compile("^([^:：]{1,32})[:：]\\s*(.*)$");
  // Any line made only of 10 or more '-' or '─' characters is the header separator.
  static final Pattern SEPARATOR = Pattern.compile("^\\s*[-─]{10,}\\s*$");
  static final Pattern HEADER = Pattern.compile("^(요약|파일|길이)\\s*[:：]\\s*(.*)$");
  static final String SEPARATOR_LINE = "----------------------------------------";

  static String stem(String name) {
    return name
        .replaceFirst("(?i)\\.txt$", "")
        .replaceFirst(
            "(?i)\\.(m4a|mp3|mp4|aac|amr|wav|ogg|opus|flac|3gp|3ga|webm|awb|mpeg|mpga)$", "");
  }

  // Leading "통화 ", "통화 녹음 ", "음성 녹음 ", "Call recording " labels shown by the recorder app.
  static final Pattern CALL_PREFIX =
      Pattern.compile(
          "^(?:통화\\s*녹음|음성\\s*녹음|Call[ _-]?recording|통화)[ _-]+", Pattern.CASE_INSENSITIVE);

  // Strips the recorder prefix from a contact name or header title. Never touches file names.
  static String stripCallPrefix(String s) {
    if (s == null) return "";
    String t = s.replace("\ufeff", "").trim();
    while (true) {
      Matcher m = CALL_PREFIX.matcher(t);
      if (!m.find()) break;
      String rest = t.substring(m.end()).trim();
      if (rest.isEmpty()) break;
      t = rest;
    }
    return t;
  }

  static String contact(String name) {
    String s = stripCallPrefix(DATE.matcher(stem(name)).replaceFirst("").trim());
    return s.isEmpty() ? "알 수 없는 상대" : s;
  }

  static long date(String name, long fallback) {
    Matcher m = DATE.matcher(name);
    if (m.find())
      try {
        String date = m.group(1);
        return LocalDateTime.parse(
                (date.length() == 6 ? "20" : "") + date + m.group(2),
                DateTimeFormatter.ofPattern("uuuuMMddHHmmss")
                    .withResolverStyle(ResolverStyle.STRICT))
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli();
      } catch (DateTimeException ignored) {
      }
    return fallback;
  }

  static String pair(List<String> ids, String linked) {
    if (ids == null) return "";
    if (!linked.isEmpty()) return ids.contains(linked) ? linked : "";
    return ids.size() == 1 ? ids.get(0) : "";
  }

  static String clock(long ms) {
    return String.format(Locale.ROOT, "%02d:%02d", ms / 60000, ms / 1000 % 60);
  }

  static boolean isSeparator(String line) {
    if (line == null) return false;
    String s = line.startsWith("\ufeff") ? line.substring(1) : line;
    return SEPARATOR.matcher(s).matches();
  }

  // Raw character offset just past the first separator line, or -1 when the file has no header.
  static int headerEnd(String raw) {
    if (raw == null) return -1;
    Matcher m = Pattern.compile("[^\\r\\n]+").matcher(raw);
    while (m.find()) {
      String s = raw.substring(m.start(), m.end());
      if (m.start() == 0 && s.startsWith("\ufeff")) s = s.substring(1);
      if (SEPARATOR.matcher(s).matches()) return m.end();
    }
    return -1;
  }

  static String headerValue(String header, String name) {
    if (header == null) return "";
    for (String piece : header.split("\\R")) {
      String s = piece.trim();
      if (s.startsWith("\ufeff")) s = s.substring(1).trim();
      Matcher m = HEADER.matcher(s);
      if (m.matches() && m.group(1).equals(name)) return m.group(2).trim();
    }
    return "";
  }

  static String cleanSummary(String s) {
    if (s == null) return "";
    String t = s.replace("\ufeff", "").replace("**", "").replaceAll("\\s+", " ").trim();
    t = t.replaceAll("^[\"'“”‘’]+", "").replaceAll("[\"'“”‘’]+$", "").trim();
    return t;
  }

  // Reads '155.3초', '2분 35초', '02:35' or '1:02:05' as milliseconds; -1 when unknown.
  static long parseLength(String text) {
    if (text == null) return -1;
    String s = text.trim().replace(" ", "");
    if (s.isEmpty()) return -1;
    Matcher clock = Pattern.compile("^(\\d{1,3}):([0-5]\\d)(?::([0-5]\\d))?$").matcher(s);
    if (clock.matches()) {
      long a = Long.parseLong(clock.group(1)), b = Long.parseLong(clock.group(2));
      long ms =
          clock.group(3) == null
              ? (a * 60 + b) * 1000
              : (a * 3600 + b * 60 + Long.parseLong(clock.group(3))) * 1000;
      return ms > 0 ? ms : -1;
    }
    Matcher ko = Pattern.compile("(?:(\\d+)시간)?(?:(\\d+)분)?(?:(\\d+(?:\\.\\d+)?)초)?").matcher(s);
    if (ko.matches() && (ko.group(1) != null || ko.group(2) != null || ko.group(3) != null)) {
      long ms = 0;
      if (ko.group(1) != null) ms += Long.parseLong(ko.group(1)) * 3600000L;
      if (ko.group(2) != null) ms += Long.parseLong(ko.group(2)) * 60000L;
      if (ko.group(3) != null) ms += Math.round(Double.parseDouble(ko.group(3)) * 1000);
      return ms > 0 ? ms : -1;
    }
    return -1;
  }

  static String formatLength(long ms) {
    if (ms <= 0) return "";
    long total = Math.max(1, Math.round(ms / 1000.0));
    long h = total / 3600, m = total % 3600 / 60, s = total % 60;
    if (h > 0)
      return m == 0 && s == 0
          ? h + "시간"
          : s == 0 ? h + "시간 " + m + "분" : h + "시간 " + m + "분 " + s + "초";
    if (m > 0) return s == 0 ? m + "분" : m + "분 " + s + "초";
    return s + "초";
  }

  static String badge(String when, long lengthMs) {
    String w = when == null ? "" : when.trim();
    String len = formatLength(lengthMs);
    if (w.isEmpty()) return len;
    return len.isEmpty() ? w : w + " · " + len;
  }

  // One-line list preview: header summary, otherwise the first dialogue line, otherwise a file name.
  static String preview(String text, String filename) {
    if (text == null) return "";
    Transcript t = new Transcript(text);
    if (!t.summary.isEmpty()) return t.summary;
    for (Line line : t.lines) {
      String body = line.body == null ? "" : line.body.trim();
      if (!body.isEmpty()) return body;
    }
    if (!t.file.isEmpty()) return t.file;
    return filename == null ? "" : filename.trim();
  }

  static final class Line {
    final String stamp, who, body;
    final int from, to;
    final long ms;

    Line(String raw, int start) {
      from = start;
      to = start + raw.length();
      String s = raw.trim();
      Matcher m = STAMP.matcher(s);
      if (m.find()) {
        stamp = m.group().trim();
        ms = (Long.parseLong(m.group(1)) * 60 + Integer.parseInt(m.group(2))) * 1000;
        s = s.substring(m.end());
      } else {
        stamp = "";
        ms = -1;
      }
      Matcher w = WHO.matcher(s);
      if (w.matches() && (!stamp.isEmpty() || w.group(1).trim().matches("나|상대(방)?|화자 ?\\d+"))) {
        who = w.group(1).trim();
        body = w.group(2);
      } else {
        who = "";
        body = s;
      }
    }

    boolean me() {
      return who.equals("나");
    }
  }

  final String raw;
  final List<Line> lines = new ArrayList<>();
  // Everything through the separator line (요약:, 파일:, 길이: …) stays out of the bubbles.
  final int headerEnd;
  final String summary, file;
  final long lengthMs;

  Transcript(String raw) {
    this.raw = raw == null ? "" : raw;
    headerEnd = headerEnd(this.raw);
    if (headerEnd >= 0) {
      String header = this.raw.substring(0, headerEnd);
      summary = cleanSummary(headerValue(header, "요약"));
      file = headerValue(header, "파일");
      lengthMs = parseLength(headerValue(header, "길이"));
    } else {
      summary = "";
      file = "";
      lengthMs = -1;
    }
    Matcher m = Pattern.compile("[^\\r\\n]+").matcher(this.raw);
    while (m.find()) {
      int i = m.start();
      if (i == 0 && this.raw.startsWith("\ufeff")) i++;
      if (headerEnd >= 0 && i < headerEnd) continue;
      String s = this.raw.substring(i, m.end());
      if (!s.trim().isEmpty()) lines.add(new Line(s, i));
    }
  }

  String edit(int index, String body, boolean swap) {
    Line l = lines.get(index);
    String who = swap ? (l.me() ? "상대" : "나") : l.who;
    return raw.substring(0, l.from)
        + (l.stamp.isEmpty() ? "" : l.stamp + " ")
        + (who.isEmpty() ? "" : who + ": ")
        + body.replaceAll("[\\r\\n]+", " ")
        + raw.substring(l.to);
  }

  static final Pattern RAW_LINE = Pattern.compile("[^\\r\\n]+");

  static String swapWho(String who) {
    if ("나".equals(who)) return "상대";
    if ("상대".equals(who)) return "나";
    return null;
  }

  // 3인 이상 대화에서 Deepgram 화자 분리가 만든 확장 라벨('화자 1', '화자 2' …).
  static boolean isGroupSpeaker(String who) {
    return who != null && who.trim().matches("화자 ?\\d+");
  }

  // 전사문에 나오는 화자 라벨을 처음 나온 순서대로(빈 라벨 제외).
  static List<String> speakerLabels(Transcript t) {
    List<String> out = new ArrayList<>();
    if (t == null) return out;
    for (Line l : t.lines) {
      String w = l.who == null ? "" : l.who.trim();
      if (!w.isEmpty() && !out.contains(w)) out.add(w);
    }
    return out;
  }

  static int speakerCount(Transcript t) {
    return speakerLabels(t).size();
  }

  // Swaps every 나 <-> 상대 speaker label in the dialogue region; the header block, timestamps,
  // message bodies and line endings stay byte-for-byte identical.
  static String swapSpeakers(String raw) {
    if (raw == null || raw.isEmpty()) return raw == null ? "" : raw;
    int header = headerEnd(raw);
    StringBuilder out = new StringBuilder(raw.length());
    int copied = 0;
    Matcher m = RAW_LINE.matcher(raw);
    while (m.find()) {
      if (header >= 0 && m.start() < header) continue;
      String swapped = swapLine(raw.substring(m.start(), m.end()));
      if (swapped == null) continue;
      out.append(raw, copied, m.start()).append(swapped);
      copied = m.end();
    }
    if (copied == 0) return raw;
    out.append(raw, copied, raw.length());
    return out.toString();
  }

  static String swapLine(String line) {
    int start = line.startsWith("\ufeff") ? 1 : 0;
    while (start < line.length() && Character.isWhitespace(line.charAt(start))) start++;
    String rest = line.substring(start);
    int labelAt = start;
    Matcher stamp = STAMP.matcher(rest);
    if (stamp.find()) {
      labelAt += stamp.end();
      rest = rest.substring(stamp.end());
    }
    Matcher w = WHO.matcher(rest);
    if (!w.matches()) return null;
    String next = swapWho(w.group(1).trim());
    if (next == null) return null;
    return line.substring(0, labelAt + w.start(1)) + next + line.substring(labelAt + w.end(1));
  }

  // Flips one bubble between 나 and 상대 (anything that is not 나 becomes 나).
  static String flipSpeaker(String raw, int index) {
    Transcript t = new Transcript(raw);
    if (index < 0 || index >= t.lines.size()) return raw;
    Line l = t.lines.get(index);
    return t.edit(index, l.body, true);
  }

  // 'MM:SS', 'M:SS' or plain seconds as milliseconds; empty is 0 and invalid is -1.
  static long parseStamp(String text) {
    if (text == null) return 0;
    String s = text.trim().replace("[", "").replace("]", "").trim();
    if (s.isEmpty()) return 0;
    Matcher m = Pattern.compile("^(\\d{1,5}):([0-5]\\d)$").matcher(s);
    if (m.matches()) return (Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1000;
    if (s.matches("\\d{1,5}")) return Long.parseLong(s) * 1000;
    return -1;
  }

  // Inserts a missed dialogue line at its timestamp position and keeps the rest of the file intact.
  static String addLine(String raw, long ms, String who, String body) {
    String base = raw == null ? "" : raw;
    String text =
        body == null
            ? ""
            : body.replace("\ufeff", "").trim().replaceAll("[\\r\\n\\u2028\\u2029]+", " ");
    if (text.isEmpty()) return base;
    long at = Math.max(0, ms);
    String speaker = "나".equals(who) ? "나" : "상대";
    String line = "[" + clock(at) + "] " + speaker + ": " + text;
    String eol = base.contains("\r\n") ? "\r\n" : "\n";
    Transcript t = new Transcript(base);
    for (Line l : t.lines)
      if (l.ms >= 0 && l.ms > at) return base.substring(0, l.from) + line + eol + base.substring(l.from);
    if (base.isEmpty()) return line;
    if (base.endsWith("\n")) return base + line;
    return base + eol + line;
  }

  // Index of the line whose timestamp is closest to the requested position, or -1.
  static int lineAt(Transcript t, long ms) {
    if (t == null || t.lines.isEmpty() || ms < 0) return -1;
    int best = -1;
    long bestDiff = Long.MAX_VALUE;
    for (int i = 0; i < t.lines.size(); i++) {
      long m = t.lines.get(i).ms;
      if (m < 0) continue;
      long diff = Math.abs(m - ms);
      if (diff < bestDiff) {
        bestDiff = diff;
        best = i;
      }
    }
    return best;
  }

  static String dialogue(Transcript t) {
    if (t == null) return "";
    StringBuilder sb = new StringBuilder();
    for (Line l : t.lines) {
      if (sb.length() > 0) sb.append("\n");
      if (!l.stamp.isEmpty()) sb.append(l.stamp).append(" ");
      if (!l.who.isEmpty()) sb.append(l.who).append(": ");
      sb.append(l.body);
    }
    return sb.toString();
  }

  // 재전사 결과의 시각 환각 필터: 실제 녹음 길이 + 여유(graceMs)보다 뒤에 찍힌 줄은 가짜로 보고 지운다.
  // 지운 줄들을 뺀 전사문을 돌려주며, 대사 줄이 있었는데 모두 지워졌으면 빈 문자열(= 저장하지 않을 결과)로 돌려준다.
  static final long HALLUCINATION_GRACE_MS = 2000L;

  static String dropHallucinated(String raw, long durationMs, long graceMs) {
    if (raw == null) return "";
    if (durationMs <= 0) return raw;
    long limit = durationMs + Math.max(0L, graceMs);
    Transcript t = new Transcript(raw);
    int header = t.headerEnd;
    String eol = raw.contains("\r\n") ? "\r\n" : "\n";
    StringBuilder body = new StringBuilder();
    int kept = 0;
    for (Line l : t.lines) {
      if (l.ms > limit) continue;
      if (kept > 0) body.append(eol);
      body.append(raw, l.from, l.to);
      kept++;
    }
    if (!t.lines.isEmpty() && kept == 0) return "";
    if (header < 0) return body.toString();
    String head = raw.substring(0, header);
    if (kept == 0) return "";
    return head + eol + body;
  }

  static String dropHallucinated(String raw, long durationMs) {
    return dropHallucinated(raw, durationMs, HALLUCINATION_GRACE_MS);
  }

  static List<Integer> offsets(String text, String term) {
    List<Integer> hits = new ArrayList<>();
    if (!term.isEmpty())
      for (int i = 0; i <= text.length() - term.length(); i++)
        if (text.regionMatches(true, i, term, 0, term.length())) {
          hits.add(i);
          i += term.length() - 1;
        }
    return hits;
  }
}
