package kr.hyuni.callbackup;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.Toast;

// 홈 화면 '탭해서 녹음' 위젯의 시작 버튼.
// - 앱 화면을 열지 않고 그 자리에서 바로 녹음을 시작한다(Recorder.start).
// - 이미 녹음 중이면 토글: 그 자리에서 정지한다.
// - 마이크 권한이 없거나, Android 14+ 백그라운드 마이크 FGS 제한 등으로 시작하지 못하면
//   그때만 앱 화면(InboxActivity, autoRecord=true)을 열어 이어서 녹음을 시작하게 한다.
public final class WidgetStartReceiver extends BroadcastReceiver {
  static final String ACTION_WIDGET_START = "kr.hyuni.callbackup.action.WIDGET_START";

  @Override
  public void onReceive(Context context, Intent intent) {
    if (context == null || intent == null) return;
    // 1) 이미 녹음 중이면 그 자리에서 정지(토글 안전).
    if (Recorder.isRecording()) {
      Recorder.stop(context);
      RecorderWidgetProvider.refresh(context);
      return;
    }
    // 2) 마이크 권한이 없으면 앱을 열어 권한 요청을 유도한다.
    boolean granted =
        Build.VERSION.SDK_INT < 23
            || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    if (!granted) {
      openApp(context);
      return;
    }
    // 3) 권한이 있으면 앱을 열지 않고 바로 녹음 시작.
    boolean started = false;
    try {
      started = Recorder.start(context);
    } catch (Exception e) {
      started = false;
    }
    if (started) {
      RecorderWidgetProvider.refresh(context);
      try {
        Toast.makeText(context, "녹음을 시작했어요", Toast.LENGTH_SHORT).show();
      } catch (Exception ignored) {
      }
    } else {
      // ForegroundServiceStartNotAllowedException·SecurityException 등 → 그때만 앱으로 fallback.
      openApp(context);
    }
  }

  // 앱 화면(InboxActivity)을 autoRecord=true 로 연다. 권한 요청·fallback 공용.
  static void openApp(Context context) {
    if (context == null) return;
    try {
      Intent i =
          new Intent(context, InboxActivity.class)
              .setAction(RecorderWidgetProvider.ACTION_AUTO_RECORD)
              .putExtra("autoRecord", true)
              .addFlags(
                  Intent.FLAG_ACTIVITY_NEW_TASK
                      | Intent.FLAG_ACTIVITY_SINGLE_TOP
                      | Intent.FLAG_ACTIVITY_CLEAR_TOP);
      context.startActivity(i);
    } catch (Exception ignored) {
    }
  }
}
