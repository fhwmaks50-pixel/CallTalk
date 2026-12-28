package kr.hyuni.callbackup;

import android.content.*;
import java.time.LocalDate;

// 약속 알림의 [등록] · [삭제] 버튼을 처리한다(v1.2.6).
final class CalendarActionReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (context == null || intent == null || intent.getAction() == null) return;
    Context c = context.getApplicationContext();
    String action = intent.getAction();
    String key = intent.getStringExtra(CalendarBridge.EXTRA_KEY);
    if (key == null || key.isEmpty()) return;
    try {
      if (CalendarBridge.ACTION_REGISTER.equals(action)) {
        Vault v = new Vault(c);
        CalendarStore.Record rec = CalendarStore.findByKey(c, key);
        if (rec == null || rec.event == null) return;
        CalendarBridge.Outcome out = CalendarBridge.registerNow(c, v, rec);
        if (out == null) return;
        if (CalendarStoreData.STATUS_REGISTERED.equals(out.status)) {
          rec.eventId = out.eventId;
          CalendarBridge.notifyAuto(c, rec, CalendarDates.parseIso(rec.anchor));
        } else {
          CalendarBridge.cancelNotice(c, key);
        }
      } else if (CalendarBridge.ACTION_DELETE.equals(action)) {
        CalendarBridge.undoRegistration(c, key);
      }
    } catch (Exception ignored) {
    }
  }
}
