package kr.hyuni.callbackup;

import android.content.*;

// 약속 알림의 [등록] · [삭제] 버튼을 처리한다(v1.2.6).
// 매니페스트에 등록된 수신기는 안드로이드가 직접 생성하므로 반드시 public 이어야 한다.
public final class CalendarActionReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (context == null || intent == null || intent.getAction() == null) return;
    Context c = context.getApplicationContext();
    String action = intent.getAction();
    String key = intent.getStringExtra(CalendarBridge.EXTRA_KEY);
    if (key == null || key.isEmpty()) return;
    final PendingResult pending = goAsync();
    new Thread(
            () -> {
              try {
                handle(c, action, key);
              } catch (Exception ignored) {
              } finally {
                pending.finish();
              }
            })
        .start();
  }

  private static void handle(Context c, String action, String key) {
    if (CalendarBridge.ACTION_REGISTER.equals(action)) {
      Vault v = new Vault(c);
      CalendarStore.Record rec = CalendarStore.findByKey(c, key);
      if (rec == null || rec.event == null) return;
      CalendarBridge.Outcome out = CalendarBridge.registerNow(c, v, rec);
      if (out == null) return; // 실패 → 알림을 남겨 두어 다시 시도할 수 있게 한다.
      if (CalendarStoreData.STATUS_REGISTERED.equals(out.status)) {
        CalendarStore.Record latest = CalendarStore.findByKey(c, key);
        if (latest != null) CalendarBridge.notifyAuto(c, latest, CalendarDates.parseIso(latest.anchor));
      } else {
        CalendarBridge.cancelNotice(c, key);
      }
    } else if (CalendarBridge.ACTION_DELETE.equals(action)) {
      // 삭제에 실패하면 알림과 등록 상태를 그대로 둔다.
      CalendarBridge.undoRegistration(c, key);
    }
  }
}
