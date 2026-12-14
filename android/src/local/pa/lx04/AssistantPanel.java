package local.pa.lx04;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Calendar;
import java.util.Locale;

import local.pa.lx04.HomeIcon.Mark;

/** The particle header/footer and the full-screen cartoon share native controls. */
final class AssistantPanel extends LinearLayout {
    private static final int INK = 0xff30200f, GOLD = 0xffffcf7d, WHITE = 0xfffffaf2;
    private static final int SECONDARY = 0xffe4efff, ONLINE = 0xff63ebc1;
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final boolean compact, iconsOnly;
    final Button clockLayout, newSession, sessions, connect, settings, talk, replay, stopSpeech;
    final Switch voiceWake;
    private final SharedPreferences appearance;
    private final FrameLayout stage, content;
    private final LinearLayout header, footer;
    private boolean dial, clockStacked;
    private long dialSecond = -1;
    private final Button style;
    private final CartoonBoard board;
    private Drawable scene;
    private AssistantMascot mascot;
    private ParticleStage particles;
    private boolean cosmic, active, destroyed;
    // particle.vert's cloud highlight, light = vec3(1., .87, .47).
    static final int PARTICLE_GOLD = 0xffffde78;
    private final ParticleMic mic = new ParticleMic(PARTICLE_GOLD);
    private final TextClock time;
    private final BatteryIndicator battery;
    private final TextView caption;
    private String lastStatus, lastConnection;
    private long changedAt, minute = -1;
    private String greeting;

