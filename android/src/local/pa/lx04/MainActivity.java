package local.pa.lx04;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int WAKE_PERMISSION = 2;
    private final Handler handler = new Handler();
    private final Runnable refresh = new Runnable() {
        private boolean wasBusy;

        @Override public void run() {
            AssistantMascot.Motion motion = ProbeService.displayMotion(panel.usesParticles());
            boolean busy = motion != AssistantMascot.Motion.REST || ProbeService.changingSession
                || (sessionDialog != null && sessionDialog.isShowing());
            if (!busy && !panel.showingDial() && hasWindowFocus()) updates.remind();
            long now = SystemClock.elapsedRealtime();
            if (busy || wasBusy) lastInteraction = now;
            wasBusy = busy;
            long remaining = DialLayout.current.idle * 1000L - (now - lastInteraction);
            panel.setDial(!busy && remaining <= 0);
            panel.refresh(motion);
            panel.showMotion(motion, ProbeService.expression);
            int interval = motion == AssistantMascot.Motion.SPEAKING ? 80 : 300;
            handler.postDelayed(this, remaining > 0 ? Math.min(interval,remaining) : interval);
        }
    };
    private AssistantPanel panel;
    private final AppUpdate updates = new AppUpdate(this);
    private AlertDialog sessionDialog;
    private long lastInteraction;
    private boolean wakingByTouch;
    private static boolean resumed;

    private static Intent homeIntent() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }

    // Do not change Back or bring PA forward if another launcher is selected.
    private static boolean isDefaultHome(Context context) {
        return new ComponentName(context, MainActivity.class)
            .equals(homeIntent().resolveActivity(context.getPackageManager()));
    }

    static void onVoiceWake(Context context) {
        if (resumed || !isDefaultHome(context)) return;
        try {
            context.startActivity(homeIntent());
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            // The voice turn can still proceed without a foreground activity.
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        updates.cleanup();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        FrameLayout content = new FrameLayout(this);
        panel = new AssistantPanel(this, content);
        panel.stopSpeech.setOnClickListener(view -> {
            panel.stopSpeech.setEnabled(false);
            send("stop_speech");
        });
        panel.replay.setOnClickListener(view -> {
            panel.replay.setEnabled(false);
            send("replay_latest");
        });
        panel.talk.setOnTouchListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                view.setPressed(true);
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    send("record");
                } else {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
                }
                return true;
            }
            if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                view.setPressed(false);
                send("release");
                view.performClick();
                return true;
            }
            return true;
        });
        panel.clockLayout.setOnClickListener(view -> {
            panel.toggleClockLayout();
            // Preview immediately only at rest. The normal wake gesture consumes the next tap.
            if (!ProbeService.changingSession && ProbeService.displayMotion(false) == AssistantMascot.Motion.REST) {
                lastInteraction = SystemClock.elapsedRealtime() - DialLayout.current.idle * 1000L;
                panel.setDial(true);
            }
        });
        panel.newSession.setOnClickListener(view -> {
            panel.newSession.setEnabled(false);
            send("new_session");
        });
        panel.sessions.setOnClickListener(view -> openSessions());
        panel.connect.setOnClickListener(view -> send("connect"));
        panel.settings.setOnLongClickListener(view -> {
            updates.menu();
            return true;
        });
        panel.settings.setOnClickListener(view -> {
            Intent settings = new Intent(Settings.ACTION_SETTINGS);
            if (settings.resolveActivity(getPackageManager()) == null) {
                // X8F stable builds only expose Xiaomi's display settings.
                settings = new Intent("com.mico.settings.big").setPackage("com.xiaomi.mico.settings");
            }
            try {
                startActivity(settings);
            } catch (ActivityNotFoundException | SecurityException error) {
                ProbeService.status = "找不到系统设置";
            }
        });

        SharedPreferences voice = getSharedPreferences("voice_input", MODE_PRIVATE);
        panel.voiceWake.setChecked(voice.getBoolean("enabled", true)
            && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED);
        panel.voiceWake.setOnCheckedChangeListener((button, enabled) -> {
            if (enabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, WAKE_PERMISSION);
            } else {
                voice.edit().putBoolean("enabled", enabled).apply();
                send("wake_setting");
            }
        });
        content.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        setContentView(content);
        if (ProbeService.motion == AssistantMascot.Motion.REST) send("connect");
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == WAKE_PERMISSION) {
            if (granted) {
                getSharedPreferences("voice_input", MODE_PRIVATE).edit().putBoolean("enabled", true).apply();
                send("wake_setting");
            } else {
                panel.voiceWake.setChecked(false);
            }
        } else if (requestCode == 1 && granted) {
            panel.voiceWake.setChecked(getSharedPreferences("voice_input", MODE_PRIVATE).getBoolean("enabled", true));
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        lastInteraction = SystemClock.elapsedRealtime();
        panel.setDial(false);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        // Consume the entire wake gesture, including taps where buttons return.
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            wakingByTouch = panel != null && panel.showingDial();
            if (wakingByTouch) {
                lastInteraction = SystemClock.elapsedRealtime();
                panel.setDial(false);
            }
        }
        if (!wakingByTouch) return super.dispatchTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP ||
                event.getActionMasked() == MotionEvent.ACTION_CANCEL) wakingByTouch = false;
        return true;
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        lastInteraction = SystemClock.elapsedRealtime();
    }

    private void send(String action) {
        startForegroundService(serviceIntent(action));
    }

    private Intent serviceIntent(String action) {
        return new Intent(this, ProbeService.class).setAction(action);
    }

    private AlertDialog.Builder sessionsDialog() {
        return new AlertDialog.Builder(this)
            .setTitle("会话列表")
            .setNegativeButton("关闭", null);
    }

    void showCredits() {
        StringBuilder credit = new StringBuilder();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(getAssets().open("licenses/whale/PA.txt"), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) credit.append(line).append('\n');
        } catch (java.io.IOException error) {
            return;
        }
        showSessionsDialog(new AlertDialog.Builder(this).setTitle("角色与授权")
            .setMessage(credit.toString()).setPositiveButton("关闭", null));
    }

    AlertDialog showSessionsDialog(AlertDialog.Builder builder) {
        sessionDialog = builder.show();
        if (panel.usesParticles()) tintSessionText(sessionDialog.getWindow().getDecorView());
        return sessionDialog;
    }

    // The system dialog theme supplies the title, message and close button.
    private static void tintSessionText(View view) {
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(AssistantPanel.PARTICLE_GOLD);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i=0; i<group.getChildCount(); i++) tintSessionText(group.getChildAt(i));
        }
    }

    private void openSessions() {
        AlertDialog loading = showSessionsDialog(sessionsDialog().setMessage("正在读取会话…"));
        ResultReceiver receiver = new ResultReceiver(handler) {
            @Override protected void onReceiveResult(int code, Bundle data) {
                if (isFinishing() || isDestroyed() || !loading.isShowing()) return;
                loading.dismiss();
                if (code == 200) {
                    try {
                        showSessions(new JSONObject(data.getString("sessions")));
                        return;
                    } catch (Exception error) {
                        showSessionsDialog(sessionsDialog().setMessage("Mac 返回的会话列表无效"));
                        return;
                    }
                }
                String message = code == 501 || code == 404 ? "Mac 尚未启用会话管理" : "暂时读不到会话，请重试";
                showSessionsDialog(sessionsDialog().setMessage(message));
            }
        };
        startForegroundService(serviceIntent("list_sessions").putExtra("result", receiver));
    }

    private void showSessions(JSONObject result) throws Exception {
        JSONArray values = result.getJSONArray("sessions");
        List<SessionRow> rows = new ArrayList<>(values.length());
        String active = result.optString("active", "");
        for (int i = 0; i < values.length(); i++) {
            rows.add(new SessionRow(values.getJSONObject(i), active));
        }
        if (rows.isEmpty()) {
            showSessionsDialog(sessionsDialog().setMessage("这个工作区里还没有会话。"));
            return;
        }
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public SessionRow getItem(int position) { return rows.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int position) { return getItem(position).available; }

            @Override public View getView(int position, View item, ViewGroup parent) {
                if (item == null) {
                    item = getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false);
                    TextView title = item.findViewById(android.R.id.text1);
                    title.setMaxLines(2);
                    title.setEllipsize(TextUtils.TruncateAt.END);
                    if (panel.usesParticles()) tintSessionText(item);
                }
                SessionRow row = getItem(position);
                TextView title = item.findViewById(android.R.id.text1);
                TextView detail = item.findViewById(android.R.id.text2);
                title.setText(row.title);
                detail.setText(row.detail);
                detail.setVisibility(row.detail.isEmpty() ? View.GONE : View.VISIBLE);
                item.setAlpha(row.available ? 1f : .55f);
                return item;
            }
        };
        showSessionsDialog(sessionsDialog().setAdapter(adapter, (dialog, position) -> {
            SessionRow row = rows.get(position);
            if (row.available && !row.active) {
                startForegroundService(serviceIntent("select_session").putExtra("session_id", row.id));
            }
        }));
    }

    private static final class SessionRow {
        final String id, title, detail;
        final boolean active, available;

        SessionRow(JSONObject item, String activeId) throws Exception {
            id = item.getString("sessionId");
            active = id.equals(activeId);
            boolean archived = item.optBoolean("archived");
            available = !archived && item.optBoolean("available");
            String name = item.isNull("title") ? "" : item.optString("title", "").trim();
            title = name.isEmpty() ? "未命名会话 · " + id.substring(Math.max(0, id.length() - 6)) : name;
            String state = archived ? "已归档" : active ? "当前会话" : available ? "" : "暂不可续聊";
            long updatedAt = item.optLong("updatedAt");
            String date = updatedAt == 0 ? "" : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(updatedAt));
            detail = state.isEmpty() || date.isEmpty() ? state + date : state + " · " + date;
        }
    }

    @Override public void onResume() {
        super.onResume();
        resumed = true;
        panel.setForeground(true);
        lastInteraction = SystemClock.elapsedRealtime();
        panel.setDial(false);
        handler.post(refresh);
    }

    @Override public void onPause() {
        resumed = false;
        handler.removeCallbacks(refresh);
        panel.setForeground(false);
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (isTaskRoot() && isDefaultHome(this)) {
            lastInteraction = SystemClock.elapsedRealtime();
            panel.setDial(false);
            return;
        }
        super.onBackPressed();
    }

    @Override public void onDestroy() {
        updates.close();
        if (sessionDialog != null) sessionDialog.dismiss();
        panel.destroyStage();
        super.onDestroy();
    }
}
