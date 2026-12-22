package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class InboxSyncTest {
  @Test
  public void emptyFirstBatchKeepsSkeletonUntilTranscriptFoundOrDone() {
    // First 3 recent months are empty (older months are still being scanned): do not publish.
    assertFalse(InboxSync.shouldPublish(false, false, false, true, 1));
    assertFalse(InboxSync.shouldPublish(false, false, false, true, 3));
    assertTrue(InboxSync.keepSkeleton(true, false));
    // First .txt appears in an older month: publish immediately.
    assertTrue(InboxSync.shouldPublish(false, false, true, false, 4));
    // Scanning finished with no transcripts at all: publish the empty final state.
    assertTrue(InboxSync.shouldPublish(true, false, false, true, 46));
    assertFalse(InboxSync.keepSkeleton(true, true));
  }

  @Test
  public void skeletonStaysOffOnceEntriesExist() {
    assertFalse(InboxSync.keepSkeleton(false, false));
    assertFalse(InboxSync.keepSkeleton(false, true));
    assertFalse(InboxSync.keepSkeleton(true, true));
  }

  @Test
  public void throttlesUpdatesAfterFirstPublish() {
    int gap = InboxSync.PUBLISH_EVERY_MONTHS;
    assertTrue(gap >= 3 && gap <= 5);
    // New entries right after a publish wait for the interval.
    assertFalse(InboxSync.shouldPublish(false, true, true, false, 1));
    assertFalse(InboxSync.shouldPublish(false, true, true, false, gap - 1));
    assertTrue(InboxSync.shouldPublish(false, true, true, false, gap));
    // No new entries in the interval: nothing to publish.
    assertFalse(InboxSync.shouldPublish(false, true, false, false, gap));
    assertFalse(InboxSync.shouldPublish(false, true, false, false, gap + 10));
    // Empty snapshot after a publish never publishes and never hides the skeleton early.
    assertFalse(InboxSync.shouldPublish(false, true, false, true, gap));
    // Final month always publishes.
    assertTrue(InboxSync.shouldPublish(true, true, false, true, 1));
    assertTrue(InboxSync.shouldPublish(true, true, true, false, 1));
  }
}
