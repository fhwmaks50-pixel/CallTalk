package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs102WithCode3() {
    assertEquals(3, BuildConfig.VERSION_CODE);
    assertEquals("1.0.2", BuildConfig.VERSION_NAME);
  }
}
