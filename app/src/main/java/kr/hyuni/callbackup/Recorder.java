package kr.hyuni.callbackup;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

// 현장 녹음 포그라운드 서비스 (v1.1 — AudioRecord 연속 원본 + 1분 조각 전사 큐).
// - AudioRecord(16kHz mono PCM16)로 마이크를 한 번만 열어, PCM 을 임시 파일에 끊김 없이 이어 쓴다.
// - 60초마다 지난 60초 PCM 조각을 LiveTranscriber(1분 일괄 전사 큐)로 넘긴다. 전사가 실패해도 녹음은 계속된다.
// - 정지 시 전체 PCM 을 MediaCodec(AAC 64kbps) + MediaMuxer(MP4)로 한 번에 인코딩해
//   Recordings.nextFile(this) 경로에 .m4a 로 저장하고 Recordings.add(...) 로 색인한다.
// - 소리 없는 상주 알림("녹음 중 MM:SS" + 정지 액션, 탭하면 RecordingActivity)을 유지한다.
public final class Recorder extends Service {
  static final String ACTION_START = "kr.hyuni.callbackup.RECORDER_START";
  static final String ACTION_STOP = "kr.hyuni.callbackup.RECORDER_STOP";
  static final String CHANNEL = "calltalk_recording";
  static final int NOTIF_ID = 4801;

  static final int SAMPLE_RATE = 16000;
  static final int CHUNK_SAMPLES = 1600; // 100ms 씩 읽어 레벨·파형·전사 조각으로 넘긴다
  static final long MIN_RECORD_MS = 3000L; // 3초 미만은 저장하지 않는다
  // 사실상 무음 기준(보수적): 전체 평균 RMS와 최대 피크가 둘 다 이보다 낮으면 버린다.
  static final double SILENT_RMS = 0.004;
  static final double SILENT_PEAK = 0.03;
  static final String DISCARD_REASON = "3초 미만이거나 소리가 없어 저장하지 않았어요";

  public interface Listener {
    void onRecorderChanged();
  }

  static final CopyOnWriteArrayList<WeakReference<Listener>> LISTENERS = new CopyOnWriteArrayList<>();
  static volatile boolean recording, starting, finalizing;
  static volatile long startedAt;
  static volatile String error = "";
  static volatile float levelValue;
  static volatile LiveTranscriber live;
  // 1분 조각 전사 토글(기본 꺼짐). 꺼져 있으면 조각 생성·전송(API 호출)을 하지 않는다.
  static volatile boolean chunkOn = LiveTranscriber.DEFAULT_CHUNK_ON;
  // 정지 후 자동 전체 재전사가 끝나면 올라간다(InboxActivity 가 목록 미리보기를 다시 읽는 용도).
  static volatile int fullDoneSeq;
  // 마지막으로 저장을 마친 녹음의 색인 id와 시작 시각(정지 직후 이름 지정에 쓰기 위함).
  static volatile String lastSavedId = "";
  static volatile long lastSavedAt = 0;
  // 마지막 녹음이 너무 짧거나 무음이라 버려졌을 때의 안내(녹음 시작 시 초기화).
  static volatile String lastDiscardReason = "";
  // 지금 녹음 중인 원본 파일 경로(삭제 안전 가드용).
  static volatile String currentPath = "";

  // 순수 판정(단위 테스트 대상): 3초 미만이거나, 전체 RMS·최대 피크가 모두 매우 낮으면 버린다.
  static boolean isTooShortOrSilent(long durationMs, double rms, double peak) {
    if (durationMs < MIN_RECORD_MS) return true;
    return rms < SILENT_RMS && peak < SILENT_PEAK;
  }

  static String lastDiscardReason() {
    String s = lastDiscardReason;
    return s == null ? "" : s;
  }

  static void clearDiscardReason() {
    lastDiscardReason = "";
  }

  static void addListener(Listener l) {
    if (l == null) return;
    for (WeakReference<Listener> ref : LISTENERS) if (ref.get() == l) return;
    LISTENERS.add(new WeakReference<>(l));
  }

