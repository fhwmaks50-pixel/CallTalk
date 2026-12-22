package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class TempUpgradePolicyTest {
  @Test
  public void upgradesOnlyTemporaryUntouchedCandidatesWhenCloudIsReady() {
    assertTrue(TempUpgradePolicy.shouldUpgrade(true, false, false, true));
    assertFalse(TempUpgradePolicy.shouldUpgrade(false, false, false, true));
    assertFalse(TempUpgradePolicy.shouldUpgrade(true, true, false, true));
    assertFalse(TempUpgradePolicy.shouldUpgrade(true, false, true, true));
    assertFalse(TempUpgradePolicy.shouldUpgrade(true, false, false, false));
  }

  @Test
  public void devicePinnedFirstDetectsWhisperAtTop() {
    assertTrue(
        TempUpgradePolicy.devicePinnedFirst(
            "whisper,gemini,groq,deepgram,openai", true));
    assertFalse(TempUpgradePolicy.devicePinnedFirst(EngineSettings.DEFAULT_PRIORITY, true));
    assertFalse(
        TempUpgradePolicy.devicePinnedFirst(
            "whisper,gemini,groq,deepgram,openai", false));
    assertFalse(TempUpgradePolicy.devicePinnedFirst(null, true));
  }

  @Test
  public void candidatesSkipEditedAndPinnedAndNeedCloud() {
    List<String> ids = Arrays.asList("a", "b", "c", "d");
    Set<String> temp = new HashSet<>(Arrays.asList("a", "b", "c"));
    Set<String> edited = new HashSet<>(Collections.singletonList("b"));
    assertEquals(
        Arrays.asList("a", "c"),
        TempUpgradePolicy.candidates(ids, temp, edited, false, true));
    assertTrue(TempUpgradePolicy.candidates(ids, temp, edited, true, true).isEmpty());
    assertTrue(TempUpgradePolicy.candidates(ids, temp, edited, false, false).isEmpty());
    assertEquals("x", TempUpgradePolicy.markKey("  x "));
    assertEquals("", TempUpgradePolicy.markKey(null));
  }

  @Test
  public void concurrentMarksAndClearsDoNotLoseUpdates() throws Exception {
    final FakePrefs prefs = new FakePrefs();
    final int threads = 8, perThread = 150;
    final CountDownLatch start = new CountDownLatch(1);
    final List<Thread> workers = new ArrayList<>();
    for (int t = 0; t < threads; t++) {
      final int id0 = t;
      Thread w =
          new Thread(
              () -> {
                try {
                  start.await();
                } catch (InterruptedException ignored) {
                }
                for (int i = 0; i < perThread; i++) {
                  TempUpgradePolicy.mark(prefs, "id-" + id0 + "-" + i);
                }
              });
      workers.add(w);
      w.start();
    }
    start.countDown();
    for (Thread w : workers) w.join(TimeUnit.SECONDS.toMillis(20));
    assertEquals(threads * perThread, prefs.getStringSet(TempUpgradePolicy.PREF_TEMP, null).size());
    // 지우기와 편집 표시도 같은 잠금으로 안전하게 반영된다.
    for (int i = 0; i < perThread; i++) {
      TempUpgradePolicy.clear(prefs, "id-0-" + i);
      TempUpgradePolicy.markEdited(prefs, "id-1-" + i);
    }
    assertFalse(TempUpgradePolicy.isTemp(prefs, "id-0-0"));
    assertTrue(TempUpgradePolicy.isTemp(prefs, "id-1-0"));
    assertTrue(TempUpgradePolicy.isEdited(prefs, "id-1-0"));
    assertFalse(TempUpgradePolicy.isEdited(prefs, "id-2-0"));
    TempUpgradePolicy.forget(prefs, "id-1-0");
    assertFalse(TempUpgradePolicy.isTemp(prefs, "id-1-0"));
    assertFalse(TempUpgradePolicy.isEdited(prefs, "id-1-0"));
  }

  // 최소한의 메모리 SharedPreferences 로 읽기-수정-저장 경합을 그대로 재현한다.
  static final class FakePrefs implements SharedPreferences {
    final Map<String, Set<String>> sets = new HashMap<>();

    @Override
    public Map<String, ?> getAll() {
      return new HashMap<>(sets);
    }

    @Override
    public String getString(String key, String def) {
      return def;
    }

    @Override
    public Set<String> getStringSet(String key, Set<String> def) {
      Set<String> v = sets.get(key);
      return v == null ? def : new HashSet<>(v);
    }

    @Override
    public int getInt(String key, int def) {
      return def;
    }

    @Override
    public long getLong(String key, long def) {
      return def;
    }

    @Override
    public float getFloat(String key, float def) {
      return def;
    }

    @Override
    public boolean getBoolean(String key, boolean def) {
      return def;
    }

    @Override
    public boolean contains(String key) {
      return sets.containsKey(key);
    }

    @Override
    public Editor edit() {
      return new Editor() {
        final Map<String, Set<String>> pending = new HashMap<>();

        @Override
        public Editor putString(String key, String value) {
          return this;
        }

        @Override
        public Editor putStringSet(String key, Set<String> values) {
          pending.put(key, values == null ? null : new HashSet<>(values));
          return this;
        }

        @Override
        public Editor putInt(String key, int value) {
          return this;
        }

        @Override
        public Editor putLong(String key, long value) {
          return this;
        }

        @Override
        public Editor putFloat(String key, float value) {
          return this;
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
          return this;
        }

        @Override
        public Editor remove(String key) {
          pending.put(key, null);
          return this;
        }

        @Override
        public Editor clear() {
          return this;
        }

        @Override
        public boolean commit() {
          apply();
          return true;
        }

        @Override
        public void apply() {
          for (Map.Entry<String, Set<String>> e : pending.entrySet()) {
            if (e.getValue() == null) sets.remove(e.getKey());
            else sets.put(e.getKey(), e.getValue());
          }
          pending.clear();
        }
      };
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(
        OnSharedPreferenceChangeListener listener) {}

    @Override
    public void unregisterOnSharedPreferenceChangeListener(
        OnSharedPreferenceChangeListener listener) {}
  }
}
