package kr.hyuni.callbackup;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import okhttp3.*;
import org.json.*;

// 현장 녹음 중 1분(60초)마다 PCM 조각을 잘라 기존 일괄 전사 엔진으로 차례로 돌리는 큐.
// - 원본 녹음(AudioRecord → 임시 PCM → 정지 시 AAC .m4a)은 이 클래스가 느리거나 실패해도 절대 멈추지 않는다.
// - 엔진은 앱의 AI 대화 정리 우선순위(AiKeys.firstReady)에서 켜져 있고 키가 있는 첫 엔진을 쓴다.
//   Deepgram(화자 분리 utterances 포함)·Groq·OpenAI·Gemini 모두 기존 SpeechEngines/Gemini REST 호출을 재사용한다.
// - 실시간 WebSocket 스트리밍은 쓰지 않는다.
// - 비밀 키 값은 로그로 남기지 않는다.
final class LiveTranscriber {
  static final int SAMPLE_RATE = 16000;
  static final int CHUNK_SECONDS = 60;
  static final int CHUNK_BYTES = SAMPLE_RATE * CHUNK_SECONDS * 2; // 60초 × 16kHz × 2byte
  static final int MAX_LINES = 1000;
  static final double SILENCE_RMS = 0.0015;

  // 1분 조각 전사 끄기/켜기 설정(API 절약). 기본은 꺼짐 — 정지 후 전체 전사로 최종 정리한다.
  static final String PREF_CHUNK_ON = "liveChunkTranscribe";
  static final boolean DEFAULT_CHUNK_ON = false;
  static final String OFF_STATUS = "1분 조각 전사 꺼짐 · API 절약 중";

  // 저장된 값(없으면 null) → 켬/끔. 기본값은 꺼짐.
  static boolean chunkOnValue(Boolean stored) {
    return stored == null ? DEFAULT_CHUNK_ON : stored;
  }

  static boolean chunkEnabled(SharedPreferences p) {
    if (p == null || !p.contains(PREF_CHUNK_ON)) return chunkOnValue(null);
    return chunkOnValue(p.getBoolean(PREF_CHUNK_ON, DEFAULT_CHUNK_ON));
  }

  static void setChunkEnabled(SharedPreferences p, boolean on) {
    if (p == null) return;
    p.edit().putBoolean(PREF_CHUNK_ON, on).apply();
  }

  static String statusFor(boolean chunkOn, String baseStatus) {
    if (!chunkOn) return OFF_STATUS;
    return baseStatus == null ? "" : baseStatus;
  }

  /** 확정 문장 한 줄. 저장 형식은 "[MM:SS] 화자: 대사". */
  static final class Line {
    final long ms;
    final String speaker, text;

    Line(long ms, String speaker, String text) {
      this.ms = Math.max(0, ms);
      this.speaker = speaker == null || speaker.trim().isEmpty() ? "상대" : speaker.trim();
      this.text = text == null ? "" : text.trim();
    }

    String formatted() {
      return "[" + Transcript.clock(ms) + "] " + speaker + ": " + text;
    }
  }

  /** 1분 조각 하나. startMs 는 녹음 시작 기준 조각의 시작 시각. */
  static final class Chunk {
    final long startMs;
    final byte[] pcm;

    Chunk(long startMs, byte[] pcm) {
      this.startMs = Math.max(0, startMs);
      this.pcm = pcm;
    }
  }

  // ───────────────────────── 순수 함수(단위 테스트 대상) ─────────────────────────

  // 44바이트 RIFF/WAVE 헤더(16-bit PCM, little-endian).
  static byte[] wavHeader(int dataBytes, int sampleRate, int channels, int bitsPerSample) {
    int byteRate = sampleRate * channels * bitsPerSample / 8;
    int blockAlign = channels * bitsPerSample / 8;
    ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
    b.put("RIFF".getBytes(StandardCharsets.US_ASCII));
    b.putInt(36 + Math.max(0, dataBytes));
    b.put("WAVE".getBytes(StandardCharsets.US_ASCII));
    b.put("fmt ".getBytes(StandardCharsets.US_ASCII));
    b.putInt(16);
    b.putShort((short) 1); // PCM
    b.putShort((short) channels);
    b.putInt(sampleRate);
    b.putInt(byteRate);
    b.putShort((short) blockAlign);
    b.putShort((short) bitsPerSample);
    b.put("data".getBytes(StandardCharsets.US_ASCII));
    b.putInt(Math.max(0, dataBytes));
    return b.array();
  }

