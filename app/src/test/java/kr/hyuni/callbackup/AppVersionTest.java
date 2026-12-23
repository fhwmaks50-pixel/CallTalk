package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs110WithCode4() {
    assertEquals(4, BuildConfig.VERSION_CODE);
    assertEquals("1.1.0", BuildConfig.VERSION_NAME);
  }
}
