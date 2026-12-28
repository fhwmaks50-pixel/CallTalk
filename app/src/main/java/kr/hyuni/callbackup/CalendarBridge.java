package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.CalendarContract;
import java.time.*;
import java.util.*;
import java.util.function.BooleanSupplier;

// 약속 캘린더 연동의 Android 쪽 다리(v1.2.6):
// - 새 통화 전사 직후 AI로 약속 한 건을 뽑아 CalendarPolicy 규칙대로 저장·알림·등록한다.
// - CalendarContract 로 캘린더 목록·등록·중복 확인·삭제를 처리하고, 알림 액션을 붙인다.
// 판단 규칙은 CalendarSettings/CalendarPolicy/CalendarExtract(순수)에 모아 둔다.
final class CalendarBridge {
  static final String CHANNEL = "calltalk_calendar";
  static final String ACTION_REGISTER = "kr.hyuni.callbackup.action.CALENDAR_REGISTER";
  static final String ACTION_DELETE = "kr.hyuni.callbackup.action.CALENDAR_DELETE";
  static final String EXTRA_KEY = "callKey";
  static final int NOTICE_CONFIRM = 4400, NOTICE_AUTO = 4600;
  static final String[] PERMISSIONS = {
    "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR"
  };
  static final String[] PROJECTION_ID = {
    CalendarContract.Calendars._ID,
    CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
    CalendarContract.Calendars.ACCOUNT_NAME,
    CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
    CalendarContract.Calendars.CALENDAR_COLOR
  };

  static final class Cal {
    String id = "", name = "", account = "";
    long color = 0;
    boolean writable = false;
  }

  static final class Outcome {
    final String status;
    final long eventId;

    Outcome(String status, long eventId) {
      this.status = status;
      this.eventId = eventId;
    }
  }

  private CalendarBridge() {}

  // ── 권한 ──────────────────────────────────────────────────────────────

  static boolean canRead(Context c) {
    return c != null
        && c.checkSelfPermission("android.permission.READ_CALENDAR")
            == PackageManager.PERMISSION_GRANTED;
  }

  static boolean canWrite(Context c) {
    return c != null
        && c.checkSelfPermission("android.permission.WRITE_CALENDAR")
            == PackageManager.PERMISSION_GRANTED;
  }

  // ── 새 통화 전사 직후 파이프라인 ──────────────────────────────────────

