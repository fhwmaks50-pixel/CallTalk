package kr.hyuni.callbackup;

import org.json.*;

// Drive 폴더 권한 목록에서 '나 외의 사람/공개'와 공유됐는지 판별한다(순수 자바).
final class ShareCheck {
  static boolean sharedWithOthers(JSONArray permissions, String myEmail) {
    if (permissions == null) return false;
    String me = myEmail == null ? "" : myEmail.trim().toLowerCase(java.util.Locale.ROOT);
    for (int i = 0; i < permissions.length(); i++) {
      JSONObject p = permissions.optJSONObject(i);
      if (p == null) continue;
      String type = p.optString("type", "");
      String role = p.optString("role", "");
      String email = p.optString("emailAddress", "").trim().toLowerCase(java.util.Locale.ROOT);
      if ("owner".equals(role)) continue;
      if ("anyone".equals(type) || "domain".equals(type)) return true;
      if ("user".equals(type) || "group".equals(type)) {
        if (email.isEmpty() || !email.equals(me)) return true;
      }
    }
    return false;
  }

  static boolean isOwn(JSONObject permission, String account) {
    return account != null && !account.isEmpty() && "user".equals(permission.optString("type"))
        && account.equalsIgnoreCase(permission.optString("emailAddress"))
        && !permission.optString("role").isEmpty();
  }
}
