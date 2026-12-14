package local.pa.lx04;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.PlaybackParams;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import local.pa.lx04.AssistantMascot.Expression;
import local.pa.lx04.AssistantMascot.Motion;

public final class ProbeService extends Service {
    static volatile String status = "等待连接 Mac";
    // Only the cartoon view consumes short-lived backend hints. Audio owns motion.
    private static volatile boolean particles;
    private static volatile Motion hint = Motion.REST;
    private static volatile long hintUntil;
    private static volatile int styleGeneration;

    static void setParticles(boolean enabled) {
        if (enabled != particles) {
            particles = enabled;
            styleGeneration++;
            hintUntil = 0;
            if (status.equals(LocalWake.hint(!enabled))) status = LocalWake.hint(enabled);
            else if (status.equals(noCommand(!enabled))) status = noCommand(enabled);
        }
    }

    private static String noCommand(boolean cosmic) {
        return "没听到指令，可以再说" + LocalWake.names(cosmic);
    }

    static Motion displayMotion(boolean cosmic) {
        Motion local = motion;
        if (cosmic || particles || changingSession || SystemClock.elapsedRealtime() >= hintUntil
                || (local != Motion.REST && local != Motion.WAITING)) return local;
        Motion phase = hint;
        return phase == Motion.REST ? local : phase;
    }

    private static final String THINKING = "正在思考";
    static volatile String spokenLine;
    // Display the last poll result independently of recording / playback text.
    static volatile boolean macConnected;
    static volatile Motion motion = Motion.REST;
    static volatile Expression expression = Expression.NEUTRAL;
    static volatile boolean changingSession;
    static volatile boolean requestingReplay;
    private static volatile boolean speakingReply;
    private static volatile boolean speakingGreeting;
    private static final String TAG = "PALX04";
    private static final int RATE = 16_000;
    private static final int MAX_SECONDS = 20;
    private static final int COMMAND_START_SECONDS = 6;
    private static final int MAX_PLAYBACK_BYTES = 2_000_000;
    private static final int MIC_RELEASE_TIMEOUT_MS = 12_000;
    private static final float PLAYBACK_SPEED = 1.25f;
    private final Handler main = new Handler();
    private final VoicePulse wakePulse = new VoicePulse();
    private VoicePulse replyPulse;
    private SpeechCaptions captions;
    private int durationMs;
    private final Runnable sampleReply = new Runnable() {
        @Override public void run() {
            if (!speakingReply || player == null || replyPulse == null) return;
            try {
                int position = player.getCurrentPosition();
                replyPulse.at(position);
                if (captions != null) spokenLine = captions.at(position, durationMs);
                main.postDelayed(this, VoicePulse.STEP_MS);
            } catch (IllegalStateException unavailable) {
                VoicePulse.publish(0);
            }
        }
    };
    private final ScheduledExecutorService network = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean recording = new AtomicBoolean();
    private final AtomicBoolean capturing = new AtomicBoolean();
    private Thread captureThread;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean closed;
    private volatile boolean playing;
    private boolean microphoneInUse;
    private volatile boolean wakeEnabled;
    private volatile long ignoreWakeUntil;
    private volatile boolean selectionUnconfirmed;
    private volatile String playbackReceipt;
    private volatile long replyDeadline;
    private Connection connection;
    private MediaPlayer player;
    private String activePlaybackId;

