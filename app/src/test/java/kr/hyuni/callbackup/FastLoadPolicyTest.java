package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.Test;

public class FastLoadPolicyTest {
  static final String V1 = "1".repeat(64);
  static final String V2 = "2".repeat(64);
  static final String V3 = "3".repeat(64);
  static final String V4 = "4".repeat(64);

  static SharedPreferences fakePrefs(final Map<String, Object> map) {
    return (SharedPreferences)
        Proxy.newProxyInstance(
            SharedPreferences.class.getClassLoader(),
            new Class<?>[] {SharedPreferences.class},
            (proxy, method, args) -> {
              String name = method.getName();
              if (args != null && args.length > 0 && args[0] instanceof String) {
                String key = (String) args[0];
                switch (name) {
                  case "getBoolean":
                    return map.containsKey(key) ? map.get(key) : args[1];
                  case "getInt":
                    return map.containsKey(key) ? map.get(key) : args[1];
                  case "getLong":
                    return map.containsKey(key) ? map.get(key) : args[1];
                  case "getString":
                    return map.containsKey(key) ? map.get(key) : args[1];
                  case "getStringSet":
                    return map.containsKey(key) ? map.get(key) : args[1];
                  case "contains":
                    return map.containsKey(key);
                  default:
                    break;
                }
              }
              if ("edit".equals(name)) return fakeEditor(map);
              if ("hashCode".equals(name)) return System.identityHashCode(proxy);
              if ("equals".equals(name)) return proxy == args[0];
              if ("toString".equals(name)) return "fake-prefs";
              return null;
            });
  }

  static SharedPreferences.Editor fakeEditor(final Map<String, Object> map) {
    return (SharedPreferences.Editor)
        Proxy.newProxyInstance(
            SharedPreferences.Editor.class.getClassLoader(),
            new Class<?>[] {SharedPreferences.Editor.class},
            (proxy, method, args) -> {
              String name = method.getName();
              if (args != null && args.length > 0 && args[0] instanceof String) {
                String key = (String) args[0];
                switch (name) {
                  case "putStringSet":
                    map.put(
                        key,
                        args[1] == null ? null : new LinkedHashSet<>((Set<String>) args[1]));
                    return proxy;
                  case "putString":
                  case "putInt":
                  case "putLong":
                  case "putBoolean":
                    map.put(key, args[1]);
                    return proxy;
                  case "remove":
                    map.remove(key);
                    return proxy;
                  default:
                    break;
                }
              }
              if ("clear".equals(name)) {
                map.clear();
                return proxy;
              }
              if ("commit".equals(name)) return true;
              if ("apply".equals(name)) return null;
              if ("hashCode".equals(name)) return System.identityHashCode(proxy);
              if ("equals".equals(name)) return proxy == args[0];
              if ("toString".equals(name)) return "fake-editor";
              return proxy;
            });
  }

  static InboxCache.Item item(String id, String name, String version, long date) {
    return new InboxCache.Item(id, name, "제목", "audio", 10, version, date, "미리보기", date, "요약");
  }

  static List<InboxCache.Item> sampleItems() {
    List<InboxCache.Item> items = new ArrayList<>();
    items.add(item("id-old", "통화 녹음 친구_261221_101010.m4a.txt", V3, 100));
    items.add(item("id-new", "통화 녹음 엄마_261223_101010.m4a.txt", V1, 300));
    items.add(item("id-mid", "통화 녹음 아빠_261222_101010.m4a.txt", V2, 200));
    // 같은 버전이 더 오래된 날짜에 한 번 더 있어도 한 번만 고른다.
    items.add(item("id-dup", "통화 녹음 아빠_261220_101010.m4a.txt", V2, 50));
    // 로컬 전용 항목·현장 녹음·버전 없는 항목은 제외.
    items.add(item("local:abc", "로컬.m4a.txt", V4, 400));
    items.add(item("id-rec", "현장녹음_261224.m4a.txt", "5".repeat(64), 500));
    items.add(item("id-nover", "통화 녹음 모름_261210_101010.m4a.txt", "", 60));
    items.add(null);
    return items;
  }