  // WAV 헤더(44바이트) + PCM 본문.
  static byte[] wavBytes(byte[] pcm, int len) {
    int n = Math.max(0, Math.min(len, pcm == null ? 0 : pcm.length));
    byte[] out = new byte[44 + n];
    System.arraycopy(wavHeader(n, SAMPLE_RATE, 1, 16), 0, out, 0, 44);
    if (n > 0) System.arraycopy(pcm, 0, out, 44, n);
    return out;
  }

  // 16-bit PCM little-endian 조각의 RMS 를 0~1 로 돌려준다.
  static double rms(byte[] pcm, int len) {
    if (pcm == null || len < 2) return 0;
    int n = Math.min(len, pcm.length) / 2;
    if (n <= 0) return 0;
    double sum = 0;
    for (int i = 0; i < n; i++) {
      int lo = pcm[i * 2] & 0xff;
      int hi = pcm[i * 2 + 1];
      int v = (short) ((hi << 8) | lo);
      sum += (double) v * (double) v;
    }
    double r = Math.sqrt(sum / n) / 32768.0;
    return Math.max(0, Math.min(1, r));
  }

  static boolean isSilent(byte[] pcm, int len) {
    return rms(pcm, len) < SILENCE_RMS;
  }

  // PCM 바이트열을 chunkBytes 크기로 순서대로 자른다. 조각마다 녹음 시작 기준 시작 시각(ms)을 매긴다.
  static final class Chunker {
    final int chunkBytes;
    private final ByteArrayOutputStream buf;
    private long totalSamples, chunkStartSamples;

    Chunker(int chunkBytes) {
      this.chunkBytes = Math.max(2, chunkBytes - (chunkBytes % 2));
      this.buf = new ByteArrayOutputStream(this.chunkBytes + 8192);
    }

    List<Chunk> add(byte[] pcm, int len) {
      List<Chunk> out = new ArrayList<>();
      if (pcm == null || len <= 0) return out;
      int n = Math.min(len, pcm.length);
      int off = 0;
      while (off < n) {
        if (buf.size() == 0) chunkStartSamples = totalSamples;
        int room = chunkBytes - buf.size();
        int take = Math.min(room, n - off);
        if (take % 2 != 0 && off + take < n) take--; // 16-bit 경계 유지
        if (take <= 0) break;
        buf.write(pcm, off, take);
        off += take;
        totalSamples += take / 2;
        if (buf.size() >= chunkBytes) {
          out.add(new Chunk(chunkStartSamples * 1000L / SAMPLE_RATE, buf.toByteArray()));
          buf.reset();
          chunkStartSamples = totalSamples;
        }
      }
      return out;
    }

    // 남은(1분이 안 된) 조각을 꺼낸다. 0.5초 미만이면 버린다.
    Chunk drain() {
      if (buf.size() < SAMPLE_RATE) {
        buf.reset();
        return null;
      }
      Chunk c = new Chunk(chunkStartSamples * 1000L / SAMPLE_RATE, buf.toByteArray());
      buf.reset();
      chunkStartSamples = totalSamples;
      return c;
    }

    int pendingBytes() {
      return buf.size();
    }

    void clear() {
      buf.reset();
      chunkStartSamples = totalSamples;
    }

    // 조각 전사를 꺼 둔 동안의 PCM: 버퍼에는 담지 않고 시간만 흘려보낸다.
    // 다시 켰을 때 조각 시각이 실제 녹음 시각과 맞도록 totalSamples 를 진행시킨다.
    void skip(int bytes) {
      buf.reset();
      if (bytes > 0) totalSamples += bytes / 2;
      chunkStartSamples = totalSamples;
    }
  }

