package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocalAudioTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void singleCandidateIsReturned() throws Exception {
    File a = tmp.newFile("통화.m4a");
    assertNotNull(LocalAudio.choose(Collections.singletonList(a), -1));
    assertNull(LocalAudio.choose(Collections.<File>emptyList(), -1));
    assertNull(LocalAudio.choose(null, -1));
  }

  @Test
  public void duplicateNamesAreNotLinkedUnlessSizeResolvesToOne() throws Exception {
    File a = new File(tmp.newFolder("folder1"), "통화.m4a");
    File b = new File(tmp.newFolder("folder2"), "통화.m4a");
    assertTrue(a.createNewFile());
    assertTrue(b.createNewFile());
    java.nio.file.Files.write(a.toPath(), new byte[] {1, 2, 3, 4});
    java.nio.file.Files.write(b.toPath(), new byte[] {5, 6});
    // 같은 이름이 여러 폴더에 있으면 자동으로 재생 연결하지 않는다.
    assertNull(LocalAudio.choose(Arrays.asList(a, b), -1));
    // 크기를 알면 정확히 한 후보만 남아 안전하게 연결한다.
    assertEquals(a.getCanonicalPath(), LocalAudio.choose(Arrays.asList(a, b), 4).getCanonicalPath());
    assertEquals(b.getCanonicalPath(), LocalAudio.choose(Arrays.asList(a, b), 2).getCanonicalPath());
    // 크기가 어느 후보와도 다르면 연결하지 않는다.
    assertNull(LocalAudio.choose(Arrays.asList(a, b), 99));
  }
}
