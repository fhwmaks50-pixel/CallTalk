package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppVersionTest {
  @Test
  public void releaseVersionIs122WithCode7() {
    assertEquals(7, BuildConfig.VERSION_CODE);
    assertEquals("1.2.2", BuildConfig.VERSION_NAME);
  }
}
