package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs120WithCode5() {
    assertEquals(5, BuildConfig.VERSION_CODE);
    assertEquals("1.2.0", BuildConfig.VERSION_NAME);
  }
}
