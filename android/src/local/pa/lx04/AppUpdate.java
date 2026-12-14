package local.pa.lx04;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class AppUpdate {
    private static final String PATH = "/pa/update";
    private static final int MAX_SIZE = 128 * 1024 * 1024;
    private static final AtomicBoolean running = new AtomicBoolean();
    private static volatile PackageInfo self;
    private static volatile int available, dismissed;
    private static volatile String installed;
    private final MainActivity host;
    private volatile boolean closed;
    private volatile HttpsURLConnection connection;

    AppUpdate(MainActivity activity) { host = activity; }

    void cleanup() {
        if (running.get()) return;
        // A new process owns no pending install dialog. Drop old cache on the next launch.
        File ready = file(host);
        if (ready.isFile() && ready.lastModified() < info(host).lastUpdateTime) ready.delete();
        new File(host.getCacheDir(),"pa-download.part").delete();
    }
    static File file(Context c) { return new File(c.getCacheDir(),"pa-release.apk"); }

    private static PackageInfo info(Context c) {
        if (self == null) try {
            self = c.getPackageManager().getPackageInfo(c.getPackageName(),PackageManager.GET_SIGNATURES);
        } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
        return self;
    }
    static void identify(Context c, HttpsURLConnection request) {
        request.setRequestProperty("X-PA-Build",Integer.toString(info(c).versionCode));
        if (installed != null) request.setRequestProperty("X-PA-Installed",installed);
    }
    static void notice(Context c, HttpsURLConnection response) {
        String value = response.getHeaderField("X-PA-Update");
        available = value != null && value.matches("[0-9]{1,9}") ? Integer.parseInt(value) : 0;
        if (installed == null && Integer.toString(info(c).versionCode).equals(response.getHeaderField("X-PA-Verify"))) {
            installed = "";
            File source = new File(c.getApplicationInfo().sourceDir);
            new Thread(() -> {
                try (InputStream in = new FileInputStream(source)) {
                    MessageDigest sha = MessageDigest.getInstance("SHA-256");
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) != -1;) sha.update(buf,0,n);
                    installed = hex(sha.digest());
                } catch (Exception ignored) { installed = null; }
            },"PA-installed-check").start();
        }
    }
    private static String hex(byte[] data) {
        StringBuilder s = new StringBuilder();
        for (byte b : data) s.append(String.format(Locale.ROOT,"%02x",b&255));
        return s.toString();
    }
    void close() {
        closed = true;
        HttpsURLConnection current = connection;
        if (current != null) current.disconnect();
    }
    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(host).setTitle("鲸鲸PA · 无线更新");
    }
    private void message(String text) {
        host.showSessionsDialog(dialog().setMessage(text).setPositiveButton("知道了",null));
    }
    void remind() {
        int code = available;
        if (code > dismissed && code > info(host).versionCode && !running.get()) {
            dismissed = code;
            host.showSessionsDialog(dialog().setMessage("配对的 Mac 有新版本。也可以稍后长按齿轮检查更新。")
                .setNegativeButton("稍后",null).setPositiveButton("查看更新",(d,w)->check()));
        }
    }
    void menu() {
        dismissed = Math.max(dismissed,available);
        String enabled = host.getPackageManager().canRequestPackageInstalls() ? "已允许" : "未开启";
        host.showSessionsDialog(dialog().setMessage("当前版本  "+info(host).versionName+
                "\n安装权限  "+enabled+"\n只从已配对的 Mac 获取更新，保留现有设置和会话。")
            .setNeutralButton("角色与授权",(d,w)->host.showCredits())
            .setNegativeButton("关闭",null).setPositiveButton("检查更新",(d,w)->check()));
    }
    private static final class Failure extends IOException {
        Failure(String message) { super(message); }
    }
    private static final class Release {
        final int code, size;
        final String version, sha;
        Release(JSONObject item, PackageInfo current) throws Exception {
            code = item.getInt("code");
            version = item.getString("version");
            sha = item.getString("sha256");
            long length = item.getLong("size");
            if (!current.packageName.equals(item.getString("package")) || !sha.matches("[a-f0-9]{64}")
                    || !version.matches("[0-9]+\\.[0-9]+\\.[0-9]+(-probe)?") || length <= 0 || length > MAX_SIZE)
                throw new Failure("更新清单不正确，请在 Mac 上重新发布。");
            if (code <= current.versionCode) throw new Failure("当前已是同版或更高版本。");
            size = (int) length;
        }
    }
    private HttpsURLConnection open(String path) throws Exception {
        connection = new ProbeService.Connection(host).open(path);
        if (closed) throw new IOException();
        connection.setRequestProperty("Accept-Encoding","identity");
        connection.setReadTimeout(20000);
        connection.setUseCaches(false);
        return connection;
    }
    private Release manifest() throws Exception {
        HttpsURLConnection r = open(PATH);
        try {
            int code = r.getResponseCode();
            if (code == 204) throw new Failure("Mac 暂无可用更新。");
            if (code == 404) throw new Failure("请先在 Mac 上更新并重启鲸鲸PA 网关。");
            if (code != 200 || r.getContentLength() <= 0 || r.getContentLength() > 2048)
                throw new Failure("未能取得更新清单，请检查配对。");
            try (InputStream in = r.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[512];
                for (int n; (n=in.read(buf))!=-1;) {
                    if (bytes.size()+n>2048) throw new IOException();
                    bytes.write(buf,0,n);
                }
                return new Release(new JSONObject(bytes.toString("UTF-8")),info(host));
            }
        } finally { r.disconnect(); }
    }
    private interface Work { Runnable run(AlertDialog dialog) throws Exception; }
    private void background(String title, Work task) {
        if (!running.compareAndSet(false,true)) return;
        AlertDialog busy = host.showSessionsDialog(dialog().setMessage(title).setCancelable(false));
        new Thread(() -> {
            Runnable next;
            try { next = task.run(busy); }
            catch (Failure e) { next = ()->message(e.getMessage()); }
            catch (Exception e) { next = ()->message("更新中断，原版本仍可用。请检查 Wi-Fi 和 Mac 网关后重试。"); }
            finally { connection = null; }
            Runnable result = next;
            host.runOnUiThread(()->{
                running.set(false);
                if (closed || host.isFinishing()) return;
                busy.dismiss();
                if (!host.isDestroyed()) result.run();
            });
        },"PA-update").start();
    }
    private void check() {
        background("正在检查配对的 Mac…",busy->{
            Release release = manifest();
            return ()->{
                dismissed = release.code;
                host.showSessionsDialog(dialog().setMessage(String.format(Locale.ROOT,
                    "%s  →  %s    ·    %.1f MB\n校验通过后需要在系统安装器中确认。",info(host).versionName,
                    release.version,release.size/1000000.0))
                    .setNegativeButton("稍后",null).setPositiveButton("下载更新",(d,w)->begin(release)));
            };
        });
    }
    private void begin(Release release) {
        if (!host.getPackageManager().canRequestPackageInstalls()) {
            Intent permission = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:"+host.getPackageName()));
            if (permission.resolveActivity(host.getPackageManager()) == null) {
                message("此系统没有安装来源设置页。请在 Mac 上按无线更新手册为鲸鲸PA 单独授权，或使用原安装方式。");
            } else {
                host.showSessionsDialog(dialog().setMessage("请允许鲸鲸PA 安装新版，返回后长按齿轮重新检查。")
                    .setNegativeButton("取消",null).setPositiveButton("去设置",(d,w)->{
                        try { host.startActivity(permission); }
                        catch (RuntimeException e) { message("系统未提供此权限的设置入口。"); }
                    }));
            }
            return;
        }
        background("正在准备下载…",busy->{
            download(release,busy);
            return ()->host.showSessionsDialog(dialog().setMessage("已核对安装包、版本和签名。安装 "+release.version+" 后应用将重启。")
                .setCancelable(false).setNegativeButton("取消",(d,w)->file(host).delete())
                .setPositiveButton("继续安装",(d,w)->install()));
        });
    }
    private void download(Release release, AlertDialog busy) throws Exception {
        File ready = file(host);
        ready.delete();
        if (ready.getParentFile().getUsableSpace() < 3L*release.size)
            throw new Failure("可用空间不足，请先腾出安装空间。");
        File part = new File(host.getCacheDir(),"pa-download.part");
        HttpsURLConnection r = open(PATH+"/"+release.sha+".apk");
        try {
            if (r.getResponseCode()!=200 || r.getContentLengthLong()!=release.size)
                throw new Failure("安装包已撤回、过期或发生变化，请重新检查。");
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            int count=0, last=-1;
            long start=SystemClock.elapsedRealtime();
            try (InputStream in=r.getInputStream(); FileOutputStream out=new FileOutputStream(part)) {
                byte[] buf=new byte[65536];
                for (int n;(n=in.read(buf))!=-1;) {
                    if (closed || count+n>release.size || SystemClock.elapsedRealtime()-start>300000)
                        throw new IOException();
                    sha.update(buf,0,n);
                    out.write(buf,0,n);
                    count+=n;
                    int pct=(int)(count*100L/release.size);
                    if (pct!=last) host.runOnUiThread(()->{if (!closed) busy.setMessage("正在下载更新　"+pct+"%");});
                    last=pct;
                }
                out.getFD().sync();
            }
            if (count!=release.size || !hex(sha.digest()).equals(release.sha))
                throw new Failure("文件校验失败，已取消安装。");
            if (!part.renameTo(ready)) throw new IOException();
            PackageInfo archive=host.getPackageManager().getPackageArchiveInfo(ready.getPath(),PackageManager.GET_SIGNATURES);
            PackageInfo current=info(host);
            if (archive==null || !current.packageName.equals(archive.packageName)
                    || release.code!=archive.versionCode || !release.version.equals(archive.versionName)
                    || archive.versionCode<=current.versionCode || archive.applicationInfo==null
                    || archive.applicationInfo.minSdkVersion>Build.VERSION.SDK_INT
                    || archive.signatures==null || archive.signatures.length==0
                    || !Arrays.equals(archive.signatures,current.signatures)) {
                ready.delete();
                throw new Failure("包名、版本、系统要求或签名不匹配。请勿混用公开版和本机版。");
            }
        } finally { part.delete();r.disconnect(); }
    }
    private void install() {
        Intent intent=new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(UpdateProvider.URI,UpdateProvider.TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ResolveInfo installer=host.getPackageManager().resolveActivity(intent,
            PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY);
        if (installer==null || !host.getPackageManager().canRequestPackageInstalls()) {
            message("系统安装器不可用或权限已关闭，请保留旧版并使用原安装方式。");
            return;
        }
        intent.setPackage(installer.activityInfo.packageName);
        try { host.startActivity(intent); }
        catch (RuntimeException e) { message("系统未能打开安装器，原版本仍可用。"); }
    }
}
