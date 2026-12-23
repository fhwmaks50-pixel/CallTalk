package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ContextPendingConcurrencyTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static List<ContextCorrect.Change> changes(int n) {
    List<ContextCorrect.Change> list = new ArrayList<>();
    list.add(new ContextCorrect.Change("원문 " + n, "고친문 " + n, "오타", true));
    return list;
  }

  private void assertNoTempFiles() {
    File[] files = tmp.getRoot().listFiles();
    if (files == null) return;
    for (File f : files) assertFalse("남은 임시 파일: " + f.getName(), f.getName().endsWith(".tmp"));
  }

  @Test
  public void concurrentAddsAreSerializedWithoutCorruption() throws Exception {
    final File f = new File(tmp.getRoot(), ContextPending.FILE);
    final int threads = 8, per = 10;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    final CountDownLatch start = new CountDownLatch(1);
    final AtomicInteger ok = new AtomicInteger();
    List<Future<?>> futures = new ArrayList<>();
    for (int t = 0; t < threads; t++) {
      final int tid = t;
      futures.add(
          pool.submit(
              () -> {
                try {
                  start.await();
                  for (int i = 0; i < per; i++) {
                    String id = "call-" + tid + "-" + i;
                    if (ContextPending.add(f, id, "제목", changes(tid * per + i), 1000L + i)) {
                      ok.incrementAndGet();
                    }
                  }
                } catch (Exception e) {
                  throw new RuntimeException(e);
                }
              }));
    }
    start.countDown();
    for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
    pool.shutdownNow();

    assertEquals(threads * per, ok.get());
    // MAX(60)를 넘으면 오래된 항목부터 버려지지만, 읽었을 때 항목 수는 상한 이하이고 JSON 은 유효하다.
    List<ContextPending.Item> items = ContextPending.load(f);
    assertTrue(items.size() > 0 && items.size() <= ContextPending.MAX);
    assertEquals(ContextPending.MAX, items.size());
    for (ContextPending.Item it : items) {
      assertFalse(it.id.isEmpty());
      assertFalse(it.before.isEmpty());
      assertFalse(it.after.isEmpty());
    }
    assertNoTempFiles();
  }

  @Test
  public void concurrentSaveUsesUniqueTempFiles() throws Exception {
    final File f = new File(tmp.getRoot(), ContextPending.FILE);
    ExecutorService pool = Executors.newFixedThreadPool(8);
    final CountDownLatch start = new CountDownLatch(1);
    List<Future<Boolean>> futures = new ArrayList<>();
    for (int t = 0; t < 8; t++) {
      final int tid = t;
      futures.add(
          pool.submit(
              () -> {
                boolean all = true;
                start.await();
                for (int i = 0; i < 25; i++) {
                  List<ContextPending.Item> items =
                      Collections.singletonList(
                          new ContextPending.Item("id-" + tid, "제목", "원문", "고친문", "이유", i));
                  all &= ContextPending.save(f, items);
                }
                return all;
              }));
    }
    start.countDown();
    for (Future<Boolean> future : futures) assertTrue(future.get(30, TimeUnit.SECONDS));
    pool.shutdownNow();

    // 어느 스레드가 마지막에 썼든 파일은 손상되지 않은 유효한 JSON 이어야 한다.
    List<ContextPending.Item> loaded = ContextPending.load(f);
    assertEquals(1, loaded.size());
    assertTrue(loaded.get(0).id.startsWith("id-"));
    assertNoTempFiles();
  }
}
