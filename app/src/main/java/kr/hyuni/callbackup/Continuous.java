package kr.hyuni.callbackup;

import java.util.regex.*;

final class Continuous {
  static final String PRIMARY = "gemini-3-flash-preview", SECONDARY = "gemini-3.5-flash-lite";

  // v1.2.0: MAX_TOKENS로 잘린 응답을 부분 결과로 살릴 때 필요한 최소 대사 글자 수.
  static final int MIN_PARTIAL_DIALOGUE_CHARS = 20;
  // "[00:12] 라벨: 대사" 줄에서 라벨 자리만 꺼낸다.
  private static final Pattern STAMPED_LINE =
      Pattern.compile("^(\\s*\\[\\d{1,5}:[0-5]\\d\\]\\s*)([^:：\\r\\n]{1,32}?)([:：]\\s*)(.*)$");
  private static final Pattern SPEAKER_NUM = Pattern.compile("^(?:speaker|화자)\\s*(\\d+)$", Pattern.CASE_INSENSITIVE);

  static boolean fallback(String message) {
    return "Gemini 429".equals(message);
  }

  // 빈 본문·타임스탬프 없는 줄·화자 라벨 없는 줄은 여전히 차단하되,
  // 화자 라벨이 조금 낯설어도(예: 상담원, 어머니, Speaker 1) 한 줄 때문에 전체를 버리지 않는다.
  static boolean formatted(String text) {
    Transcript t = new Transcript(text);
    if (t.lines.isEmpty()) return false;
    for (Transcript.Line line : t.lines) {
      if (line.ms < 0) return false;
      if (line.who == null || line.who.trim().isEmpty()) return false;
      if (line.body == null || line.body.trim().isEmpty()) return false;
    }
    return true;
  }

  // v1.2.0: 낯선 화자 라벨을 정규화한다.
  // '나…' → 나, '상대…' → 상대, 'Speaker 3'/'화자3' → '화자 3', 그 밖의 이름(상담원·어머니 등) → 상대.
  // 타임스탬프가 없는 줄이나 라벨 없는 줄은 건드리지 않는다(그대로 두면 formatted가 걸러 낸다).
  static String normalizeSpeakers(String text) {
    if (text == null || text.isEmpty()) return "";
    String eol = text.contains("\r\n") ? "\r\n" : "\n";
    String[] lines = text.split("\\R", -1);
    StringBuilder out = new StringBuilder(text.length());
    for (int i = 0; i < lines.length; i++) {
      if (i > 0) out.append(eol);
      out.append(normalizeSpeakerLine(lines[i]));
    }
    return out.toString();
  }

  static String normalizeSpeakerLine(String line) {
    if (line == null) return "";
    Matcher m = STAMPED_LINE.matcher(line);
    if (!m.matches()) return line;
    String label = m.group(2) == null ? "" : m.group(2).trim();
    String body = m.group(4) == null ? "" : m.group(4);
    if (label.isEmpty()) return line;
    String who;
    if (label.startsWith("나")) who = "나";
    else if (label.startsWith("상대")) who = "상대";
    else {
      Matcher n = SPEAKER_NUM.matcher(label);
      if (n.matches()) who = "화자 " + n.group(1);
      else who = "상대";
    }
    return m.group(1) + who + ": " + body;
  }

  // v1.2.0: Gemini finishReason 처리. STOP은 그대로, MAX_TOKENS는 본문이 충분할 때만 부분 결과로 허용.
  static boolean finishAccepted(String finishReason) {
    return "STOP".equals(finishReason) || "MAX_TOKENS".equals(finishReason);
  }

  // MAX_TOKENS로 잘린 결과를 살릴지: 형식이 유효하고 실제 대사 글자가 일정 길이 이상이어야 한다.
  static boolean partialAllowed(String normalized) {
    if (!formatted(normalized)) return false;
    return dialogueChars(normalized) >= MIN_PARTIAL_DIALOGUE_CHARS;
  }

  static int dialogueChars(String text) {
    int total = 0;
    Transcript t = new Transcript(text);
    for (Transcript.Line line : t.lines) {
      String body = line.body == null ? "" : line.body.trim();
      total += body.length();
    }
    return total;
  }

  static boolean transientError(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      String msg = String.valueOf(t.getMessage());
      if (retryable(msg)
          || msg.matches("Gemini (408|429|5[0-9]{2})")
          || msg.equals("expired")
          || t instanceof java.net.SocketException
          || t instanceof java.io.EOFException
          || t instanceof java.net.UnknownHostException
          || t instanceof java.io.InterruptedIOException
          || t instanceof java.util.concurrent.TimeoutException) return true;
    }
    return false;
  }

  // True when the run cannot continue without the user signing in or granting Drive access.
  static boolean authRequired(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      String msg = String.valueOf(t.getMessage());
      if (msg.equals("login") || msg.equals("consent")) return true;
    }
    return false;
  }

  static boolean allowed(boolean enabled, long current, long scheduled, boolean stopped) {
    return enabled && !stopped && scheduled >= 0 && scheduled == current;
  }

  static int percent(int finished, int total) {
    if (total <= 0 || finished <= 0) return 0;
    return (int) Math.min(100, 100L * finished / total);
  }

  static boolean retryable(String msg) {
    return msg != null && msg.matches("HTTP (401|403|408|429|5[0-9]{2})");
  }
}
