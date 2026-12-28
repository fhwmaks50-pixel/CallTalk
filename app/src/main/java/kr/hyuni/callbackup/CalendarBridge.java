package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.CalendarContract;
import java.io.File;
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
  // 알림은 통화 키를 태그로 쓰고, 식별자는 종류별로 고정한다(다른 약속·녹음 알림과 겹치지 않게).
  static final int NOTICE_CONFIRM = 4400, NOTICE_AUTO = 4600;
  static final String[] PERMISSIONS = {
    "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR"
  };
  static final String[] PROJECTION_CAL = {
    CalendarContract.Calendars._ID,
    CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
    CalendarContract.Calendars.ACCOUNT_NAME,
    CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
    CalendarContract.Calendars.CALENDAR_COLOR
  };
  static final String ERR = "error";

  static final class Cal {
    String id = "", name = "", account = "";
    long color = 0;
    boolean writable = false, owner = false;
  }

  static final class Outcome {
    final String status;
    final long eventId;

    Outcome(String status, long eventId) {
      this.status = status;
      this.eventId = eventId;
    }
  }

  static final class Dup {
    boolean found = false, error = false;
    long id = 0;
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
  // recordedMs: 녹음 파일 시각(기준일 계산용, 0이면 파일 이름→현재).
  static void afterTranscribe(
      Context context,
      Vault v,
      String txtId,
      String audioName,
      String rawText,
      long recordedMs,
      BooleanSupplier active) {
    if (context == null || v == null) return;
    try {
      Context c = context.getApplicationContext();
      if (CalendarSettings.isOff(SettingsStore.calendarMode(v.p))) return;
      if (NewCallPipeline.isLocalOnly(v) || !v.online()) return;
      String txt = txtId == null ? "" : txtId;
      String audio = audioName == null ? "" : audioName;
      String owner = v.owner();
      if (rawText == null || rawText.trim().isEmpty()) return;
      CalendarStore.Record existing = CalendarStore.find(c, txt, audio, owner);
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

      // 긴 통화는 일부가 생략돼 취소·정정을 놓칠 수 있어 자동 등록을 막는다.
      boolean truncated =
          SummaryBackfillPolicy.bodyOf(rawText).trim().length() > SummaryBackfillPolicy.MAX_INPUT_CHARS;
      long editStamp = EditStamp.get(c, txt);
      LocalDate anchor = CalendarExtract.anchorOf(audio, recordedMs);
      String reply;
      try {
        reply = SummaryBackfill.ask(v, engine, secret, CalendarExtract.systemPrompt(anchor), transcript);
      } catch (Exception e) {
        return;
      }
      if (active != null && !active.getAsBoolean()) return;
      // 분석 중 계정·모드·로컬 전용·통화 편집이 바뀌었으면 결과를 버린다.
      if (!owner.equals(v.owner())) return;
      if (NewCallPipeline.isLocalOnly(v) || !v.online()) return;
      String mode = SettingsStore.calendarMode(v.p);
      if (CalendarSettings.isOff(mode)) return;
      if (EditStamp.get(c, txt) != editStamp || PendingQueue.blocksWrite(c, owner, txt)) return;

      CalendarEvent event = CalendarExtract.parse(reply, anchor);
      if (event == null) return;
      boolean excludeStore = SettingsStore.calendarExcludeStore(v.p);
      String decision = CalendarPolicy.decide(event, mode, excludeStore, anchor, System.currentTimeMillis());
      if (CalendarPolicy.ACT_NONE.equals(decision)) return;
      if (truncated && CalendarPolicy.ACT_AUTO.equals(decision)) decision = CalendarPolicy.ACT_CONFIRM;

      CalendarStore.Record rec =
          CalendarStore.putSuggested(c, txt, audio, owner, event, anchor.toString(), System.currentTimeMillis());
      if (rec == null || !CalendarStoreData.STATUS_SUGGESTED.equals(rec.status)) return;

      // 이미 같은 날짜·시간대에 비슷한 일정이 있으면 새로 제안하지 않는다.
      if (canRead(c)) {
        Dup dup = checkDuplicate(c, event);
        if (dup.found) {
          CalendarStore.setStatus(c, rec.key, CalendarStoreData.STATUS_DUPLICATE, 0, "");
          return;
        }
      }

      boolean direct = canWrite(c) && !selectedCalendarId(c, v.p).isEmpty();
      String plan = CalendarPolicy.plan(decision, direct);
      if (CalendarPolicy.isAutoPlan(plan)) {
        Outcome out = registerNow(c, v, rec);
        if (out != null && CalendarStoreData.STATUS_REGISTERED.equals(out.status)) {
          rec.status = CalendarStoreData.STATUS_REGISTERED;
          rec.eventId = out.eventId;
          notifyAuto(c, rec, anchor);
          return;
        }
        if (out != null && CalendarStoreData.STATUS_DUPLICATE.equals(out.status)) return;
        // 조회 실패·등록 실패 → 캘린더 앱 편집 화면으로 안전 폴백.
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
                PROJECTION_CAL,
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
        cal.owner = level == CalendarContract.Calendars.CAL_ACCESS_OWNER;
        out.add(cal);
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  // 사용자가 고른 캘린더가 아직 쓰기 가능하면 그것. 고른 캘린더가 사라졌으면
  // 다른 계정 캘린더로 몰래 옮기지 않고 ""를 돌려준다(다시 고르게 안내).
  // 고른 적이 없을 때만 쓰기 가능한 기본 캘린더를 고른다(소유자·Gmail 계정 우선).
  static String selectedCalendarId(Context c, SharedPreferences p) {
    String stored = SettingsStore.calendarId(p);
    List<Cal> list = calendars(c);
    if (!stored.isEmpty()) {
      for (Cal cal : list) if (cal.id.equals(stored) && cal.writable) return cal.id;
      return "";
    }
    Cal best = null;
    int bestScore = -1;
    for (Cal cal : list) {
      if (!cal.writable) continue;
      int score = (cal.owner ? 2 : 0)
          + (cal.account.endsWith("@gmail.com") || cal.account.endsWith("@googlemail.com") ? 1 : 0);
      if (score > bestScore) {
        best = cal;
        bestScore = score;
      }
    }
    return best == null ? "" : best.id;
  }

  static String targetCalendarName(Context c, SharedPreferences p) {
    String stored = SettingsStore.calendarName(p);
    String storedId = SettingsStore.calendarId(p);
    if (!storedId.isEmpty() && selectedCalendarId(c, p).isEmpty())
      return "선택한 캘린더를 찾을 수 없어요 · 다시 선택해 주세요";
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

  // 같은 날짜·시간대(±60분)에 비슷한 제목의 일정이 이미 있는지. 조회 실패는 error 로 구분한다.
  static Dup checkDuplicate(Context c, CalendarEvent e) {
    Dup out = new Dup();
    if (!canRead(c) || e == null) return out;
    LocalDate target = e.parsedDate();
    if (target == null) return out;
    ZoneId z = ZoneId.systemDefault();
    long from, to;
    if (e.startTime == null) {
      long utc = target.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
      from = utc - 36L * 60L * 60L * 1000L;
      to = utc + 60L * 60L * 60L * 1000L;
    } else {
      long s = startMs(e);
      from = s - CalendarPolicy.DUPLICATE_WINDOW_MS;
      to = s + CalendarPolicy.DUPLICATE_WINDOW_MS;
    }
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
      if (cur == null) {
        out.error = true;
        return out;
      }
      while (cur.moveToNext()) {
        long id = cur.getLong(0);
        String title = cur.getString(1) == null ? "" : cur.getString(1);
        long dt = cur.getLong(2);
        boolean allDay = cur.getInt(3) != 0;
        if (!CalendarDedupe.similar(title, e.title)) continue;
        if (e.startTime == null) {
          // 종일: 종일 일정은 UTC 자정 기준 날짜, 시간 일정은 기기 시간대의 날짜로 같은 날인지 본다.
          LocalDate existing =
              Instant.ofEpochMilli(dt).atZone(allDay ? ZoneOffset.UTC : z).toLocalDate();
          if (existing.equals(target)) {
            out.found = true;
            out.id = id;
            return out;
          }
        } else if (!allDay && CalendarPolicy.looksLikeDuplicate(dt, startMs(e), true)) {
          out.found = true;
          out.id = id;
          return out;
        }
      }
    } catch (Exception ex) {
      out.error = true;
    }
    return out;
  }

  // 같은 일정이 이미 있는지(이름 무관, 이벤트 id로). 삭제 뒤 '이미 없음' 확인에도 쓴다.
  static boolean eventExists(Context c, long eventId) {
    if (!canRead(c) || eventId <= 0) return false;
    try (android.database.Cursor cur =
        c.getContentResolver()
            .query(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
                new String[] {CalendarContract.Events._ID, CalendarContract.Events.DELETED},
                null,
                null,
                null)) {
      if (cur == null) return false;
      while (cur.moveToNext()) return cur.getInt(1) == 0;
    } catch (Exception ignored) {
    }
    return false;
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
        boolean alarm = false;
        try {
          alarm = c.getContentResolver().insert(CalendarContract.Reminders.CONTENT_URI, r) != null;
        } catch (Exception ignored) {
        }
        if (!alarm) {
          // 미리 알림을 못 붙였으면 일정의 알림 표시를 내려 둔다.
          try {
            ContentValues off = new ContentValues();
            off.put(CalendarContract.Events.HAS_ALARM, 0);
            c.getContentResolver()
                .update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), off, null, null);
          } catch (Exception ignored) {
          }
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

  // 삭제 성공 또는 이미 캘린더에 없는 것을 확인했을 때만 true.
  static boolean deleteEventOrGone(Context c, long eventId) {
    if (eventId <= 0) return true;
    if (!canWrite(c)) return false;
    if (deleteEvent(c, eventId)) return true;
    if (canRead(c) && !eventExists(c, eventId)) return true;
    return false;
  }

  // 등록 실행(자동 등록·알림 [등록]·앱 카드 [캘린더 등록] 공용).
  // 통째로 잠가 중복 검사→삽입→기록 저장이 겹쳐 두 번 등록되지 않게 한다. 실패하면 null.
  static synchronized Outcome registerNow(Context c, Vault v, CalendarStore.Record rec) {
    if (c == null || rec == null) return null;
    CalendarStore.Record latest = CalendarStore.findByKey(c, rec.key);
    if (latest == null || latest.event == null) return null;
    if (v != null && !CalendarStore.ownerMatches(latest, v.owner())) return null;
    // 이미 완료됐거나 무시한 후보에는 오래된 요청이 상태를 바꾸지 않는다.
    if (!CalendarStoreData.STATUS_SUGGESTED.equals(latest.status))
      return new Outcome(latest.status, latest.eventId);
    String calendarId = selectedCalendarId(c, v == null ? null : v.p);
    if (calendarId.isEmpty()) return null;
    String fullKey = CalendarDedupe.recordKey(latest.key, latest.event.dedupeIdentity());
    if (CalendarStore.isCreated(c, fullKey)) {
      CalendarStore.setStatus(c, latest.key, CalendarStoreData.STATUS_DUPLICATE, 0, calendarId);
      return new Outcome(CalendarStoreData.STATUS_DUPLICATE, 0);
    }
    Dup dup = checkDuplicate(c, latest.event);
    if (dup.error) return new Outcome(ERR, 0);
    if (dup.found) {
      CalendarStore.setStatus(c, latest.key, CalendarStoreData.STATUS_DUPLICATE, 0, calendarId);
      return new Outcome(CalendarStoreData.STATUS_DUPLICATE, dup.id);
    }
    int reminder = v == null ? CalendarSettings.REMINDER_DEFAULT : SettingsStore.calendarReminderMin(v.p);
    long id = insertEvent(c, calendarId, latest.event, reminder);
    if (id <= 0) return null;
    if (!CalendarStore.setStatus(c, latest.key, CalendarStoreData.STATUS_REGISTERED, id, calendarId)) {
      // 등록은 됐는데 기록을 못 남겼으면 되돌린다(고아 일정 방지).
      deleteEvent(c, id);
      return null;
    }
    CalendarStore.markCreated(c, fullKey, System.currentTimeMillis());
    return new Outcome(CalendarStoreData.STATUS_REGISTERED, id);
  }

  // 자동 등록 알림의 [삭제] 또는 앱 카드의 삭제(되돌리기).
  // 캘린더에서 실제로 지워졌거나 이미 없음을 확인했을 때만 상태를 바꾼다.
  static synchronized boolean undoRegistration(Context c, String key) {
    CalendarStore.Record rec = CalendarStore.findByKey(c, key);
    if (rec == null) return false;
    if (rec.eventId > 0) {
      boolean gone = deleteEventOrGone(c, rec.eventId);
      if (!gone) return false;
    }
    CalendarStore.setStatus(c, key, CalendarStoreData.STATUS_IGNORED, 0, "");
    cancelNotice(c, key);
    // 다시 같은 약속이 후보로 올라와도 중복으로 막히지 않게 등록 기록을 지운다.
    if (rec.event != null)
      CalendarStore.forgetCreated(c, CalendarDedupe.recordKey(rec.key, rec.event.dedupeIdentity()));
    return true;
  }

  static synchronized void ignore(Context c, String key) {
    if (key == null || key.isEmpty()) return;
    CalendarStore.Record rec = CalendarStore.findByKey(c, key);
    if (rec != null && CalendarStoreData.STATUS_REGISTERED.equals(rec.status)) return;
    CalendarStore.setStatus(c, key, CalendarStoreData.STATUS_IGNORED, 0, "");
    cancelNotice(c, key);
  }

  // 통화가 삭제되면 그 통화의 약속 후보와 알림도 정리한다(이미 등록된 캘린더 일정은 건드리지 않음).
  static void removeCall(Context c, String txtId, String audioName) {
    try {
      CalendarStore.Record rec = CalendarStore.removeCall(c, txtId, audioName);
      if (rec != null) cancelNotice(c, rec.key);
    } catch (Exception ignored) {
    }
  }

  // 로그아웃: 다른 계정의 약속이 남지 않게 저장소와 알림을 모두 비운다.
  static void clearAll(Context c) {
    try {
      for (String key : CalendarStore.keys(c)) cancelNotice(c, key);
      CalendarStore.clear(c);
    } catch (Exception ignored) {
    }
  }

  // ── Intent ────────────────────────────────────────────────────────────

  // 알림 본문을 눌러 통화방을 열 때, 목록 캐시에서 원본 오디오 id·날짜·크기·전사 버전을 채워
  // 녹음 재생과 '이 통화 삭제'(원본 오디오 포함)가 정상 동작하게 한다.
  static Intent roomIntent(Context c, CalendarStore.Record rec) {
    String owner = new Vault(c).owner();
    String txt = rec.txt == null ? "" : rec.txt;
    InboxCache.Item found = null;
    try {
      for (InboxCache.Item it : InboxCache.load(new File(c.getFilesDir(), "inbox_cache.json"), owner)) {
        if (it != null && txt.equals(it.id)) {
          found = it;
          break;
        }
      }
    } catch (Exception ignored) {
    }
    String title =
        found != null && found.title != null && !found.title.isEmpty()
            ? found.title
            : Transcript.contact(rec.audio == null ? "" : rec.audio);
    return new Intent(c, RoomActivity.class)
        .putExtra("id", txt)
        .putExtra("audio", found != null ? found.audio : "")
        .putExtra("title", title)
        .putExtra("date", found != null ? found.date : 0L)
        .putExtra("size", found != null ? found.size : 0L)
        .putExtra("version", found != null ? found.version : "")
        .putExtra("owner", owner)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
  }

  static Intent viewIntent(long eventId) {
    Uri uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId);
    return new Intent(Intent.ACTION_VIEW).setData(uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  }

  // WRITE_CALENDAR 권한이 없을 때 쓰는 안전 폴백: 캘린더 앱의 새 일정 편집 화면을 미리 채워 연다.
  // 화면(Activity)에서 startActivityForResult 로 부를 수 있도록 NEW_TASK 는 붙이지 않는다.
  static Intent insertIntent(CalendarEvent e) {
    Intent i =
        new Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, e.title);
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

  // 통화 키별로 겹치지 않는 PendingIntent 요청 번호.
  static int reqCode(String key, int kind) {
    return (key == null ? 0 : key.hashCode()) * 8 + kind;
  }

  static Intent broadcastIntent(Context c, String action, String key, int kind) {
    return new Intent(c, CalendarActionReceiver.class)
        .setAction(action)
        .setData(Uri.parse("calltalk://calendar/" + kind + "/" + Uri.encode(key == null ? "" : key)))
        .putExtra(EXTRA_KEY, key);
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
      if (nm == null || key == null) return;
      nm.cancel(key, NOTICE_CONFIRM);
      nm.cancel(key, NOTICE_AUTO);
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
          PendingIntent.getActivity(c, reqCode(key, 11), roomIntent(c, rec), flags);
      // 직접 등록이 불가능하면(쓰기 권한 없음·대상 캘린더 없음) 캘린더 앱 편집 화면으로 연다.
      boolean direct = canWrite(c) && !selectedCalendarId(c, new Vault(c).p).isEmpty();
      PendingIntent action;
      if (useInsert || !direct) {
        Intent ins = insertIntent(rec.event).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        action = PendingIntent.getActivity(c, reqCode(key, 12), ins, flags);
      } else {
        action =
            PendingIntent.getBroadcast(
                c, reqCode(key, 12), broadcastIntent(c, ACTION_REGISTER, key, 12), flags);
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
      nm.notify(key, NOTICE_CONFIRM, n);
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
      Intent open = rec.eventId > 0 ? viewIntent(rec.eventId) : roomIntent(c, rec);
      PendingIntent content = PendingIntent.getActivity(c, reqCode(key, 21), open, flags);
      PendingIntent delete =
          PendingIntent.getBroadcast(
              c, reqCode(key, 22), broadcastIntent(c, ACTION_DELETE, key, 22), flags);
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
      nm.notify(key, NOTICE_AUTO, n);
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
