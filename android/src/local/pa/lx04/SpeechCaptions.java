package local.pa.lx04;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;

/** The optional caption track travels with its audio, including on replay. */
final class SpeechCaptions {
    private final int scale;
    private final int[] starts;
    private final String[] lines;
    private int index;

    private SpeechCaptions(int scale, int count) {
        this.scale = scale;
        starts = new int[count];
        lines = new String[count];
    }

    static SpeechCaptions decode(String header) {
        if (header == null || header.isEmpty() || header.length() > 16384) return null;
        try {
            byte[] data = Base64.decode(header, Base64.NO_WRAP);
            JSONArray track = new JSONArray(new String(data, StandardCharsets.UTF_8));
            int scale = track.getInt(0);
            JSONArray cues = track.getJSONArray(1);
            if (scale < 0 || scale > 4096 || cues.length() < 1 || cues.length() > 256) return null;
            SpeechCaptions result = new SpeechCaptions(scale, cues.length());
            for (int i = 0; i < cues.length(); i++) {
                JSONArray cue = cues.getJSONArray(i);
                int start = cue.getInt(0);
                String line = cue.getString(1);
                if (line.isEmpty() || line.length() > 64 || start < 0 || start > 600000 ||
                    (scale > 0 && start >= scale) || (i == 0 ? start != 0 : start <= result.starts[i-1]))
                    return null;
                result.starts[i] = start;
                result.lines[i] = line;
            }
            return result;
        } catch (JSONException | IllegalArgumentException ignored) {
            return null; // A missing or malformed track must not silence an answer.
        }
    }

    String at(int positionMs, int durationMs) {
        // Positions already follow the selected playback speed.
        long position = scale == 0 ? positionMs : (long)positionMs * scale / Math.max(1, durationMs);
        while (index > 0 && starts[index] > position) index--;
        while (index + 1 < starts.length && starts[index+1] <= position) index++;
        return lines[index];
    }
}