  static void removeListener(Listener l) {
    for (WeakReference<Listener> ref : LISTENERS)
      if (ref.get() == null || ref.get() == l) LISTENERS.remove(ref);
  }

  static void notifyChanged() {
    new Handler(Looper.getMainLooper())
        .post(
            () -> {
              for (WeakReference<Listener> ref : LISTENERS) {
                Listener l = ref.get();
                if (l != null) {
                  try {
                    l.onRecorderChanged();
                  } catch (Exception ignored) {
                  }
                }
              }
            });
  }

  public static boolean isRecording() {
    return recording;
  }

  static boolean isStarting() {
    return starting;
  }

  static boolean isFinalizing() {
    return finalizing;
  }

  // 지금 녹음 중이거나 마무리 중인 원본 파일 경로(삭제 안전 가드용). 없으면 "".
  static String currentFilePath() {
    String p = currentPath;
    return p == null ? "" : p;
  }

  static String lastSavedId() {
    return lastSavedId == null ? "" : lastSavedId;
  }

  static long lastSavedAt() {
    return lastSavedAt;
  }

  public static long startedAt() {
    return startedAt;
  }

  // 실시간 음량(RMS 0~1). RecordingActivity 파형 막대가 읽는다.
  static float level() {
    return recording ? levelValue : 0f;
  }

  // 지금까지의 1분 조각 전사 확정 줄(thread-safe 복사본).
  static List<LiveTranscriber.Line> liveLines() {
    LiveTranscriber t = live;
    return t == null ? Collections.emptyList() : t.lines();
  }

  static String liveStatus() {
    LiveTranscriber t = live;
    return t == null ? "" : t.status();
  }

  static String liveEngineName() {
    LiveTranscriber t = live;
    return t == null ? "" : t.engineName();
  }

  static boolean chunkOn() {
    return chunkOn;
  }

  // 저장된 토글 값을 읽는다(없으면 기본값 = 꺼짐).
  static boolean chunkTranscribeOn(Context c) {
    try {
      return c == null
          ? LiveTranscriber.DEFAULT_CHUNK_ON
          : LiveTranscriber.chunkEnabled(new Vault(c).p);
    } catch (Exception e) {
      return LiveTranscriber.DEFAULT_CHUNK_ON;
    }
  }

  // 녹음 중에 바꿔도 다음 조각부터 즉시 반영된다.
  static void setChunkTranscribe(Context c, boolean on) {
    chunkOn = on;
    try {
      if (c != null) LiveTranscriber.setChunkEnabled(new Vault(c).p, on);
    } catch (Exception ignored) {
    }
    LiveTranscriber t = live;
    if (t != null) {
      try {
        t.setChunkOn(on);
      } catch (Exception ignored) {
      }
    }
    notifyChanged();
  }

  static void syncChunkPreference(Context c) {
    boolean on = chunkTranscribeOn(c);
    chunkOn = on;
    LiveTranscriber t = live;
    if (t != null) {
      try {
        t.setChunkOn(on);
      } catch (Exception ignored) {
      }
    }
  }

  static String clock(long ms) {
    long total = Math.max(0, ms) / 1000;
    long h = total / 3600, m = total % 3600 / 60, s = total % 60;
    return h > 0
        ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        : String.format(Locale.ROOT, "%02d:%02d", m, s);
  }

  // 시작 요청이 서비스로 전달됐으면 true. 백그라운드 FGS 제한 등으로 즉시 막히면 false.
  static boolean start(Context c) {
    if (c == null) return false;
    try {
      Intent i = new Intent(c, Recorder.class).setAction(ACTION_START);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
      else c.startService(i);
      return true;
    } catch (Exception e) {
      error = "녹음을 시작하지 못했어요";
      notifyChanged();
      return false;
    }
  }

