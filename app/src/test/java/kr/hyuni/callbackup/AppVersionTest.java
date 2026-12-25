package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs123WithCode8() {
    assertEquals(8, BuildConfig.VERSION_CODE);
    assertEquals("1.2.3", BuildConfig.VERSION_NAME);
  }
}
