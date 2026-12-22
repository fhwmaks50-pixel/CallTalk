package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocalStoreTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void idForIsStablePerPathAndBackwardCompatibleFormat() throws Exception {
    File audio = tmp.newFile("통화 녹음 홍길동_261222_101010.m4a");
    String id = LocalStore.idFor(audio);
    assertTrue(id.startsWith("local:"));
    assertEquals(LocalStore.PREFIX.length() + 20, id.length());
    assertEquals(id, LocalStore.idFor(audio));
    assertTrue(id.substring(6).matches("[0-9a-f]{20}"));
    File other = tmp.newFile("통화 녹음 이수민_261222_111111.m4a");
    assertNotEquals(id, LocalStore.idFor(other));
    assertEquals(LocalStore.PREFIX, LocalStore.idFor(null));
    assertTrue(LocalStore.isLocal(id));
    assertFalse(LocalStore.isLocal("drive-id"));
    assertFalse(LocalStore.isLocal(null));
  }

  @Test
  public void isAudioNameAcceptsRecordingExtensionsOnly() {
    assertTrue(LocalStore.isAudioName("통화 녹음_261222_101010.m4a"));
    assertTrue(LocalStore.isAudioName("VOICE.MP3"));
    assertTrue(LocalStore.isAudioName("call.amr"));
    assertFalse(LocalStore.isAudioName("통화 녹음_261222_101010.txt"));
    assertFalse(LocalStore.isAudioName("noext"));
    assertFalse(LocalStore.isAudioName(null));
  }

  @Test
  public void saveFileWritesAndReplacesAtomically() throws Exception {
    File f = new File(tmp.getRoot(), "a1b2c3.txt");
    assertTrue(LocalStore.saveFile(f, "요약: 첫 정리"));
    assertEquals("요약: 첫 정리", new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    assertTrue(LocalStore.saveFile(f, "요약: 새 정리"));
    assertEquals("요약: 새 정리", new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    // 저장 중 남은 임시 파일이 없어야 한다.
    for (File leftover : tmp.getRoot().listFiles())
      assertFalse(leftover.getName().endsWith(".tmp"));
  }

  @Test
  public void saveFileRejectsMissingParentAndBadTarget() throws Exception {
    assertFalse(LocalStore.saveFile(null, "x"));
    File notDir = tmp.newFile("plain-file");
    File underFile = new File(notDir, "child.txt");
    assertFalse(LocalStore.saveFile(underFile, "x"));
  }

  @Test
  public void concurrentSavesNeverInterleaveOrLeaveTempFiles() throws Exception {
    final File f = new File(tmp.getRoot(), "c0ffee.txt");
    final int threads = 8, rounds = 40;
    final List<String> bodies = new ArrayList<>();
    for (int t = 0; t < threads; t++) {
      StringBuilder sb = new StringBuilder("요약: 쓰레드 " + t + "\n----\n");
      for (int k = 0; k < 200; k++) sb.append("[00:01] 나: 줄 ").append(t).append("-").append(k).append("\n");
      bodies.add(sb.toString());
    }
    final CountDownLatch start = new CountDownLatch(1);
    final List<Thread> workers = new ArrayList<>();
    final boolean[] ok = {true};
    for (int t = 0; t < threads; t++) {
      final int id = t;
      Thread w =
          new Thread(
              () -> {
                try {
                  start.await();
                } catch (InterruptedException ignored) {
                }
                for (int r = 0; r < rounds; r++) {
                  if (!LocalStore.saveFile(f, bodies.get(id))) synchronized (ok) { ok[0] = false; }
                }
              });
      workers.add(w);
      w.start();
    }
    start.countDown();
    for (Thread w : workers) w.join(TimeUnit.SECONDS.toMillis(30));
    assertTrue(ok[0]);
    String finalText = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    assertTrue("결과가 어느 한 쓰레드의 온전한 본문이어야 한다", bodies.contains(finalText));
    for (File leftover : tmp.getRoot().listFiles())
      assertFalse("임시 파일이 남으면 안 된다: " + leftover.getName(), leftover.getName().endsWith(".tmp"));
  }

  @Test
  public void signatureDetectsDifferentRecordingAtSamePath() throws Exception {
    File f = tmp.newFile("same.m4a");
    Files.write(f.toPath(), "first-audio-bytes".getBytes(StandardCharsets.UTF_8));
    String sig1 = LocalStore.signature(f);
    assertTrue(sig1.contains(":"));
    // 같은 경로에 다른 내용이 들어오면 지문이 달라지고 id도 분리된다.
    Files.write(f.toPath(), "second-different-audio-content".getBytes(StandardCharsets.UTF_8));
    f.setLastModified(f.lastModified() + 2000);
    String sig2 = LocalStore.signature(f);
    assertNotEquals(sig1, sig2);
    assertNotEquals(LocalStore.versionedId(f, sig1), LocalStore.versionedId(f, sig2));
    assertTrue(LocalStore.versionedId(f, sig1).startsWith(LocalStore.PREFIX));
    assertEquals("", LocalStore.signature(new File(tmp.getRoot(), "missing.m4a")));
  }

  @Test
  public void audioNameDetectionMatchesBackupFormatsAndStemStripsAnyExtension() {
    assertTrue(LocalStore.isAudioName("통화.wav"));
    assertTrue(LocalStore.isAudioName("통화.MP3"));
    assertTrue(LocalStore.isAudioName("통화.3ga"));
    assertTrue(LocalStore.isAudioName("통화.amr"));
    assertFalse(LocalStore.isAudioName("통화.txt"));
    assertEquals("통화 녹음 홍길동_261222_101010", Transcript.stem("통화 녹음 홍길동_261222_101010.wav"));
    assertEquals("통화 녹음 홍길동_261222_101010", Transcript.stem("통화 녹음 홍길동_261222_101010.m4a.txt"));
    assertEquals("통화 녹음 홍길동_261222_101010", Transcript.stem("통화 녹음 홍길동_261222_101010.3ga"));
  }

}