  // 기존 엔진 결과("요약: …\n----\n[00:00] 상대: 대사")를 [MM:SS] 줄로 바꾸고 offsetMs 를 더한다.
  static List<Line> parseFormatted(String formatted, long offsetMs) {
    List<Line> out = new ArrayList<>();
    if (formatted == null || formatted.trim().isEmpty()) return out;
    for (String piece : formatted.split("\\R")) {
      String line = piece.replace("\ufeff", "").trim();
      if (line.isEmpty() || Transcript.isSeparator(line)) continue;
      String plain = line.replace("**", "").trim();
      if (Gemini.SUMMARY.matcher(plain).matches()) continue;
      Matcher d = Gemini.DIALOG.matcher(plain);
      if (!d.matches()) continue;
      long ms =
          (Long.parseLong(d.group(1)) * 60L + Long.parseLong(d.group(2))) * 1000L
              + Math.max(0, offsetMs);
      String rest = d.group(3).trim();
      String who = "상대";
      Matcher w = Gemini.SPEAKER.matcher(rest);
      if (w.matches()) {
        String label = w.group(1).trim(), body = w.group(2).trim();
        if (label.startsWith("나")) who = "나";
        else if (label.startsWith("상대")) who = "상대";
        else if (label.startsWith("화자")) who = label;
        else {
          body = rest;
        }
        rest = body;
      }
      if (!rest.isEmpty()) out.add(new Line(ms, who, rest));
    }
    return out;
  }

  // 정지 시 LocalStore 에 저장할 초안. 저장할 줄이 없으면 "".
  static String buildDraft(List<Line> lines) {
    if (lines == null || lines.isEmpty()) return "";
    StringBuilder sb = new StringBuilder();
    for (Line l : lines) {
      if (l == null || l.text == null || l.text.trim().isEmpty()) continue;
      if (sb.length() == 0)
        sb.append("요약: 실시간 녹음 초안\n").append(Transcript.SEPARATOR_LINE).append("\n");
      sb.append("[").append(Transcript.clock(l.ms)).append("] ").append(l.speaker).append(": ")
          .append(l.text.trim()).append("\n");
    }
    return sb.toString().trim();
  }

  // ───────────────────────── 인스턴스(녹음 중에만 산다) ─────────────────────────

  private final String engine, openaiModel, baseStatus;
  private final Vault vault;
  private final long generation;
  private final PromptConfig cfg;
  private final String hint;
  private final File cacheDir;
  private final Runnable onChange;
  private final Chunker chunker = new Chunker(CHUNK_BYTES);
  private final ArrayList<Line> lines = new ArrayList<>();
  private final ExecutorService queue = Executors.newSingleThreadExecutor();
  private final AtomicInteger pending = new AtomicInteger();

  private volatile boolean chunkOn;
  private String status;
  private int failures;
  private volatile boolean engineOff;
  private volatile boolean finished;

  static LiveTranscriber start(Vault v, File cacheDir, Runnable onChange) {
    String engine = "";
    String openaiModel = Vault.MODELS[0];
    PromptConfig cfg = PromptConfig.defaults();
    String hint = "";
    boolean chunkOn = DEFAULT_CHUNK_ON;
    try {
      if (v != null) {
        chunkOn = chunkEnabled(v.p);
        // 추후 온디바이스 whisper_jni 가 붙으면 클라우드 엔진보다 먼저 그것을 쓴다.
        boolean whisperReady = false;
        try {
          whisperReady = LocalModel.engineReady() && LocalModel.exists(v.c);
        } catch (Exception ignored) {
        }
        if (whisperReady) {
          engine = EngineSettings.WHISPER;
        } else if (!NewCallPipeline.isLocalOnly(v)) {
          String ready = AiKeys.firstReady(v);
          if (!ready.isEmpty() && !EngineSettings.WHISPER.equals(ready) && AiKeys.ready(v, ready)) {
            engine = ready;
          }
        }
        int mi = v.p.getInt("model", 0);
        if (mi < 0 || mi >= Vault.MODELS.length) mi = 0;
        openaiModel = Vault.MODELS[mi];
        cfg = PromptStore.get(v.c);
        hint = VocabDict.hint(v.p.getString(VocabDict.PREF, ""), "");
      }
    } catch (Exception ignored) {
      engine = "";
    }
    return new LiveTranscriber(engine, v, openaiModel, cfg, hint, cacheDir, onChange, chunkOn);
  }

