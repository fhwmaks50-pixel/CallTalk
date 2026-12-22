package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InboxCacheConcurrencyTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  static List<InboxCache.Item> sample() {
    List<InboxCache.Item> items = new ArrayList<>();
    items.add(new InboxCache.Item("id-1", "통화 a.m4a", "a", "", 10, "v1", 1, "첫 미리보기", 0, "요약"));
    return items;
  }

  @Test
  public void concurrentSavesAndUpdatesDoNotLeaveTempFilesOrCorruptCache() throws Exception {
    File f = new File(tmp.getRoot(), "inbox_cache.json");
    assertTrue(InboxCache.save(f, "me", sample()));
    int threads = 8;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> futures = new ArrayList<>();
    for (int t = 0; t < threads; t++) {
      final int n = t;
      futures.add(
          pool.submit(
              () -> {
                try {
                  start.await();
                  for (int i = 0; i < 30; i++) {
                    if ((n + i) % 2 == 0) InboxCache.save(f, "me", sample());
                    else InboxCache.update(f, "me", "id-1", "v" + (n * 31 + i), 0, "요약", "새 미리보기 " + n);
                  }
                } catch (Exception e) {
                  throw new RuntimeException(e);
                }
                return null;
              }));
    }
    start.countDown();
    for (Future<?> x : futures) x.get(20, TimeUnit.SECONDS);
    pool.shutdownNow();
    // 항상 읽고 쓸 수 있는 온전한 JSON 이고, 남은 임시 파일이 없다.
    List<InboxCache.Item> loaded = InboxCache.load(f, "me");
    assertEquals(1, loaded.size());
    assertEquals("id-1", loaded.get(0).id);
    File[] leftovers = tmp.getRoot().listFiles((d, name) -> name.contains(".tmp"));
    assertTrue(leftovers == null || leftovers.length == 0);
  }
}
