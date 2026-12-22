package kr.hyuni.callbackup;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 대화 목록에서 오른쪽으로 밀었을 때 전화 앱(ACTION_DIAL)에 넘길 번호를 찾는다.
// 1) 상대 제목/파일명에 번호가 있으면 그대로, 2) 없으면 연락처에서 이름으로 조회(권한이 있을 때만).
// CALL_PHONE 권한은 쓰지 않고 tel: 번호만 기본 전화 앱에 띄운다.
final class DialTarget {
  // 010-1234-5678 / 02-123-4567 / +82 10-1234-5678 / +1 415-555-1234 / 1588-1234 같은 번호만 잡는다.
  // 통화 녹음 파일명의 날짜(241031_172354)는 0이나 대표번호 꼴로 시작하지 않아 걸리지 않는다.
  static final Pattern PHONE =
      Pattern.compile(
          "(?<!\\d)(?:"
              + "\\+82[-. ]?0?\\d{1,2}[-. ]?\\d{3,4}[-. ]?\\d{4}"
              + "|\\+\\d{1,3}[-. ]?\\d{1,4}[-. ]?\\d{3,4}[-. ]?\\d{3,4}"
              + "|0\\d{1,2}[-. ]?\\d{3,4}[-. ]?\\d{4}"
              + "|1[5-9]\\d{2}[-. ]?\\d{4}"
              + ")(?!\\d)");

  // 내선 표시(ext, x, 내선)와 그 뒤 숫자는 붙이지 않는다. "010-1234-5678 ext. 9" → "01012345678".
  private static final Pattern EXT =
      Pattern.compile(
          "(?i)\\s*[(\\[]?\\s*(?:ext\\.?|extension|내선|x)\\s*[:.#]?\\s*\\d+\\s*[)\\]]?\\s*$");

  // Extract a dialable number from any text; empty when there is none.
  static String extract(String text) {
    if (text == null) return "";
    Matcher m = PHONE.matcher(text);
    while (m.find()) {
      String n = normalize(m.group());
      if (!n.isEmpty()) return n;
    }
    return "";
  }

  // +82 국가번호는 맨 앞 0으로, 다른 나라 +번호는 +를 그대로 남긴다.
  // 내선 번호는 떼고, 1588-1234 같은 8자리 대표번호도 받아들인다.
  static String normalize(String raw) {
    if (raw == null) return "";
    String s = stripTrailing(raw.trim());
    if (s.isEmpty()) return "";
    boolean plus = s.startsWith("+");
    String digits = s.replaceAll("[^0-9]", "");
    if (digits.isEmpty()) return "";
    if (plus) {
      if (digits.startsWith("82")) {
        if (digits.length() < 4) return "";
        String rest = digits.substring(2);
        if (rest.startsWith("0")) rest = rest.substring(1);
        String local = "0" + rest;
        return validDomestic(local) ? local : "";
      }
      if (digits.length() < 7 || digits.length() > 15) return "";
      return "+" + digits;
    }
    return validDomestic(digits) ? digits : "";
  }

  private static boolean validDomestic(String digits) {
    if (digits == null || digits.isEmpty()) return false;
    // 1588-1234 · 1577-xxxx · 1600-xxxx · 1899-xxxx 같은 한국 대표번호.
    if (digits.matches("1[5-9]\\d{2}\\d{4}")) return true;
    if (!digits.startsWith("0")) return false;
    return digits.length() >= 9 && digits.length() <= 12;
  }

  // 내선과 쉼표·세미콜론 뒤 두 번째 번호는 떼어 낸다.
  static String stripTrailing(String s) {
    if (s == null) return "";
    String out = EXT.matcher(s).replaceFirst("").trim();
    int cut = -1;
    for (int i = 0; i < out.length(); i++) {
      char ch = out.charAt(i);
      if (ch == ',' || ch == ';') {
        cut = i;
        break;
      }
    }
    if (cut > 0) out = out.substring(0, cut).trim();
    return out;
  }

  static String uri(String number) {
    String n = normalize(number);
    return n.isEmpty() ? "" : "tel:" + n;
  }

  // 연락처 한 곳에서 나온 번호 후보(동명이인 구분용 고유 ID 포함).
  static final class Match {
    final long contactId;
    final String name, number;

