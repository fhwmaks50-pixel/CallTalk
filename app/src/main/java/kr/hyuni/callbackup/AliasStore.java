package kr.hyuni.callbackup;

import android.content.*;
import android.database.Cursor;
import android.provider.ContactsContract;
import java.util.*;

// 전화번호만 뜨는 상대의 별칭과 AI 추천 캐시를 앱 안 SharedPreferences(calltalk_aliases)에만
// 저장한다. Android 연락처 앱(Contacts)은 절대 읽거나 수정하지 않는다.
//
// 세 가지를 구분해서 저장한다:
//   alias:<key>   사용자가 직접 정한 별칭(입력·알약 탭 모두 포함) → AI 배지 없음
//   sugg:<key>    AI 추천 1~3개(줄바꿈 구분) — NewCallPipeline 캐시 또는 Drive _별칭추천.json
//   ai_auto:<key> AI 추천 1번 — 사용자 별칭도 없고 연락처에도 없는 번호면 바로 표시 + AI 배지
final class AliasStore {
  private AliasStore() {}

  static SharedPreferences prefs(Context c) {
    return c.getApplicationContext().getSharedPreferences(ContactAliases.PREF_ALIASES, 0);
  }

  static String alias(Context c, String raw) {
    if (c == null) return "";
    String key = ContactAliases.aliasKey(raw);
    if (key.isEmpty()) return "";
    try {
      String value = prefs(c).getString(ContactAliases.ALIAS_PREFIX + key, "");
      return value == null ? "" : value.trim();
    } catch (Exception e) {
      return "";
    }
  }

  static boolean hasAlias(Context c, String raw) {
    return !alias(c, raw).isEmpty();
  }

  static String display(Context c, String raw) {
    return resolve(c, raw).name;
  }

  static boolean isAiName(Context c, String raw) {
    return resolve(c, raw).ai;
  }

  // 사용자 별칭 > (연락처에 없는 번호에 한해) AI 추천 1번 > 원래 제목.
  static AliasRecommendations.Resolved resolve(Context c, String raw) {
    String rawTitle = raw == null ? "" : raw;
    if (c == null) return new AliasRecommendations.Resolved(rawTitle, false);
    String saved = alias(c, rawTitle);
    if (!saved.isEmpty()) return new AliasRecommendations.Resolved(saved, false);
    if (!ContactAliases.isPhoneOnly(rawTitle))
      return new AliasRecommendations.Resolved(rawTitle, false);
    String key = ContactAliases.aliasKey(rawTitle);
    if (key.isEmpty()) return new AliasRecommendations.Resolved(rawTitle, false);
    String auto = "";
    List<String> sugg = Collections.emptyList();
    try {
      String stored = aiPrefs(c, new Vault(c).owner()).getString(ContactAliases.AI_AUTO_PREFIX + key, "");
      auto = stored == null ? "" : stored.trim();
    } catch (Exception ignored) {
    }
    if (auto.isEmpty()) sugg = suggestions(c, rawTitle);
    if (auto.isEmpty() && sugg.isEmpty())
      return new AliasRecommendations.Resolved(rawTitle, false);
    boolean inContacts = !confirmedUnsaved(c, rawTitle);
    return AliasRecommendations.resolve(rawTitle, "", auto, sugg, inContacts);
  }

  static void setAlias(Context c, String raw, String alias) {
    if (c == null) return;
    String key = ContactAliases.aliasKey(raw);
    if (key.isEmpty()) return;
    String value = alias == null ? "" : alias.trim().replaceAll("\\s+", " ");
    if (value.length() > ContactAliases.MAX_ALIAS_LEN)
      value = value.substring(0, ContactAliases.MAX_ALIAS_LEN).trim();
    try {
      SharedPreferences.Editor e = prefs(c).edit();
      if (value.isEmpty()) e.remove(ContactAliases.ALIAS_PREFIX + key);
      else e.putString(ContactAliases.ALIAS_PREFIX + key, value);
      e.apply();
    } catch (Exception ignored) {
    }
  }

