package local.pa.lx04;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.Log;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;

final class AssistantMascot extends WebView {
    enum Motion { REST, GREETING, LISTENING, WAITING, WORKING, SPEAKING }

    enum Expression {
        NEUTRAL, HAPPY, GENTLE;

        static Expression fromHeader(String header) {
            if ("happy".equals(header)) return HAPPY;
            if ("gentle".equals(header)) return GENTLE;
            return NEUTRAL;
        }
    }

    private Motion motion = Motion.REST;
    private Expression expression = Expression.NEUTRAL;
    private boolean ready;
    private boolean clock, stacked = true;
    private boolean foreground;

    void setClock(boolean visible, boolean vertical) {
        clock = visible;
        stacked = vertical;
        if (ready) evaluateJavascript("window.paClock(" + visible + "," + vertical + ")", null);
    }

    AssistantMascot(Context context, org.json.JSONObject layout) {
        super(context);
        setAlpha(0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
        setHorizontalScrollBarEnabled(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        getSettings().setJavaScriptEnabled(true);
        getSettings().setAllowFileAccess(false);
        getSettings().setAllowContentAccess(false);
        getSettings().setBlockNetworkLoads(true);
        setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage message) {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Log.w("PALX04", "Mascot: " + message.message() + " line=" + message.lineNumber());
                }
                return true;
            }
        });
        setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                evaluateJavascript("window.paSetLayout(" + layout.toString() + ")", result -> {
                    ready = "true".equals(result);
                    if (ready) {
                        setClock(clock,stacked);
                        setAlpha(1);
                        Log.i("PALX04", "mascot_live_ready");
                        render();
                    }
                });
            }
        });
        loadUrl("file:///android_asset/mascot/index.html");
    }

    void show(Motion next, Expression nextExpression) {
        if (next == motion && nextExpression == expression) return;
        motion = next;
        expression = nextExpression;
        render();
    }

    void setForeground(boolean value) {
        foreground = value;
        if (value) onResume();
        render();
        if (!value) onPause();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        render();
    }

    private void render() {
        if (!ready) return;
        boolean animate = foreground && isShown() && getWindowVisibility() == VISIBLE
            && ValueAnimator.areAnimatorsEnabled();
        evaluateJavascript("window.paSetCharacter('" + motion.name() + "','" + expression.name()
            + "'," + animate + ")", null);
    }
}