  @Test
  public void settingKeysAndDefaultsMatchBrief() {
    assertEquals("fastLoad", FastLoadPolicy.PREF_ON);
    assertEquals("fastLoadWifiOnly", FastLoadPolicy.PREF_WIFI);
    assertTrue(FastLoadPolicy.WIFI_ONLY_DEFAULT);
    // 토글 기본값: 빠른 로딩 꺼짐(false), Wi-Fi에서만 켜짐(true).
    SharedPreferences empty = fakePrefs(new HashMap<>());
    assertEquals("fastLoad", FastLoad.PREF_ON);
    assertEquals("fastLoadWifiOnly", FastLoad.PREF_WIFI);
    assertFalse(FastLoad.enabled(empty));
    assertTrue(FastLoad.wifiOnly(empty));
    assertFalse(FastLoad.enabled(null));
    assertTrue(FastLoad.wifiOnly(null));
    // 저장된 값이 있으면 그 값을 따른다.
    Map<String, Object> saved = new HashMap<>();
    saved.put(FastLoad.PREF_ON, true);
    saved.put(FastLoad.PREF_WIFI, false);
    SharedPreferences on = fakePrefs(saved);
    assertTrue(FastLoad.enabled(on));
    assertFalse(FastLoad.wifiOnly(on));
  }

  @Test
  public void wifiConstraintIsUnmeteredOnlyWhenWifiOnly() {
    assertEquals("UNMETERED", FastLoadPolicy.networkConstraint(true));
    assertEquals("CONNECTED", FastLoadPolicy.networkConstraint(false));
  }

  @Test
  public void pendingIsNewestFirstAndSkipsStoredLocalRecordedAndInvalid() {
    Set<String> stored = new HashSet<>(Collections.singletonList(V3));
    Set<String> recorded = new HashSet<>(Collections.singletonList("현장녹음_261224.m4a"));
    List<InboxCache.Item> pending = FastLoadPolicy.pending(sampleItems(), stored, recorded);
    assertEquals(2, pending.size());
    assertEquals("id-new", pending.get(0).id);
    assertEquals("id-mid", pending.get(1).id);
    // 이미 영구 저장소에 있는 V3(가장 최신 제외)는 1건으로 센다.
    assertEquals(1, FastLoadPolicy.storedCount(sampleItems(), stored, recorded));
  }

  @Test
  public void pendingIsEmptyWhenEverythingIsStored() {
    Set<String> stored = new HashSet<>(Arrays.asList(V1, V2, V3, V4, "5".repeat(64)));
    Set<String> recorded = new HashSet<>(Collections.singletonList("현장녹음_261224.m4a"));
    assertTrue(FastLoadPolicy.pending(sampleItems(), stored, recorded).isEmpty());
    assertEquals(3, FastLoadPolicy.storedCount(sampleItems(), stored, recorded));
  }

  @Test
  public void perRunCapKeepsRunsBounded() {
    assertEquals(100, FastLoadPolicy.MAX_PER_RUN);
    assertEquals(100, FastLoadPolicy.takeCount(250));
    assertEquals(100, FastLoadPolicy.takeCount(100));
    assertEquals(30, FastLoadPolicy.takeCount(30));
    assertEquals(0, FastLoadPolicy.takeCount(0));
    assertEquals(0, FastLoadPolicy.takeCount(-5));
    assertTrue(FastLoadPolicy.hasMore(250, 0, 100));
    assertFalse(FastLoadPolicy.hasMore(100, 0, 100));
    assertFalse(FastLoadPolicy.hasMore(100, 10, 90));
    assertTrue(FastLoadPolicy.hasMore(100, 10, 80));
  }

  @Test
  public void progressLineShowsStoredOverTotalAndState() {
    assertEquals("꺼짐", FastLoadPolicy.progress(0, 0, false, false));
    assertEquals("대기 중", FastLoadPolicy.progress(0, 0, false, true));
    assertEquals("저장됨 120 / 1,035건 · 실행 중", FastLoadPolicy.progress(120, 1035, true, true));
    assertEquals("저장됨 120 / 1,035건 · 대기 중", FastLoadPolicy.progress(120, 1035, false, true));
    assertEquals("저장됨 1,035 / 1,035건 · 완료", FastLoadPolicy.progress(1035, 1035, false, true));
  }

