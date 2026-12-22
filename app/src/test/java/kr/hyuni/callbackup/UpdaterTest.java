package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

public class UpdaterTest {
  static JSONObject release(String tag, String body, String... assets) throws Exception {
    JSONObject o =
        new JSONObject()
            .put("tag_name", tag)
            .put("body", body)
            .put(
                "html_url",
                "https://github.com/fhwmaks50-pixel/CallTalk/releases/tag/" + tag);
    JSONArray arr = new JSONArray();
    for (String a : assets) {
      arr.put(
          new JSONObject()
              .put("name", a)
              .put(
                  "browser_download_url",
                  "https://github.com/fhwmaks50-pixel/CallTalk/releases/download/"
                      + tag
                      + "/"
                      + a));
    }
    o.put("assets", arr);
    return o;
  }

  @Test
  public void parsesGitHubReleaseWithApkAsset() throws Exception {
    Updater.Release r =
        Updater.parseRelease(
            release(
                "v1.0.1",
                "버그 수정 및 테스트 추가",
                "CallTalk-v1.0.1.apk.sha256",
                "CallTalk-v1.0.1.apk"));
    assertNotNull(r);
    assertEquals("v1.0.1", r.tag);
    assertEquals("1.0.1", r.version);
    assertEquals("버그 수정 및 테스트 추가", r.notes);
    assertEquals(
        "https://github.com/fhwmaks50-pixel/CallTalk/releases/download/v1.0.1/CallTalk-v1.0.1.apk",
        r.apkUrl);
    assertEquals("https://github.com/fhwmaks50-pixel/CallTalk/releases/tag/v1.0.1", r.pageUrl);
  }

  @Test
  public void rejectsDraftPrereleaseAndMissingApk() throws Exception {
    assertNull(Updater.parseRelease(null));
    assertNull(Updater.parseRelease(release("v1.0.1", "").put("draft", true)));
    assertNull(Updater.parseRelease(release("v1.0.1", "").put("prerelease", true)));
    assertNull(Updater.parseRelease(release("v1.0.1", "", "notes.txt")));
    assertNull(Updater.parseRelease(release("nightly", "", "CallTalk.apk")));
    assertNull(Updater.parseRelease(release("", "", "CallTalk.apk")));
    JSONObject badUrl = release("v1.0.1", "", "CallTalk.apk");
    badUrl.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "http://insecure/x.apk");
    assertNull(Updater.parseRelease(badUrl));
  }

  @Test
  public void comparesSemanticVersions() {
    assertTrue(Updater.newer("1.0.1", "1.0.0"));
    assertTrue(Updater.newer("v1.0.1", "1.0.0"));
    assertTrue(Updater.newer("1.10.0", "1.9.9"));
    assertTrue(Updater.newer("2.0", "1.9.9"));
    assertFalse(Updater.newer("1.0.0", "1.0.0"));
    assertFalse(Updater.newer("0.9.9", "1.0.0"));
    assertFalse(Updater.newer("bad", "1.0.0"));
    assertFalse(Updater.newer("1.0.0", ""));
  }

  @Test
  public void normalizesTagVersions() {
    assertEquals("1.2.3", Updater.normalizeVersion("v1.2.3"));
    assertEquals("1.2.3", Updater.normalizeVersion("V1.2.3"));
    assertEquals("1.2.0", Updater.normalizeVersion("1.2"));
    assertEquals("1.0.0", Updater.normalizeVersion(" 1 "));
    assertEquals("", Updater.normalizeVersion(null));
    assertEquals("", Updater.normalizeVersion(""));
    assertEquals("", Updater.normalizeVersion("release-1"));
    assertEquals("", Updater.normalizeVersion("v1..2"));
    assertEquals("", Updater.normalizeVersion("1.2.3-beta"));
    assertEquals("", Updater.normalizeVersion("1.2.3.4"));
  }
}