  // 사용자 별칭만 지운다. AI 추천이 있으면 화면은 그 추천 이름(배지 포함)으로 돌아간다.
  static void clearAlias(Context c, String raw) {
    setAlias(c, raw, "");
  }

  static List<String> suggestions(Context c, String raw) {
    List<String> out = new ArrayList<>();
    if (c == null) return out;
    String key = ContactAliases.aliasKey(raw);
    if (key.isEmpty()) return out;
    try {
      String stored = aiPrefs(c, new Vault(c).owner()).getString(ContactAliases.SUGGEST_PREFIX + key, "");
      if (stored == null || stored.trim().isEmpty()) return out;
      return ContactAliases.parseSuggestions(stored);
    } catch (Exception e) {
      return out;
    }
  }

  static void cacheSuggestions(Context c, String owner, String raw, List<String> suggestions) {
    if (c == null) return;
    String key = ContactAliases.aliasKey(raw);
    if (key.isEmpty()) return;
    try {
      List<String> clean = ContactAliases.cleanList(suggestions);
      SharedPreferences.Editor e = aiPrefs(c, owner).edit();
      if (clean.isEmpty()) {
        e.remove(ContactAliases.SUGGEST_PREFIX + key)
            .remove(ContactAliases.SUGGEST_AT_PREFIX + key)
            .remove(ContactAliases.AI_AUTO_PREFIX + key);
      } else {
        e.putString(ContactAliases.SUGGEST_PREFIX + key, String.join("\n", clean));
        e.putString(ContactAliases.AI_AUTO_PREFIX + key, clean.get(0));
        e.putLong(ContactAliases.SUGGEST_AT_PREFIX + key, System.currentTimeMillis());
      }
      e.apply();
    } catch (Exception ignored) {
    }
  }

  static void clearSuggestions(Context c, String raw) {
    cacheSuggestions(c, new Vault(c).owner(), raw, Collections.emptyList());
  }

  // ── Drive _별칭추천.json 자동 로드 메타 ──

  static long recCheckedAt(Context c, String owner) {
    if (c == null) return 0L;
    try {
      return aiPrefs(c, owner).getLong(ContactAliases.REC_CHECKED_KEY, 0L);
    } catch (Exception e) {
      return 0L;
    }
  }

  static String recModified(Context c, String owner) {
    if (c == null) return "";
    try {
      String value = aiPrefs(c, owner).getString(ContactAliases.REC_MODIFIED_KEY, "");
      return value == null ? "" : value;
    } catch (Exception e) {
      return "";
    }
  }

  static void markRecChecked(Context c, String owner, long when) {
    if (c == null) return;
    try {
      aiPrefs(c, owner).edit().putLong(ContactAliases.REC_CHECKED_KEY, when).apply();
    } catch (Exception ignored) {
    }
  }

  static void markRecSynced(Context c, String owner, String modified, long when) {
    if (c == null) return;
    try {
      aiPrefs(c, owner)
          .edit()
          .putString(ContactAliases.REC_MODIFIED_KEY, modified == null ? "" : modified)
          .putLong(ContactAliases.REC_CHECKED_KEY, when)
          .apply();
    } catch (Exception ignored) {
    }
  }

