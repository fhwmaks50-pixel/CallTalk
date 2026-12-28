package kr.hyuni.callbackup;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import org.json.JSONObject;

// 약속 후보·등록 기록의 로컬 영구 저장소(filesDir/calendar_store.json). v1.2.6.
// 읽기→수정→쓰기 전체를 static synchronized 로 묶어 다른 통화 기록이 덮이지 않게 한다.
// 파일은 AtomicFile 로 원자적으로 교체하고, 교체가 실패하면 성공으로 보지 않는다.
final class CalendarStore {
  static final String FILE = "calendar_store.json";

  static final class Record {
    String key = "", txt = "", audio = "", owner = "", status = CalendarStoreData.STATUS_SUGGESTED,
        calendarId = "", anchor = "";
    long eventId = 0, at = 0, updatedAt = 0;
    CalendarEvent event;

    JSONObject toJson() throws Exception {
      return new JSONObject()
          .put("txt", txt)
          .put("audio", audio)
          .put("owner", owner)
          .put("status", status)
          .put("eventId", eventId)
          .put("calendarId", calendarId)
          .put("anchor", anchor)
          .put("at", at)
          .put("updatedAt", updatedAt)
          .put("event", event == null ? JSONObject.NULL : event.toJson());
    }

    static Record fromJson(String key, JSONObject o) {
      if (o == null) return null;
      Record r = new Record();
      r.key = key == null ? "" : key;
      r.txt = o.optString("txt", "");
      r.audio = o.optString("audio", "");
      r.owner = o.optString("owner", "");
      r.status = o.optString("status", CalendarStoreData.STATUS_SUGGESTED);
      r.eventId = o.optLong("eventId", 0);
      r.calendarId = o.optString("calendarId", "");
      r.anchor = o.optString("anchor", "");
      r.at = o.optLong("at", 0);
      r.updatedAt = o.optLong("updatedAt", 0);
      JSONObject ev = o.optJSONObject("event");
      if (ev != null) r.event = CalendarEvent.fromJson(ev);
      return r;
    }
  }

  private CalendarStore() {}

  static synchronized JSONObject load(Context c) {
    try {
      File f = new File(c.getFilesDir(), FILE);
      if (!f.isFile()) return CalendarStoreData.empty();
      byte[] bytes = java.nio.file.Files.readAllBytes(f.toPath());
      return CalendarStoreData.parse(new String(bytes, StandardCharsets.UTF_8));
    } catch (Exception e) {
      return CalendarStoreData.empty();
    }
  }

  static synchronized boolean save(Context c, JSONObject root) {
    FileOutputStream out = null;
    AtomicFile af = null;
    try {
      File f = new File(c.getFilesDir(), FILE);
      af = new AtomicFile(f);
      byte[] bytes = CalendarStoreData.serialize(root).getBytes(StandardCharsets.UTF_8);
      out = af.startWrite();
      out.write(bytes);
      out.flush();
      af.finishWrite(out);
      return true;
    } catch (Exception e) {
      if (af != null && out != null) {
        try {
          af.failWrite(out);
        } catch (Exception ignored) {
        }
      }
      return false;
    }
  }

  static boolean ownerMatches(Record rec, String owner) {
    if (rec == null) return false;
    if (rec.owner == null || rec.owner.isEmpty()) return true; // 예전 기록 호환
    return owner != null && rec.owner.equals(owner);
  }

  // 통화 하나의 후보 기록(없으면 null). txt id 또는 오디오 파일 이름으로 찾는다.
  // owner 를 주면 다른 계정에서 감지한 기록은 돌려주지 않는다.
  static synchronized Record find(Context c, String txtId, String audioName, String owner) {
    JSONObject root = load(c);
    String key = CalendarStoreData.findKey(root, txtId, audioName);
    if (key.isEmpty()) return null;
    Record rec = Record.fromJson(key, CalendarStoreData.calls(root).optJSONObject(key));
    return owner == null || ownerMatches(rec, owner) ? rec : null;
  }

  static synchronized Record findByKey(Context c, String key) {
    if (key == null || key.isEmpty()) return null;
    JSONObject root = load(c);
    JSONObject rec = CalendarStoreData.calls(root).optJSONObject(key);
    return rec == null ? null : Record.fromJson(key, rec);
  }

  // 새 후보를 저장한다. 이미 등록·무시한 통화는 기존 기록을 돌려준다.
  // 저장에 실패하면 null (부르는 쪽이 알림·등록을 진행하지 않게).
  static synchronized Record putSuggested(
      Context c,
      String txtId,
      String audioName,
      String owner,
      CalendarEvent event,
      String anchorIso,
      long now) {
    if (event == null) return null;
    JSONObject root = load(c);
    String key = CalendarStoreData.callKey(txtId, audioName);
    if (key.isEmpty()) return null;
    Record rec = new Record();
    rec.key = key;
    rec.txt = txtId == null ? "" : txtId;
    rec.audio = audioName == null ? "" : audioName;
    rec.owner = owner == null ? "" : owner;
    rec.event = event;
    rec.status = CalendarStoreData.STATUS_SUGGESTED;
    rec.at = now;
    rec.anchor = anchorIso == null ? "" : anchorIso;
    try {
      JSONObject mine = rec.toJson();
      JSONObject stored = CalendarStoreData.putCall(root, key, mine);
      if (stored == null) return null;
      // putCall 이 기존 완료(등록·무시) 기록을 그대로 돌려준 경우에는 저장할 것이 없다.
      if (stored != mine) return Record.fromJson(key, stored);
      if (!save(c, root)) return null;
      return Record.fromJson(key, mine);
    } catch (Exception e) {
      return null;
    }
  }

  static synchronized boolean setStatus(
      Context c, String key, String status, long eventId, String calendarId) {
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

  static synchronized boolean markCreated(Context c, String dedupeKey, long now) {
    JSONObject root = load(c);
    CalendarStoreData.addCreated(root, dedupeKey, now);
    return save(c, root);
  }

  static synchronized boolean forgetCreated(Context c, String dedupeKey) {
    JSONObject root = load(c);
    CalendarStoreData.forgetCreated(root, dedupeKey);
    return save(c, root);
  }

  static synchronized boolean isCreated(Context c, String dedupeKey) {
    return CalendarStoreData.isCreated(load(c), dedupeKey);
  }

  // 통화 하나의 후보 기록을 지운다(통화 삭제 시). 지운 기록이 있으면 그 기록을 돌려준다.
  static synchronized Record removeCall(Context c, String txtId, String audioName) {
    JSONObject root = load(c);
    String key = CalendarStoreData.findKey(root, txtId, audioName);
    if (key.isEmpty()) return null;
    Record rec = Record.fromJson(key, CalendarStoreData.calls(root).optJSONObject(key));
    CalendarStoreData.removeCall(root, key);
    save(c, root);
    return rec;
  }

  static synchronized java.util.List<String> keys(Context c) {
    java.util.List<String> out = new java.util.ArrayList<>();
    Iterator<String> it = CalendarStoreData.calls(load(c)).keys();
    while (it.hasNext()) out.add(it.next());
    return out;
  }

  static synchronized void clear(Context c) {
    save(c, CalendarStoreData.empty());
  }

  static synchronized int count(Context c, String status) {
    return CalendarStoreData.countByStatus(load(c), status);
  }

  static synchronized Record latest(Context c) {
    JSONObject root = load(c);
    JSONObject rec = CalendarStoreData.latest(root);
    if (rec == null) return null;
    String key = "";
    Iterator<String> it = CalendarStoreData.calls(root).keys();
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
