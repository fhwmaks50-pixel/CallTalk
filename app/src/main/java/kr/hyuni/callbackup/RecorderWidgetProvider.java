package kr.hyuni.callbackup;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.*;
import android.widget.RemoteViews;

// 홈 화면 '원탭 녹음' 위젯.
// - 녹음 전: 탭하면 앱 화면을 열지 않고 그 자리에서 바로 녹음을 시작한다(WidgetStartReceiver).
//   마이크 권한이 없거나 백그라운드 시작이 막히면 그때만 앱을 열어 권한 요청·녹음을 이어 간다.
// - 녹음 중: 빨간 '녹음 중지' 모양으로 바뀌고, 탭하면 그 자리에서 녹음을 멈춘다(WidgetStopReceiver).
public final class RecorderWidgetProvider extends AppWidgetProvider {
  static final String ACTION_WIDGET_STOP = "kr.hyuni.callbackup.action.WIDGET_STOP";
  static final String ACTION_WIDGET_START = WidgetStartReceiver.ACTION_WIDGET_START;
  static final String ACTION_AUTO_RECORD = "kr.hyuni.callbackup.action.AUTO_RECORD";

  @Override
  public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
    if (ids == null) return;
    for (int id : ids) update(c, m, id);
  }

  static void refresh(Context c) {
    try {
      AppWidgetManager m = AppWidgetManager.getInstance(c);
      int[] ids = m.getAppWidgetIds(new ComponentName(c, RecorderWidgetProvider.class));
      if (ids == null) return;
      for (int id : ids) update(c, m, id);
    } catch (Exception ignored) {
    }
  }

  static void update(Context c, AppWidgetManager m, int id) {
    boolean rec = Recorder.isRecording();
    RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_recorder);
    if (rec) {
      rv.setImageViewResource(R.id.widget_icon, R.drawable.ic_stop_w);
      rv.setTextViewText(R.id.widget_text, "녹음 중지");
      rv.setTextColor(R.id.widget_text, 0xffffffff);
      rv.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_rec);
      rv.setOnClickPendingIntent(R.id.widget_root, stopIntent(c));
    } else {
      rv.setImageViewResource(R.id.widget_icon, R.drawable.ic_mic_w);
      rv.setTextViewText(R.id.widget_text, "탭해서 녹음");
      rv.setTextColor(R.id.widget_text, 0xff191f28);
      rv.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg);
      rv.setOnClickPendingIntent(R.id.widget_root, startIntent(c));
    }
    try {
      m.updateAppWidget(id, rv);
    } catch (Exception ignored) {
    }
  }

  static PendingIntent startIntent(Context c) {
    Intent i =
        new Intent(c, WidgetStartReceiver.class).setAction(ACTION_WIDGET_START);
    return PendingIntent.getBroadcast(
        c, 10, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  static PendingIntent stopIntent(Context c) {
    Intent i = new Intent(c, WidgetStopReceiver.class).setAction(ACTION_WIDGET_STOP);
    return PendingIntent.getBroadcast(
        c, 11, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }
}