  // Drive에서 읽은 추천을 sugg:/ai_auto:에 반영한다.
  // - 파일에 있는 번호는 덮어쓰고, 이전 파일에 있었는데 빠진 번호는 지운다.
  // - NewCallPipeline이 새로 캐시한(파일에 없는) 번호는 그대로 둔다.
  static void applyDriveRecommendations(Context c, String owner, Map<String, List<String>> recs) {
    if (c == null || recs == null) return;
    try {
      SharedPreferences p = aiPrefs(c, owner);
      String oldJoined = p.getString(ContactAliases.REC_KEYS_KEY, "");
      Set<String> oldKeys = new HashSet<>();
      if (oldJoined != null && !oldJoined.isEmpty())
        oldKeys.addAll(Arrays.asList(oldJoined.split(",")));
      SharedPreferences.Editor e = p.edit();
      for (String old : oldKeys) {
        if (old == null || old.isEmpty() || recs.containsKey(old)) continue;
        e.remove(ContactAliases.SUGGEST_PREFIX + old);
        e.remove(ContactAliases.SUGGEST_AT_PREFIX + old);
        e.remove(ContactAliases.AI_AUTO_PREFIX + old);
      }
      long now = System.currentTimeMillis();
      List<String> newKeys = new ArrayList<>();
      for (Map.Entry<String, List<String>> en : recs.entrySet()) {
        String key = en.getKey();
        if (key == null || !key.startsWith("tel:")) continue;
        List<String> clean = ContactAliases.cleanList(en.getValue());
        if (clean.isEmpty()) continue;
        e.putString(ContactAliases.SUGGEST_PREFIX + key, String.join("\n", clean));
        e.putString(ContactAliases.AI_AUTO_PREFIX + key, clean.get(0));
        e.putLong(ContactAliases.SUGGEST_AT_PREFIX + key, now);
        newKeys.add(key);
      }
      e.putString(ContactAliases.REC_KEYS_KEY, String.join(",", newKeys));
      e.apply();
    } catch (Exception ignored) {
    }
  }

  // ── Android 연락처에 이미 저장된 번호인지(READ_CONTACTS 권한이 있을 때만) ──
  // 목록·검색에서 행마다 조회하지 않도록 연락처 번호 전체를 한 번만 읽어 집합으로 캐시한다.
  // Profiles.refresh()(화면 복귀·연락처 권한 변경) 때 지워 새로 읽는다.
  private static volatile Set<String> contactNumbers;
  private static final Object CONTACTS_LOCK = new Object();

  private static final java.util.concurrent.atomic.AtomicLong contactsEpoch =
      new java.util.concurrent.atomic.AtomicLong();

  static void clearContactsMemo() {
    contactsEpoch.incrementAndGet();
    contactNumbers = null;
  }

  private static Set<String> contactNumbers(Context c) {
    Set<String> cached = contactNumbers;
    if (cached != null) return cached;
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return null;
    synchronized (CONTACTS_LOCK) {
      long epoch = contactsEpoch.get();
      if (contactNumbers != null) return contactNumbers;
      Set<String> out = new HashSet<>();
      try (Cursor cur =
          c.getContentResolver()
              .query(
                  ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                  new String[] {ContactsContract.CommonDataKinds.Phone.NUMBER},
                  null,
                  null,
                  null)) {
        if (cur == null) return null;
        while (cur.moveToNext()) {
          String number = ContactAliases.normalizePhoneKey(cur.getString(0));
          if (!number.isEmpty()) out.add(number);
        }
      } catch (Exception ignored) {
        return null;
      }
      if (!Profiles.allowed(c) || contactsEpoch.get() != epoch) return null;
      contactNumbers = out;
      return out;
    }
  }

  static boolean isInContacts(Context c, String raw) {
    if (c == null || !Profiles.allowed(c)) return false;
    String number = ContactAliases.normalizePhoneKey(raw);
    if (number.isEmpty()) return false;
    Set<String> known = contactNumbers(c);
    return known != null && known.contains(number);
  }

  static boolean confirmedUnsaved(Context c, String raw) {
    if (c == null || !Profiles.allowed(c)) return false;
    String number = ContactAliases.normalizePhoneKey(raw);
    Set<String> known = contactNumbers(c);
    return confirmedUnsaved(known, number);
  }

  static boolean confirmedUnsaved(Set<String> known, String number) {
    return !number.isEmpty() && known != null && !known.contains(number);
  }

  static void preload(ChatBase screen, Runnable refresh) {
    if (!Profiles.allowed(screen) || screen.worker.isShutdown()) return;
    Context app = screen.getApplicationContext();
    screen.worker.execute(() -> {
      if (contactNumbers(app) != null) screen.ui(refresh);
    });
  }

  static String aiStoreName(String owner) {
    return ContactAliases.PREF_ALIASES + "_ai_" + PendingQueue.accountTag(owner);
  }

  private static SharedPreferences aiPrefs(Context c, String owner) {
    return c.getApplicationContext().getSharedPreferences(aiStoreName(owner), 0);
  }
}
