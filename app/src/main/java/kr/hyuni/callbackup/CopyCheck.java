package kr.hyuni.callbackup;

import java.security.MessageDigest;
import java.util.Locale;

// 클립보드에 복사된 문자열이 어떤 엔진의 API 키처럼 보이는지 판별한다.
final class CopyCheck {
  static String detect(String clip, String expecting) {
    if (clip == null) return "";
    String s = clip.trim();
    if (s.length() < 20 || s.length() > 200) return "";
    if (s.contains(" ") || s.contains("\n") || s.contains("\r") || s.contains("\t")) return "";
    if (s.startsWith("AIza") && s.length() >= 30) return EngineSettings.GEMINI;
    if (s.startsWith("gsk_") && s.length() >= 30) return EngineSettings.GROQ;
    if (s.startsWith("sk-") && s.length() >= 20) return EngineSettings.OPENAI;
    // Deepgram exposes bare 40-character hex keys, so only match them while its guide is active.
    if (EngineSettings.DEEPGRAM.equals(expecting) && s.matches("[A-Za-z0-9]{32,64}"))
      return EngineSettings.DEEPGRAM;
    return "";
  }

  static boolean looksLikeKey(String clip) {
    return !detect(clip, "").isEmpty();
  }

  static String mask(String key) {
    if (key == null) return "";
    String s = key.trim();
    if (s.isEmpty()) return "";
    if (s.length() <= 10) return s.substring(0, Math.min(3, s.length())) + "…";
    return s.substring(0, Math.min(6, s.length())) + "…" + s.substring(s.length() - 4);
  }

  // Stable short tag so the same clipboard text is not offered twice.
  static String fingerprint(String key) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest((key == null ? "" : key.trim()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder();
      for (byte b : digest) sb.append(Integer.toHexString((b & 255) + 256).substring(1));
      return sb.substring(0, 16);
    } catch (Exception e) {
      return Integer.toHexString(String.valueOf(key).hashCode());
    }
  }

  static String prefix(String engine) {
    String e = engine == null ? "" : engine.toLowerCase(Locale.ROOT);
    if (EngineSettings.GEMINI.equals(e)) return "AIza";
    if (EngineSettings.GROQ.equals(e)) return "gsk_";
    if (EngineSettings.OPENAI.equals(e)) return "sk-";
    return "";
  }
}
