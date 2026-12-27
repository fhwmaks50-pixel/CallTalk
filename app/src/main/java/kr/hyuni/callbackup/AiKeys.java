package kr.hyuni.callbackup;

import android.content.SharedPreferences;
import java.util.*;

// Reads and writes the user's own engine keys in EncryptedSharedPreferences.
// Gemini ("gemini") and OpenAI ("key") keep the v2.5 secret names.
final class AiKeys {
  static String get(Vault v, String engine) {
    if (v == null || engine == null || engine.isEmpty()) return "";
    try {
      SharedPreferences s = v.secure();
      String k = s.getString(EngineSettings.keyName(engine), "");
      return k == null ? "" : k.trim();
    } catch (Exception e) {
      return "";
    }
  }

  static boolean has(Vault v, String engine) {
    return !get(v, engine).isEmpty();
  }

  static Set<String> available(Vault v) {
    Set<String> out = new LinkedHashSet<>();
    for (String e : EngineSettings.ENGINES) if (has(v, e)) out.add(e);
    return out;
  }

  static boolean save(Vault v, String engine, String key) {
    try {
      String value = key == null ? "" : key.trim();
      if (value.isEmpty()) return false;
      boolean previouslyUsable = has(v, engine) && on(v.p, engine);
      if (!v.secure().edit().putString(EngineSettings.keyName(engine), value).commit()) return false;
      invalidate(v, engine);
      if (!previouslyUsable) v.p.edit().remove("aiOnAt_" + engine).apply();
      syncLegacy(v, engine);
      Backlog.clearAuthStop(v);
      SummaryBackfill.clearAuthStop(v);
      Backup.clearAuthStop(v);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  static boolean remove(Vault v, String engine) {
    try {
      if (!v.secure().edit().remove(EngineSettings.keyName(engine)).commit()) return false;
      invalidate(v, engine);
      SharedPreferences p = v.p;
      p.edit().putBoolean(EngineSettings.prefOn(engine), false).remove("aiOnAt_" + engine).apply();
      String legacy = EngineSettings.legacyPref(engine);
      if (legacy != null) p.edit().remove(legacy).apply();
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  // Whether an engine is switched on in the AI 전사 설정 card. Before the first toggle, Gemini and
  // OpenAI follow their v2.5 auto-transcription flags and the free new engines start on.
  static boolean on(SharedPreferences p, String engine) {
    String key = EngineSettings.prefOn(engine);
    if (p.contains(key)) return p.getBoolean(key, true);
    if (EngineSettings.GEMINI.equals(engine)) return p.contains("geminiAt");
    if (EngineSettings.OPENAI.equals(engine)) return p.getLong("enabled", 0) > 0;
    return true;
  }

  static void setOn(Vault v, String engine, boolean on) {
    SharedPreferences.Editor e = v.p.edit().putBoolean(EngineSettings.prefOn(engine), on);
    String atKey = "aiOnAt_" + engine;
    long at = activationTime(on, has(v, engine), v.p.getLong(atKey, 0), System.currentTimeMillis());
    if (at > 0) e.putLong(atKey, at);
    else e.remove(atKey);
    e.apply();
    if (!on) invalidate(v, engine);
    syncLegacy(v, engine);
    if (on) {
      Backlog.clearAuthStop(v);
      SummaryBackfill.clearAuthStop(v);
      Backup.clearAuthStop(v);
    }
  }

  // When this engine was switched on with a key (ms), 0 when not ready. Used to only auto-transcribe
  // calls recorded after the user enabled the engine.
  static long enabledSince(Vault v, String engine) {
    if (v == null || engine == null || !on(v.p, engine)) return 0;
    try {
      if (v.secure().getString(EngineSettings.keyName(engine), "").trim().isEmpty()) return 0;
    } catch (Exception temporarilyLocked) {
      // 키 저장소가 잠긴 경우 기존에 정상 접수한 녹음의 보류를 유지한다.
    }
    long at = v.p.getLong("aiOnAt_" + engine, 0);
    if (at > 0) return at;
    long legacy = v.p.getLong(EngineSettings.legacyPref(engine) == null ? "" : EngineSettings.legacyPref(engine), 0);
    return legacy > 0 ? legacy : 0;
  }

  // Keeps the v2.5 flags (geminiAt / enabled) used by the backup worker's auto-transcription.
  // Gemini and OpenAI turn automatic transcription of new calls on only while switched on with a key.
  static void syncLegacy(Vault v, String engine) {
    String legacy = EngineSettings.legacyPref(engine);
    boolean readyOn = on(v.p, engine) && has(v, engine);
    if (readyOn) {
      long now = System.currentTimeMillis();
      if (v.p.getLong("aiOnAt_" + engine, 0) <= 0)
        v.p.edit().putLong("aiOnAt_" + engine, now).apply();
      if (legacy != null && v.p.getLong(legacy, 0) <= 0) v.p.edit().putLong(legacy, now).apply();
    } else if (!on(v.p, engine)) {
      if (legacy != null) v.p.edit().remove(legacy).apply();
      v.p.edit().remove("aiOnAt_" + engine).apply();
    }
  }

  static Set<String> enabledSet(SharedPreferences p) {
    Set<String> out = new LinkedHashSet<>();
    for (String e : EngineSettings.ENGINES) if (on(p, e)) out.add(e);
    return out;
  }

  static String priority(SharedPreferences p) {
    return EngineSettings.normalizeSavedCsv(
        p.getString(EngineSettings.PREF_PRIORITY, EngineSettings.DEFAULT_PRIORITY));
  }

  // First switched-on engine that has a key, following 1순위 → 2순위 → ….
  static String firstReady(Vault v) {
    return firstReady(v, false);
  }

  // v1.2.0: 전사에 쓸 수 있는 원격 엔진을 우선순위 순서대로 모두. 1순위가 막히면 다음 순위로 자동 전환한다.
  static List<String> readyEngines(Vault v) {
    Set<String> keys = new LinkedHashSet<>(available(v));
    Set<String> on = new LinkedHashSet<>(enabledSet(v.p));
    return EngineSettings.readyList(priority(v.p), on, keys);
  }

  // When the on-device whisper model + native lib are ready it is always available & switched on,
  // appended last unless the saved order already puts it higher.
  static String firstReady(Vault v, boolean whisperReady) {
    Set<String> keys = new LinkedHashSet<>(available(v));
    Set<String> on = new LinkedHashSet<>(enabledSet(v.p));
    if (whisperReady) {
      keys.add(EngineSettings.WHISPER);
      on.add(EngineSettings.WHISPER);
    }
    return EngineSettings.choose(
        EngineSettings.parsePriority(priority(v.p), whisperReady), on, keys);
  }

  // Natural-language search uses Gemini when it has a key AND is switched on, otherwise OpenAI.
  // A key saved on a switched-off engine is never used (privacy boundary, v2.9).
  static String searchEngine(Vault v) {
    Set<String> keys = new LinkedHashSet<>();
    if (has(v, EngineSettings.GEMINI) && on(v.p, EngineSettings.GEMINI))
      keys.add(EngineSettings.GEMINI);
    if (has(v, EngineSettings.OPENAI) && on(v.p, EngineSettings.OPENAI))
      keys.add(EngineSettings.OPENAI);
    return EngineSettings.searchEngine(keys);
  }

  // Re-derives the v2.5 flags (geminiAt / enabled) from the saved on switches and keys,
  // e.g. right after logging back in to Google Drive.
  static void resync(Vault v) {
    if (v == null) return;
    for (String e : EngineSettings.ENGINES) syncLegacy(v, e);
  }

  // True when the engine has a key and its use switch is on.
  static boolean ready(Vault v, String engine) {
    return v != null && engine != null && has(v, engine) && on(v.p, engine);
  }

  private static synchronized void invalidate(Vault v, String engine) {
    String name = "revision_" + engine;
    v.p.edit().putLong(name, v.p.getLong(name, 0) + 1).apply();
    AiGuard.invalidate(engine);
  }

  static long activationTime(boolean enabled, boolean hasKey, long previous, long now) {
    return enabled && hasKey ? (previous > 0 ? previous : now) : 0;
  }
}
