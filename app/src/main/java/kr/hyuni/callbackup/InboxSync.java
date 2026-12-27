package kr.hyuni.callbackup;

// Pure rules for progressively publishing the inbox list while Drive month folders are scanned.
final class InboxSync {
  // After the first transcript is shown, refresh the list at most about every 4 months.
  static final int PUBLISH_EVERY_MONTHS = 4;

  // Keep the loading skeleton (and any cached list) while the scan has found nothing yet
  // and older months are still being checked.
  static boolean keepSkeleton(boolean entriesEmpty, boolean done) {
    return entriesEmpty && !done;
  }

  static boolean shouldPublish(
      boolean done,
      boolean published,
      boolean hasNew,
      boolean fetchedEmpty,
      int monthsSincePublish) {
    if (done) return true;
    if (fetchedEmpty) return false;
    if (!published) return true;
    return hasNew && monthsSincePublish >= PUBLISH_EVERY_MONTHS;
  }

  static boolean replaceCache(int ticket, int epoch, int completed, int total) {
    return ticket == epoch && completed == total && total >= 0;
  }
}