  // NewCallPipeline.afterTranscribe 에서 호출. 어떤 예외도 밖으로 던지지 않는다.
  static void afterTranscribe(
      Context context,
      Vault v,
      String txtId,
      String audioName,
      String rawText,
      BooleanSupplier active) {
    if (context == null || v == null) return;
    try {
      Context c = context.getApplicationContext();
      String mode = SettingsStore.calendarMode(v.p);
      if (CalendarSettings.isOff(mode)) return;
      if (NewCallPipeline.isLocalOnly(v) || !v.online()) return;
      String txt = txtId == null ? "" : txtId;
      String audio = audioName == null ? "" : audioName;
      if (rawText == null || rawText.trim().isEmpty()) return;
      CalendarStore.Record existing = CalendarStore.find(c, txt, audio);
      if (existing != null && !CalendarStoreData.STATUS_SUGGESTED.equals(existing.status)) return;

      String engine = CallerNameSuggester.pickEngine(v);
      if (engine.isEmpty() || !AiKeys.ready(v, engine)) return;
      if (!AiGuard.autoTranscribeAllowed(
          NewCallPipeline.isLocalOnly(v), v.online(), engine, AiKeys.on(v.p, engine), AiKeys.has(v, engine)))
        return;
      String secret = AiKeys.get(v, engine);
      if (secret.isEmpty()) return;
      String transcript = SummaryBackfillPolicy.balancedTranscript(rawText);
      if (transcript.isEmpty()) return;

      LocalDate anchor = CalendarExtract.anchorOf(audio, System.currentTimeMillis());
      String reply;
      try {
        reply = SummaryBackfill.ask(v, engine, secret, CalendarExtract.systemPrompt(anchor), transcript);
      } catch (Exception e) {
        return;
      }
      if (active != null && !active.getAsBoolean()) return;

      CalendarEvent event = CalendarExtract.parse(reply, anchor);
      if (event == null) return;
      boolean excludeStore = SettingsStore.calendarExcludeStore(v.p);
      String decision = CalendarPolicy.decide(event, mode, excludeStore, anchor);
      if (CalendarPolicy.ACT_NONE.equals(decision)) return;

      CalendarStore.Record rec =
          CalendarStore.putSuggested(c, txt, audio, event, anchor.toString(), System.currentTimeMillis());
      if (rec == null || !CalendarStoreData.STATUS_SUGGESTED.equals(rec.status)) return;

      boolean canWrite = canWrite(c);
      String calendarId = canWrite ? selectedCalendarId(c, v.p) : "";
      String plan = CalendarPolicy.plan(decision, canWrite && !calendarId.isEmpty());
      if (CalendarPolicy.isAutoPlan(plan)) {
        Outcome out = registerNow(c, v, rec);
        if (out != null && CalendarStoreData.STATUS_REGISTERED.equals(out.status)) {
          rec.status = CalendarStoreData.STATUS_REGISTERED;
          rec.eventId = out.eventId;
          notifyAuto(c, rec, anchor);
          return;
        }
        // 이미 있거나 등록에 실패했으면 알림을 띄우지 않는다(중복 알림 방지).
        if (out != null && CalendarStoreData.STATUS_DUPLICATE.equals(out.status)) return;
        // 등록 실패 → 캘린더 앱 편집 화면으로 안전 폴백.
        notifyConfirm(c, rec, anchor, true);
        return;
      }
      if (CalendarPolicy.needsConfirmNotice(plan)) {
        notifyConfirm(c, rec, anchor, CalendarPolicy.usesInsertIntent(plan));
      }
    } catch (Exception ignored) {
    }
  }

  // ── 캘린더 목록·선택 ──────────────────────────────────────────────────