    @Override public void onCreate() {
        super.onCreate();
        DialLayout.restore(this);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("pa-lx04", "PA LX04", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "pa-lx04").setContentTitle("PA LX04")
            .setContentText("连接本地 Mac").setSmallIcon(android.R.drawable.ic_btn_speak_now).build());
        wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PA:LX04Probe");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire(TimeUnit.MINUTES.toMillis(75));
        playbackReceipt = getPreferences().getString("pending_receipt", null);
        String legacyReceipt = getPreferences().getString("played", null);
        if (playbackReceipt == null && legacyReceipt != null) playbackReceipt = "/played/" + legacyReceipt;
        selectionUnconfirmed = sessionPreferences().getBoolean("selection_unconfirmed", false);
        wakeEnabled = wakePreferences().getBoolean("enabled", true);
        setParticles(getSharedPreferences("appearance", MODE_PRIVATE).getBoolean("particles",false));
        hintUntil = 0;
        network.execute(() -> {
            try (AssetFileDescriptor cue = getAssets().openFd("voice/awake.wav")) {
                wakePulse.load(cue);
            } catch (IOException ignored) { /* The wake player reports missing audio. */ }
        });
        captureThread = new Thread(this::listen, "pa-lx04-mic");
        captureThread.start();
        network.execute(new Runnable() {
            @Override public void run() {
                poll();
                if (closed) return;
                // Only poll faster while following a cartoon turn. Keep the original idle/particle interval.
                boolean tracking = macConnected && !particles && !playing
                    && (replyDeadline != 0 || displayMotion(false) == Motion.WAITING
                        || displayMotion(false) == Motion.WORKING);
                try {
                    network.schedule(this, tracking ? 500 : 2000, TimeUnit.MILLISECONDS);
                } catch (java.util.concurrent.RejectedExecutionException stopped) {
                    if (!closed) throw stopped;
                }
            }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if ("connect".equals(action)) {
            update("正在连接 Mac");
            network.execute(this::poll);
        }
        if ("list_sessions".equals(action)) {
            ResultReceiver receiver = intent.getParcelableExtra("result");
            if (receiver != null) network.execute(() -> listSessions(receiver));
        }
        if ("replay_latest".equals(action) && !requestingReplay) {
            requestingReplay = true;
            network.execute(() -> {
                try { replayLatest(); }
                finally { requestingReplay = false; }
            });
        }
        if ("stop_speech".equals(action)) stopSpeech();
        if ("new_session".equals(action)) changeSession(this::createSession);
        if ("select_session".equals(action)) {
            String sessionId = intent.getStringExtra("session_id");
            if (sessionId != null && sessionId.matches("[A-Za-z0-9_-]{1,160}")) {
                changeSession(() -> selectSession(sessionId));
            }
        }
        if ("wake_setting".equals(action)) {
            wakeEnabled = wakePreferences().getBoolean("enabled", true);
            update(wakeEnabled ? LocalWake.hint(particles) : "语音唤醒已关闭");
        }
        if ("record".equals(action)) requestRecording();
        if ("release".equals(action)) recording.set(false);
        return START_NOT_STICKY;
    }

    private synchronized void requestRecording() {
        if (selectionUnconfirmed) {
            update("请打开会话列表确认当前会话");
        } else if (!changingSession && !playing && !capturing.get()) {
            recording.set(true);
        }
    }

    private synchronized boolean claimCapture(boolean automatic) {
        if (playing || changingSession || selectionUnconfirmed || capturing.get() || closed ||
            (automatic ? !wakeEnabled || recording.get() : !recording.get())) return false;
        capturing.set(true);
        return true;
    }

    private synchronized void changeSession(Runnable operation) {
        if (changingSession) return;
        if (capturing.get() || recording.get()) {
            update("请先完成录音");
            return;
        }
        hintUntil = 0;
        changingSession = true;
        network.execute(() -> {
            try { operation.run(); }
            finally { changingSession = false; }
        });
    }

    private SharedPreferences sessionPreferences() {
        return getSharedPreferences("harness", MODE_PRIVATE);
    }

    private SharedPreferences wakePreferences() {
        return getSharedPreferences("voice_input", MODE_PRIVATE);
    }

    private void rememberSelectionUnconfirmed(boolean value) throws IOException {
        if (!sessionPreferences().edit().putBoolean("selection_unconfirmed", value).commit()) {
            throw new IOException("Unable to save session selection state");
        }
        selectionUnconfirmed = value;
    }

    private void listSessions(ResultReceiver receiver) {
        try {
            HttpsURLConnection request = getConnection().open("/sessions");
            request.setReadTimeout(28_000);
            try {
                int code = request.getResponseCode();
                if (code != 200) {
                    receiver.send(code, null);
                    return;
                }
                Bundle result = new Bundle();
                try (InputStream in = request.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] bytes = new byte[8192];
                    int count;
                    while ((count = in.read(bytes)) != -1) {
                        if (out.size() + count > 4_194_304) throw new IOException("Session list too large");
                        out.write(bytes, 0, count);
                    }
                    result.putString("sessions", new String(out.toByteArray(), StandardCharsets.UTF_8));
                }
                if (selectionUnconfirmed) rememberSelectionUnconfirmed(false);
                receiver.send(200, result);
            } finally { request.disconnect(); }
        } catch (Exception error) {
            receiver.send(503, null);
            Log.w(TAG, "Session list: " + error.getClass().getSimpleName());
        }
    }

