package kr.hyuni.callbackup;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// 빠른 로딩(전사 미리 받기)의 영구 전사 저장소 도우미(순수 자바 — 호스트 단위 테스트 대상).
// - 영구 저장: filesDir/transcripts/preview-<version>
// - 호환: 예전 cacheDir/preview-<version> 이 있으면 읽기 폴백·영구 승격에 쓴다.
// - 쓰기는 같은 폴더의 임시 파일(createTempFile)에 쓴 뒤 원자적으로 바꿔 끼운다.
final class TranscriptStore {
  static final String DIR = "transcripts";
  static final String PREFIX = "preview-";
  // 전사문 한 건의 최대 크기(바이트). 이보다 큰 파일은 메모리 부족을 막기 위해 저장하지 않는다.
  static final long MAX_BYTES = 4_000_000L;
  private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<>();

  private TranscriptStore() {}

  static boolean validVersion(String version) {
    return version != null && version.matches("[a-fA-F0-9]{64}");
  }

  // 같은 파일에 대한 write()와 delete()가 같은 락을 쓰도록 경로 기준으로 공유한다.
  static Object lockFor(File file) {
    return LOCKS.computeIfAbsent(file.getAbsolutePath(), k -> new Object());
  }

  static File dir(File filesDir) {
    return new File(filesDir, DIR);
  }

  static File permanent(File filesDir, String version) {
    return new File(dir(filesDir), PREFIX + version);
  }

  static File legacy(File cacheDir, String version) {
    return new File(cacheDir, PREFIX + version);
  }

  static boolean hasPermanent(File filesDir, String version) {
    if (!validVersion(version)) return false;
    File f = permanent(filesDir, version);
    return f.isFile() && f.length() > 0;
  }

  // 영구 저장소 → 예전 cacheDir 순서로 찾는다. 없으면 null.
  static File find(File filesDir, File cacheDir, String version) {
    if (!validVersion(version)) return null;
    File p = permanent(filesDir, version);
    if (p.isFile() && p.length() > 0) return p;
    if (cacheDir != null) {
      File c = legacy(cacheDir, version);
      if (c.isFile() && c.length() > 0) return c;
    }
    return null;
  }

  static String read(File filesDir, File cacheDir, String version) {
    File f = find(filesDir, cacheDir, version);
    if (f == null || f.length() > MAX_BYTES) return null;
    try {
      return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    } catch (Exception e) {
      return null;
    }
  }

  // 영구 저장소에 실제로 저장된 버전 집합(파일 이름 preview-<version> 기준).
  static Set<String> versions(File filesDir) {
    Set<String> out = new HashSet<>();
    File[] list = dir(filesDir).listFiles();
    if (list == null) return out;
    for (File f : list) {
      if (f == null || !f.isFile()) continue;
      String n = f.getName();
      if (!n.startsWith(PREFIX)) continue;
      String v = n.substring(PREFIX.length());
      if (validVersion(v)) out.add(v);
    }
    return out;
  }

