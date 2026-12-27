package kr.hyuni.callbackup;

import java.io.*;
import java.util.regex.*;
import okhttp3.*;

final class Transfer {
  static final int CHUNK = 2 * 1024 * 1024;

  interface State {
    String saved();

    String open() throws Exception;

    void save(String url) throws Exception;

    boolean active();

    default void beforeSend() throws Exception {}

    void progress(long bytes);

    String responseId(String json) throws Exception;
  }

  final OkHttpClient http;
  final String token;

  Transfer(OkHttpClient http, String token) {
    this.http = http;
    this.token = token;
  }

  static long offset(String range) throws IOException {
    if (range == null) return 0;
    Matcher m = Pattern.compile("bytes=0-([0-9]+)").matcher(range);
    if (!m.matches()) throw new IOException("range");
    return Long.parseLong(m.group(1)) + 1;
  }

  // A saved URI is always probed first. Never infer the acknowledged offset from bytes written.
  boolean send(File f, long size, String id, State state) throws Exception {
    String url = state.saved();
    boolean probe = !url.isEmpty();
    if (!probe) {
      if (!state.active()) throw new InterruptedIOException();
      url = state.open();
      if (url == null || url.isEmpty()) throw new IOException("session");
      state.save(url);
    }
    HttpUrl target = HttpUrl.get(url);
    if (!target.isHttps() || !target.host().equals("www.googleapis.com") || target.port() != 443)
      throw new IOException("session");
    long start = 0;
    try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
      while (true) {
        if (!state.active() || in.length() != size) throw new InterruptedIOException();
        int n = probe ? 0 : (int) Math.min(CHUNK, size - start);
        if (!probe && n < size - start) n -= n % 262144;
        if (!probe && n <= 0) throw new IOException("range");
        byte[] data = new byte[n];
        if (!probe) {
          in.seek(start);
          in.readFully(data);
        }
        String range = probe ? "*" : start + "-" + (start + n - 1);
        Request req =
            new Request.Builder()
                .url(target)
                .header("Authorization", "Bearer " + token)
                .header("Content-Range", "bytes " + range + "/" + size)
                .put(RequestBody.create(null, data))
                .build();
        state.beforeSend();
        if (!state.active()) throw new InterruptedIOException();
        try (Response r = http.newCall(req).execute()) {
          int code = r.code();
          if (code == 200 || code == 201) {
            if (!id.equals(state.responseId(r.body().string()))) throw new IOException("id");
            state.progress(size);
            return true;
          }
          if (code == 404 || code == 410) {
            state.save("");
            throw new IOException("expired");
          }
          if (code != 308) throw new IOException("HTTP " + code);
          long next = offset(r.header("Range"));
          if (next < 0 || next >= size || (!probe && (next <= start || next > start + n)))
            throw new IOException("range");
          start = next;
          state.progress(start);
          probe = false;
        }
      }
    }
  }
}
