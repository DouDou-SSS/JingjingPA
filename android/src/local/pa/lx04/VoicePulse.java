package local.pa.lx04;

import android.content.res.AssetFileDescriptor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** 25 ms RMS windows for PA's own clips. The playback cursor, not wall time,
 * drives the animation at the actual speech rate. No second microphone. */
final class VoicePulse {
    static final int STEP_MS = 25;
    private static volatile float level;
    private static volatile long stamp;
    private volatile boolean cancelled;
    private volatile float[] curve;
    private int ticks, active;

    static float current() {
        return SystemClock.uptimeMillis() - stamp < 160 ? level : 0;
    }

    static void input(long squareSum, int count) {
        publish(strength(squareSum, count, 1700));
    }

    private static float strength(long sum, int count, float reference) {
        if (count <= 0) return 0;
        double rms = Math.sqrt((double) sum / count);
        return (float) Math.min(1, Math.sqrt(Math.max(0, rms - 32) / reference));
    }

    static void publish(float value) {
        level = value;
        stamp = SystemClock.uptimeMillis();
    }

    void load(File audio) {
        Thread prepare = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            MediaExtractor track = new MediaExtractor();
            try {
                track.setDataSource(audio.getAbsolutePath());
                read(track);
            } catch (IOException | RuntimeException unsupported) {
                Log.w("PALX04", "No clip envelope: " + unsupported.getClass().getSimpleName());
            } finally {
                track.release();
            }
        }, "pa-clip-levels");
        prepare.start();
    }

    // The short built-in wake cue is PCM. Read once during service setup.
    void load(AssetFileDescriptor asset) {
        MediaExtractor track = new MediaExtractor();
        try {
            track.setDataSource(asset.getFileDescriptor(), asset.getStartOffset(), asset.getLength());
            read(track);
        } catch (IOException | RuntimeException unsupported) {
            Log.w("PALX04", "Wake envelope unavailable");
        } finally {
            track.release();
        }
    }

    void at(int millis) {
        float[] samples = curve;
        int k = Math.max(0, millis) / STEP_MS;
        float value = samples == null || k >= samples.length ? 0 : samples[k];
        publish(value);
        ticks++;
        if (value > .06f) active++;
    }

    void stop() {
        cancelled = true;
        publish(0);
        Log.i("PALX04","clip_levels windows=" + (curve == null ? 0 : curve.length)
            + " ticks=" + ticks + " voiced=" + active);
    }

    private void read(MediaExtractor track) throws IOException {
        if (track.getTrackCount() == 0 || cancelled) return;
        MediaFormat format = track.getTrackFormat(0);
        String mime = format.getString(MediaFormat.KEY_MIME);
        track.selectTrack(0);
        Windows levels = new Windows();
        levels.format(format);
        if ("audio/raw".equals(mime)) {
            ByteBuffer raw = ByteBuffer.allocateDirect(65536);
            while (!cancelled && !levels.full()) {
                raw.clear();
                int length = track.readSampleData(raw, 0);
                if (length < 0) break;
                raw.position(0); raw.limit(length);
                levels.add(raw);
                if (!track.advance()) break;
            }
        } else {
            MediaCodec codec = MediaCodec.createDecoderByType(mime);
            try {
                codec.configure(format, null, null, 0);
                codec.start();
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean eos = false;
                long end = SystemClock.elapsedRealtime() + 12000;
                while (!cancelled && !levels.full() && SystemClock.elapsedRealtime() < end) {
                    if (!eos) {
                        int in = codec.dequeueInputBuffer(2000);
                        if (in >= 0) {
                            ByteBuffer buffer = codec.getInputBuffer(in);
                            int length = track.readSampleData(buffer, 0);
                            eos = length < 0;
                            codec.queueInputBuffer(in, 0, Math.max(0, length),
                                eos ? 0 : track.getSampleTime(), eos ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                            if (!eos) track.advance();
                        }
                    }
                    int out = codec.dequeueOutputBuffer(info, 2000);
                    if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) levels.format(codec.getOutputFormat());
                    if (out < 0) continue;
                    if (info.size > 0) {
                        ByteBuffer buffer = codec.getOutputBuffer(out);
                        buffer.position(info.offset); buffer.limit(info.offset + info.size);
                        levels.add(buffer);
                    }
                    codec.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            } finally {
                codec.release();
            }
        }
        if (!cancelled) {
            if (levels.count > 0 && !levels.full()) levels.finish();
            curve = Arrays.copyOf(levels.values, levels.n);
        }
    }

    private final class Windows {
        float[] values = new float[128];
        int n, count, stride;
        long sum;

        void format(MediaFormat audio) {
            stride = Math.max(1, Math.round(audio.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                * STEP_MS / 1000f)) * audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        }

        boolean full() { return n >= 32768; }

        void add(ByteBuffer chunk) {
            chunk.order(ByteOrder.LITTLE_ENDIAN);
            while (chunk.remaining() >= 2 && !full()) {
                int sample = chunk.getShort();
                sum += (long) sample * sample;
                if (++count >= stride) finish();
            }
        }

        void finish() {
            if (n == values.length) values = Arrays.copyOf(values, n * 2);
            values[n++] = strength(sum, count, 5200);
            count = 0; sum = 0;
            // Make the start of a long clip available before decoding its end.
            if (n == 8 || (n >= 32 && (n & (n-1)) == 0)) curve = Arrays.copyOf(values, n);
        }
    }
}