    Match(long contactId, String name, String number) {
      this.contactId = contactId;
      this.name = name == null ? "" : name;
      this.number = number == null ? "" : number;
    }
  }

  // 이름이 맞는 연락처들의 번호 후보 목록. 정확 일치가 있으면 부분 일치보다 우선한다.
  static List<Match> lookupMatches(Context c, String name) {
    if (c == null || name == null) return new ArrayList<>();
    String clean = Transcript.stripCallPrefix(name).trim();
    if (clean.isEmpty()) return new ArrayList<>();
    String[] cols = {
      ContactsContract.CommonDataKinds.Phone.NUMBER,
      ContactsContract.CommonDataKinds.Phone.TYPE,
      ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
      ContactsContract.CommonDataKinds.Phone.CONTACT_ID
    };
    Uri uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI;
    String exact = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " = ? COLLATE NOCASE";
    String partial = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ? ESCAPE '\\'";
    List<Match> found = queryAll(c, uri, cols, exact, new String[] {clean});
    if (!found.isEmpty()) return found;
    return queryAll(c, uri, cols, partial, new String[] {"%" + escapeLike(clean) + "%"});
  }

  // Looks up the contact's phone number by display name. Returns "" when absent, not allowed,
  // or when the name matches more than one distinct contact (the caller shows a chooser).
  static String lookupContact(Context c, String name) {
    List<Match> matches = lookupMatches(c, name);
    if (matches.isEmpty()) return "";
    Set<Long> ids = new HashSet<>();
    List<String> names = new ArrayList<>(), numbers = new ArrayList<>();
    List<Boolean> mobiles = new ArrayList<>();
    for (Match m : matches) {
      ids.add(m.contactId);
      names.add(m.name);
      numbers.add(m.number);
      mobiles.add(false);
    }
    if (ids.size() > 1) return "";
    return pick(names, numbers, mobiles);
  }

  static List<Match> queryAll(
      Context c, Uri uri, String[] cols, String selection, String[] args) {
    List<Match> out = new ArrayList<>();
    try (Cursor cur = c.getContentResolver().query(uri, cols, selection, args, null)) {
      if (cur == null) return out;
      while (cur.moveToNext()) {
        String num = normalize(cur.getString(0));
        if (num.isEmpty()) continue;
        String nm = cur.getString(2);
        long id = cur.getLong(3);
        out.add(new Match(id, nm, num));
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  // SQL LIKE 에서 특수한 %, _, \ 를 글자 그대로 찾도록 이스케이프한다.
  static String escapeLike(String s) {
    if (s == null) return "";
    return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
  }

  // 이름이 여러 연락처와 겹치면(부분 일치) 엉뚱한 사람에게 전화하지 않도록 빈 값을 돌려준다.
  // 같은 연락처에 번호가 여러 개면 휴대폰 번호를 먼저 고른다.
  static String pick(List<String> names, List<String> numbers, List<Boolean> mobiles) {
    if (numbers == null || numbers.isEmpty()) return "";
    Set<String> distinct = new HashSet<>();
    if (names != null)
      for (String n : names) if (n != null) distinct.add(n.trim().toLowerCase(Locale.ROOT));
    if (distinct.size() > 1) return "";
    String first = "", mobile = "";
    for (int i = 0; i < numbers.size(); i++) {
      String num = numbers.get(i);
      if (num == null || num.isEmpty()) continue;
      if (first.isEmpty()) first = num;
      if (mobiles != null && i < mobiles.size() && Boolean.TRUE.equals(mobiles.get(i))) {
        mobile = num;
        break;
      }
    }
    return !mobile.isEmpty() ? mobile : first;
  }

  private static String query(
      Context c, Uri uri, String[] cols, String selection, String[] args) {
    List<String> names = new ArrayList<>(), numbers = new ArrayList<>();
    List<Boolean> mobiles = new ArrayList<>();
    try (Cursor cur = c.getContentResolver().query(uri, cols, selection, args, null)) {
      if (cur == null) return "";
      while (cur.moveToNext()) {
        String num = normalize(cur.getString(0));
        if (num.isEmpty()) continue;
        names.add(cur.getString(2));
        numbers.add(num);
        mobiles.add(cur.getInt(1) == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE);
      }
    } catch (Exception ignored) {
      return "";
    }
    return pick(names, numbers, mobiles);
  }
}
