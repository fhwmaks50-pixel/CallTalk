package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TranscriptStoreTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  static final String V1 = "a".repeat(64);
  static final String V2 = "b".repeat(64);

  File filesDir() {
    return new File(tmp.getRoot(), "files");
  }

  File cacheDir() {
    return new File(tmp.getRoot(), "cache");
  }

  static byte[] utf8(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  @Test
  public void validVersionNeeds64Hex() {
    assertTrue(TranscriptStore.validVersion(V1));
    assertTrue(TranscriptStore.validVersion("0123456789ABCDEF".repeat(4)));
    assertFalse(TranscriptStore.validVersion(""));
    assertFalse(TranscriptStore.validVersion(null));
    assertFalse(TranscriptStore.validVersion("a".repeat(63)));
    assertFalse(TranscriptStore.validVersion("g".repeat(64)));
    // 경로 구분자가 섞인 값은 버전으로 받지 않는다.
    assertFalse(TranscriptStore.validVersion("../".repeat(16) + "abcd"));
  }

  @Test
  public void saveWritesPermanentAtomicallyAndReadsBack() throws Exception {
    byte[] body = utf8("요약: 테스트\n---\n[00:01] 나: 안녕");
    assertTrue(TranscriptStore.save(filesDir(), V1, body));
    File f = TranscriptStore.permanent(filesDir(), V1);
    assertTrue(f.isFile());
    assertEquals("preview-" + V1, f.getName());
    assertEquals("transcripts", f.getParentFile().getName());
    assertArrayEquals(body, Files.readAllBytes(f.toPath()));
    assertEquals(new String(body, StandardCharsets.UTF_8), TranscriptStore.read(filesDir(), cacheDir(), V1));
    assertTrue(TranscriptStore.hasPermanent(filesDir(), V1));
    // 임시 파일(.tmp)이 남지 않는다.
    File[] left = TranscriptStore.dir(filesDir()).listFiles();
    assertNotNull(left);
    for (File x : left) assertFalse(x.getName().endsWith(".tmp"));
  }

  @Test
  public void rejectsInvalidVersionAndOversizedBody() {
    assertFalse(TranscriptStore.save(filesDir(), "not-a-version", utf8("x")));
    assertFalse(TranscriptStore.save(filesDir(), V1, new byte[(int) TranscriptStore.MAX_BYTES + 1]));
    assertFalse(TranscriptStore.hasPermanent(filesDir(), "not-a-version"));
    assertNull(TranscriptStore.read(filesDir(), cacheDir(), "not-a-version"));
  }

  @Test
  public void readsLegacyCacheWhenPermanentMissing() {
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), V1, utf8("예전 캐시")));
    assertEquals("예전 캐시", TranscriptStore.read(filesDir(), cacheDir(), V1));
    assertFalse(TranscriptStore.hasPermanent(filesDir(), V1));
    File found = TranscriptStore.find(filesDir(), cacheDir(), V1);
    assertNotNull(found);
    assertEquals(cacheDir().getAbsolutePath(), found.getParentFile().getAbsolutePath());
  }

  @Test
  public void prefersPermanentOverLegacy() {
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), V1, utf8("예전 내용")));
    assertTrue(TranscriptStore.save(filesDir(), V1, utf8("새 영구 내용")));
    assertEquals("새 영구 내용", TranscriptStore.read(filesDir(), cacheDir(), V1));
    assertEquals(TranscriptStore.dir(filesDir()), TranscriptStore.find(filesDir(), cacheDir(), V1).getParentFile());
  }

  @Test
  public void promoteMovesLegacyIntoPermanentWithoutNetwork() {
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), V1, utf8("승격 대상")));
    assertTrue(TranscriptStore.promote(filesDir(), cacheDir(), V1));
    assertTrue(TranscriptStore.hasPermanent(filesDir(), V1));
    assertEquals("승격 대상", TranscriptStore.read(filesDir(), cacheDir(), V1));
    // 이미 영구 저장소에 있으면 promote 는 그대로 true.
    assertTrue(TranscriptStore.promote(filesDir(), cacheDir(), V1));
    // cacheDir 에도 없는 버전은 승격하지 않는다.
    assertFalse(TranscriptStore.promote(filesDir(), cacheDir(), V2));
  }

  @Test
  public void multiVersionLegacyPromotesAll() {
    // InboxActivity.read 와 같은 경로: 영구 → 예전 캐시 → 없음(null).
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), V2, utf8("둘째")));
    assertTrue(TranscriptStore.save(filesDir(), V1, utf8("첫째")));
    assertTrue(TranscriptStore.promote(filesDir(), cacheDir(), V2));
    assertEquals("첫째", TranscriptStore.read(filesDir(), cacheDir(), V1));
    assertEquals("둘째", TranscriptStore.read(filesDir(), cacheDir(), V2));
    assertNull(TranscriptStore.read(filesDir(), cacheDir(), "c".repeat(64)));
  }

  @Test
  public void versionsListsOnlyPermanentPreviewFiles() throws Exception {
    assertTrue(TranscriptStore.save(filesDir(), V1, utf8("one")));
    assertTrue(TranscriptStore.save(filesDir(), V2, utf8("two")));
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), "c".repeat(64), utf8("legacy only")));
    // 잡파일은 목록에 넣지 않는다.
    Files.write(new File(TranscriptStore.dir(filesDir()), "note.txt").toPath(), utf8("etc"));
    Set<String> versions = TranscriptStore.versions(filesDir());
    assertEquals(2, versions.size());
    assertTrue(versions.contains(V1));
    assertTrue(versions.contains(V2));
    assertFalse(versions.contains("c".repeat(64)));
  }

  @Test
  public void deleteRemovesPermanentAndLegacyOnlyForThatVersion() {
    assertTrue(TranscriptStore.save(filesDir(), V1, utf8("지울 것")));
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), V1, utf8("지울 것(캐시)")));
    assertTrue(TranscriptStore.save(filesDir(), V2, utf8("남길 것")));

    assertTrue(TranscriptStore.delete(filesDir(), cacheDir(), V1));
    assertFalse(TranscriptStore.hasPermanent(filesDir(), V1));
    assertFalse(TranscriptStore.legacy(cacheDir(), V1).exists());
    assertNull(TranscriptStore.read(filesDir(), cacheDir(), V1));
    // 다른 버전은 그대로.
    assertTrue(TranscriptStore.hasPermanent(filesDir(), V2));
    assertEquals("남길 것", TranscriptStore.read(filesDir(), cacheDir(), V2));
    // 이미 지운 버전·잘못된 버전은 false.
    assertFalse(TranscriptStore.delete(filesDir(), cacheDir(), V1));
    assertFalse(TranscriptStore.delete(filesDir(), cacheDir(), "bad"));
  }

  @Test
  public void deleteWaitsForSameFileLockAsWrite() throws Exception {
    assertTrue(TranscriptStore.save(filesDir(), V1, utf8("지울 것")));
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), V1, utf8("지울 것(캐시)")));
    File target = TranscriptStore.permanent(filesDir(), V1);
    ExecutorService ex = Executors.newSingleThreadExecutor();
    try {
      CountDownLatch started = new CountDownLatch(1);
      Future<Boolean> f;
      synchronized (TranscriptStore.lockFor(target)) {
        f =
            ex.submit(
                () -> {
                  started.countDown();
                  return TranscriptStore.delete(filesDir(), cacheDir(), V1);
                });
        assertTrue(started.await(2, TimeUnit.SECONDS));
        Thread.sleep(150);
        assertFalse("파일 락을 잡고 있는 동안 delete 가 먼저 끝나면 안 된다", f.isDone());
        assertTrue(target.isFile());
      }
      assertTrue("락을 놓으면 delete 가 이어서 파일을 지운다", f.get(2, TimeUnit.SECONDS));
      assertFalse(target.exists());
      assertFalse(TranscriptStore.legacy(cacheDir(), V1).exists());
    } finally {
      ex.shutdownNow();
    }
  }

  @Test
  public void gcRemovesOnlyStaleUnkeptPreviewsAndTemps() throws Exception {
    long now = 1_700_000_000_000L;
    long stalePreview = 10 * 60_000L, staleTmp = 60 * 60_000L;
    String keepV = V1, oldV = V2, freshV = "c".repeat(64);
    assertTrue(TranscriptStore.save(filesDir(), keepV, utf8("keep")));
    assertTrue(TranscriptStore.save(filesDir(), oldV, utf8("old")));
    assertTrue(TranscriptStore.save(filesDir(), freshV, utf8("fresh")));
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), keepV, utf8("keep-legacy")));
    assertTrue(TranscriptStore.saveLegacy(cacheDir(), oldV, utf8("old-legacy")));
    File keepFile = TranscriptStore.permanent(filesDir(), keepV);
    File oldFile = TranscriptStore.permanent(filesDir(), oldV);
    File freshFile = TranscriptStore.permanent(filesDir(), freshV);
    File legacyKeep = TranscriptStore.legacy(cacheDir(), keepV);
    File legacyOld = TranscriptStore.legacy(cacheDir(), oldV);
    assertTrue(keepFile.setLastModified(now - 2 * stalePreview));
    assertTrue(oldFile.setLastModified(now - 2 * stalePreview));
    assertTrue(freshFile.setLastModified(now - stalePreview / 2));
    assertTrue(legacyKeep.setLastModified(now - 2 * stalePreview));
    assertTrue(legacyOld.setLastModified(now - 2 * stalePreview));
    File tmpDir = TranscriptStore.dir(filesDir());
    File oldTmp = new File(tmpDir, "preview-x.abcd.tmp");
    File newTmp = new File(tmpDir, "preview-y.efgh.tmp");
    Files.write(oldTmp.toPath(), utf8("t"));
    Files.write(newTmp.toPath(), utf8("t"));
    assertTrue(oldTmp.setLastModified(now - 2 * staleTmp));
    assertTrue(newTmp.setLastModified(now - staleTmp / 2));
    File other = new File(tmpDir, "note.txt");
    Files.write(other.toPath(), utf8("n"));
    assertTrue(other.setLastModified(now - 100 * staleTmp));

    Set<String> keep = new HashSet<>(Collections.singletonList(keepV));
    int removed = TranscriptStore.gc(filesDir(), cacheDir(), keep, now, stalePreview, staleTmp);
    assertEquals(3, removed); // 오래된 영구 미리보기·오래된 예전 캐시 미리보기·오래된 tmp
    assertTrue(keepFile.exists());
    assertTrue(freshFile.exists());
    assertFalse(oldFile.exists());
    assertTrue(legacyKeep.exists());
    assertFalse(legacyOld.exists());
    assertFalse(oldTmp.exists());
    assertTrue(newTmp.exists());
    assertTrue(other.exists());

    // keep 집합이 비어 있으면 아무것도 지우지 않는다(목록을 못 읽은 상태 보호).
    assertEquals(
        0,
        TranscriptStore.gc(
            filesDir(), cacheDir(), Collections.emptySet(), now + 10 * staleTmp, stalePreview, staleTmp));
    assertTrue(keepFile.exists());
    assertTrue(other.exists());
    // 시간이 더 지나면 그때는 keep 에 없는 신선했던 파일과 새 tmp 도 정리된다.
    assertEquals(
        2,
        TranscriptStore.gc(
            filesDir(), cacheDir(), keep, now + 10 * staleTmp, stalePreview, staleTmp));
    assertFalse(freshFile.exists());
    assertFalse(newTmp.exists());
    assertTrue(keepFile.exists());
    assertTrue(legacyKeep.exists());
    assertTrue(other.exists());
  }
}
