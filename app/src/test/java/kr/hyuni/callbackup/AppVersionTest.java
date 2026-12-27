package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs124WithCode9() {
    assertEquals(9, BuildConfig.VERSION_CODE);
    assertEquals("1.2.4", BuildConfig.VERSION_NAME);
  }
}
