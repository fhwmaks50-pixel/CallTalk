package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs126WithCode11() {
    assertEquals(11, BuildConfig.VERSION_CODE);
    assertEquals("1.2.6", BuildConfig.VERSION_NAME);
  }
}
