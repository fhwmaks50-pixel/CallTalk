package kr.hyuni.callbackup;

final class Rules {
  static boolean verified(
      String id, String returned, long local, long remote, String digest, String cloud) {
    return !id.isEmpty()
        && id.equals(returned)
        && local > 0
        && local == remote
        && digest != null
        && digest.matches("[0-9a-fA-F]{64}")
        && digest.equalsIgnoreCase(cloud);
  }

  static int mode(int setting, long modified, long cutoff) {
    return modified <= cutoff && setting == 1 ? 2 : setting;
  }

  static int days(int setting, int configured, long modified, long cutoff) {
    return modified <= cutoff && setting == 1 ? 7 : configured;
  }

  static boolean due(int policy, int days, long since, long now) {
    return since > 0
        && now >= since
        && (policy == 1 || policy == 2 && days >= 1 && now - since >= days * 86400000L);
  }

  static boolean eligible(long enabledAt, long modified, long now, boolean uploaded) {
    return uploaded && enabledAt > 0 && modified > enabledAt && modified <= now;
  }

  static String excerpt(String body, String word) {
    int i =
        body.toLowerCase(java.util.Locale.ROOT).indexOf(word.toLowerCase(java.util.Locale.ROOT));
    int start = Math.max(0, i - 38),
        end = Math.min(body.length(), Math.max(i, 0) + word.length() + 76);
    return (start > 0 ? "…" : "")
        + body.substring(start, end).replace('\n', ' ')
        + (end < body.length() ? "…" : "");
  }
}
