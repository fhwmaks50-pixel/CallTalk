package kr.hyuni.callbackup;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class RecordingTree {
  static boolean blocked(File f) {
    for (File d = f; d != null; d = d.getParentFile()) {
      String n = d.getName().toLowerCase(Locale.ROOT);
      if (n.matches(
          "music|musics|movies?|videos?|dcim|ringtones|notifications|alarms|podcasts|audiobooks|음악|동영상|영화|뮤직|벨소리"))
        return true;
    }
    return false;
  }

  static boolean candidate(File f) {
    return f != null && audioName(f.getName());
  }

  static boolean audioName(String name) {
    if (name == null) return false;
    String n = name.toLowerCase(Locale.ROOT);
    return n.matches(
        ".+\\.(m4a|m4b|mp3|amr|amrwb|amr-wb|awb|aac|adts|wav|wave|3ga|3gp|3gp2|3gpp|3gpp2|3g2|mp4|ogg|oga|opus|flac|webm|wma|mpga|mpeg|mp2|mka|caf|aif|aiff|pcm|qcp|silk|evs|ac3|au|snd|weba|mp4a|m4r|m4p|oggopus|sbc|vorbis|alac|m4f|dss|ds2|spx|mkv|mov)");
  }

  static boolean accept(
      boolean audio, boolean video, boolean music, boolean recording, boolean songTags) {
    return audio && !video && !songTags && (!music || recording);
  }

  java.util.function.Predicate<File> extraAudio = f -> false;
  int errors;

  List<File> scan(Set<String> roots, Set<String> excluded) {
    Set<File> seen = new HashSet<>();
    List<File> out = new ArrayList<>();
    Deque<File> todo = new ArrayDeque<>();
    for (String path : roots) todo.add(new File(path));
    while (!todo.isEmpty() && !Thread.currentThread().isInterrupted()) {
      File f = todo.removeFirst();
      try {
        if (f.isHidden()
            || Files.isSymbolicLink(f.toPath())
            || excluded.contains(f.getPath())
            || !f.getCanonicalFile().equals(f)
            || !seen.add(f)) continue;
        if (f.isDirectory()) {
          if (blocked(f)) continue;
          File[] a = f.listFiles();
          if (a == null) {
            errors++;
            continue;
          }
          Collections.addAll(todo, a);
        } else if (f.isFile() && (candidate(f) || extraAudio.test(f))) {
          if (f.canRead()) out.add(f);
          else errors++;
        }
      } catch (Exception e) {
        errors++;
      }
    }
    Map<File, Long> times = new HashMap<>();
    for (File f : out) times.put(f, f.lastModified());
    out.sort(Comparator.<File>comparingLong(times::get).reversed().thenComparing(File::getPath));
    return out;
  }
}
