package kr.hyuni.callbackup;

import java.io.*;
import java.net.*;

final class Check {
  static String message(Throwable e) {
    while (e instanceof java.util.concurrent.ExecutionException && e.getCause() != null)
      e = e.getCause();
    if (e instanceof java.util.concurrent.TimeoutException || e instanceof SocketTimeoutException)
      return "연결 시간 초과";
    if (e instanceof UnknownHostException) return "서버 주소 조회 실패 · 네트워크 확인";
    if (e instanceof javax.net.ssl.SSLException) return "보안 연결 실패 · 날짜와 네트워크 확인";
    if (e instanceof ConnectException) return "서버 연결 실패";
    String reason = String.valueOf(e.getMessage());
    if (reason.equals("login")) return "계정 로그인 필요";
    if (reason.equals("consent")) return "Drive 연결 점검을 눌러 권한 승인";
    if (reason.equals("authEmpty")) return "인증 정보 없음 · 연결 점검 필요";

    if (reason.equals("HTTP 403")) return "403 · Drive API 활성화 및 접근 권한 확인";
    if (reason.equals("HTTP 401")) return "401 · 로그인 만료";
    if (reason.matches("HTTP [0-9]{3}")) return reason;
    if (e instanceof IOException) return "통신 또는 입출력 실패";
    return e.getClass().getSimpleName();
  }

  static String quota(long limit, long used) {
    if (limit < 0 || used < 0) return "연결 정상 · 용량 정보 없음";
    return String.format(
        java.util.Locale.KOREA, "연결 정상 · 남은 용량 %.2f GB", Math.max(0L, limit - used) / 1e9);
  }
}
