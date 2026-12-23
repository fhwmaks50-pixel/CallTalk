package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import org.json.*;
import org.junit.Test;

public class NetworkTest {
  static Response.Builder reply(Interceptor.Chain c, int code, String data) {
    return new Response.Builder()
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .request(c.request())
        .message("test")
        .body(ResponseBody.create(null, data));
  }

  @Test
  public void tokenRefreshOnUpload() throws Exception {
    AtomicReference<String> token = new AtomicReference<>("old");
    List<String> used = new ArrayList<>();
    OkHttpClient client =
        new OkHttpClient.Builder()
            .addInterceptor(new DriveAuth(token::get, old -> token.set("new"), () -> true))
            .addInterceptor(
                c -> {
                  used.add(c.request().header("Authorization"));
                  assertEquals("PUT", c.request().method());
                  return reply(c, used.size() == 1 ? 401 : 200, "").build();
                })
            .build();
    try (Response r =
        client
            .newCall(
                new Request.Builder()
                    .url("https://www.googleapis.com/upload")
                    .put(RequestBody.create(null, "data"))
                    .build())
            .execute()) {
      assertTrue(r.isSuccessful());
      assertEquals(Arrays.asList("Bearer old", "Bearer new"), used);
    }
  }

  @Test
  public void boundedUnauthorized() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    OkHttpClient client =
        new OkHttpClient.Builder()
            .addInterceptor(new DriveAuth(() -> "expired", x -> {}, () -> true))
            .addInterceptor(
                c -> {
                  calls.incrementAndGet();
                  return reply(c, 401, "").build();
                })
            .build();
    try (Response r =
        client
            .newCall(new Request.Builder().url("https://www.googleapis.com/test").build())
            .execute()) {
      assertEquals(401, r.code());
      assertEquals(2, calls.get());
    }
  }

  @Test
  public void simulatedGemini() throws Exception {
    List<String> paths = new ArrayList<>();
    OkHttpClient client =
        new OkHttpClient.Builder()
            .addInterceptor(new DriveAuth(() -> "secret", x -> fail(), () -> true))
            .addInterceptor(
                c -> {
                  Request req = c.request();
                  assertNull(req.header("Authorization"));
                  String path = req.url().encodedPath();
                  paths.add(path);
                  switch (paths.size()) {
                    case 1:
                      return reply(c, 200, "")
                          .header(
                              "X-Goog-Upload-URL",
                              "https://generativelanguage.googleapis.com/session")
                          .build();
                    case 2:
                      return reply(
                              c,
                              200,
                              "{\"file\":{\"name\":\"files/test\",\"uri\":\"test\",\"state\":\"ACTIVE\"}}")
                          .build();
                    case 3:
                      assertTrue(path.contains("gemini-3-flash-preview:generateContent"));
                      return reply(c, 429, "").build();
                    case 4:
                      assertTrue(path.contains("gemini-3.5-flash-lite:generateContent"));
                      return reply(
                              c,
                              200,
                              "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"[00:01]"
                                  + " 나: 테스트\"}]}}]}")
                          .build();
                    default:
                      assertEquals("DELETE", req.method());
                      return reply(c, 200, "{}").build();
                  }
                })
            .build();
    File f = File.createTempFile("synthetic", ".m4a");
    try {
      assertEquals(
          "요약: 테스트\n" + Transcript.SEPARATOR_LINE + "\n[00:01] 나: 테스트",
          new Gemini(client, "demo").transcribe(f));
      assertEquals(5, paths.size());
    } finally {
      f.delete();
    }
  }

  @Test
  public void releaseParseFiltersNonNewerBuilds() throws Exception {
    // 릴리스 태그(v1.1.0)와 앱의 정식 버전 이름(1.1.0)을 비교한다.
    JSONObject release =
        new JSONObject()
            .put("tag_name", "v1.1.0")
            .put("body", "")
            .put(
                "assets",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put("name", "CallTalk.apk")
                            .put("browser_download_url", "https://example.com/CallTalk.apk")));
    assertNotNull(Updater.parseRelease(release));
    assertFalse(Updater.newer("1.1.0", "1.1.0"));
    assertTrue(Updater.newer("9.9.9", "1.1.0"));
    // 같은 버전(1.1.0)이면 자동 업데이트 안내를 띄우지 않는다.
    assertFalse(Updater.newer("1.1.0", BuildConfig.VERSION_NAME));
  }
}