  static List<Cal> calendars(Context c) {
    List<Cal> out = new ArrayList<>();
    if (!canRead(c)) return out;
    try (android.database.Cursor cur =
        c.getContentResolver()
            .query(
                CalendarContract.Calendars.CONTENT_URI,
                PROJECTION_ID,
                CalendarContract.Calendars.VISIBLE + "=1",
                null,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME + " ASC")) {
      if (cur == null) return out;
      while (cur.moveToNext()) {
        Cal cal = new Cal();
        cal.id = String.valueOf(cur.getLong(0));
        cal.name = cur.getString(1) == null ? "" : cur.getString(1);
        cal.account = cur.getString(2) == null ? "" : cur.getString(2);
        int level = cur.getInt(3);
        cal.color = cur.getLong(4);
        cal.writable = level >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR;
        out.add(cal);
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  // 저장된 대상 캘린더가 아직 쓰기 가능하면 그것, 아니면 쓰기 가능한 기본 캘린더.
  static String selectedCalendarId(Context c, SharedPreferences p) {
    String stored = SettingsStore.calendarId(p);
    List<Cal> list = calendars(c);
    if (!stored.isEmpty()) {
      for (Cal cal : list) if (cal.id.equals(stored) && cal.writable) return cal.id;
    }
    String fallback = "";
    for (Cal cal : list) {
      if (!cal.writable) continue;
      if (fallback.isEmpty()) fallback = cal.id;
      // 계정 소유자(OWNER) 캘린더를 우선한다.
      if (cal.account.endsWith("@gmail.com") || cal.account.endsWith("@googlemail.com")) return cal.id;
    }
    return fallback;
  }

  static String targetCalendarName(Context c, SharedPreferences p) {
    String stored = SettingsStore.calendarName(p);
    if (!stored.isEmpty()) return stored;
    String id = selectedCalendarId(c, p);
    for (Cal cal : calendars(c)) if (cal.id.equals(id)) return cal.name;
    return "기본 캘린더";
  }

  // ── 중복 확인·등록·삭제 ───────────────────────────────────────────────

  static long startMs(CalendarEvent e) {
    LocalDate d = e.parsedDate();
    if (d == null) return 0;
    // 종일 일정(시간 미정)은 캘린더 표준대로 UTC 자정을 쓴다.
    if (e.startTime == null) return d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    ZoneId z = ZoneId.systemDefault();
    LocalTime t = LocalTime.parse(e.startTime);
    return d.atTime(t).atZone(z).toInstant().toEpochMilli();
  }

  static long endMs(CalendarEvent e) {
    long start = startMs(e);
    if (start <= 0) return 0;
    if (e.startTime == null) return start + 24L * 60L * 60L * 1000L;
    return start + e.durationMin * 60_000L;
  }

  // 같은 날짜·시간대(±60분)에 비슷한 제목의 일정이 이미 있으면 그 이벤트 id, 없으면 -1.
  static long findDuplicateEvent(Context c, CalendarEvent e) {
    if (!canRead(c) || e == null) return -1;
    LocalDate target = e.parsedDate();
    if (target == null) return -1;
    ZoneId z = ZoneId.systemDefault();
    long pad = 24L * 60L * 60L * 1000L;
    long from = target.atStartOfDay(z).toInstant().toEpochMilli() - pad;
    long to = target.atStartOfDay(z).toInstant().toEpochMilli() + pad;
    try (android.database.Cursor cur =
        c.getContentResolver()
            .query(
                CalendarContract.Events.CONTENT_URI,
                new String[] {
                  CalendarContract.Events._ID,
                  CalendarContract.Events.TITLE,
                  CalendarContract.Events.DTSTART,
                  CalendarContract.Events.ALL_DAY
                },
                CalendarContract.Events.DELETED + "=0 AND "
                    + CalendarContract.Events.DTSTART + ">=? AND "
                    + CalendarContract.Events.DTSTART + "<?",
                new String[] {String.valueOf(from), String.valueOf(to)},
                null)) {
      if (cur == null) return -1;
      while (cur.moveToNext()) {
        long id = cur.getLong(0);
        String title = cur.getString(1) == null ? "" : cur.getString(1);
        long dt = cur.getLong(2);
        boolean allDay = cur.getInt(3) != 0;
        if (!CalendarDedupe.similar(title, e.title)) continue;
        if (e.startTime == null) {
          // 종일: 종일 일정은 UTC 자정 기준 날짜, 시간 일정은 기기 시간대의 날짜로 같은 날인지 본다.
          LocalDate existing =
              Instant.ofEpochMilli(dt)
                  .atZone(allDay ? ZoneOffset.UTC : z)
                  .toLocalDate();
          if (existing.equals(target)) return id;
        } else if (!allDay && CalendarPolicy.looksLikeDuplicate(dt, startMs(e), true)) {
          return id;
        }
      }
    } catch (Exception ignored) {
    }
    return -1;
  }

  static long insertEvent(Context c, String calendarId, CalendarEvent e, int reminderMin) {
    if (!canWrite(c) || e == null || calendarId == null || calendarId.isEmpty()) return -1;
    try {
      long calId;
      try {
        calId = Long.parseLong(calendarId);
      } catch (Exception ex) {
        return -1;
      }
      ContentValues cv = new ContentValues();
      cv.put(CalendarContract.Events.CALENDAR_ID, calId);
      cv.put(CalendarContract.Events.TITLE, e.title);
      cv.put(CalendarContract.Events.EVENT_TIMEZONE, ZoneId.systemDefault().getId());
      if (e.startTime != null) {
        cv.put(CalendarContract.Events.DTSTART, startMs(e));
        cv.put(CalendarContract.Events.DTEND, endMs(e));
        cv.put(CalendarContract.Events.ALL_DAY, 0);
      } else {
        cv.put(CalendarContract.Events.DTSTART, startMs(e));
        cv.put(CalendarContract.Events.DTEND, endMs(e));
        cv.put(CalendarContract.Events.ALL_DAY, 1);
        cv.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC");
      }
      if (!e.location.isEmpty()) cv.put(CalendarContract.Events.EVENT_LOCATION, e.location);
      if (!e.memo.isEmpty()) cv.put(CalendarContract.Events.DESCRIPTION, e.memo);
      cv.put(CalendarContract.Events.HAS_ALARM, reminderMin >= 0 ? 1 : 0);
      Uri uri = c.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, cv);
      if (uri == null) return -1;
      long id = Long.parseLong(uri.getLastPathSegment());
      if (id > 0 && reminderMin >= 0) {
        ContentValues r = new ContentValues();
        r.put(CalendarContract.Reminders.EVENT_ID, id);
        r.put(CalendarContract.Reminders.MINUTES, reminderMin);
        r.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
        try {
          c.getContentResolver().insert(CalendarContract.Reminders.CONTENT_URI, r);
        } catch (Exception ignored) {
        }
      }
      return id > 0 ? id : -1;
    } catch (Exception ex) {
      return -1;
    }
  }

  static boolean deleteEvent(Context c, long eventId) {
    if (!canWrite(c) || eventId <= 0) return false;
    try {
      Uri uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId);
      return c.getContentResolver().delete(uri, null, null) > 0;
    } catch (Exception e) {
      return false;
    }
  }

  // 등록 실행(자동 등록·알림 [등록]·앱 카드 [캘린더 등록] 공용). 실패하면 null.
  static Outcome registerNow(Context c, Vault v, CalendarStore.Record rec) {
    if (c == null || rec == null || rec.event == null) return null;
    String calendarId = selectedCalendarId(c, v == null ? null : v.p);
    if (calendarId.isEmpty()) return null;
    String fullKey = CalendarDedupe.recordKey(rec.key, rec.event.dedupeIdentity());
    if (CalendarStore.isCreated(c, fullKey)) {
      CalendarStore.setStatus(c, rec.key, CalendarStoreData.STATUS_DUPLICATE, 0, calendarId);
      return new Outcome(CalendarStoreData.STATUS_DUPLICATE, 0);
    }
    long existing = findDuplicateEvent(c, rec.event);
    if (existing > 0) {
      CalendarStore.setStatus(c, rec.key, CalendarStoreData.STATUS_DUPLICATE, 0, calendarId);
      return new Outcome(CalendarStoreData.STATUS_DUPLICATE, existing);
    }
    int reminder = v == null ? CalendarSettings.REMINDER_DEFAULT : SettingsStore.calendarReminderMin(v.p);
    long id = insertEvent(c, calendarId, rec.event, reminder);
    if (id <= 0) return null;
    CalendarStore.setStatus(c, rec.key, CalendarStoreData.STATUS_REGISTERED, id, calendarId);
    CalendarStore.markCreated(c, fullKey, System.currentTimeMillis());
    return new Outcome(CalendarStoreData.STATUS_REGISTERED, id);
  }

  // 자동 등록 알림의 [삭제] 또는 앱에서 되돌리기.
  static boolean undoRegistration(Context c, String key) {
    CalendarStore.Record rec = CalendarStore.findByKey(c, key);
    if (rec == null) return false;
    boolean deleted = rec.eventId <= 0 || deleteEvent(c, rec.eventId);
    CalendarStore.setStatus(c, key, CalendarStoreData.STATUS_IGNORED, 0, "");
    cancelNotice(c, key);
    // 다시 같은 약속이 후보로 올라와도 중복으로 막히지 않게 등록 기록을 지운다.
    CalendarStore.forgetCreated(c, CalendarDedupe.recordKey(rec.key, rec.event == null ? "" : rec.event.dedupeIdentity()));
    return deleted;
  }

  static void ignore(Context c, String key) {
    if (key == null || key.isEmpty()) return;
    CalendarStore.setStatus(c, key, CalendarStoreData.STATUS_IGNORED, 0, "");
    cancelNotice(c, key);
  }

  // ── Intent ────────────────────────────────────────────────────────────

  static Intent roomIntent(Context c, CalendarStore.Record rec) {
    Intent open =
        new Intent(c, RoomActivity.class)
            .putExtra("id", rec.txt == null ? "" : rec.txt)
            .putExtra("audio", "")
            .putExtra("title", Transcript.contact(rec.audio == null ? "" : rec.audio))
            .putExtra("owner", new Vault(c).owner())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    return open;
  }

  static Intent viewIntent(long eventId) {
    Uri uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId);
    return new Intent(Intent.ACTION_VIEW).setData(uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  }

  // WRITE_CALENDAR 권한이 없을 때 쓰는 안전 폴백: 캘린더 앱의 새 일정 편집 화면을 미리 채워 연다.
  static Intent insertIntent(CalendarEvent e, int reminderMin) {
    Intent i =
        new Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, e.title)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    if (e.parsedDate() != null) {
      i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs(e))
          .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs(e));
      if (e.startTime == null) i.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true);
    }
    if (!e.location.isEmpty()) i.putExtra(CalendarContract.Events.EVENT_LOCATION, e.location);
    if (!e.memo.isEmpty()) i.putExtra(CalendarContract.Events.DESCRIPTION, e.memo);
    return i;
  }

  // ── 알림 ──────────────────────────────────────────────────────────────

  static int noticeId(int base, String key) {
    return base + (key == null ? 0 : (key.hashCode() & 0x7ff));
  }

  static void ensureChannel(Context c) {
    try {
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
      NotificationChannel ch =
          new NotificationChannel(CHANNEL, "약속 캘린더 알림", NotificationManager.IMPORTANCE_DEFAULT);
      ch.setDescription("통화에서 찾은 약속을 알려 주고 캘린더에 등록해요");
      ch.setShowBadge(true);
      nm.createNotificationChannel(ch);
    } catch (Exception ignored) {
    }
  }

  static void cancelNotice(Context c, String key) {
    try {
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (nm == null) return;
      nm.cancel(noticeId(NOTICE_CONFIRM, key));
      nm.cancel(noticeId(NOTICE_AUTO, key));
    } catch (Exception ignored) {
    }
  }

  static void notifyConfirm(Context c, CalendarStore.Record rec, LocalDate anchor, boolean useInsert) {
    try {
      ensureChannel(c);
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (nm == null || rec == null || rec.event == null) return;
      String key = rec.key;
      cancelNotice(c, key);
      int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
      PendingIntent content =
          PendingIntent.getActivity(c, noticeId(NOTICE_CONFIRM + 1, key), roomIntent(c, rec), flags);
      PendingIntent action;
      if (useInsert || !canWrite(c)) {
        int reminder = SettingsStore.calendarReminderMin(new Vault(c).p);
        action =
            PendingIntent.getActivity(
                c, noticeId(NOTICE_CONFIRM + 2, key), insertIntent(rec.event, reminder), flags);
      } else {
        action =
            PendingIntent.getBroadcast(
                c,
                noticeId(NOTICE_CONFIRM + 2, key),
                new Intent(c, CalendarActionReceiver.class)
                    .setAction(ACTION_REGISTER)
                    .putExtra(EXTRA_KEY, key),
                flags);
      }
      String line = rec.event.displayLine(anchor);
      Notification n =
          new Notification.Builder(c, CHANNEL)
              .setSmallIcon(R.drawable.ic_upload)
              .setContentTitle("📅 약속을 찾았어요")
              .setContentText(line)
              .setStyle(new Notification.BigTextStyle().bigText(line + "\n눌러서 등록하거나 대화에서 확인하세요"))
              .setContentIntent(content)
              .setAutoCancel(true)
              .setVisibility(Notification.VISIBILITY_PRIVATE)
              .addAction(
                  new Notification.Action.Builder(android.R.drawable.ic_input_add, "등록", action)
                      .build())
              .build();
      nm.notify(noticeId(NOTICE_CONFIRM, key), n);
    } catch (Exception ignored) {
    }
  }

  static void notifyAuto(Context c, CalendarStore.Record rec, LocalDate anchor) {
    try {
      ensureChannel(c);
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (nm == null || rec == null || rec.event == null) return;
      String key = rec.key;
      cancelNotice(c, key);
      int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
      Intent open =
          rec.eventId > 0
              ? viewIntent(rec.eventId)
              : roomIntent(c, rec);
      PendingIntent content =
          PendingIntent.getActivity(c, noticeId(NOTICE_AUTO + 1, key), open, flags);
      PendingIntent delete =
          PendingIntent.getBroadcast(
              c,
              noticeId(NOTICE_AUTO + 2, key),
              new Intent(c, CalendarActionReceiver.class)
                  .setAction(ACTION_DELETE)
                  .putExtra(EXTRA_KEY, key),
              flags);
      String line = rec.event.displayLine(anchor);
      Notification n =
          new Notification.Builder(c, CHANNEL)
              .setSmallIcon(R.drawable.ic_upload)
              .setContentTitle("📅 캘린더에 등록했어요")
              .setContentText(line)
              .setStyle(new Notification.BigTextStyle().bigText(line + "\n잘못 등록됐으면 삭제를 눌러 되돌려요"))
              .setContentIntent(content)
              .setAutoCancel(true)
              .setVisibility(Notification.VISIBILITY_PRIVATE)
              .addAction(
                  new Notification.Action.Builder(android.R.drawable.ic_delete, "삭제", delete)
                      .build())
              .build();
      nm.notify(noticeId(NOTICE_AUTO, key), n);
    } catch (Exception ignored) {
    }
  }

  // 설정의 테스트 버튼: 1시간 뒤에 짧은 테스트 일정을 등록한다.
  static long insertTest(Context c, Vault v) {
    if (c == null || !canWrite(c)) return -1;
    String calId = selectedCalendarId(c, v == null ? null : v.p);
    if (calId.isEmpty()) return -1;
    LocalDateTime at = LocalDateTime.now().plusHours(1).withSecond(0).withNano(0);
    CalendarEvent e =
        new CalendarEvent(
            "녹음업톡 캘린더 테스트",
            at.toLocalDate().toString(),
            String.format(Locale.ROOT, "%02d:%02d", at.getHour(), at.getMinute()),
            30,
            "",
            "녹음업톡에서 등록한 테스트 일정이에요",
            CalendarEvent.HIGH,
            false);
    return insertEvent(c, calId, e, SettingsStore.calendarReminderMin(v == null ? null : v.p));
  }

  // 설정 줄에 보여 줄 최근 감지 결과 한 줄.
  static String lastDetected(Context c) {
    try {
      CalendarStore.Record rec = CalendarStore.latest(c);
      if (rec == null || rec.event == null) return "최근 감지한 약속 없음";
      LocalDate anchor = CalendarDates.parseIso(rec.anchor);
      String st;
      if (CalendarStoreData.STATUS_REGISTERED.equals(rec.status)) st = "등록됨";
      else if (CalendarStoreData.STATUS_IGNORED.equals(rec.status)) st = "무시됨";
      else if (CalendarStoreData.STATUS_DUPLICATE.equals(rec.status)) st = "이미 등록됨";
      else st = "확인 대기";
      return "최근 감지 · " + rec.event.displayLine(anchor) + " (" + st + ")";
    } catch (Exception e) {
      return "";
    }
  }
}
