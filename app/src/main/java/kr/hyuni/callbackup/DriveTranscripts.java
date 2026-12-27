package kr.hyuni.callbackup;

import java.util.*;
import org.json.JSONObject;

final class DriveTranscripts {
  private final Map<String,JSONObject> linked = new HashMap<>();
  private final Map<String,JSONObject> legacy = new HashMap<>();
  private final Map<String,Integer> audios = new HashMap<>(), texts = new HashMap<>();
  private static final Set<String> processing = java.util.concurrent.ConcurrentHashMap.newKeySet();

  static boolean claim(String owner, String id) {
    return processing.add(PendingQueue.accountTag(owner) + "/" + id);
  }

  static void release(String owner, String id) {
    processing.remove(PendingQueue.accountTag(owner) + "/" + id);
  }

  DriveTranscripts(List<JSONObject> rows) {
    for (JSONObject row : rows) {
      String name = row.optString("name");
      if (name.isEmpty() || row.optLong("size") <= 0 || row.optString("id").isEmpty()) continue;
      String stem = Transcript.stem(name);
      if (name.toLowerCase(Locale.ROOT).endsWith(".txt")) {
        JSONObject props = row.optJSONObject("appProperties");
        String id = props == null ? "" : props.optString("audioId");
        if (!id.isEmpty()) linked.put(id, row);
        else {
          texts.merge(stem, 1, Integer::sum);
          legacy.put(stem, row);
        }
      } else if (LocalStore.isAudioName(name)) audios.merge(stem, 1, Integer::sum);
    }
  }

  JSONObject match(String name, String audioId) {
    if (linked.containsKey(audioId)) return linked.get(audioId);
    String stem = Transcript.stem(name);
    return audios.getOrDefault(stem, 0) == 1 && texts.getOrDefault(stem, 0) == 1
        ? legacy.get(stem) : null;
  }
}
