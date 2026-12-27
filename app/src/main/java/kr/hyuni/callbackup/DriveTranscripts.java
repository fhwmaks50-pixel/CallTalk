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

  static String audioOnly(String audioId) { return "audio:" + audioId; }
  static boolean audioOnlyId(String id) { return id != null && id.startsWith("audio:") && id.length() > 6; }
  static String audio(String id) { return audioOnlyId(id) ? id.substring(6) : ""; }

  static JSONObject linked(Drive drive, String audioId) throws Exception {
    JSONObject audio = drive.meta(audioId);
    if (audio.optBoolean("trashed") || !audioId.equals(audio.optString("id")))
      throw new java.io.IOException("missing audio");
    String parent = audio.getJSONArray("parents").getString(0);
    return new DriveTranscripts(drive.list(parent, "")).match(audio.getString("name"), audioId);
  }

  static String readPending(Drive drive, String id) throws Exception {
    if (!audioOnlyId(id)) return drive.read(id);
    JSONObject linked = linked(drive, audio(id));
    return linked == null ? "" : drive.read(linked.getString("id"));
  }

  static void writePending(Vault v, Drive drive, PendingEdits.Item item) throws Exception {
    if (!audioOnlyId(item.id)) {
      drive.replaceText(item.id, item.base, item.sending);
      return;
    }
    String id = audio(item.id);
    if (!claim(drive.owner, id)) throw new java.io.IOException("busy");
    try {
      String key = "newTranscript_" + PendingQueue.accountTag(drive.owner) + "_" + id;
      JSONObject found = linked(drive, id);
      if (found != null) {
        drive.replaceText(found.getString("id"), item.base, item.sending);
      } else {
        if (!item.base.isEmpty()) throw new java.io.IOException("conflict");
        JSONObject audio = drive.meta(id);
        if (audio.optBoolean("trashed") || !drive.owner.equals(v.owner())) throw new java.io.IOException("login");
        String parent = audio.getJSONArray("parents").getString(0);
        String reserved = v.p.getString(key, "");
        if (reserved.isEmpty()) {
          reserved = drive.reserve();
          if (!v.p.edit().putString(key, reserved).commit()) throw new java.io.IOException("reserve");
        }
        JSONObject props = new JSONObject().put("audioId", id)
            .put("recorded", Long.toString(BacklogWorker.recorded(audio)));
        JSONObject meta = Drive.info(parent, audio.getString("name") + ".txt")
            .put("id", reserved).put("appProperties", props);
        byte[] bytes = item.sending.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length > Drive.MAX_TEXT) throw new java.io.IOException("too large");
        String result = drive.upload(meta, okhttp3.RequestBody.create(
            okhttp3.MediaType.get("text/plain; charset=utf-8"), bytes));
        if (!reserved.equals(result) || !item.sending.equals(drive.read(result)))
          throw new java.io.IOException("proof");
      }
      v.p.edit().remove(key).apply();
    } finally { release(drive.owner, id); }
  }
}
