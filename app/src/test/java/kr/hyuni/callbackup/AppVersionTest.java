package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs101WithCode2() {
    assertEquals(2, BuildConfig.VERSION_CODE);
    assertEquals("1.0.1", BuildConfig.VERSION_NAME);
  }
}
