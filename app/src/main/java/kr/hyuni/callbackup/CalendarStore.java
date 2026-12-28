package kr.hyuni.callbackup;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

// 약속 후보·등록 기록의 로컬 영구 저장소(filesDir/calendar_store.json). v1.2.6.
final class CalendarStore {
  static final String FILE = "calendar_store.json";

  static final class Record {
    String key = "", txt = "", audio = "", status = CalendarStoreData.STATUS_SUGGESTED, calendarId = "", anchor = "";
    long eventId = 0, at = 0;
    CalendarEvent event;

    JSONObject toJson() throws Exception {
      return new JSONObject()
          .put("txt", txt)
          .put("audio", audio)
          .put("status", status)
          .put("eventId", eventId)
          .put("calendarId", calendarId)
          .put("anchor", anchor)
          .put("at", at)
          .put("event", event == null ? JSONObject.NULL : event.toJson());
    }

    static Record fromJson(String key, JSONObject o) {
      if (o == null) return null;
      Record r = new Record();
      r.key = key == null ? "" : key;
      r.txt = o.optString("txt", "");
      r.audio = o.optString("audio", "");
      r.status = o.optString("status", CalendarStoreData.STATUS_SUGGESTED);
      r.eventId = o.optLong("eventId", 0);
      r.calendarId = o.optString("calendarId", "");
      r.anchor = o.optString("anchor", "");
      r.at = o.optLong("at", 0);
      JSONObject ev = o.optJSONObject("event");
      if (ev != null) r.event = CalendarEvent.fromJson(ev);
      return r;
    }
  }

  private CalendarStore() {}

  public static synchronized JSONObject load(Context c) {
    try {
      File f = new File(c.getFilesDir(), FILE);
      if (!f.isFile()) return CalendarStoreData.empty();
      byte[] bytes = java.nio.file.Files.readAllBytes(f.toPath());
      return CalendarStoreData.parse(new String(bytes, StandardCharsets.UTF_8));
    } catch (Exception e) {
      return CalendarStoreData.empty();
    }
  }

  public static synchronized boolean save(Context c, JSONObject root) {
    try {
      File f = new File(c.getFilesDir(), FILE);
      File tmp = new File(c.getFilesDir(), FILE + ".tmp");
      try (Writer w =
          new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
        w.write(CalendarStoreData.serialize(root));
      }
      return tmp.renameTo(f) || f.exists();
    } catch (Exception e) {
      return false;
    }
  }

  // 통화 하나의 후보 기록(없으면 null). txt id 또는 오디오 파일 이름으로 찾는다.
  public static Record find(Context c, String txtId, String audioName) {
    JSONObject root = load(c);
    String key = CalendarStoreData.findKey(root, txtId, audioName);
    if (key.isEmpty()) return null;
    return Record.fromJson(key, CalendarStoreData.calls(root).optJSONObject(key));
  }

  public static Record findByKey(Context c, String key) {
    if (key == null || key.isEmpty()) return null;
    JSONObject root = load(c);
    JSONObject rec = CalendarStoreData.calls(root).optJSONObject(key);
    return rec == null ? null : Record.fromJson(key, rec);
  }

  public static boolean forgetCreated(Context c, String dedupeKey) {
    JSONObject root = load(c);
    CalendarStoreData.forgetCreated(root, dedupeKey);
    return save(c, root);
  }

  // 새 후보를 저장한다. 이미 등록·무시한 통화는 기존 기록을 돌려준다.
  public static Record putSuggested(
      Context c, String txtId, String audioName, CalendarEvent event, String anchorIso, long now) {
    if (event == null) return null;
    JSONObject root = load(c);
    String key = CalendarStoreData.callKey(txtId, audioName);
    if (key.isEmpty()) return null;
    Record rec = new Record();
    rec.key = key;
    rec.txt = txtId == null ? "" : txtId;
    rec.audio = audioName == null ? "" : audioName;
    rec.event = event;
    rec.status = CalendarStoreData.STATUS_SUGGESTED;
    rec.at = now;
    rec.anchor = anchorIso == null ? "" : anchorIso;
    try {
      JSONObject json = rec.toJson();
      JSONObject stored = CalendarStoreData.putCall(root, key, json);
      save(c, root);
      return Record.fromJson(key, stored);
    } catch (Exception e) {
      return rec;
    }
  }

  public static boolean setStatus(Context c, String key, String status, long eventId, String calendarId) {
    if (key == null || key.isEmpty()) return false;
    JSONObject root = load(c);
    JSONObject rec = CalendarStoreData.setStatus(root, key, status, eventId);
    if (rec == null) return false;
    try {
      if (calendarId != null && !calendarId.isEmpty()) rec.put("calendarId", calendarId);
    } catch (Exception ignored) {
    }
    return save(c, root);
  }

  public static boolean markCreated(Context c, String dedupeKey, long now) {
    JSONObject root = load(c);
    CalendarStoreData.addCreated(root, dedupeKey, now);
    return save(c, root);
  }

  public static boolean isCreated(Context c, String dedupeKey) {
    return CalendarStoreData.isCreated(load(c), dedupeKey);
  }

  public static int count(Context c, String status) {
    return CalendarStoreData.countByStatus(load(c), status);
  }

  public static Record latest(Context c) {
    JSONObject root = load(c);
    JSONObject rec = CalendarStoreData.latest(root);
    if (rec == null) return null;
    String key = "";
    java.util.Iterator<String> it = CalendarStoreData.calls(root).keys();
    while (it.hasNext()) {
      String k = it.next();
      if (CalendarStoreData.calls(root).optJSONObject(k) == rec) {
        key = k;
        break;
      }
    }
    return Record.fromJson(key, rec);
  }
}