  static void stop(Context c) {
    if (c == null || (!recording && !starting)) return;
    try {
      c.startService(new Intent(c, Recorder.class).setAction(ACTION_STOP));
    } catch (Exception restricted) {
      Recorder service = running.get();
      if (service != null) service.handler.post(service::stopRecording);
    }
  }

  private static volatile WeakReference<Recorder> running = new WeakReference<>(null);
  private AudioRecord audioRecord;
  private File recoveryEntry;
  private boolean localOnly;
  private volatile File outFile;
  private PowerManager.WakeLock wake;
  private volatile boolean stopRequested;
  // 이 서비스 인스턴스의 캡처 스레드가 지금 finalizeRecording(인코딩)을 돌리고 있는지.
  private volatile boolean ownsFinalize;
  private volatile long totalSamples;
  // 전체 구간 평균 RMS·최대 피크 계산용(캡처 스레드에서만 누적).
  private volatile double sampleSqSum;
  private volatile double samplePeak;
  private final Handler handler = new Handler(Looper.getMainLooper());

  private final Runnable ticker =
      new Runnable() {
        public void run() {
          if (!recording) return;
          try {
            notificationManager().notify(NOTIF_ID, buildNotification());
          } catch (Exception ignored) {
          }
          handler.postDelayed(this, 1000);
        }
      };