  private LiveTranscriber(
      String engine,
      Vault vault,
      String openaiModel,
      PromptConfig cfg,
      String hint,
      File cacheDir,
      Runnable onChange,
      boolean chunkOn) {
    this.engine = engine == null ? "" : engine;
    this.vault = vault;
    this.generation = AiGuard.generation(this.engine);
    this.openaiModel = openaiModel == null ? Vault.MODELS[0] : openaiModel;
    this.cfg = cfg == null ? PromptConfig.defaults() : cfg;
    this.hint = hint == null ? "" : hint;
    this.cacheDir = cacheDir;
    this.onChange = onChange;
    this.chunkOn = chunkOn;
    if (this.engine.isEmpty()) {
      this.baseStatus = "키가 없어 녹음만 진행 중이에요";
    } else {
      this.baseStatus = EngineSettings.name(this.engine) + "로 1분마다 전사하고 있어요";
    }
    this.status = statusFor(chunkOn, this.baseStatus);
  }

  boolean chunkOn() {
    return chunkOn;
  }

  // 녹음 중 토글: 다음 조각부터 즉시 반영된다. 끄면 쌓여 있던 조각 버퍼도 버린다.
  void setChunkOn(boolean on) {
    synchronized (this) {
      if (chunkOn == on) return;
      chunkOn = on;
      if (!on) chunker.clear();
      status = statusFor(on, baseStatus);
    }
    notifyOnChange();
  }

  // ── thread-safe getters ──

  synchronized List<Line> lines() {
    return window(lines);
  }

  synchronized String status() {
    return status;
  }

  String engineName() {
    return engine.isEmpty() ? "" : EngineSettings.name(engine);
  }

  private void notifyOnChange() {
    if (onChange == null) return;
    try {
      onChange.run();
    } catch (Exception ignored) {
    }
  }

  // ── PCM 입력: 60초마다 조각으로 잘라 큐에 넣는다 ──

  void push(byte[] pcm, int len) {
    if (pcm == null || len <= 0 || finished) return;
    if (!chunkOn) {
      // 꺼짐: WAV 조각 생성·전송을 아예 하지 않는다(API 0회). 시각만 흘려보낸다.
      chunker.skip(len);
      return;
    }
    if (engine.isEmpty() || engineOff) return;
    List<Chunk> ready = chunker.add(pcm, len);
    for (Chunk c : ready) submit(c);
  }

