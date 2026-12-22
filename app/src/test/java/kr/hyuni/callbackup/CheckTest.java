package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.net.*;
import java.util.concurrent.ExecutionException;
import org.junit.Test;

public class CheckTest {
  @Test
  public void noSecretLeak() {
    assertFalse(Check.message(new IOException("token secret")).contains("secret"));
  }

  @Test
  public void quota() {
    assertTrue(Check.quota(50000000000L, 10000000000L).contains("40.00"));
    assertTrue(Check.quota(-1, 0).contains("정보 없음"));
  }

  @Test
  public void network() {
    assertTrue(Check.message(new ExecutionException(new UnknownHostException())).contains("주소"));
    assertTrue(Check.message(new SocketTimeoutException()).contains("시간 초과"));
  }

  @Test
  public void permission() {
    assertTrue(Check.message(new IOException("consent")).contains("승인"));
    assertTrue(Check.message(new IOException("HTTP 403")).contains("403"));
  }
}
