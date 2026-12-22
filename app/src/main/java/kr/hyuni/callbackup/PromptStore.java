package kr.hyuni.callbackup;

import android.content.*;
import java.util.concurrent.*;
import okhttp3.*;

// Optional read-only prompt rule file. Only a plain GET is sent (no transcripts, audio or keys);
// any missing, offline or broken config silently keeps the cached or built-in defaults.
// By default no remote URL is configured — the app uses its bundled PromptConfig defaults.
// A custom HTTPS URL can be set in the "vault" SharedPreferences key "promptUrl".
final class PromptStore {
  static final String DEFAULT_URL = "";
  static final String PREF_URL = "promptUrl", PREF_JSON = "promptJson", PREF_AT = "promptAt";
  static final ExecutorService IO = Executors.newSingleThreadExecutor();
  static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(6, TimeUnit.SECONDS)
          .readTimeout(10, TimeUnit.SECONDS)
          .callTimeout(15, TimeUnit.SECONDS)
          .build();

  static String url(Context c) {
    String u = c.getSharedPreferences("vault", 0).getString(PREF_URL, DEFAULT_URL);
    return u == null ? "" : u.trim();
  }

  static PromptConfig get(Context c) {
    return PromptConfig.pick(c.getSharedPreferences("vault", 0).getString(PREF_JSON, ""));
  }

  static void refresh(Context c) {
    final Context app = c.getApplicationContext();
    IO.execute(
        () -> {
          try {
            String u = url(app);
            if (u.isEmpty() || !u.startsWith("https://")) return;
            HttpUrl target = HttpUrl.get(u);
            if (!"https".equals(target.scheme())) return;
            try (Response r =
                HTTP.newCall(
                        new Request.Builder()
                            .url(target)
                            .header("Accept", "application/json")
                            .build())
                    .execute()) {
              if (!r.isSuccessful()) return;
              String body = r.body() == null ? "" : r.body().string();
              if (body.length() > 30000) return;
              PromptConfig remote = PromptConfig.parse(body);
              if (remote == null) return;
              SharedPreferences p = app.getSharedPreferences("vault", 0);
              PromptConfig cached = PromptConfig.parse(p.getString(PREF_JSON, ""));
              if (cached != null && !remote.newerThan(cached)) return;
              p.edit()
                  .putString(PREF_JSON, remote.toJson())
                  .putLong(PREF_AT, System.currentTimeMillis())
                  .apply();
            }
          } catch (Exception ignored) {
          }
        });
  }
}
