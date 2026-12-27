package kr.hyuni.callbackup;

import java.time.*;
import java.util.*;
import org.json.JSONObject;

final class Search {
  record Hit(String id, String date, String title, String body, String url) {}

  interface Stream {
    boolean accept(Hit hit);
  }

  static void run(Drive d, String term, Stream result) throws Exception {
    String root = d.folder("root", Drive.ROOT, false);
    if (root == null) return;
    List<JSONObject> dirs = d.list(root, "mimeType='" + Drive.DIR + "'");
    dirs.sort(Comparator.comparing((JSONObject j) -> j.optString("name")).reversed());
    for (JSONObject dir : dirs) {
      if (Thread.currentThread().isInterrupted()) return;
      if (!dir.getString("name").matches("[0-9]{4}-[0-9]{2}")) continue;
      String parent = dir.getString("id");
      Map<String, JSONObject> found = new LinkedHashMap<>();
      String q = Drive.quote(term);
      for (JSONObject r : d.list(parent, "fullText contains " + q + " or name contains " + q))
        found.put(r.getString("id"), r);
      // Drive name contains matches prefixes. Also check substrings locally.
      for (JSONObject r : d.list(parent, "mimeType='text/plain'"))
        if (r.getString("name").toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT)))
          found.put(r.getString("id"), r);
      for (JSONObject r : found.values()) {
        if (Thread.currentThread().isInterrupted()) return;
        try {
        String name = r.getString("name");
        if (!name.endsWith(".txt") || !withinLimit(r.optLong("size"))) continue;
        String title = name.substring(0, name.length() - 4);
        JSONObject a = r.optJSONObject("appProperties");
        String id = a == null ? "" : a.optString("audioId");
        String date = r.getString("modifiedTime").substring(0, 10);
        if (a != null && a.has("recorded"))
          date =
              Instant.ofEpochMilli(a.getLong("recorded"))
                  .atZone(ZoneId.systemDefault())
                  .toLocalDate()
                  .toString();
        if (id.isEmpty()) {
          List<JSONObject> candidates = d.list(parent, "name=" + Drive.quote(title));
          if (candidates.size() == 1) id = candidates.get(0).getString("id");
        }
        String url =
            id.matches("[a-zA-Z0-9_-]+") ? "https://drive.google.com/file/d/" + id + "/view" : "";
        if (!result.accept(new Hit(r.getString("id"), date, title, d.read(r.getString("id")), url))) return;
        } catch (Exception unreadable) {
          if (Thread.currentThread().isInterrupted()) return;
          String message = unreadable.getMessage();
          if (FastLoadPolicy.authError(message) || Continuous.transientError(unreadable)) throw unreadable;
        }
      }
    }
  }
  static boolean withinLimit(long bytes) { return bytes >= 0 && bytes <= Drive.MAX_TEXT; }
}