  private void submit(Chunk c) {
    if (c == null || c.pcm == null || c.pcm.length < SAMPLE_RATE) return; // 0.5초 미만
    if (!chunkOn || engine.isEmpty() || engineOff || finished) return;
    if (isSilent(c.pcm, c.pcm.length)) return; // 조용한 조각은 API 낭비 방지
    synchronized (this) { gaps.add(c.startMs); }
    if (pending.incrementAndGet() > 2) {
      pending.decrementAndGet();
      return;
    }
    final Chunk chunk = c;
    try {
      queue.execute(
          () -> {
            File tmp = null;
            try {
              if (!chunkOn) return; // 전송 전에 꺼졌으면 API 호출 없이 버린다
              tmp = File.createTempFile("live_", ".wav", cacheDir);
              try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(wavHeader(chunk.pcm.length, SAMPLE_RATE, 1, 16));
                out.write(chunk.pcm);
              }
              String text = transcribe(engine, tmp);
              List<Line> got = parseFormatted(text, chunk.startMs);
              synchronized (LiveTranscriber.this) {
                failures = 0;
                if (!got.isEmpty()) {
                  lines.addAll(got);
                  if (!Gemini.partial(text)) gaps.remove(c.startMs);
                  status = baseStatus;
                }
              }
              if (!got.isEmpty() && !finished) notifyOnChange();
            } catch (Exception e) {
              synchronized (LiveTranscriber.this) {
                if (!finished) {
                  failures++;
                  if (failures >= 3) {
                    engineOff = true;
                    status = "전사가 계속 실패해 녹음만 진행 중이에요";
                  } else {
                    status = "조각 전사에 실패했어요 · 녹음은 계속돼요";
                  }
                }
              }
              if (!finished) notifyOnChange();
            } finally {
              pending.decrementAndGet();
              if (tmp != null) {
                try {
                  tmp.delete();
                } catch (Exception ignored) {
                }
              }
            }
          });
    } catch (Exception e) {
      pending.decrementAndGet();
    }
  }

  // 기존 일괄 전사 엔진 호출(화자 분리 옵션 포함)을 그대로 재사용한다.
  private String transcribe(String engineId, File f) throws Exception {
    // 온디바이스 whisper_jni 가 붙으면 이 경로를 가장 먼저 쓴다.
    if (EngineSettings.WHISPER.equals(engineId)) return transcribeWhisper(f);
    if (!allowed()) throw new IOException("AI disabled");
    String key = AiKeys.get(vault, engineId);
    okhttp3.OkHttpClient http = AiGuard.client(Drive.HTTP, vault, engineId, key, false, this::allowed);
    if (EngineSettings.DEEPGRAM.equals(engineId))
      return SpeechEngines.transcribeDeepgram(http, key, f);
    if (EngineSettings.GROQ.equals(engineId))
      return SpeechEngines.transcribeGroq(http, key, f);
    if (EngineSettings.OPENAI.equals(engineId))
      return SpeechEngines.transcribeOpenai(http, key, openaiModel, f, hint);
    return new Gemini(http, key, cfg, hint).transcribe(vault, f);
  }

  // 온디바이스 whisper.cpp 전사 훅. 현재 빌드에는 whisper_jni(.so)가 없어 LocalModel.engineReady() 가
  // false 라 실제로는 불리지 않는다. 나중에 JNI 전사 함수가 붙으면 여기서 연결하면 된다.
  private static String transcribeWhisper(File f) throws Exception {
    throw new IOException("on-device whisper engine not ready");
  }

  // ── 정지: 남은 조각까지 큐에 넣고 최대 waitMs 동안 결과를 기다린다 ──

  void finish(long waitMs) {
    synchronized (this) {
      if (finished) return;
      finished = true;
    }
    try {
      if (chunkOn) {
        Chunk tail = chunker.drain();
        if (tail != null) submitTail(tail);
      } else {
        chunker.clear();
      }
    } catch (Exception ignored) {
    }
    queue.shutdown();
    try {
      queue.awaitTermination(Math.max(100, waitMs), TimeUnit.MILLISECONDS);
    } catch (InterruptedException ignored) {
    }
    queue.shutdownNow();
  }

  // 마무리 조각은 finished 뒤에도 결과를 받아 초안에 넣는다.
  private void submitTail(Chunk c) {
    if (!chunkOn || engine.isEmpty() || engineOff) return;
    if (isSilent(c.pcm, c.pcm.length)) return;
    synchronized (this) { gaps.add(c.startMs); }
    pending.incrementAndGet();
    try {
      queue.execute(
          () -> {
            File tmp = null;
            try {
              if (!chunkOn) return;
              tmp = File.createTempFile("live_", ".wav", cacheDir);
              try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(wavHeader(c.pcm.length, SAMPLE_RATE, 1, 16));
                out.write(c.pcm);
              }
              String text = transcribe(engine, tmp);
              List<Line> got = parseFormatted(text, c.startMs);
              if (!got.isEmpty()) {
                synchronized (LiveTranscriber.this) {
                  lines.addAll(got);
                  if (!Gemini.partial(text)) gaps.remove(c.startMs);
                }
              }
            } catch (Exception ignored) {
            } finally {
              pending.decrementAndGet();
              if (tmp != null) {
                try {
                  tmp.delete();
                } catch (Exception ignored) {
                }
              }
            }
          });
    } catch (Exception e) {
      pending.decrementAndGet();
    }
  }

  private boolean allowed() {
    return chunkOn && !engineOff && vault != null && chunkEnabled(vault.p)
        && generation == AiGuard.generation(engine) && !NewCallPipeline.isLocalOnly(vault);
  }

  synchronized void revoke(String changed) {
    if (!changed.equals(engine)) return;
    engineOff = true;
    queue.shutdownNow();
    status = "전사 설정 변경 · 녹음만 진행 중이에요";
  }

  private final java.util.TreeSet<Long> gaps = new java.util.TreeSet<>();

  static List<Line> window(List<Line> all) {
    return new ArrayList<>(all.subList(Math.max(0, all.size() - MAX_LINES), all.size()));
  }

  synchronized String draft() { return withGaps(lines, gaps); }

  static String withGaps(List<Line> all, java.util.SortedSet<Long> missing) {
    String body = buildDraft(all);
    if (missing.isEmpty()) return body;
    StringBuilder header = new StringBuilder("요약: 실시간 녹음 초안 · 누락 가능 구간 ")
        .append(missing.size()).append("개");
    int n = 0;
    for (long at : missing) {
      if (++n > 12) { header.append(" …"); break; }
      header.append(" ").append(Transcript.clock(at));
    }
    return header + (body.isEmpty() ? "\n" + Transcript.SEPARATOR_LINE : body.substring(body.indexOf('\n')));
  }
}
