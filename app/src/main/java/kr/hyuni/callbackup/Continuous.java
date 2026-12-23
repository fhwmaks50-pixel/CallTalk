package kr.hyuni.callbackup;

final class Continuous {
  static final String PRIMARY = "gemini-3-flash-preview", SECONDARY = "gemini-3.5-flash-lite";

  static boolean fallback(String message) {
    return "Gemini 429".equals(message);
  }

  static boolean formatted(String text) {
    Transcript t = new Transcript(text);
    if (t.lines.isEmpty()) return false;
    for (Transcript.Line line : t.lines)
      if (line.ms < 0
          || !(line.me() || line.who.equals("상대") || Transcript.isGroupSpeaker(line.who))
          || line.body.trim().isEmpty()) return false;
    return true;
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