  @Override
  public void onCreate() {
    super.onCreate();
    running = new WeakReference<>(this);
    createChannel();
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    String action = intent == null ? ACTION_START : intent.getAction();
    if (ACTION_STOP.equals(action)) {
      stopRecording();
      return START_NOT_STICKY;
    }
    if (finalizing) {
      // 저장(인코딩)이 끝나기 전에는 새 녹음을 시작하지 않는다. 새 녹음이 이전 파일·상태를
      // 덮어쓰면 두 녹음이 모두 깨진다. 포그라운드 서비스 계약(startForeground)은 지키고,
      // 이 인스턴스가 물려받은 정리가 없을 때만(= 다른 인스턴스가 정리 중일 때) 바로 내린다.
      try {
        if (Build.VERSION.SDK_INT >= 29)
          startForeground(
              NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(NOTIF_ID, buildNotification());
      } catch (Exception ignored) {
      }
      if (!ownsFinalize) {
        // 정리를 실제로 붙잡은 인스턴스이 아니면, 진행 중인 인코딩의 포그라운드를 내리지 않는다.
        try {
          stopForeground(true);
        } catch (Exception ignored) {
        }
        stopSelf();
      }
      return START_NOT_STICKY;
    }
    if (!recording && !starting) {
      startRecording();
    } else {
      // 이미 시작 중·녹음 중에 다시 들어온 경우에도 startForeground 를 불러 계약을 지킨다.
      try {
        if (Build.VERSION.SDK_INT >= 29)
          startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(NOTIF_ID, buildNotification());
      } catch (Exception ignored) {
      }
    }
    return START_NOT_STICKY;
  }

  private void createChannel() {
    try {
      NotificationManager nm = getSystemService(NotificationManager.class);
      if (nm == null) return;
      if (nm.getNotificationChannel(CHANNEL) != null) return;
      NotificationChannel ch =
          new NotificationChannel(CHANNEL, "녹음", NotificationManager.IMPORTANCE_LOW);
      ch.setDescription("현장 녹음 중임을 알리는 알림");
      ch.setShowBadge(false);
      ch.setSound(null, null);
      ch.enableVibration(false);
      nm.createNotificationChannel(ch);
    } catch (Exception ignored) {
    }
  }

  private NotificationManager notificationManager() {
    return (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
  }

  private Notification buildNotification() {
    long elapsed = recording ? System.currentTimeMillis() - startedAt : 0;
    PendingIntent open =
        PendingIntent.getActivity(
            this,
            1,
            new Intent(this, RecordingActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    PendingIntent stop =
        PendingIntent.getBroadcast(
            this,
            2,
            new Intent(this, WidgetStopReceiver.class)
                .setAction(RecorderWidgetProvider.ACTION_WIDGET_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b =
        new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(finalizing ? "녹음 저장 중" : recording ? "녹음 중" : "녹음 준비 중")
            .setContentText(
                finalizing ? "파일 변환과 저장을 확인하고 있어요" : recording ? clock(elapsed) + " · 탭하면 녹음 화면으로 돌아가요" : "마이크를 준비하고 있어요")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(R.drawable.ic_stat_mic, "정지", stop);
    if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
    return b.build();
  }

  // MIC 로 먼저 열고, 실패하면 VOICE_RECOGNITION 으로 한 번 더 시도한다.
  private AudioRecord openAudioRecord() {
    int minBuf = 0;
    try {
      minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
    } catch (Exception ignored) {
    }
    int bufSize = Math.max(minBuf > 0 ? minBuf : CHUNK_SAMPLES * 2 * 4, CHUNK_SAMPLES * 2 * 4);
    int[] sources = {MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION};
    for (int src : sources) {
      AudioRecord ar = null;
      try {
        ar = new AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
        if (ar.getState() == AudioRecord.STATE_INITIALIZED) return ar;
        try {
          ar.release();
        } catch (Exception ignored) {
        }
      } catch (Exception e) {
        if (ar != null) {
          try {
            ar.release();
          } catch (Exception ignored) {
          }
        }
      }
    }
    return null;
  }

  private void startRecording() {
    starting = true;
    error = "";
    Notification first;
    try {
      first = buildNotification();
      if (Build.VERSION.SDK_INT >= 29)
        startForeground(NOTIF_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
      else startForeground(NOTIF_ID, first);
    } catch (Exception e) {
      starting = false;
      boolean restricted =
          e instanceof SecurityException
              || e instanceof IllegalStateException; // Android 14+ 백그라운드 마이크 FGS 제한 등
      error =
          restricted
              ? "녹음을 시작하지 못했어요 · 앱 화면에서 다시 시작해 주세요"
              : "녹음 알림을 띄우지 못해 시작하지 못했어요";
      // 백그라운드 제한이 있으면 앱 전용 화면에서 이어서 시작한다.
      if (restricted) WidgetStartReceiver.openApp(this);
      RecorderWidgetProvider.refresh(this);
      notifyChanged();
      stopSelf();
      return;
    }
    long now = System.currentTimeMillis();
    File out = Recordings.nextFile(this, now);
    AudioRecord ar = openAudioRecord();
    if (ar == null) {
      starting = false;
      boolean perm =
          Build.VERSION.SDK_INT < 23
              || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
      error =
          perm
              ? "녹음을 시작하지 못했어요 · 마이크를 쓰는 다른 앱을 닫고 다시 시도해 주세요"
              : "마이크 권한이 필요해요";
      try {
        stopForeground(true);
      } catch (Exception ignored) {
      }
      RecorderWidgetProvider.refresh(this);
      notifyChanged();
      stopSelf();
      return;
    }
    File recovery = new File(getFilesDir(), "recording-recovery");
    File pcm = new File(recovery, "rec_pcm_" + now + ".pcm");
    recoveryEntry = new File(recovery, pcm.getName() + ".pending");
    FileOutputStream stream = null;
    try {
      if ((!recovery.isDirectory() && !recovery.mkdirs()) || !pcm.createNewFile()
          || !LocalStore.saveFile(recoveryEntry, now + "\n" + SAMPLE_RATE + "\nmono-s16le\n" + pcm.getName()))
        throw new IOException();
      stream = new FileOutputStream(pcm);
    } catch (Exception e) {
      stream = null;
    }
    if (stream == null) {
      try {
        ar.release();
      } catch (Exception ignored) {
      }
      starting = false;
      error = "녹음을 시작하지 못했어요 · 저장 공간을 확인해 주세요";
      try {
        stopForeground(true);
      } catch (Exception ignored) {
      }
      RecorderWidgetProvider.refresh(this);
      notifyChanged();
      stopSelf();
      return;
    }
    LiveTranscriber t = null;
    localOnly = true;
    try {
      Vault v = new Vault(this);
      localOnly = NewCallPipeline.isLocalOnly(v);
      chunkOn = !localOnly && LiveTranscriber.chunkEnabled(v.p);
      if (!localOnly) t = LiveTranscriber.start(v, getCacheDir(), Recorder::notifyChanged);
    } catch (Exception ignored) {
    }
    audioRecord = ar;
    outFile = out;
    currentPath = out == null ? "" : out.getAbsolutePath();
    live = t;
    stopRequested = false;
    totalSamples = 0;
    sampleSqSum = 0;
    samplePeak = 0;
    levelValue = 0f;
    startedAt = now;
    lastSavedId = "";
    lastSavedAt = 0;
    lastDiscardReason = "";
    recording = true;
    starting = false;
    finalizing = false;
    try {
      PowerManager pm = getSystemService(PowerManager.class);
      if (pm != null) {
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "calltalk:recorder");
        wake.acquire(6 * 60 * 60 * 1000L);
      }
    } catch (Exception ignored) {
    }
    handler.postDelayed(ticker, 1000);
    final AudioRecord captureAr = ar;
    final FileOutputStream captureOut = stream;
    final LiveTranscriber captureLive = t;
    final File capturePcm = pcm;
    Thread th =
        new Thread(
            () -> captureLoop(captureAr, captureOut, captureLive, capturePcm), "calltalk-capture");
    th.start();
    RecorderWidgetProvider.refresh(this);
    notifyChanged();
  }

  private void captureLoop(
      AudioRecord ar, FileOutputStream out, LiveTranscriber t, File pcm) {
    short[] buf = new short[CHUNK_SAMPLES];
    byte[] bytes = new byte[CHUNK_SAMPLES * 2];
    try {
      ar.startRecording();
      if (ar.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
        throw new IllegalStateException("mic busy");
      while (!stopRequested) {
        int n = ar.read(buf, 0, CHUNK_SAMPLES);
        if (n < 0) {
          if (!stopRequested && (error == null || error.isEmpty()))
            error = "마이크 입력이 끊겨 녹음을 마무리했어요";
          break;
        }
        if (n == 0) continue;
        for (int i = 0; i < n; i++) {
          short s = buf[i];
          bytes[i * 2] = (byte) (s & 0xff);
          bytes[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
        }
        int len = n * 2;
        try {
          out.write(bytes, 0, len);
        } catch (IOException failure) {
          error = "저장 공간 또는 기록 오류";
          break;
        }
        totalSamples += n;
        updateLevel(buf, n);
        if (t != null) {
          try {
            t.push(bytes, len);
          } catch (Exception ignored) {
          }
        }
      }
    } catch (Throwable e) {
      if (error == null || error.isEmpty()) {
        error = (e instanceof SecurityException) ? "마이크 권한이 필요해요" : "녹음 중 오류가 났어요";
      }
    } finally {
      try {
        ar.stop();
      } catch (Exception ignored) {
      }
      try {
        ar.release();
      } catch (Exception ignored) {
      }
      audioRecord = null;
      try (FileOutputStream closing = out) {
        closing.flush();
        closing.getFD().sync();
      } catch (IOException failure) {
        error = "원음 저장을 마치지 못했어요";
      }
      finalizeRecording(pcm);
    }
  }

  private void updateLevel(short[] buf, int n) {
    double sum = 0, peak = 0;
    for (int i = 0; i < n; i++) {
      double v = buf[i];
      sum += v * v;
      double a = Math.abs(v);
      if (a > peak) peak = a;
    }
    sampleSqSum += sum;
    double peakNorm = peak / 32768.0;
    if (peakNorm > samplePeak) samplePeak = peakNorm;
    double r = n <= 0 ? 0 : Math.sqrt(sum / n) / 32768.0;
    levelValue = (float) Math.max(0, Math.min(1, r));
  }

  private synchronized void stopRecording() {
    if (finalizing) return;
    if (!recording) {
      try {
        stopForeground(true);
      } catch (Exception ignored) {
      }
      stopSelf();
      return;
    }
    ownsFinalize = true;
    finalizing = true;
    recording = false;
    stopRequested = true;
    levelValue = 0f;
    handler.removeCallbacks(ticker);
    try { notificationManager().notify(NOTIF_ID, buildNotification()); } catch (Exception ignored) {}
    // 주의: 여기서 wake lock 을 풀거나 포그라운드를 내리거나 stopSelf 를 부르지 않는다.
    // 캡처 스레드가 PCM→AAC 인코딩(finalizeRecording)을 끝낼 때까지(긴 녹음은 수십 초)
    // 프로세스가 잠들거나 죽지 않아야 한다. 정리는 finalizeRecording 끝에서 한 번만 한다.
    RecorderWidgetProvider.refresh(this);
    notifyChanged();
  }

  // 캡처 스레드에서 호출: PCM → AAC(.m4a) 인코딩·색인·초안 저장·전체 재전사 자동 시작.
  static boolean verifiedLength(long samples, long bytes, long playedMs) {
    return samples > 0 && bytes == samples * 2 && playedMs > 0
        && Math.abs(playedMs - samples * 1000L / SAMPLE_RATE) <= 250;
  }

  private long playableDuration(File file) throws Exception {
    MediaPlayer player = new MediaPlayer();
    try {
      player.setDataSource(file.getAbsolutePath());
      player.prepare();
      return player.getDuration();
    } finally {
      player.release();
    }
  }

  private void finalizeRecording(File pcm) {
    if (!finalizing) stopRecording();
    File out = outFile;
    final LiveTranscriber t = live;
    long durationMs = totalSamples * 1000L / SAMPLE_RATE;
    double rms = totalSamples <= 0 ? 0 : Math.sqrt(sampleSqSum / totalSamples) / 32768.0;
    File staging = null;
    boolean complete = false;
    try {
      if (t != null) {
        try { t.finish(1500); } catch (Exception ignored) {}
      }
      if (!error.isEmpty() || !pcm.isFile() || pcm.length() != totalSamples * 2) {
        error = "부분 저장 · 원음 " + clock(pcm.length() * 500L / SAMPLE_RATE) + " 복구 대기 중이에요";
        return;
      }
      if (isTooShortOrSilent(durationMs, rms, samplePeak)) {
        lastDiscardReason = DISCARD_REASON;
        complete = true;
        return;
      }
      if (out == null) throw new IOException();
      staging = File.createTempFile(".recording-", ".tmp", out.getParentFile());
      if (!encodePcmToM4a(pcm, staging)
          || !verifiedLength(totalSamples, pcm.length(), playableDuration(staging))) throw new IOException();
      out = Recordings.publish(this, staging, out);
      currentPath = out.getAbsolutePath();
      localOnly |= NewCallPipeline.isLocalOnly(new Vault(this));
      String id = Recordings.add(this, out, startedAt, durationMs, false, localOnly);
      if (id.isEmpty()) throw new IOException();
      lastSavedId = id;
      lastSavedAt = startedAt;
      complete = true;
      String draft = t == null ? "" : t.draft();
      if (!draft.isEmpty() && !LocalStore.saveIfUnchanged(this, id, "", draft)) draft = "";
      if (!localOnly && !NewCallPipeline.isLocalOnly(new Vault(this)))
        FullRetranscribe.start(this, id, out, draft);
    } catch (Exception failure) {
      if (!complete) error = "녹음 변환 또는 등록 실패 · 원음은 복구 대기 중이에요";
    } finally {
      if (staging != null) staging.delete();
      if (complete && pcm.delete()) recoveryEntry.delete();
      outFile = null;
      currentPath = "";
      live = null;
      handler.post(() -> {
        releaseWake();
        try { stopForeground(true); } catch (Exception ignored) {}
        stopSelf();
        ownsFinalize = false;
        finalizing = false;
        RecorderWidgetProvider.refresh(this);
        notifyChanged();
      });
    }
  }

  private boolean encodePcmToM4a(File pcm, File out) {
    AacEncoder enc = new AacEncoder();
    try {
      if (!enc.open(out)) {
        enc.releaseQuietly();
        return false;
      }
      byte[] buf = new byte[16384]; // 8192 samples ≈ 0.51초
      boolean allFed = true;
      try (FileInputStream in = new FileInputStream(pcm)) {
        int n;
        while ((n = in.read(buf)) > 0) {
          if (!enc.feed(buf, n)) {
            allFed = false;
            break;
          }
        }
      }
      if (!allFed) {
        enc.releaseQuietly();
        return false;
      }
      boolean ok = enc.finishAndRelease();
      return ok && out.isFile() && out.length() > 0;
    } catch (Exception e) {
      enc.releaseQuietly();
      return false;
    }
  }

  // MediaCodec(AAC) + MediaMuxer(MP4) 래퍼. 에러·짧은 입력에서도 release 가 항상 안전하게 불린다.
  static final class AacEncoder {
    MediaCodec codec;
    MediaMuxer muxer;
    int track = -1;
    boolean started, failed, released;
    long samples;

    boolean open(File out) {
      try {
        MediaFormat fmt = MediaFormat.createAudioFormat("audio/mp4a-latm", SAMPLE_RATE, 1);
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 64000);
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        codec = MediaCodec.createEncoderByType("audio/mp4a-latm");
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();
        muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        return true;
      } catch (Exception e) {
        failed = true;
        releaseQuietly();
        return false;
      }
    }

    private int awaitInput() {
      return retryInput(() -> codec.dequeueInputBuffer(20000), () -> drain(false), () -> failed);
    }

    boolean feed(byte[] pcm, int len) {
      if (failed || codec == null) return false;
      int offset = 0;
      int guard = 0;
      while (offset < len && guard++ < 200) {
        int inIdx;
        try {
          inIdx = awaitInput();
        } catch (Exception e) {
          failed = true;
          return false;
        }
        if (inIdx < 0) {
          failed = true;
          return false;
        }
        try {
          ByteBuffer ib = codec.getInputBuffer(inIdx);
          if (ib == null) {
            failed = true;
            return false;
          }
          ib.clear();
          int size = Math.min(ib.remaining(), len - offset) & ~1;
          if (size == 0) return false;
          ib.put(pcm, offset, size);
          long ptsUs = samples * 1_000_000L / SAMPLE_RATE;
          codec.queueInputBuffer(inIdx, 0, size, ptsUs, 0);
          samples += size / 2;
          offset += size;
        } catch (Exception e) {
          failed = true;
          return false;
        }
        drain(false);
        if (failed) return false;
      }
      return offset >= len;
    }

    private void drain(boolean eos) {
      long deadline = System.currentTimeMillis() + (eos ? 3000 : 0);
      int guard = 0;
      while (guard++ < 600) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int outIdx;
        try {
          outIdx = codec.dequeueOutputBuffer(info, eos ? 10000 : 0);
        } catch (Exception e) {
          failed = true;
          return;
        }
        if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
          if (!eos) return;
          if (System.currentTimeMillis() >= deadline) {
            failed = true;
            return;
          }
          continue;
        }
        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          if (!started) {
            try {
              track = muxer.addTrack(codec.getOutputFormat());
              muxer.start();
              started = true;
            } catch (Exception e) {
              failed = true;
              return;
            }
          }
          continue;
        }
        if (outIdx < 0) {
          failed = true;
          return;
        }
        try {
          ByteBuffer ob = codec.getOutputBuffer(outIdx);
          if (ob != null
              && info.size > 0
              && muxer != null
              && started
              && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
            ob.position(info.offset);
            ob.limit(info.offset + info.size);
            muxer.writeSampleData(track, ob, info);
          }
        } catch (Exception e) {
          failed = true;
        }
        try {
          codec.releaseOutputBuffer(outIdx, false);
        } catch (Exception ignored) {
        }
        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        if (failed) return;
      }
      if (eos) failed = true;
    }

    // EOS 를 넣고 남은 출력을 모두 꺼낸 뒤 트랙·컨테이너를 정상 종료한다.
    boolean finishAndRelease() {
      if (codec == null) return false;
      try {
        int inIdx = awaitInput();
        if (inIdx >= 0) {
          long ptsUs = samples * 1_000_000L / SAMPLE_RATE;
          codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        } else {
          failed = true;
        }
      } catch (Exception e) {
        failed = true;
      }
      if (!failed) drain(true);
      boolean ok = started && !failed;
      try {
        if (codec != null) codec.stop();
      } catch (Exception ignored) {
      }
      try {
        if (codec != null) codec.release();
      } catch (Exception ignored) {
      }
      codec = null;
      released = true;
      boolean muxStopped = false;
      try {
        if (muxer != null && started && !failed) {
          muxer.stop();
          muxStopped = true;
        }
      } catch (Exception e) {
        muxStopped = false;
      }
      try {
        if (muxer != null) muxer.release();
      } catch (Exception ignored) {
      }
      muxer = null;
      return ok && muxStopped;
    }

    // 실패 경로: 가능한 것만 조용히 정리한다(예외를 밖으로 던지지 않는다).
    void releaseQuietly() {
      if (released) return;
      released = true;
      try {
        if (codec != null) codec.stop();
      } catch (Exception ignored) {
      }
      try {
        if (codec != null) codec.release();
      } catch (Exception ignored) {
      }
      codec = null;
      try {
        if (muxer != null) muxer.release();
      } catch (Exception ignored) {
      }
      muxer = null;
    }
  }

  private void releaseWake() {
    try {
      if (wake != null && wake.isHeld()) wake.release();
    } catch (Exception ignored) {
    }
    wake = null;
  }

  @Override
  public void onDestroy() {
    try {
      if (audioRecord != null && recording) stopRecording();
    } catch (Exception ignored) {
    }
    handler.removeCallbacks(ticker);
    if (running.get() == this) {
      if (!recording && !finalizing) live = null;
      running.clear();
    }
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  static int retryInput(java.util.function.IntSupplier input, Runnable drain,
      java.util.function.BooleanSupplier failed) {
    for (int attempt = 0; attempt < 50 && !failed.getAsBoolean(); attempt++) {
      int index = input.getAsInt();
      if (index >= 0) return index;
      drain.run();
    }
    return -1;
  }

  static int recoveryCount(File dir) {
    File[] pending = dir.listFiles((d, name) -> name.endsWith(".pcm") && new File(d, name).length() > 0);
    return pending == null ? 0 : pending.length;
  }

  static synchronized int collectRecovery(File cache, File dir) {
    if (!dir.isDirectory() && !dir.mkdirs()) return 0;
    File[] legacy = cache.listFiles((d,n) -> n.matches("rec_pcm_[0-9]+\\.pcm"));
    if (legacy != null) for (File file : legacy) {
      if (file.length() == 0) { file.delete(); continue; }
      try {
        File dest = new File(dir, file.getName());
        if (dest.exists()) dest = File.createTempFile("rec_pcm_", ".pcm", dir);
        if (!file.renameTo(dest)) continue;
        LocalStore.saveFile(new File(dir, dest.getName() + ".pending"),
            dest.lastModified() + "\n" + SAMPLE_RATE + "\nmono-s16le\n" + dest.getName());
      } catch (Exception ignored) {}
    }
    File[] markers = dir.listFiles((d,n) -> n.matches("rec_pcm_[0-9]+\\.pcm\\.pending"));
    if (markers != null) for (File marker : markers) {
      if (System.currentTimeMillis() - marker.lastModified() < 86400000L) continue;
      File pcm = new File(dir, marker.getName().replace(".pending", ""));
      if (java.nio.file.Files.notExists(pcm.toPath())) marker.delete();
    }
    return recoveryCount(dir);
  }
}
