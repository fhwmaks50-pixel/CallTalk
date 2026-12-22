package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import androidx.work.ForegroundInfo;

final class BackupNotice {
  static final String CHANNEL = "calltalk_backup";
  static final int ID = 3128;
  final Context c;
  final NotificationManager manager;
  long last;

  BackupNotice(Context context) {
    c = context;
    manager = c.getSystemService(NotificationManager.class);
    NotificationChannel ch =
        new NotificationChannel(CHANNEL, "녹음 백업 진행", NotificationManager.IMPORTANCE_LOW);
    ch.setShowBadge(false);
    ch.setSound(null, null);
    ch.enableVibration(false);
    manager.createNotificationChannel(ch);
  }

  Notification render(String title, String text, int done, int total) {
    PendingIntent open =
        PendingIntent.getActivity(
            c,
            0,
            new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    PendingIntent pause =
        PendingIntent.getBroadcast(
            c, 1, new Intent(c, PauseReceiver.class), PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b =
        new Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_upload)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setProgress(Math.max(1, total), Math.min(done, total), total == 0)
            .addAction(
                new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(
                            c, android.R.drawable.ic_media_pause),
                        "자동 백업 끄기",
                        pause)
                    .build());
    if (Build.VERSION.SDK_INT >= 31)
      b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
    return b.build();
  }

  ForegroundInfo foreground() {
    Notification n = render("녹음업톡 준비 중", "백그라운드에서 녹음 목록 확인 중", 0, 0);
    if (Build.VERSION.SDK_INT >= 29)
      return new ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
    return new ForegroundInfo(ID, n);
  }

  void update(int done, int total, int uploaded, int errors, String detail) {
    long now = SystemClock.elapsedRealtime();
    if (now - last < 900 && done != total) return;
    last = now;
    String title =
        "녹음업톡  " + Continuous.percent(done, total) + "%  ·  " + done + " / " + total + "개 처리";
    String text = "업로드 " + uploaded + "개 · 오류 " + errors + "개  |  " + detail;
    try {
      manager.notify(ID, render(title, text, done, total));
    } catch (SecurityException ignored) {
    }
  }
}
