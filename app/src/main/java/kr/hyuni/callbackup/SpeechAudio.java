package kr.hyuni.callbackup;

import android.media.*;
import java.io.*;
import java.nio.*;
import java.util.concurrent.TimeUnit;

final class SpeechAudio {
  // For AMR and other containers not accepted directly, decode a private temporary copy.
  static void decode(File source, File out) throws Exception {
    MediaExtractor ex = new MediaExtractor();
    MediaCodec codec = null;
    try (RandomAccessFile w = new RandomAccessFile(out, "rw")) {
      w.setLength(0);
      w.seek(44);
      ex.setDataSource(source.getPath());
      MediaFormat fmt = null;
      for (int i = 0; i < ex.getTrackCount(); i++) {
        MediaFormat t = ex.getTrackFormat(i);
        if (t.getString(MediaFormat.KEY_MIME).startsWith("audio/")) {
          fmt = t;
          ex.selectTrack(i);
          break;
        }
      }
      if (fmt == null) throw new IOException("audio");
      codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
      codec.configure(fmt, null, null, 0);
      codec.start();
      boolean end = false;
      MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
      while (true) {
        if (System.nanoTime() > until || Thread.currentThread().isInterrupted())
          throw new IOException("timeout");
        if (!end) {
          int i = codec.dequeueInputBuffer(10000);
          if (i >= 0) {
            ByteBuffer b = codec.getInputBuffer(i);
            b.clear();
            int n = ex.readSampleData(b, 0);
            if (n < 0) {
              codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
              end = true;
            } else {
              codec.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
              ex.advance();
            }
          }
        }
        int j = codec.dequeueOutputBuffer(info, 10000);
        if (j < 0) continue;
        if (info.size > 0) {
          ByteBuffer pcm = codec.getOutputBuffer(j);
          pcm.position(info.offset);
          pcm.limit(info.offset + info.size);
          until = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
          if (w.length() + info.size > Integer.MAX_VALUE) throw new IOException("limit");
          while (pcm.hasRemaining()) w.getChannel().write(pcm);
        }
        codec.releaseOutputBuffer(j, false);
        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
      }
      MediaFormat result = codec.getOutputFormat();
      if (result.containsKey(MediaFormat.KEY_PCM_ENCODING)
          && result.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT)
        throw new IOException("pcm");
      int n = (int) w.length() - 44,
          rate = result.getInteger(MediaFormat.KEY_SAMPLE_RATE),
          ch = result.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
      if (n <= 0 || n % (2 * ch) != 0) throw new IOException("limit");
      ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
      h.putInt(0x46464952)
          .putInt(n + 36)
          .putInt(0x45564157)
          .putInt(0x20746d66)
          .putInt(16)
          .putShort((short) 1)
          .putShort((short) ch)
          .putInt(rate)
          .putInt(rate * ch * 2)
          .putShort((short) (ch * 2))
          .putShort((short) 16)
          .putInt(0x61746164)
          .putInt(n);
      w.seek(0);
      w.write(h.array());
    } finally {
      ex.release();
      if (codec != null) codec.release();
    }
  }

  static final int LIMIT = 24_000_000;
  interface Processor { String process(File part) throws Exception; }

  static String parts(File source, File cache, Processor processor) throws Exception {
    if (source.length() <= LIMIT) return processor.process(source);
    File decoded = File.createTempFile("speech_", ".wav", cache);
    try {
      decode(source, decoded);
      return splitWave(decoded, LIMIT, processor);
    } finally { decoded.delete(); }
  }

  static String splitWave(File wave, int limit, Processor processor) throws Exception {
    try (RandomAccessFile input = new RandomAccessFile(wave, "r")) {
      byte[] header = new byte[44];
      input.readFully(header);
      ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
      int channels = h.getShort(22), rate = h.getInt(24), frame = channels * 2;
      long length = input.length() - 44;
      if (rate <= 0 || channels <= 0 || h.getShort(34) != 16 || length <= 0
          || length % frame != 0 || limit < 44 + frame) throw new IOException("invalid pcm");
      int max = (limit - 44) / frame * frame;
      byte[] buffer = new byte[65536];
      StringBuilder joined = new StringBuilder();
      boolean partial = false, untimed = false;
      for (long offset = 0; offset < length; offset += max) {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        File part = File.createTempFile("part_", ".wav", wave.getParentFile());
        try {
          int size = (int) Math.min(max, length - offset);
          try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(LiveTranscriber.wavHeader(size, rate, channels, 16));
            for (int left = size; left > 0;) {
              int n = Math.min(left, buffer.length);
              input.readFully(buffer, 0, n);
              out.write(buffer, 0, n);
              left -= n;
            }
          }
          String body = processor.process(part);
          java.util.List<LiveTranscriber.Line> lines = LiveTranscriber.parseFormatted(body,
              (offset / frame) * 1000L / rate);
          if (lines.isEmpty()) throw new IOException("empty segment");
          partial |= Gemini.partial(body);
          untimed |= body.contains(SpeechEngines.UNTIMED);
          for (LiveTranscriber.Line line : lines)
            joined.append("\n[").append(Transcript.clock(line.ms)).append("] ")
                .append(line.speaker).append(": ").append(line.text);
        } finally { part.delete(); }
      }
      String result = "요약: " + (untimed ? SpeechEngines.UNTIMED : "구간별 전사")
          + "\n" + Transcript.SEPARATOR_LINE + joined;
      return partial ? Gemini.markPartial(result) : result;
    }
  }
}
