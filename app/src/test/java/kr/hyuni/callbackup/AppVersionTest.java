package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs125WithCode10() {
    assertEquals(10, BuildConfig.VERSION_CODE);
    assertEquals("1.2.5", BuildConfig.VERSION_NAME);
  }
}
