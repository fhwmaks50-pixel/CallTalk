package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs121WithCode6() {
    assertEquals(6, BuildConfig.VERSION_CODE);
    assertEquals("1.2.1", BuildConfig.VERSION_NAME);
  }
}
