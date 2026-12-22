package kr.hyuni.callbackup;

import android.content.Context;
import java.io.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;

// On-device whisper.cpp model file manager. The native engine (.so JNI bridge) is not bundled in
// this build, so the app only downloads, tracks and deletes the real open-weight GGML model file in
// app-private storage and says honestly that the engine connection is still being prepared.
final class LocalModel {
  static final String URL =
      "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin";
  static final long ESTIMATE = 190L * 1024 * 1024; // about 190 MB

  static volatile boolean running, cancelled;
  static volatile long done, total;
  private static volatile Call call;
  private static Thread thread;

  static File dir(Context c) {
    return new File(c.getFilesDir(), "models");
  }

  static File file(Context c) {
    return new File(dir(c), "ggml-small-q5_1.bin");
  }

  static File part(Context c) {
    return new File(dir(c), "ggml-small-q5_1.bin.part");
  }

  // True only when the native whisper JNI library actually loads. Not bundled yet -> false.
  static boolean engineReady() {
    try {
      System.loadLibrary("whisper_jni");
      return true;
    } catch (Throwable t) {
      return false;
    }
  }

  static boolean exists(Context c) {
    File f = file(c);
    return f.isFile() && f.length() > 0;
  }

  static int percent() {
    if (total > 0) return (int) Math.min(100, done * 100 / total);
    return -1;
  }

  static void start(Context c) {
    if (running) return;
    final Context app = c.getApplicationContext();
    cancelled = false;
    running = true;
    done = 0;
    total = 0;
    thread =
        new Thread(
            () -> {
              OkHttpClient http =
                  new OkHttpClient.Builder()
                      .connectTimeout(15, TimeUnit.SECONDS)
                      .readTimeout(60, TimeUnit.SECONDS)
                      .callTimeout(0, TimeUnit.SECONDS)
                      .build();
              File d = dir(app), p = part(app), out = file(app);
              try {
                if (!d.isDirectory() && !d.mkdirs()) throw new IOException("dir");
                Request req = new Request.Builder().url(URL).build();
                call = http.newCall(req);
                try (Response r = call.execute()) {
                  if (!r.isSuccessful() || r.body() == null) throw new IOException("HTTP " + r.code());
                  total = r.body().contentLength();
                  try (InputStream in = r.body().byteStream();
                      FileOutputStream fo = new FileOutputStream(p)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                      if (cancelled) throw new IOException("cancel");
                      fo.write(buf, 0, n);
                      done += n;
                    }
                    fo.getFD().sync();
                  }
                }
                if (cancelled) throw new IOException("cancel");
                if (!p.renameTo(out)) throw new IOException("rename");
              } catch (Exception e) {
                p.delete();
              } finally {
                running = false;
                call = null;
              }
            },
            "local-model-download");
    thread.start();
  }

  static void cancel() {
    cancelled = true;
    Call c = call;
    if (c != null) c.cancel();
    if (thread != null) thread.interrupt();
  }

  static void delete(Context c) {
    cancel();
    file(c).delete();
    part(c).delete();
  }
}