    AssistantPanel(Context context, FrameLayout content) {
        super(context);
        this.content = content;
        appearance = context.getSharedPreferences("appearance",Context.MODE_PRIVATE);
        Configuration cfg = getResources().getConfiguration();
        compact = cfg.screenWidthDp < 840 || cfg.screenHeightDp < 500;
        iconsOnly = cfg.screenWidthDp < 700 * Math.max(1f, cfg.fontScale);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setBackgroundColor(0xff071f38);
        board = new CartoonBoard(context);
        header = row(Gravity.START);
        int margin = dp(compact ? 12 : 40);
        header.setPadding(margin,dp(compact ? 0 : 12),margin,0);
        addView(header,new LayoutParams(-1,dp(compact ? 52 : 88)));
        time = new TextClock(context);
        time.setFormat12Hour("HH:mm");
        time.setFormat24Hour("HH:mm");
        time.setTextSize(compact ? 21 : 32);
        time.setTypeface(MEDIUM);
        time.setIncludeFontPadding(false);
        header.addView(time);
        battery = new BatteryIndicator(context,compact,MEDIUM);
        spaced(header,battery);
        divider(header);
        connect = action("连接 Mac", Mark.RETRY, false);
        header.addView(connect);
        header.addView(new View(context),new LayoutParams(0,0,1));

        clockStacked = appearance.getBoolean("cartoonClockStacked",true);
        clockLayout = action("时钟排版",Mark.CLOCK,false);
        tint(clockLayout,Mark.CLOCK,SECONDARY);
        updateClockButton();
        newSession = action("新建会话",Mark.ADD,false);
        sessions = action("会话列表",Mark.SESSIONS,false);
        settings = action("系统设置",Mark.SETTINGS,false);
        style = action("切换形象",Mark.STYLE,false);
        style.setOnClickListener(v -> chooseStyle(!cosmic));
        style.setOnLongClickListener(v -> {
            if (cosmic) return false;
            new AlertDialog.Builder(getContext()).setTitle("卡通背景")
                .setItems(new String[]{"星鲸潮汐","深海书房","晚霞车站","珊瑚浅湾"},(dialog,index)->{
                    if (destroyed || cosmic) return;
                    String code = "0" + (index+1);
                    BitmapDrawable next = board.scene(code);
                    if (next == null) return;
                    scene = next;
                    setBackground(next);
                    appearance.edit().putString("cartoonScene",code).apply();
                }).show();
            return true;
        });
        header.addView(clockLayout);
        header.addView(newSession);
        spaced(header,sessions);
        divider(header);
        header.addView(style);
        spaced(header,settings);

        stage = new FrameLayout(context);
        stage.addView(board,new FrameLayout.LayoutParams(-1,-1));
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (particles != null) particles.setAssistantBounds(t,b);
        });
        addView(stage,new LayoutParams(-1,0,1));

        caption = new TextView(context);
        caption.setGravity(Gravity.CENTER);
        caption.setIncludeFontPadding(false);
        caption.setTypeface(Typeface.DEFAULT_BOLD);
        caption.setMaxLines(2);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        caption.setAutoSizeTextTypeUniformWithConfiguration(14, compact ? 23 : 38,1,TypedValue.COMPLEX_UNIT_SP);
        caption.setPadding(margin,0,margin,0);
        addView(caption,new LayoutParams(-1,dp(compact ? 44 : 84)));

        footer = row(Gravity.CENTER);
        footer.setPadding(margin,dp(compact ? 4 : 24),margin,dp(compact ? 12 : 48));
        addView(footer,new LayoutParams(-1,-2));
        LinearLayout wakeGroup = row(Gravity.START);
        footer.addView(wakeGroup,new LayoutParams(0,-2,1));
        voiceWake = new Switch(context);
        voiceWake.setText("语音唤醒");

        voiceWake.setTextSize(compact ? 14 : 19);
        voiceWake.setTypeface(MEDIUM);
        voiceWake.setGravity(Gravity.CENTER_VERTICAL);
        voiceWake.setMinHeight(dp(compact ? 48 : 56));
        voiceWake.setSwitchPadding(dp(compact ? 8 : 16));
        voiceWake.setShowText(false);
        voiceWake.setSwitchMinWidth(dp(compact ? 40 : 52));
        if(!iconsOnly) voiceWake.setCompoundDrawablePadding(dp(10));
        wakeGroup.addView(voiceWake);

        talk = action("按住说话",Mark.MIC,true);
        footer.addView(talk,new LayoutParams(-2,dp(compact ? 52 : 80)));
        LinearLayout playback = row(Gravity.END);
        footer.addView(playback,new LayoutParams(0,-2,1));
        replay = action("重播",Mark.REPLAY,false);
        stopSpeech = action("停止播报",Mark.STOP,false);
        playback.addView(replay);
        spaced(playback,stopSpeech);
        updatePlayback(false);
        chooseStyle(appearance.getBoolean("particles",false));
    }

    private void chooseStyle(boolean enabled) {
        if (destroyed) return;
        setDial(false);
        if (board.getVisibility()==VISIBLE) board.release();
        clockLayout.setVisibility(enabled ? GONE : VISIBLE);
        header.setVisibility(enabled ? VISIBLE : GONE);
        footer.setVisibility(enabled ? VISIBLE : GONE);
        int margin=dp(compact ? 12 : 40);
        caption.setPadding(margin,0,margin,0);
        cosmic = enabled;
        ProbeService.setParticles(enabled);
        minute = -1;
        voiceWake.setContentDescription("语音唤醒，唤醒词为" + LocalWake.names(enabled));
        if (enabled && particles == null) {
            particles = new ParticleStage(getContext(), () -> {
                if (destroyed || !cosmic) return;
                chooseStyle(false);
                Toast.makeText(getContext(),"粒子渲染不可用，已切回大肥鱼",Toast.LENGTH_SHORT).show();
            });
            // One persistent, full-screen GL surface. Only the viewport grows
            // during the morph, avoiding a SurfaceView resize or a blank frame.
            content.addView(particles,0,new FrameLayout.LayoutParams(-1,-1));
            particles.setAssistantBounds(stage.getTop(),stage.getBottom());
        }
        if (!enabled && mascot == null) {
            mascot = new AssistantMascot(getContext(),board.profile);
            stage.addView(mascot,0,new FrameLayout.LayoutParams(-1,-1));
        }
        if (particles != null) particles.setVisibility(enabled ? VISIBLE : GONE);
        if (mascot != null) mascot.setVisibility(enabled ? GONE : VISIBLE);
        // The particle stage uses the space between the original controls.
        if (!compact) {
            header.getLayoutParams().height = dp(enabled ? 72 : 88);
            header.setPadding(dp(40),dp(enabled ? 4 : 12),dp(40),0);
            caption.getLayoutParams().height = dp(enabled ? 68 : 84);
            footer.setPadding(dp(40),dp(enabled ? 8 : 24),dp(40),dp(enabled ? 32 : 48));
            requestLayout();
        }
        if (!enabled && scene == null) {
            scene=board.scene(appearance.getString("cartoonScene",board.background));
            if (scene==null) scene=board.scene(board.background);
        }
        setBackground(enabled ? null : scene);
        if (iconsOnly) {
            // LX04 uses a 240-dpi compact particle bar but pixel-sized cartoon controls.
            Button[] buttons={newSession,sessions,style,replay,stopSpeech};
            String[] labels={"新建会话","会话列表","切换形象","重播","停止播报"};
            for (int i=0;i<buttons.length;i++) {
                Button button=buttons[i];
                button.setText(enabled ? "" : labels[i]);
                int padding=enabled ? (dp(48)-dp(22))/2 : dp(4);
                button.setPadding(padding,0,padding,0);
                button.setCompoundDrawablePadding(enabled ? 0 : dp(6));
            }
            voiceWake.setCompoundDrawablePadding(enabled ? 0 : dp(6));
            voiceWake.setCompoundDrawablesRelative(null,null,null,null);
        }
        int accent = enabled ? PARTICLE_GOLD : GOLD;
        int label = enabled ? PARTICLE_GOLD : SECONDARY;
        time.setTextColor(enabled ? PARTICLE_GOLD : WHITE);
        battery.setTextColor(time.getCurrentTextColor());
        connect.setTextColor(label);
        lastConnection = null;
        updateConnection(ProbeService.macConnected,"正在连接 Mac".equals(ProbeService.status));
        tint(newSession, Mark.ADD, label);
        tint(sessions, Mark.SESSIONS, label);
        tint(settings, Mark.SETTINGS, label);
        tint(replay, Mark.REPLAY, label);
        tint(stopSpeech, Mark.STOP, label);
        style.setTextColor(label);
        style.setCompoundDrawablesRelative(icon(Mark.STYLE,accent),null,null,null);
        style.setContentDescription(enabled ? "切换形象，切换到大肥鱼" : "切换形象，切换到粒子，长按选择背景");
        caption.setTextColor(enabled ? PARTICLE_GOLD : WHITE);
        caption.setTypeface(enabled ? MEDIUM : Typeface.DEFAULT_BOLD);
        caption.setLetterSpacing(enabled ? .085f : 0);
        caption.setAutoSizeTextTypeUniformWithConfiguration(14,
            compact ? 23 : enabled ? 32 : 38,1,TypedValue.COMPLEX_UNIT_SP);
        voiceWake.setTextColor(label);
        if (!iconsOnly || !enabled) voiceWake.setCompoundDrawablesRelative(icon(Mark.WAVE,label),null,null,null);
        voiceWake.setThumbTintList(tints(accent,enabled ? 0xff998d6b : 0xffe0ecfa));
        voiceWake.setTrackTintList(tints(enabled ? 0x77ffde78 : 0x99ffc365,enabled ? 0x44ffde78 : 0x7798b5d3));
        // Keep the whole wave touchable. The accessible button name stays "按住说话".
        talk.getLayoutParams().width = enabled ? dp(compact ? 144 : 268) : LayoutParams.WRAP_CONTENT;
        talk.setText(enabled ? "" : talk.getContentDescription());
        talk.setCompoundDrawablesRelative(null,null,null,null);
        int sidePadding = enabled ? dp(compact ? 24 : 64) : 0;
        talk.setPadding(sidePadding,0,enabled ? sidePadding : dp(compact?14:22),0);
        if (enabled) {
            talk.setBackground(mic);
        } else {
            talk.setBackground(new WhaleButton());
            talk.setTextColor(0xff123d71);
        }
        if (!enabled) {
            board.take("time",time);
            board.take("battery",battery);
            board.take("connect",connect);
            board.take("clockLayout",clockLayout);
            board.take("newSession",newSession);
            board.take("sessions",sessions);
            board.take("style",style);
            board.take("settings",settings);
            board.take("caption",caption);
            board.take("talk",talk);
            board.take("voiceWake",voiceWake);
            board.take("replay",replay);
            board.take("stopSpeech",stopSpeech);
        }
        if (appearance.getBoolean("particles",false)!=enabled)
            appearance.edit().putBoolean("particles",enabled).apply();
        setForeground(active);
        showMotion(ProbeService.motion,ProbeService.expression);
    }

    private void updateClockButton() {
        String label = clockStacked ? "竖排" : "横排";
        String action = clockStacked ? "切换为横排" : "切换为竖排";
        clockLayout.setText(label);
        clockLayout.setContentDescription("待机时钟当前" + label + "，点按" + action);
        clockLayout.setTooltipText(action);
    }

    void toggleClockLayout() {
        if (cosmic) return;
        clockStacked = !clockStacked;
        appearance.edit().putBoolean("cartoonClockStacked",clockStacked).apply();
        updateClockButton();
    }

    boolean usesParticles() { return cosmic; }
    boolean showingDial() { return dial; }

    void setDial(boolean visible) {
        if (dial == visible) return;
        dial = visible;
        dialSecond = -1;
        if (!cosmic) {
            board.idle(visible);
            mascot.setClock(visible,clockStacked);
            if (!visible) stage.setContentDescription(null);
            return;
        }
        int controls = visible ? INVISIBLE : VISIBLE;
        header.setVisibility(controls);
        footer.setVisibility(controls);
        caption.setVisibility(controls);
        setSystemUiVisibility(visible ? SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
            SYSTEM_UI_FLAG_HIDE_NAVIGATION | SYSTEM_UI_FLAG_FULLSCREEN : SYSTEM_UI_FLAG_VISIBLE);
        if (!visible) stage.setContentDescription(null);
        particles.setDial(visible);
    }

    private void updateDialLabel() {
        long now = System.currentTimeMillis();
        if (now/1000 != dialSecond) {
            Calendar local = Calendar.getInstance();
            local.setTimeInMillis(now);
            dialSecond = now/1000;
            stage.setContentDescription(String.format(Locale.ROOT, cosmic ? "粒子时钟 %tT" : "鲸鲸时钟 %tR", local));
        }
    }

    void setForeground(boolean foreground) {
        active = foreground;
        if (!foreground) mic.setListening(false);
        if (mascot != null) mascot.setForeground(foreground && !cosmic);
        if (particles != null) particles.setForeground(foreground && cosmic);
    }

    void showMotion(AssistantMascot.Motion motion, AssistantMascot.Expression expression) {
        mic.setListening(cosmic && active && !dial && motion == AssistantMascot.Motion.LISTENING);
        if (cosmic) particles.update();
        else mascot.show(motion,expression);
    }

    void destroyStage() {
        destroyed = true;
        setForeground(false);
        if (particles != null) content.removeView(particles);
        stage.removeAllViews();
        if (mascot != null) mascot.destroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout row(int align) {
        LinearLayout group = new LinearLayout(getContext());
        group.setGravity(Gravity.CENTER_VERTICAL | align);
        return group;
    }

    private void divider(LinearLayout group) {
        View divider = new View(getContext());
        divider.setBackgroundColor(0x54e2eeff);
        LayoutParams item = new LayoutParams(dp(1),dp(compact ? 16 : 22));
        item.leftMargin = item.rightMargin = dp(compact ? 8 : 16);
        group.addView(divider,item);
    }

    private void spaced(LinearLayout group, View v) {
        LayoutParams item = new LayoutParams(-2,-2);
        item.setMarginStart(dp(compact ? 8 : 16));
        group.addView(v,item);
    }

    private HomeIcon icon(Mark mark,int color) {
        return new HomeIcon(mark,color,dp(compact ? 22 : 26));
    }

    private void tint(Button button, Mark mark, int color) {
        button.setTextColor(color);
        button.setCompoundDrawablesRelative(icon(mark,color),null,null,null);
    }

    private ColorStateList tints(int checked,int normal) {
        return new ColorStateList(new int[][] {{android.R.attr.state_checked},{}},new int[] {checked,normal});
    }

    private Button action(String label,Mark mark,boolean primary) {
        Button button = new Button(getContext());
        boolean symbolOnly = mark == Mark.SETTINGS || (iconsOnly && !primary && mark != Mark.RETRY && mark != Mark.CLOCK);
        button.setText(symbolOnly ? "" : label);
        button.setAllCaps(false);
        button.setTextSize(primary ? (compact ? 17 : 25) : (compact ? 14 : 19));
        button.setTypeface(primary ? Typeface.DEFAULT_BOLD : MEDIUM);
        button.setTextColor(primary ? INK : SECONDARY);
        button.setIncludeFontPadding(false);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine();
        button.setContentDescription(label);
        if(symbolOnly)button.setTooltipText(label);
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMinHeight(dp(compact ? 48 : 56));
        button.setMinimumHeight(dp(48));
        button.setStateListAnimator(null);
        if (!primary) {
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x38c9ebff),null,
                new android.graphics.drawable.ColorDrawable(Color.WHITE)));
        }
        int pad = dp(primary ? (compact ? 24 : 64) : (compact ? 4 : 12));
        if(symbolOnly)pad = (dp(48) - dp(compact ? 22 : 26)) / 2;
        button.setPadding(pad,0,pad,0);
        button.setCompoundDrawablePadding(symbolOnly ? 0 : dp(compact ? 6 : 10));
        return button;
    }

    private void updatePlayback(boolean playing) {
        stopSpeech.setEnabled(playing);
        stopSpeech.setAlpha(playing ? 1f : .50f);
    }

    private void updateConnection(boolean online,boolean connecting) {
        String label = connecting ? "连接中" : online ? "Mac 已连接" : "连接 Mac";
        if(label.equals(lastConnection))return;
        lastConnection = label;
        connect.setText(label);
        connect.setContentDescription(online ? "Mac 已连接，点按重新连接" : label);
        connect.setEnabled(!connecting);
        connect.setCompoundDrawablesRelative(
            new HomeIcon(Mark.DOT,online && !connecting ? ONLINE : cosmic ? PARTICLE_GOLD : GOLD,dp(compact ? 10 : 12)), null,
            new HomeIcon(Mark.RETRY,cosmic ? PARTICLE_GOLD : SECONDARY,dp(compact ? 14 : 18)),null);
    }

    private String greeting() {
        long now = System.currentTimeMillis() / 60_000;
        if(now != minute) {
            minute = now;
            int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            String part = hour < 5 ? "你好" : hour < 11 ? "早上好" : hour < 14 ? "中午好" :
                hour < 18 ? "下午好" : "晚上好";
            greeting = part + (cosmic ? "，我是小帕" : "，我是鲸鲸");
        }
        return greeting;
    }

    void refresh(AssistantMascot.Motion motion) {
        newSession.setEnabled(!ProbeService.changingSession);
        sessions.setEnabled(!ProbeService.changingSession);
        replay.setEnabled(!ProbeService.requestingReplay);
        updatePlayback(ProbeService.canStopSpeech());
        boolean online = ProbeService.macConnected;
        String status = ProbeService.status;
        updateConnection(online,"正在连接 Mac".equals(status));
        long now = SystemClock.elapsedRealtime();
        if(!status.equals(lastStatus)) {
            lastStatus = status;
            changedAt = now;
        }
        // Only successful, temporary confirmations expire. Keep errors available.
        boolean brief = "播放完成".equals(status) || "已停止播报".equals(status) ||
            "已新建会话".equals(status) || "已切换会话".equals(status) ||
            "语音唤醒已关闭".equals(status) || LocalWake.hint(cosmic).equals(status);
        String text = status;
        String line = ProbeService.spokenLine;
        if (motion == AssistantMascot.Motion.SPEAKING && line != null) text = line;
        if(motion == AssistantMascot.Motion.REST && online &&
            ("Mac 已连接".equals(status) || (brief && now - changedAt > 4000))) text = greeting();
        if (!cosmic && motion == AssistantMascot.Motion.WORKING) text = "正在工作";
        if (!cosmic && motion == AssistantMascot.Motion.WAITING) text = "正在思考";
        if (dial) updateDialLabel();
        if(!text.contentEquals(caption.getText()))caption.setText(text);
    }
}