  // 대상 폴더에 임시 파일을 쓴 뒤 원자적으로 바꿔 끼운다. 실패하면 기존 파일은 그대로 둔다.
  static boolean write(File dir, String name, byte[] bytes) {
    if (dir == null || name == null || bytes == null) return false;
    File target = new File(dir, name);
    synchronized (lockFor(target)) {
      if (!dir.isDirectory() && !dir.mkdirs()) return false;
      File tmp = null;
      try {
        tmp = File.createTempFile(name + ".", ".tmp", dir);
        try (FileOutputStream out = new FileOutputStream(tmp)) {
          out.write(bytes);
          out.getFD().sync();
        }
        try {
          Files.move(
              tmp.toPath(),
              target.toPath(),
              StandardCopyOption.REPLACE_EXISTING,
              StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
          Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        tmp = null;
        return true;
      } catch (Exception e) {
        return false;
      } finally {
        if (tmp != null) tmp.delete();
      }
    }
  }

  // 빠른 로딩 ON: 영구 저장소(filesDir/transcripts/preview-<version>)에 원자적으로 저장.
  static boolean save(File filesDir, String version, byte[] bytes) {
    if (filesDir == null || !validVersion(version) || bytes == null) return false;
    if (bytes.length > MAX_BYTES) return false;
    return write(dir(filesDir), PREFIX + version, bytes);
  }

  // 빠른 로딩 OFF: 기존 방식대로 cacheDir/preview-<version> 에 저장.
  static boolean saveLegacy(File cacheDir, String version, byte[] bytes) {
    if (cacheDir == null || !validVersion(version) || bytes == null) return false;
    if (bytes.length > MAX_BYTES) return false;
    return write(cacheDir, PREFIX + version, bytes);
  }

  // 예전 cacheDir 에만 있던 전사를 네트워크 없이 영구 저장소로 옮긴다. 이미 영구 저장소에 있으면 true.
  static boolean promote(File filesDir, File cacheDir, String version) {
    if (filesDir == null || !validVersion(version)) return false;
    if (hasPermanent(filesDir, version)) return true;
    if (cacheDir == null) return false;
    File old = legacy(cacheDir, version);
    if (!old.isFile() || old.length() <= 0 || old.length() > MAX_BYTES) return false;
    try {
      return save(filesDir, version, Files.readAllBytes(old.toPath()));
    } catch (Exception e) {
      return false;
    }
  }

  // 삭제된 통화의 전사 파일을 영구 저장소·예전 cacheDir 에서 함께 지운다.
  // write()와 같은 파일 락을 잡아, 쓰기가 옮겨 끼우는 중에 지워서 파일이 되살아나는 일을 막는다.
  static boolean delete(File filesDir, File cacheDir, String version) {
    if (!validVersion(version)) return false;
    boolean any = false;
    if (filesDir != null) {
      File p = permanent(filesDir, version);
      synchronized (lockFor(p)) {
        if (p.isFile() && p.delete()) any = true;
      }
    }
    if (cacheDir != null) {
      File c = legacy(cacheDir, version);
      synchronized (lockFor(c)) {
        if (c.isFile() && c.delete()) any = true;
      }
    }
    return any;
  }

  // 목록 캐시(keepVersions)에 없는 오래된 미리보기와 오래된 *.tmp 를 정리한다(GC).
  // - keepVersions 가 비어 있으면 아무것도 지우지 않는다(목록을 못 읽은 상태에서 전체 삭제 방지).
  // - 수정 시각이 기준(stalePreviewMs·staleTmpMs)보다 최근인 파일은 진행 중 작업으로 보고 남긴다.
  // - 지우기 직전 같은 파일 락을 잡고 시각을 다시 확인해, 막 저장된 파일을 지우지 않는다.
  static int gc(
      File filesDir,
      File cacheDir,
      Set<String> keepVersions,
      long nowMs,
      long stalePreviewMs,
      long staleTmpMs) {
    if (keepVersions == null || keepVersions.isEmpty()) return 0;
    int removed = 0;
    removed += gcDir(filesDir == null ? null : dir(filesDir), keepVersions, nowMs, stalePreviewMs, staleTmpMs);
    removed += gcDir(cacheDir, keepVersions, nowMs, stalePreviewMs, staleTmpMs);
    return removed;
  }

  private static int gcDir(
      File dir, Set<String> keep, long now, long stalePreviewMs, long staleTmpMs) {
    if (dir == null || !dir.isDirectory()) return 0;
    File[] list = dir.listFiles();
    if (list == null) return 0;
    int removed = 0;
    for (File f : list) {
      if (f == null || !f.isFile()) continue;
      String n = f.getName();
      boolean tmp = n.endsWith(".tmp");
      String v = "";
      if (!tmp) {
        if (!n.startsWith(PREFIX)) continue;
        v = n.substring(PREFIX.length());
        if (!validVersion(v) || keep.contains(v)) continue;
      }
      long limit = tmp ? staleTmpMs : stalePreviewMs;
      if (now - f.lastModified() < limit) continue;
      synchronized (lockFor(f)) {
        // 락을 기다리는 사이 새로 쓰였을 수 있으니 시각을 다시 본다.
        if (!f.isFile() || now - f.lastModified() < limit) continue;
        if (f.delete()) removed++;
      }
    }
    return removed;
  }
}