    private void selectSession(String sessionId) {
        update("正在切换会话");
        try {
            HttpsURLConnection request = getConnection().open("/sessions/select/" + sessionId);
            try {
                request.setRequestMethod("POST");
                request.setReadTimeout(28_000);
                rememberSelectionUnconfirmed(true);
                int code = request.getResponseCode();
                if (code == 204) {
                    rememberSelectionUnconfirmed(false);
                    update("已切换会话");
                } else if (code == 409 || code == 501 || code == 404) {
                    rememberSelectionUnconfirmed(false);
                    update(code == 409 ? "无法切换，请到电脑端查看会话状态和权限" : "Mac 尚未启用会话管理");
                } else {
                    update("切换未确认，请打开会话列表");
                }
            } finally { request.disconnect(); }
        } catch (Exception error) {
            update("切换未确认，请打开会话列表");
            Log.w(TAG, "Select session: " + error.getClass().getSimpleName());
        }
    }

    private void createSession() {
        SharedPreferences requests = sessionPreferences();
        update("正在新建会话");
        try {
            String id = requests.getString("pending_new", null);
            if (id == null) {
                id = UUID.randomUUID().toString().replace("-", "");
                if (!requests.edit().putString("pending_new", id).commit()) {
                    throw new IOException("Unable to save session request");
                }
            }
            HttpsURLConnection request = getConnection().open("/sessions/new/" + id);
            try {
                request.setRequestMethod("POST");
                request.setReadTimeout(28_000);
                int code = request.getResponseCode();
                if (code == 204) {
                    if (!requests.edit().remove("pending_new").commit()) {
                        throw new IOException("Unable to clear session request");
                    }
                    update("已新建会话");
                } else if (code == 501 || code == 404) {
                    update("Mac 尚未启用会话管理");
                } else if (code == 409) {
                    requests.edit().remove("pending_new").commit();
                    update("请到电脑端确认当前会话");
                } else {
                    update("会话未确认，再点一次重试");
                }
            } finally {
                request.disconnect();
            }
        } catch (Exception error) {
            update("会话未确认，再点一次重试");
            Log.w(TAG, "New session request: " + error.getClass().getSimpleName());
        }
    }

