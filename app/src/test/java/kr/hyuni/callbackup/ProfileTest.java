package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ProfileTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void normalizedPhone() {
    ProfileKey local = new ProfileKey("010-1234-5678");
    assertEquals(local.filename(), new ProfileKey("+82 10 1234 5678").filename());
    assertEquals(local.filename(), new ProfileKey("친구 (010-1234-5678)").filename());
    assertEquals(local.color(), new ProfileKey("01012345678").color());
    assertEquals("0212345678", new ProfileKey("02-1234-5678").number);
  }

  @Test
  public void sameCallerAcrossRecordings() {
    ProfileKey a = new ProfileKey(Transcript.contact("통화 녹음 김 테스트_261220_190001.txt"));
    ProfileKey b = new ProfileKey(Transcript.contact("통화 녹음 김  테스트_261221_214500.m4a.txt"));
    assertEquals(a.filename(), b.filename());
    assertEquals("", a.number);
    assertNotEquals(a.filename(), new ProfileKey("김").filename());
  }

  @Test
  public void onlyRequestedColors() {
    Set<Integer> colors = new HashSet<>();
    for (int i = 0; i < 100; i++) colors.add(new ProfileKey("상대" + i).color());
    assertEquals(Set.of(0xff8ec7e2, 0xff9dbeeb, 0xffa9b8ea), colors);
  }

  @Test
  public void privateFilename() {
    assertTrue(new ProfileKey("../../test/서울").filename().matches("[a-f0-9]{64}\\.png"));
  }

  @Test
  public void persistReplaceAndReset() throws Exception {
    ProfileKey one = new ProfileKey("가"), two = new ProfileKey("나");
    PortraitStore store = new PortraitStore(tmp.getRoot());
    store.replace(
        one,
        out -> {
          out.write(1);
          return true;
        });
    store.replace(
        two,
        out -> {
          out.write(2);
          return true;
        });
    store = new PortraitStore(tmp.getRoot());
    assertArrayEquals(new byte[] {1}, Files.readAllBytes(store.file(one).toPath()));
    store.replace(
        one,
        out -> {
          out.write(3);
          return true;
        });
    assertArrayEquals(new byte[] {3}, Files.readAllBytes(store.file(one).toPath()));
    store.reset(one);
    assertFalse(store.file(one).exists());
    assertArrayEquals(new byte[] {2}, Files.readAllBytes(store.file(two).toPath()));
  }

  @Test
  public void failureKeepsOriginal() throws Exception {
    ProfileKey k = new ProfileKey("가");
    PortraitStore s = new PortraitStore(tmp.getRoot());
    s.replace(
        k,
        out -> {
          out.write(1);
          return true;
        });
    assertThrows(
        IOException.class,
        () ->
            s.replace(
                k,
                out -> {
                  out.write(2);
                  throw new IOException();
                }));
    assertThrows(IOException.class, () -> s.replace(k, out -> false));
    assertArrayEquals(new byte[] {1}, Files.readAllBytes(s.file(k).toPath()));
    assertEquals(1, s.file(k).getParentFile().list().length);
  }
}
