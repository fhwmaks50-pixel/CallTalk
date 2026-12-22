package kr.hyuni.callbackup;

import java.io.*;
import java.util.function.*;
import okhttp3.*;

final class DriveAuth implements Interceptor {
  interface Refresh {
    void renew(String token) throws IOException;
  }

  final Supplier<String> token;
  final Refresh refresh;
  final BooleanSupplier running;

  DriveAuth(Supplier<String> token, Refresh refresh, BooleanSupplier running) {
    this.token = token;
    this.refresh = refresh;
    this.running = running;
  }

  public Response intercept(Chain chain) throws IOException {
    if (!running.getAsBoolean()) throw new InterruptedIOException("stopped");
    Request req = chain.request();
    if (!req.url().host().equals("www.googleapis.com") || !req.url().isHttps())
      return chain.proceed(req);
    String used = token.get();
    Response response =
        chain.proceed(req.newBuilder().header("Authorization", "Bearer " + used).build());
    if (response.code() != 401) return response;
    response.close();
    refresh.renew(used);
    if (!running.getAsBoolean()) throw new InterruptedIOException("stopped");
    return chain.proceed(req.newBuilder().header("Authorization", "Bearer " + token.get()).build());
  }
}