    private void replayLatest() {
        SharedPreferences prefs = getPreferences();
        try {
            if (playbackReceipt != null) acknowledge();
            String id = prefs.getString("pending_replay", null);
            if (id == null) {
                id = UUID.randomUUID().toString().replace("-", "");
                if (!prefs.edit().putString("pending_replay", id).commit()) {
                    throw new IOException("Unable to save replay request");
                }
            }
            HttpsURLConnection request = getConnection().open("/replay/latest/" + id);
            int code;
            try {
                request.setRequestMethod("POST");
                code = request.getResponseCode();
            } finally {
                request.disconnect();
            }
            if (code == 204 || code == 404 || code == 409 || code == 410) {
                if (!prefs.edit().remove("pending_replay").commit()) {
                    throw new IOException("Unable to clear replay request");
                }
            }
            if (code == 204) {
                update("最近回复已加入播放");
                poll();
            } else if (code == 404) {
                update("还没有可重播的回复");
            } else if (code == 409) {
                update("最近回复正在重播");
            } else if (code == 410) {
                update("最近回复的音频不可用");
            } else {
                update("重播未确认，再点一次重试");
            }
        } catch (Exception error) {
            update("重播未确认，再点一次重试");
            Log.w(TAG, "Replay request: " + error.getClass().getSimpleName());
        }
    }

