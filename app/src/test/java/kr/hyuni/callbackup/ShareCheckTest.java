package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class ShareCheckTest {
  @Test
  public void privateFolderOwnedByMeIsNotShared() throws Exception {
    JSONArray p =
        new JSONArray()
            .put(new JSONObject().put("type", "user").put("role", "owner").put("emailAddress", "me@gmail.com"));
    assertFalse(ShareCheck.sharedWithOthers(p, "me@gmail.com"));
    assertFalse(ShareCheck.sharedWithOthers(new JSONArray(), "me@gmail.com"));
    assertFalse(ShareCheck.sharedWithOthers(null, "me@gmail.com"));
  }

  @Test
  public void anyoneDomainOrOtherUserCountsAsShared() throws Exception {
    assertTrue(
        ShareCheck.sharedWithOthers(
            new JSONArray()
                .put(new JSONObject().put("type", "user").put("role", "owner"))
                .put(new JSONObject().put("type", "anyone").put("role", "reader")),
            "me@gmail.com"));
    assertTrue(
        ShareCheck.sharedWithOthers(
            new JSONArray()
                .put(new JSONObject().put("type", "user").put("role", "owner"))
                .put(new JSONObject().put("type", "domain").put("role", "reader")),
            "me@gmail.com"));
    assertTrue(
        ShareCheck.sharedWithOthers(
            new JSONArray()
                .put(new JSONObject().put("type", "user").put("role", "writer").put("emailAddress", "other@gmail.com")),
            "me@gmail.com"));
    assertTrue(
        ShareCheck.sharedWithOthers(
            new JSONArray().put(new JSONObject().put("type", "group").put("role", "reader")),
            "me@gmail.com"));
  }

  @Test
  public void sameOwnerListedAgainIsNotShared() throws Exception {
    assertFalse(
        ShareCheck.sharedWithOthers(
            new JSONArray()
                .put(new JSONObject().put("type", "user").put("role", "owner").put("emailAddress", "ME@gmail.com"))
                .put(new JSONObject().put("type", "user").put("role", "reader").put("emailAddress", "me@gmail.com")),
            "me@gmail.com"));
  }
}
