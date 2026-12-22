package kr.hyuni.callbackup;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.*;

final class ProfileKey {
  private static final int[] COLORS = {0xff8ec7e2, 0xff9dbeeb, 0xffa9b8ea};
  private static final Pattern MOBILE =
      Pattern.compile(
          "(?<![0-9])(?:\\+82[ .-]?(?:\\(0\\))?|0)1[016789][ .-]?\\d{3,4}[ .-]?\\d{4}(?![0-9])");
  final String display, number, key;

  ProfileKey(String input) {
    display = Normalizer.normalize(input.trim(), Normalizer.Form.NFC).replaceAll("\\s+", " ");
    Matcher m = MOBILE.matcher(display);
    String raw = display.matches("\\+?[0-9(). -]+") ? display : m.find() ? m.group() : "";
    String digits = raw.replaceAll("[(). -]", "");
    if (digits.startsWith("+82")) digits = "0" + digits.substring(3).replaceFirst("^0", "");
    number = digits.matches("\\+?\\d{3,15}") ? digits : "";
    key = number.isEmpty() ? "name:" + display.toLowerCase(Locale.ROOT) : "tel:" + number;
  }

  int color() {
    return COLORS[Math.floorMod(key.hashCode(), COLORS.length)];
  }

  String filename() {
    try {
      byte[] bytes =
          MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
      StringBuilder out = new StringBuilder();
      for (byte b : bytes) out.append(Integer.toHexString((b & 255) + 256).substring(1));
      return out + ".png";
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new AssertionError(e);
    }
  }
}
