package kr.hyuni.callbackup;

import java.util.*;

// 저장 경로를 사용자에게 익숙한 '내 파일 › Recordings › Call' 모양으로 바꾼다.
final class PathFormat {
  static final String ROOT = "내 파일";
  static final String NONE = "(없음)";

  static String friendly(String path) {
    if (path == null) return "";
    String p = path.trim();
    if (p.isEmpty()) return "";
    String rel = p;
    String card = "";
    for (String base : new String[] {"/storage/emulated/0", "/sdcard", "/storage/self/primary"}) {
      if (rel.equals(base)) {
        rel = "";
        break;
      }
      if (rel.startsWith(base + "/")) {
        rel = rel.substring(base.length() + 1);
        break;
      }
    }
    if (rel.startsWith("/storage/")) {
      // Removable card: /storage/ABCD-1234/Recordings/Call -> 내 파일 › ABCD-1234 › Recordings › Call
      String[] seg = rel.split("/");
      if (seg.length >= 3) {
        card = seg[2];
        rel = String.join("/", Arrays.copyOfRange(seg, 3, seg.length));
      }
    }
    if (rel.startsWith("/")) rel = rel.substring(1);
    StringBuilder sb = new StringBuilder(ROOT);
    if (!card.isEmpty()) sb.append(" › ").append(card);
    for (String part : rel.split("/")) {
      if (!part.isEmpty()) sb.append(" › ").append(part);
    }
    return sb.toString();
  }

  // 없는 기본 폴더는 '(없음)'을 붙여 한 줄로 접어 보여 준다.
  static String friendly(String path, boolean exists) {
    String s = friendly(path);
    return s.isEmpty() || exists ? s : s + " " + NONE;
  }

  static String folderState(boolean exists, boolean readable) {
    if (!exists) return "폴더 없음";
    if (!readable) return "권한 확인";
    return "접근 가능";
  }
}
