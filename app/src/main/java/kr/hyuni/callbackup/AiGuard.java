package kr.hyuni.callbackup;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import okhttp3.Call;
import okhttp3.OkHttpClient;

// 개인정보 경계: 언제 AI 서버로 통화 내용을 보내도 되는지 한곳에서 판단한다(순수 자바).
// - 로컬 전용 모드에서는 자동 전송(검색·자동 전사·맥락 교정)을 절대 하지 않는다.
// - 엔진 사용 스위치(AiKeys.on)가 꺼진 엔진은 키가 있어도 쓰지 않는다.
final class AiGuard {
  static boolean aiSearchAllowed(
      boolean localOnly, boolean online, boolean engineOn, boolean hasKey) {
    return !localOnly && online && engineOn && hasKey;
  }

  // 사용자가 직접 '다시 정리'나 '저장'처럼 명시적으로 누른 경우에만 로컬 모드에서도 허용.
  static boolean explicitSendAllowed(boolean engineOn, boolean hasKey) {
    return engineOn && hasKey;
  }

  static boolean autoTranscribeAllowed(
      boolean localOnly, boolean online, String engine, boolean engineOn, boolean hasKey) {
    return !localOnly && online && engine != null && !engine.isEmpty() && engineOn && hasKey;
  }

  static boolean contextCorrectAllowed(boolean localOnly, boolean online, boolean engineOn) {
    return !localOnly && online && engineOn;
  }

  private static final ConcurrentHashMap<String, Long> generations = new ConcurrentHashMap<>();
  private static final ConcurrentHashMap<Call, String> active = new ConcurrentHashMap<>();

  static long generation(String engine) {
    return generations.getOrDefault(engine, 0L);
  }

  static void invalidate(String engine) {
    generations.merge(engine, 1L, Long::sum);
    active.forEach((call, name) -> { if (engine.equals(name)) call.cancel(); });
    LiveTranscriber live = Recorder.live;
    if (live != null) live.revoke(engine);
  }

  static boolean current(Vault v, String engine, String key, boolean confirmed) {
    if (v == null || engine == null || engine.isEmpty() || !v.online()) return false;
    boolean on = AiKeys.on(v.p, engine);
    boolean matches = key != null && !key.isEmpty() && key.equals(AiKeys.get(v, engine));
    return confirmed ? explicitSendAllowed(on, matches)
        : autoTranscribeAllowed(NewCallPipeline.isLocalOnly(v), true, engine, on, matches);
  }

  static OkHttpClient client(OkHttpClient base, Vault v, String engine, String key) {
    return client(base, v, engine, key, false, () -> true);
  }

  // 재시도·분할 업로드·대체 모델 요청까지 실제 전송 직전에 다시 확인한다.
  static OkHttpClient client(OkHttpClient base, Vault v, String engine, String key,
      boolean confirmed, BooleanSupplier enabled) {
    long version = generation(engine);
    String owner = v.owner();
    BooleanSupplier valid = () -> version == generation(engine) && owner.equals(v.owner())
        && enabled.getAsBoolean() && current(v, engine, key, confirmed);
    return guardedClient(base, engine, valid);
  }

  static OkHttpClient guardedClient(OkHttpClient base, String engine, BooleanSupplier valid) {
    return base.newBuilder()
        .addInterceptor(chain -> {
          Call call = chain.call();
          active.put(call, engine);
          try {
            if (!valid.getAsBoolean()) throw new IOException("AI disabled");
            return chain.proceed(chain.request());
          } finally {
            active.remove(call);
          }
        })
        .addNetworkInterceptor(chain -> {
          if (!valid.getAsBoolean()) throw new IOException("AI disabled");
          return chain.proceed(chain.request());
        }).build();
  }
}