  @Test
  public void statusReadsSavedProgressFromPreferences() {
    Map<String, Object> map = new HashMap<>();
    map.put(FastLoad.PREF_ON, true);
    map.put(FastLoad.PREF_STORED, 5);
    map.put(FastLoad.PREF_TOTAL, 10);
    map.put(FastLoad.PREF_RUNNING, true);
    assertEquals("저장됨 5 / 10건 · 실행 중", FastLoad.status(fakePrefs(map)));
    map.put(FastLoad.PREF_RUNNING, false);
    assertEquals("저장됨 5 / 10건 · 대기 중", FastLoad.status(fakePrefs(map)));
    map.remove(FastLoad.PREF_ON);
    assertEquals("꺼짐", FastLoad.status(fakePrefs(map)));
  }

  @Test
  public void skipSetIsCheckedByVersion() {
    Map<String, Object> map = new HashMap<>();
    map.put(FastLoad.PREF_SKIP, new HashSet<>(Collections.singletonList(V1)));
    SharedPreferences p = fakePrefs(map);
    assertTrue(FastLoad.skipped(p, V1));
    assertFalse(FastLoad.skipped(p, V2));
    assertFalse(FastLoad.skipped(p, null));
    assertFalse(FastLoad.skipped(null, V1));
    assertEquals(1, FastLoad.skipVersions(p).size());
    assertTrue(FastLoad.skipVersions(null).isEmpty());
  }

  @Test
  public void pendingExcludesSkippedVersionsSoProgressConverges() {
    Set<String> stored = new HashSet<>(Collections.singletonList(V3));
    Set<String> recorded = new HashSet<>(Collections.singletonList("현장녹음_261224.m4a"));
    Set<String> skipped = new HashSet<>(Collections.singletonList(V2));
    // 기존 3인자 pending 은 건너뛴 버전도 포함한다.
    assertEquals(2, FastLoadPolicy.pending(sampleItems(), stored, recorded).size());
    // 4인자 pending 은 건너뛴 버전(V2)을 빼서 1건만 남긴다.
    List<InboxCache.Item> pending = FastLoadPolicy.pending(sampleItems(), stored, recorded, skipped);
    assertEquals(1, pending.size());
    assertEquals("id-new", pending.get(0).id);
    // 남은 1건을 저장하면 더 받을 것이 없다 → 완료 상태로 수렴.
    int storedBefore = FastLoadPolicy.storedCount(sampleItems(), stored, recorded);
    int total = storedBefore + pending.size();
    assertEquals(2, total);
    assertFalse(FastLoadPolicy.hasMore(pending.size(), 0, pending.size()));
    assertEquals(2, FastLoadPolicy.totalAfterRun(total, 0, storedBefore + 1));
    assertEquals(
        "저장됨 2 / 2건 · 완료",
        FastLoadPolicy.progress(storedBefore + 1, FastLoadPolicy.totalAfterRun(total, 0, storedBefore + 1), false, true));
    // 실행 중 건너뛴 항목이 생겨도 total 에서 빼면 저장된 수와 만나 완료가 된다.
    assertEquals(2, FastLoadPolicy.totalAfterRun(3, 1, 2));
    // 저장된 수 아래로는 total 을 내리지 않는다.
    assertEquals(4, FastLoadPolicy.totalAfterRun(2, 5, 4));
  }

  @Test
  public void versionsOfCollectsValidVersionsForGcKeepSet() {
    Set<String> versions = FastLoadPolicy.versionsOf(sampleItems());
    assertTrue(versions.contains(V1));
    assertTrue(versions.contains(V2));
    assertTrue(versions.contains(V3));
    // 로컬·현장 녹음 항목이라도 버전이 있으면 미리보기를 쓰고 있을 수 있어 남길 버전에 포함한다.
    assertTrue(versions.contains(V4));
    assertTrue(versions.contains("5".repeat(64)));
    assertEquals(5, versions.size());
    assertTrue(FastLoadPolicy.versionsOf(null).isEmpty());
  }

