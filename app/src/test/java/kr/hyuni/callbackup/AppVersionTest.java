package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs100WithCode1() {
    assertEquals(1, BuildConfig.VERSION_CODE);
    assertEquals("1.0.0", BuildConfig.VERSION_NAME);
  }
}
