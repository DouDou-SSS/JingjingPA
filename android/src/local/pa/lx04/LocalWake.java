package local.pa.lx04;

import android.content.res.AssetManager;
import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;
import java.util.Arrays;

/** Uses only the device's microphone and assets. All methods run on its audio thread. */
final class LocalWake implements AutoCloseable {
    static final int RATE = 16_000;
    static final int FRAME_SAMPLES = 512;
    private static final String ASSETS = "wake/";
    final boolean particles;

    static String names(boolean particles) {
        return particles ? "「小帕」" : "「鲸鲸」或「大肥鱼」";
    }

    static String hint(boolean particles) {
        return "可说" + names(particles);
    }
    private static final float PCM_SCALE = 1f / 1024f;
    private final KeywordSpotter spotter;
    private final Vad vad;
    private final float[] mono = new float[FRAME_SAMPLES];
    private OnlineStream stream;

    LocalWake(AssetManager assets, boolean particles) {
        this.particles = particles;
        OnlineModelConfig model = new OnlineModelConfig();
        model.setTokens(ASSETS + "tokens.txt");
        model.setModelType("zipformer2");
        model.setNumThreads(1);
        model.setTransducer(new OnlineTransducerModelConfig(
            ASSETS + "encoder.onnx", ASSETS + "decoder.onnx", ASSETS + "joiner.onnx"));
        KeywordSpotterConfig keyword = new KeywordSpotterConfig();
        keyword.setKeywordsFile(ASSETS + (particles ? "keywords.txt" : "whale.txt"));
        keyword.setKeywordsThreshold(.24f);
        keyword.setModelConfig(model);
        spotter = new KeywordSpotter(assets, keyword);

        SileroVadModelConfig speech = new SileroVadModelConfig();
        speech.setModel(ASSETS + "silero.onnx");
        speech.setMinSpeechDuration(.20f);
        speech.setMinSilenceDuration(.90f);
        speech.setMaxSpeechDuration(20f);
        VadModelConfig vadConfig = new VadModelConfig();
        vadConfig.setSileroVadModelConfig(speech);
        try {
            vad = new Vad(assets, vadConfig);
        } catch (RuntimeException | LinkageError error) {
            spotter.release();
            throw error;
        }
    }

    void resetKeyword() {
        if (stream != null) {
            stream.release();
            stream = null;
        }
    }

    boolean hearKeyword(short[] stereo, int pairs) {
        if (stream == null) stream = spotter.createStream("");
        stream.acceptWaveform(normalized(stereo, pairs), RATE);
        while (spotter.isReady(stream)) {
            spotter.decode(stream);
            String name = spotter.getResult(stream).getKeyword();
            if (particles ? "小帕".equals(name) : "鲸鲸".equals(name) || "大肥鱼".equals(name)) {
                resetKeyword();
                return true;
            }
        }
        return false;
    }

    void startCommand() {
        vad.reset();
    }

    void hearCommand(short[] stereo, int pairs) {
        vad.acceptWaveform(normalized(stereo, pairs));
    }

    boolean commandHasSpeech() {
        return vad.isSpeechDetected() || !vad.empty();
    }

    boolean commandEnded() {
        return !vad.empty() && !vad.isSpeechDetected();
    }

    private float[] normalized(short[] stereo, int pairs) {
        // LX04 exposes the working microphone in the first stereo slot.
        for (int i = 0; i < pairs; i++) {
            mono[i] = Math.max(-1f, Math.min(1f, stereo[2 * i] * PCM_SCALE));
        }
        return pairs == mono.length ? mono : Arrays.copyOf(mono, pairs);
    }

    @Override public void close() {
        resetKeyword();
        vad.release();
        spotter.release();
    }
}