  @Test
  public void pushSkipKeepsNewestAndDropsOldest() {
    List<String> order = new ArrayList<>();
    for (int i = 1; i <= 5; i++) order = FastLoadPolicy.pushSkip(order, String.format("%064x", i), 3);
    assertEquals(3, order.size());
    assertEquals(String.format("%064x", 3), order.get(0));
    assertEquals(String.format("%064x", 5), order.get(2));
    // 이미 있는 버전을 다시 만나면 중복 없이 최신으로 올라간다.
    order = FastLoadPolicy.pushSkip(order, String.format("%064x", 3), 3);
    assertEquals(3, order.size());
    assertEquals(String.format("%064x", 4), order.get(0));
    assertEquals(String.format("%064x", 3), order.get(2));
    // 순서 저장/해석이 원래 순서를 그대로 유지한다.
    String joined = FastLoadPolicy.joinSkip(order);
    assertEquals(order, FastLoadPolicy.splitSkip(joined));
    assertTrue(FastLoadPolicy.splitSkip("").isEmpty());
  }

  @Test
  public void markSkipDropsOldestInsteadOfClearingAtLimit() {
    Map<String, Object> map = new HashMap<>();
    SharedPreferences p = fakePrefs(map);
    int n = FastLoad.SKIP_LIMIT + 5;
    for (int i = 1; i <= n; i++) FastLoad.markSkip(p, String.format("%064x", i));
    assertEquals(FastLoad.SKIP_LIMIT, FastLoad.skipVersions(p).size());
    // 가장 오래된 5건이 빠지고 나머지 500건이 남는다.
    for (int i = 1; i <= 5; i++) assertFalse(FastLoad.skipped(p, String.format("%064x", i)));
    assertTrue(FastLoad.skipped(p, String.format("%064x", 6)));
    assertTrue(FastLoad.skipped(p, String.format("%064x", n)));
    List<String> order = FastLoadPolicy.splitSkip(p.getString(FastLoad.PREF_SKIP_ORDER, ""));
    assertEquals(500, order.size());
    assertEquals(String.format("%064x", 6), order.get(0));
    assertEquals(String.format("%064x", n), order.get(order.size() - 1));
  }

  @Test
  public void markSkipKeepsLegacySetEntriesWhenOrderMissing() {
    Map<String, Object> map = new HashMap<>();
    map.put(FastLoad.PREF_SKIP, new HashSet<>(Arrays.asList(V1, V2)));
    SharedPreferences p = fakePrefs(map);
    FastLoad.markSkip(p, V3);
    assertEquals(3, FastLoad.skipVersions(p).size());
    assertTrue(FastLoad.skipped(p, V1));
    assertTrue(FastLoad.skipped(p, V2));
    assertTrue(FastLoad.skipped(p, V3));
    List<String> order = FastLoadPolicy.splitSkip(p.getString(FastLoad.PREF_SKIP_ORDER, ""));
    assertEquals(V3, order.get(order.size() - 1));
  }

  @Test
  public void cancelOrStopDoesNotMarkSkip() {
    // 작업이 꺼져 비활성이면 HTTP 404 같은 오류도 건너뛰기 대상으로 넘기지 않고 멈춘다.
    assertTrue(FastLoadPolicy.shouldAbortDownload(false, "HTTP 404"));
    assertTrue(FastLoadPolicy.shouldAbortDownload(false, "Canceled"));
    // OkHttp 취소 예외는 활성이어도 건너뛰기로 남기지 않고 멈춘다.
    assertTrue(FastLoadPolicy.shouldAbortDownload(true, "Canceled"));
    assertTrue(FastLoadPolicy.shouldAbortDownload(true, "cancelled"));
    assertTrue(FastLoadPolicy.shouldAbortDownload(true, "  CANCELED "));
    // 하나 사라진 파일(404)·403·4MB 초과는 여전히 건너뛰기로 간다.
    assertFalse(FastLoadPolicy.shouldAbortDownload(true, "HTTP 404"));
    assertFalse(FastLoadPolicy.shouldAbortDownload(true, "too large"));
    assertFalse(FastLoadPolicy.shouldAbortDownload(true, null));
  }
}