    private boolean canListen() {
        return !closed && !playing && !changingSession && !selectionUnconfirmed
            && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean canWake() {
        return canListen() && wakeEnabled && SystemClock.elapsedRealtime() >= ignoreWakeUntil;
    }

    private void listen() {
        LocalWake detector = null;
        boolean wakeFailed = false;
        int generation = styleGeneration;
        try {
            while (!closed) {
                if (generation != styleGeneration) {
                    generation = styleGeneration;
                    if (detector != null) detector.close();
                    detector = null;
                    wakeFailed = false;
                }
                boolean arm = canWake() && !wakeFailed;
                if (!canListen() || !(recording.get() || arm)) {
                    Thread.sleep(120);
                    continue;
                }
                if (arm && detector == null && !recording.get()) {
                    try {
                        detector = new LocalWake(getAssets(), particles);
                        Log.i(TAG, "wake_model_ready");
                    } catch (RuntimeException | LinkageError error) {
                        wakeFailed = true;
                        update("语音唤醒暂不可用，可按住说话");
                        Log.w(TAG, "Local wake unavailable", error);
                        continue;
                    }
                }
                try {
                    listenOnMicrophone(detector, generation);
                } catch (IOException | RuntimeException error) {
                    recording.set(false);
                    Log.w(TAG, "Microphone stream failed", error);
                    Thread.sleep(1200);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            if (detector != null) detector.close();
        }
    }

    private void listenOnMicrophone(LocalWake detector, int generation) throws IOException {
        if (!claimMicrophone()) return;
        try {
            AudioRecord mic = openMicrophone();
            try {
                monitorMicrophone(mic, detector, generation);
            } finally {
                closeMicrophone(mic);
                if (detector != null) detector.resetKeyword();
            }
        } finally {
            releaseMicrophone();
        }
    }

    private AudioRecord openMicrophone() throws IOException {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT);
        if (min < 0) throw new IOException("unsupported recording format");
        for (int source : new int[]{MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION}) {
            AudioRecord mic = null;
            try {
                mic = new AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 4096));
                if (mic.getState() == AudioRecord.STATE_INITIALIZED) {
                    mic.startRecording();
                    if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        Log.i(TAG, "mic_open source=" + source);
                        return mic;
                    }
                }
            } catch (RuntimeException error) {
                Log.w(TAG, "Record source unavailable: " + source);
            }
            if (mic != null) mic.release();
        }
        throw new IOException("microphone unavailable");
    }

    private static void closeMicrophone(AudioRecord mic) {
        try {
            if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) mic.stop();
        } finally {
            mic.release();
        }
    }

    private static int readMicrophone(AudioRecord mic, short[] frame) throws IOException {
        int count = mic.read(frame, 0, frame.length);
        if (count < 2 || count % 2 != 0) throw new IOException("AudioRecord returned " + count);
        return count / 2;
    }

    private void monitorMicrophone(AudioRecord mic, LocalWake detector, int generation) throws IOException {
        short[] frame = new short[LocalWake.FRAME_SAMPLES * 2];
        while (canListen() && generation == styleGeneration) {
            if (recording.get()) {
                if (!claimCapture(false)) break;
                if (detector != null) detector.resetKeyword();
                captureCommand(mic, frame, null);
            } else if (detector != null && canWake()) {
                int pairs = readMicrophone(mic, frame);
                if (!canWake() || recording.get()) continue;
                if (detector.hearKeyword(frame, pairs) && generation == styleGeneration && claimCapture(true)) {
                    Log.i(TAG, "wake_keyword_detected");
                    captureCommand(mic, frame, detector);
                }
            } else {
                break;
            }
        }
    }

    private void captureCommand(AudioRecord mic, short[] frame, LocalWake detector) throws IOException {
        boolean automatic = detector != null;
        boolean speech = false;
        long sum = 0;
        int samples = 0;
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        try {
            if (automatic) {
                sayAwake(mic, frame);
                detector.startCommand();
            }
            update(automatic ? "我在听，请说" : "正在录音");
            motion = Motion.LISTENING;
            long startedAt = SystemClock.elapsedRealtime();
            while (!closed && (automatic ? wakeEnabled : recording.get()) && samples < RATE * MAX_SECONDS) {
                int pairs = Math.min(readMicrophone(mic, frame), RATE * MAX_SECONDS - samples);
                long before = sum;
                for (int i = 0; i < pairs; i++) {
                    int value = frame[2 * i];
                    pcm.write(value & 255);
                    pcm.write((value >>> 8) & 255);
                    sum += (long) value * value;
                }
                VoicePulse.input(sum - before, pairs);
                samples += pairs;
                if (automatic) {
                    detector.hearCommand(frame, pairs);
                    speech |= detector.commandHasSpeech();
                    if (detector.commandEnded() || (!speech && samples >= RATE * COMMAND_START_SECONDS)) break;
                }
            }
            if (closed || (automatic && !wakeEnabled)) return;
            if (automatic && !speech) {
                Log.i(TAG, "wake_no_command");
                update(noCommand(particles));
                return;
            }
            if (samples < RATE / 4) return;
            Log.i(TAG, "record_finished samples=" + samples + " elapsed_ms="
                + (SystemClock.elapsedRealtime() - startedAt) + " rms=" + Math.round(Math.sqrt((double) sum / samples))
                + " trigger=" + (automatic ? "wake" : "button"));
            byte[] audio = pcm.toByteArray();
            update("正在发送录音");
            hintUntil = 0;
            motion = Motion.WAITING;
            network.execute(() -> upload(audio));
        } catch (IOException | RuntimeException error) {
            if (!closed) update("录音失败");
            throw error;
        } finally {
            if (motion == Motion.LISTENING || motion == Motion.GREETING) motion = Motion.REST;
            VoicePulse.publish(0);
            if (detector != null) detector.resetKeyword();
            recording.set(false);
            capturing.set(false);
        }
    }

    private void sayAwake(AudioRecord mic, short[] frame) throws IOException {
        update("我在");
        motion = Motion.GREETING;
        main.post(() -> {
            if (!closed && wakeEnabled) MainActivity.onVoiceWake(this);
        });
        MediaPlayer cue = new MediaPlayer();
        try (AssetFileDescriptor asset = getAssets().openFd("voice/awake.wav")) {
            cue.setAudioAttributes(speechAudio());
            cue.setDataSource(asset.getFileDescriptor(), asset.getStartOffset(), asset.getLength());
            cue.prepare();
            // Discard microphone input until the response and its short echo tail have passed.
            long started = SystemClock.elapsedRealtime();
            long deadline = started + 2000;
            Log.i(TAG, "wake_cue_started duration=" + cue.getDuration());
            speakingGreeting = true;
            startSpeech(cue);
            do {
                if (closed || !wakeEnabled) return;
                wakePulse.at(cue.getCurrentPosition());
                readMicrophone(mic, frame);
            } while (speakingGreeting && cue.isPlaying() && SystemClock.elapsedRealtime() < deadline);
            if (cue.isPlaying()) cue.pause();
            speakingGreeting = false;
            long echoEnd = SystemClock.elapsedRealtime() + 120;
            while (!closed && wakeEnabled && SystemClock.elapsedRealtime() < echoEnd) {
                readMicrophone(mic, frame);
            }
            Log.i(TAG, "wake_cue_finished elapsed_ms=" + (SystemClock.elapsedRealtime() - started));
        } catch (RuntimeException error) {
            Log.w(TAG, "Wake response unavailable", error);
        } finally {
            speakingGreeting = false;
            cue.release();
            VoicePulse.publish(0);
        }
    }

    private synchronized boolean claimMicrophone() {
        if (!canListen()) return false;
        microphoneInUse = true;
        return true;
    }

    private synchronized void releaseMicrophone() {
        microphoneInUse = false;
        notifyAll();
    }

    private synchronized boolean beginPlayback() throws InterruptedException {
        if (closed || recording.get() || capturing.get() || playing) return false;
        playing = true;
        boolean ready = false;
        try {
            // The LX04 audio driver can interrupt output while it is still switching off the input stream.
            long started = SystemClock.elapsedRealtime();
            while (microphoneInUse && !closed) {
                long remaining = MIC_RELEASE_TIMEOUT_MS - (SystemClock.elapsedRealtime() - started);
                if (remaining <= 0) {
                    Log.w(TAG, "Microphone release timed out before playback");
                    return false;
                }
                wait(remaining);
            }
            ready = !closed;
            Log.i(TAG, "playback_mic_released elapsed_ms=" + (SystemClock.elapsedRealtime() - started));
            return ready;
        } finally {
            if (!ready) playing = false;
        }
    }

    private void upload(byte[] pcm) {
        try {
            HttpsURLConnection request = getConnection().open("/audio");
            try {
                request.setRequestMethod("POST");
                request.setDoOutput(true);
                request.setFixedLengthStreamingMode(pcm.length);
                try (java.io.OutputStream body = request.getOutputStream()) { body.write(pcm); }
                if (request.getResponseCode() != 202) throw new IOException("upload rejected");
                replyDeadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(90);
                update(THINKING);
                Log.i(TAG, "upload_accepted bytes=" + pcm.length);
                if (!particles && !closed) network.execute(this::poll);
            } finally { request.disconnect(); }
        } catch (Exception error) {
            motion = Motion.REST;
            update("Mac 未确认收到录音");
            Log.w(TAG, error.toString());
        }
    }

    private void poll() {
        if (closed || recording.get() || capturing.get() || playing) return;
        if (replyDeadline != 0 && SystemClock.elapsedRealtime() >= replyDeadline) {
            replyDeadline = 0;
            motion = Motion.REST;
            update("暂未收到回复");
        }
        try {
            if (playbackReceipt != null) acknowledge();
            HttpsURLConnection request = getConnection().open("/next");
            try {
                AppUpdate.identify(this, request);
                request.setRequestProperty("X-PA-Clock",DialLayout.current.wire);
                int generation = styleGeneration;
                if (!particles) request.setRequestProperty("X-PA-View","whale");
                request.setRequestProperty("X-PA-Captions", "1");
                int code = request.getResponseCode();
                if (code==200 || code==204) AppUpdate.notice(this, request);
                if (code==200 || code==204)
                    DialLayout.receive(this,request.getHeaderField("X-PA-Clock"));
                if (generation == styleGeneration && !particles && !capturing.get() && !changingSession
                        && (code == 204 || code == 200)) {
                    String phase = request.getHeaderField("X-PA-Phase");
                    hint = "working".equals(phase) ? Motion.WORKING :
                        "thinking".equals(phase) ? Motion.WAITING : Motion.REST;
                    hintUntil = SystemClock.elapsedRealtime() + 5500;
                    if (hint != Motion.REST && replyDeadline != 0)
                        replyDeadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(90);
                }
                if (code == 204) {
                    macConnected = true;
                    if (status.equals("等待连接 Mac") || status.equals("正在连接 Mac") ||
                        status.equals("等待 Mac 连接")) update("Mac 已连接");
                    return;
                }
                if (code != 200) throw new IOException("download rejected");
                macConnected = true;
                String id = request.getHeaderField("X-PA-Job");
                if (id == null || !id.matches("[a-f0-9]{32}")) throw new IOException("invalid result ID");
                boolean thinking = "thinking".equals(request.getHeaderField("X-PA-Progress"));
                SpeechCaptions track = thinking ? null : SpeechCaptions.decode(request.getHeaderField("X-PA-Captions"));
                Expression face = Expression.fromHeader(request.getHeaderField("X-PA-Expression"));
                String contentType = request.getContentType();
                if (!"audio/wav".equals(contentType) && !"audio/mpeg".equals(contentType)) {
                    throw new IOException("unsupported speech audio format");
                }
                int expected = request.getContentLength();
                if (expected <= 0 || expected > MAX_PLAYBACK_BYTES) throw new IOException("invalid result size");
                File audio = new File(getCacheDir(), "audio/mpeg".equals(contentType) ? "received.mp3" : "received.wav");
                try (InputStream in = request.getInputStream(); FileOutputStream out = new FileOutputStream(audio)) {
                    byte[] bytes = new byte[8192];
                    int count, total = 0;
                    while ((count = in.read(bytes)) != -1) {
                        total += count;
                        if (total > expected) throw new IOException("result exceeds announced size");
                        out.write(bytes, 0, count);
                    }
                    if (total != expected) throw new IOException("incomplete speech audio");
                }
                if (!beginPlayback()) return;
                if (!thinking) replyDeadline = 0;
                main.post(() -> play(audio, id, thinking, face, track));
            } finally { request.disconnect(); }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception error) {
            macConnected = false;
            if (!closed) update("等待 Mac 连接");
        }
    }

    private static AudioAttributes speechAudio() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    private static void startSpeech(MediaPlayer player) {
        try {
            player.setPlaybackParams(new PlaybackParams().setSpeed(PLAYBACK_SPEED).setPitch(1.0f));
        } catch (IllegalArgumentException unsupported) {
            Log.w(TAG, "Playback rate unavailable", unsupported);
        }
        player.start();
    }

    private void play(File audio, String id, boolean thinking, Expression face, SpeechCaptions track) {
        if (closed) return;
        try {
            player = new MediaPlayer();
            replyPulse = new VoicePulse();
            replyPulse.load(audio);
            activePlaybackId = id;
            player.setAudioAttributes(speechAudio());
            player.setDataSource(audio.getAbsolutePath());
            player.setOnCompletionListener(finished -> {
                if (player != finished) return;
                rememberPlayback("/played/" + id);
                Log.i(TAG, "play_finished id=" + id + " milliseconds=" + finished.getCurrentPosition());
                update(thinking ? THINKING : "播放完成");
                resetPlayer();
            });
            player.setOnErrorListener((failed, reason, extra) -> {
                if (player != failed) return true;
                Log.w(TAG, "play_failed id=" + id + " code=" + reason);
                update(thinking ? THINKING : "播报失败");
                resetPlayer();
                return true;
            });
            player.setOnPreparedListener(ready -> {
                if (player != ready) return;
                try {
                    update(thinking ? "让我想一想" : "正在播报");
                    durationMs = ready.getDuration();
                    captions = track;
                    spokenLine = track == null ? null : track.at(0, durationMs);
                    expression = face;
                    motion = Motion.SPEAKING;
                    startSpeech(ready);
                    speakingReply = true;
                    main.post(sampleReply);
                    Log.i(TAG, "play_started id=" + id + " duration=" + ready.getDuration()
                        + " speed=" + ready.getPlaybackParams().getSpeed() + " thinking=" + thinking
                        + " expression=" + face);
                } catch (IllegalStateException error) {
                    Log.w(TAG, "Unable to start playback", error);
                    update(thinking ? THINKING : "播报失败");
                    resetPlayer();
                }
            });
            player.prepareAsync();
        } catch (Exception error) {
            Log.w(TAG, error.toString());
            resetPlayer();
        }
    }

    static boolean canStopSpeech() {
        return speakingReply || speakingGreeting;
    }

    private void stopSpeech() {
        if (speakingGreeting) speakingGreeting = false;
        if (!speakingReply || activePlaybackId == null) return;
        String id = activePlaybackId;
        int position = player.getCurrentPosition();
        rememberPlayback("/stopped/" + id);
        resetPlayer();
        Log.i(TAG, "play_stopped id=" + id + " milliseconds=" + position);
        update("已停止播报");
    }

    private void rememberPlayback(String path) {
        getPreferences().edit().putString("pending_receipt", path).remove("played").commit();
        playbackReceipt = path;
    }

    private void acknowledge() throws Exception {
        HttpsURLConnection request = getConnection().open(playbackReceipt);
        try {
            request.setRequestMethod("POST");
            if (request.getResponseCode() != 204) throw new IOException("play receipt rejected");
            getPreferences().edit().remove("pending_receipt").remove("played").commit();
            playbackReceipt = null;
        } finally { request.disconnect(); }
    }

    private android.content.SharedPreferences getPreferences() {
        return getSharedPreferences("playback", MODE_PRIVATE);
    }

    private void resetPlayer() {
        speakingReply = false;
        spokenLine = null;
        captions = null;
        main.removeCallbacks(sampleReply);
        if (replyPulse != null) {
            replyPulse.stop();
            replyPulse = null;
        }
        activePlaybackId = null;
        if (player != null) {
            player.release();
            player = null;
        }
        ignoreWakeUntil = SystemClock.elapsedRealtime() + 450;
        playing = false;
        motion = !closed && replyDeadline != 0 ? Motion.WAITING : Motion.REST;
    }

    private Connection getConnection() throws Exception {
        if (connection == null) connection = new Connection(this);
        return connection;
    }

    private void update(String message) { status = message; }

    static final class Connection {
        private final URL base;
        private final String token;
        private final SSLContext tls;

        Connection(android.content.Context context) throws Exception {
            Properties config = new Properties();
            try (FileInputStream input = context.openFileInput("probe.properties")) { config.load(input); }
            base = new URL(config.getProperty("origin"));
            token = config.getProperty("token");
            if (!"https".equals(base.getProtocol()) || token == null || !token.matches("[a-f0-9]{64}")) {
                throw new IOException("invalid PA setup");
            }
            Certificate certificate;
            try (FileInputStream input = context.openFileInput("mac-ca.pem")) {
                certificate = CertificateFactory.getInstance("X.509").generateCertificate(input);
            }
            KeyStore pinned = KeyStore.getInstance(KeyStore.getDefaultType());
            pinned.load(null, null);
            pinned.setCertificateEntry("PA Mac", certificate);
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(pinned);
            tls = SSLContext.getInstance("TLSv1.2");
            tls.init(null, trust.getTrustManagers(), null);
        }

        HttpsURLConnection open(String path) throws IOException {
            HttpsURLConnection request = (HttpsURLConnection) new URL(base, path).openConnection();
            request.setSSLSocketFactory(tls.getSocketFactory());
            request.setConnectTimeout(3000);
            request.setReadTimeout(3500);
            request.setInstanceFollowRedirects(false);
            request.setRequestProperty("Authorization", "Bearer " + token);
            return request;
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        closed = true;
        hintUntil = 0;
        macConnected = false;
        recording.set(false);
        if (captureThread != null) captureThread.interrupt();
        network.shutdownNow();
        changingSession = false;
        resetPlayer();
        if (wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
}
