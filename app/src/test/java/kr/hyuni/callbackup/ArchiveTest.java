package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;
import okhttp3.*;
import okio.Buffer;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class ArchiveTest {
  @Rule public TemporaryFolder dir = new TemporaryFolder();
  File f;
  String hash;
  Archive.Proof proof;
  static final long START = 1700000000000L, DUE = START + 7 * 86400000L;

  static byte[] wav(int size, int hz) {
    ByteBuffer b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    b.putInt(0x46464952)
        .putInt(size - 8)
        .putInt(0x45564157)
        .putInt(0x20746d66)
        .putInt(16)
        .putShort((short) 1)
        .putShort((short) 1)
        .putInt(8000)
        .putInt(16000)
        .putShort((short) 2)
        .putShort((short) 16)
        .putInt(0x61746164)
        .putInt(size - 44);
    while (b.remaining() >= 2)
      b.putShort((short) (1000 * Math.sin(2 * Math.PI * hz * b.position() / 16000)));
    return b.array();
  }

  @Before
  public void setup() throws Exception {
    f = dir.newFile("call.wav");
    Files.write(f.toPath(), wav(16044, 440));
    hash = Archive.hash(f, () -> true);
    proof = new Archive.Proof("A", f.getName(), "month", f.length(), f.lastModified(), hash, START);
  }

  Archive.Remote cloud(String id, String sha) {
    return new Archive.Remote(id, f.getName(), "month", f.length(), sha, true);
  }

  boolean remove(long when, Archive.Lookup lookup) throws Exception {
    return Archive.remove(f, proof, 2, 7, when, lookup, () -> true);
  }

  @Test
  public void beforeDeadlineThenDelete() throws Exception {
    assertFalse(remove(DUE - 1, id -> cloud(id, hash)));
    assertTrue(f.exists());
    assertTrue(remove(DUE, id -> cloud(id, hash)));
    assertFalse(f.exists());
  }

  @Test
  public void failedVerificationNeverDeletes() throws Exception {
    for (Archive.Remote bad :
        Arrays.asList(
            cloud("B", hash),
            cloud("A", ""),
            cloud("A", "f".repeat(64)),
            new Archive.Remote("A", f.getName(), "month", f.length() + 1, hash, true),
            new Archive.Remote("A", f.getName(), "month", f.length(), hash, false),
            new Archive.Remote("A", f.getName(), "other", f.length(), hash, true))) {
      assertFalse(remove(DUE, id -> bad));
      assertTrue(f.exists());
    }
  }

  @Test
  public void lostPermissionOrNetwork() throws Exception {
    assertThrows(
        IOException.class,
        () ->
            remove(
                DUE,
                id -> {
                  throw new IOException();
                }));
    assertFalse(Archive.remove(f, proof, 2, 7, DUE, id -> cloud(id, hash), () -> false));
    assertTrue(f.exists());
  }

  @Test
  public void changedDuringRemoteLookupSameLengthAndTime() throws Exception {
    assertFalse(
        remove(
            DUE,
            id -> {
              Files.write(f.toPath(), wav(16044, 880));
              assertTrue(f.setLastModified(proof.modified()));
              return cloud(id, hash);
            }));
    assertTrue(f.exists());
  }

  @Test
  public void collisionAndRetry() throws Exception {
    File second = new File(dir.newFolder(), "call.wav");
    Files.write(second.toPath(), wav(16044, 880));
    assertEquals(f.length(), second.length());
    String h2 = Archive.hash(second, () -> true);
    List<Archive.Remote> list = new ArrayList<>();
    list.add(cloud("A", hash));
    assertNull(Archive.match(list, "call.wav", "month", second.length(), h2, ""));
    list.add(cloud("B", h2));
    assertEquals("B", Archive.match(list, "call.wav", "month", second.length(), h2, "A"));
    assertEquals("A", Archive.match(list, "call.wav", "month", f.length(), hash, "B"));
    assertEquals(2, list.size());
  }

  @Test
  public void missingCloudHashBlocksRetry() throws Exception {
    assertThrows(
        IOException.class,
        () -> Archive.match(List.of(cloud("A", "")), f.getName(), "month", f.length(), hash, ""));
  }

  @Test
  public void overlappingTreesAndClassifications() throws Exception {
    File root = dir.newFolder("Recordings"), nested = new File(root, "voice/today");
    assertTrue(nested.mkdirs());
    String[] names = {
      "a.3gpp", "b.AMR", "c.m4a", "d.awb", "e.OPUS", "f.MP4", "g.3ga", "h.3g2", "i.ogg", "j.aac",
      "k.wav", "l.flac", "m.mp3"
    };
    for (String n : names) Files.copy(f.toPath(), new File(nested, n).toPath());
    for (String n : List.of("Music", "Videos", "음악")) {
      File d = new File(root, n);
      assertTrue(d.mkdir());
      Files.copy(f.toPath(), new File(d, "song.mp3").toPath());
    }
    Files.createSymbolicLink(new File(root, "loop").toPath(), root.toPath());
    assertEquals(
        names.length,
        new RecordingTree().scan(Set.of(root.getPath(), nested.getPath()), Set.of()).size());
    assertFalse(RecordingTree.accept(true, true, false, false, false));
    assertFalse(RecordingTree.accept(true, false, true, false, false));
    assertFalse(RecordingTree.accept(true, false, false, false, true));
    assertTrue(RecordingTree.accept(true, false, false, true, false));
  }

  class Fake implements Transfer.State, Interceptor {
    String url = "";
    int sessions, probes;
    boolean lose, stop, expired;
    ByteArrayOutputStream remote = new ByteArrayOutputStream();

    public String saved() {
      return url;
    }

    public String open() {
      sessions++;
      return "https://www.googleapis.com/session/123";
    }

    public void save(String u) {
      url = u;
    }

    public boolean active() {
      return !stop;
    }

    public void progress(long n) {}

    public String responseId(String body) {
      return body;
    }

    public Response intercept(Chain chain) throws IOException {
      Request q = chain.request();
      String range = q.header("Content-Range");
      if (range.contains("*")) {
        probes++;
        assertEquals("bytes */" + f.length(), range);
      } else {
        Buffer buf = new Buffer();
        q.body().writeTo(buf);
        byte[] part = buf.readByteArray();
        assertEquals(
            "bytes " + remote.size() + "-" + (remote.size() + part.length - 1) + "/" + f.length(),
            range);
        remote.write(part);
        if (lose) {
          lose = false;
          throw new IOException("lost ACK");
        }
      }
      Response.Builder b =
          new Response.Builder()
              .request(q)
              .protocol(Protocol.HTTP_1_1)
              .message("mock")
              .code(expired ? 404 : remote.size() == f.length() ? 200 : 308)
              .body(ResponseBody.create(null, "A"));
      if (remote.size() > 0) b.header("Range", "bytes=0-" + (remote.size() - 1));
      return b.build();
    }

    Transfer restart() {
      return new Transfer(new OkHttpClient.Builder().addInterceptor(this).build(), "mock");
    }
  }

  @Test
  public void interruptedChunkResumesAtServerOffset() throws Exception {
    Files.write(f.toPath(), wav(5 * 1024 * 1024, 400));
    Fake s = new Fake();
    s.lose = true;
    assertThrows(IOException.class, () -> s.restart().send(f, f.length(), "A", s));
    assertEquals(Transfer.CHUNK, s.remote.size());
    s.stop = true;
    assertThrows(InterruptedIOException.class, () -> s.restart().send(f, f.length(), "A", s));
    s.stop = false;
    assertTrue(s.restart().send(f, f.length(), "A", s));
    assertEquals(1, s.probes);
    assertEquals(1, s.sessions);
    assertArrayEquals(Files.readAllBytes(f.toPath()), s.remote.toByteArray());
  }

  @Test
  public void uninterruptedBeyondOldBatchLimit() throws Exception {
    try (RandomAccessFile a = new RandomAccessFile(f, "rw")) {
      a.setLength(32L * 1024 * 1024 + 16384);
    }
    Fake state = new Fake();
    Transfer transfer = state.restart();
    assertTrue(transfer.send(f, f.length(), "A", state));
    assertEquals(0, state.probes);
    assertEquals(1, state.sessions);
    assertArrayEquals(Files.readAllBytes(f.toPath()), state.remote.toByteArray());
    for (int i = 0; i < 12; i++) {
      Files.write(f.toPath(), wav(16044, 440 + i));
      state.url = "";
      state.remote.reset();
      assertTrue(transfer.send(f, f.length(), "A", state));
      assertArrayEquals(Files.readAllBytes(f.toPath()), state.remote.toByteArray());
    }
    assertEquals(13, state.sessions);
  }

  @Test
  public void oneSwitchAndStop() {
    assertTrue(Continuous.allowed(true, 1, 1, false));
    assertFalse(Continuous.allowed(false, 1, 1, false));
    assertFalse(Continuous.allowed(true, 1, 1, true));
  }

  @Test
  public void fastRestartRejectsOldWorker() {
    assertFalse(Continuous.allowed(true, 3, 1, false));
    assertFalse(Continuous.allowed(true, 3, -1, false));
    assertTrue(Continuous.allowed(true, 3, 3, false));
  }

  @Test
  public void switchingOffDuringVerificationKeepsOriginal() throws Exception {
    boolean[] on = {true};
    assertThrows(
        InterruptedIOException.class,
        () ->
            Archive.remove(
                f,
                proof,
                1,
                7,
                START,
                id -> {
                  on[0] = false;
                  return cloud(id, hash);
                },
                () -> on[0]));
    assertTrue(f.exists());
  }

  @Test
  public void progressAndRetry() {
    assertEquals(0, Continuous.percent(0, 0));
    assertEquals(50, Continuous.percent(5514, 11028));
    assertEquals(100, Continuous.percent(11028, 11028));
    assertTrue(Continuous.retryable("HTTP 429"));
    assertTrue(Continuous.retryable("HTTP 503"));
    assertFalse(Continuous.retryable("media"));
  }

  @Test
  public void instantMustVerifyEvenOldRecordings() throws Exception {
    assertFalse(Archive.remove(f, proof, 1, 7, START, id -> cloud(id, ""), () -> true));
    assertTrue(f.exists());
    assertTrue(Archive.remove(f, proof, 1, 7, START, id -> cloud(id, hash), () -> true));
    assertFalse(f.exists());
  }

  @Test
  public void finalResponseLostNoSecondUpload() throws Exception {
    Fake s = new Fake();
    s.lose = true;
    assertThrows(IOException.class, () -> s.restart().send(f, f.length(), "A", s));
    assertTrue(s.restart().send(f, f.length(), "A", s));
    assertEquals(f.length(), s.remote.size());
    assertEquals(1, s.sessions);
  }

  @Test
  public void expiredSessionClearedOriginalKept() throws Exception {
    Fake s = new Fake();
    s.url = s.open();
    s.expired = true;
    assertThrows(IOException.class, () -> s.restart().send(f, f.length(), "A", s));
    assertEquals("", s.url);
    assertTrue(f.exists());
  }

  @Test
  public void legacyPolicyAndNewRecordings() {
    assertEquals(2, Rules.mode(1, 10, 10));
    assertEquals(7, Rules.days(1, 1, 10, 10));
    assertEquals(0, Rules.mode(0, 10, 10));
    assertEquals(14, Rules.days(2, 14, 10, 10));
    assertEquals(1, Rules.mode(1, 11, 10));
  }

  @Test
  public void exactIdOnUpload() throws Exception {
    Fake s = new Fake();
    assertThrows(IOException.class, () -> s.restart().send(f, f.length(), "wrong", s));
    assertTrue(f.exists());
  }

  @Test
  public void invalidRangeAndUnknownChecksum() throws Exception {
    assertThrows(IOException.class, () -> Transfer.offset("bytes=5-90"));
    assertFalse(Rules.verified("A", "A", 5, 5, "z".repeat(64), "z".repeat(64)));
    assertFalse(Rules.verified("A", "A", 5, 5, hash, null));
  }

  @Test
  public void indexedVoiceWithVendorExtension() throws Exception {
    File root = dir.newFolder("Recordings");
    Files.copy(f.toPath(), new File(root, "voice.vendor").toPath());
    Files.copy(f.toPath(), new File(root, "unrelated.bin").toPath());
    RecordingTree tree = new RecordingTree();
    tree.extraAudio = file -> file.getName().equals("voice.vendor");
    assertEquals(1, tree.scan(Set.of(root.getPath()), Set.of()).size());
  }

  @Test
  public void h09ImportBeforeChunkCancelsWithoutSendingAudio() throws Exception {
    Fake state = new Fake() {
      @Override public void beforeSend() { stop = true; }
    };
    assertThrows(java.io.InterruptedIOException.class, () -> state.restart().send(f, f.length(), "A", state));
    assertEquals(0, state.remote.size());
    assertTrue(f.isFile());
  }

  @Test
  public void h09ImportDuringVerificationRetainsOriginal() throws Exception {
    java.util.concurrent.atomic.AtomicBoolean allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
    assertThrows(IOException.class, () -> Archive.remove(f, proof, 1, 7, START, id -> {
      allowed.set(false);
      return cloud(id, hash);
    }, allowed::get));
    assertTrue(f.isFile());
  }

  @Test
  public void h10ResumeRefusesNewlySharedMonthBeforeProbe() throws Exception {
    Fake state = new Fake() {
      @Override public void beforeSend() throws IOException { throw new IOException("shared"); }
    };
    state.url = state.open();
    assertThrows(IOException.class, () -> state.restart().send(f, f.length(), "A", state));
    assertEquals(0, state.probes);
    assertEquals(0, state.remote.size());
  }
}
