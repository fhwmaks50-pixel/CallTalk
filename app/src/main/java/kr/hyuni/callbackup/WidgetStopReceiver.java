package kr.hyuni.callbackup;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

// 위젯·알림의 '중지' 버튼. 서비스를 멈추면 Recorder.onDestroy 가 녹음을 마무리(저장)한다.
// 앱 화면이 꺼져 있을 때도 결과를 알 수 있게 저장·버림 안내를 가볍게 토스트로 보여 준다.
public final class WidgetStopReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (context == null || intent == null) return;
    boolean wasRecording = Recorder.isRecording();
    Recorder.stop(context);
    RecorderWidgetProvider.refresh(context);
    if (!wasRecording) return;
    final Context app = context.getApplicationContext();
    new Handler(Looper.getMainLooper())
        .postDelayed(
            () -> {
              try {
                if (Recorder.isRecording() || Recorder.isFinalizing()) return;
                String discard = Recorder.lastDiscardReason();
                if (discard != null && !discard.isEmpty()) {
                  // 버림 사유는 activity 가 보여 줄 때를 위해 지우지 않고 그대로 둔다.
                  Toast.makeText(app, discard, Toast.LENGTH_LONG).show();
                  return;
                }
                String savedId = Recorder.lastSavedId();
                if (savedId != null && !savedId.isEmpty())
                  Toast.makeText(app, "녹음을 저장했어요", Toast.LENGTH_SHORT).show();
              } catch (Exception ignored) {
              }
            },
            1500);
  }
}
