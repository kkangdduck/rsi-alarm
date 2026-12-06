package kr.rsialarm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** 백그라운드에서 30초마다 RSI를 확인하고, 구간에 들어가면 알람을 울리는 서비스 */
public class RsiService extends Service {
    static final String ACTION_STOP = "kr.rsialarm.STOP";
    static final String ACTION_SILENCE = "kr.rsialarm.SILENCE";
    static final String ACTION_TEST = "kr.rsialarm.TEST";
    static final String CH_WATCH = "watch";
    static final String CH_ALARM = "alarm";
    static final int ID_WATCH = 1;
    static final int ID_ALARM = 2;

    private volatile boolean running;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;
    private MediaPlayer player;
    private SharedPreferences sp;
    private NotificationManager nm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, String> zones = new HashMap<>();
    private String lastConfig = "";

    private final Runnable autoSilence = new Runnable() {
        @Override
        public void run() {
            stopSound();
            if (worker == null) stopSelf();
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sp = getSharedPreferences("cfg", MODE_PRIVATE);
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel watch = new NotificationChannel(CH_WATCH, "감시 상태", NotificationManager.IMPORTANCE_LOW);
        NotificationChannel alarm = new NotificationChannel(CH_ALARM, "RSI 알람", NotificationManager.IMPORTANCE_HIGH);
        alarm.setSound(null, null);
        alarm.enableVibration(false);
        nm.createNotificationChannel(watch);
        nm.createNotificationChannel(alarm);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_SILENCE.equals(action)) {
            stopSound();
            nm.cancel(ID_ALARM);
            if (worker == null) stopSelf();
            return worker == null ? START_NOT_STICKY : START_STICKY;
        }
        if (ACTION_TEST.equals(action)) {
            alarm("테스트", "high", 72.3, 30, 70);
            return worker == null ? START_NOT_STICKY : START_STICKY;
        }

        Notification n = watchNotification("감시를 시작합니다…");
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID_WATCH, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(ID_WATCH, n);
        }
        if (worker == null) {
            running = true;
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rsialarm:watch");
            wakeLock.acquire();
            sp.edit().putBoolean("running", true).putString("status", "불러오는 중…").apply();
            worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    loop();
                }
            }, "rsi-watch");
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) worker.interrupt();
        worker = null;
        handler.removeCallbacks(autoSilence);
        stopSound();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        sp.edit().putBoolean("running", false).putString("status", "감시가 중지되었습니다").apply();
        super.onDestroy();
    }

    /* ---------------- 감시 루프 ---------------- */

    private void loop() {
        SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.KOREA);
        while (running) {
            String ex = sp.getString("ex", "binance");
            String tf = sp.getString("tf", "60");
            int period = sp.getInt("period", 14);
            int lo = sp.getInt("lo", 30);
            int hi = sp.getInt("hi", 70);
            String coinText = sp.getString("coins", "BTC,XRP").toUpperCase(Locale.US);
            String config = ex + "|" + tf + "|" + period + "|" + lo + "|" + hi;
            if (!config.equals(lastConfig)) {
                zones.clear();
                lastConfig = config;
            }

            StringBuilder sb = new StringBuilder();
            for (String coin : coinText.split("[^A-Z0-9]+")) {
                if (coin.isEmpty()) continue;
                if (!running) return;
                if (sb.length() > 0) sb.append("  ·  ");
                try {
                    double rsi = rsi(fetchCloses(ex, tf, coin), period);
                    String zone = rsi < lo ? "low" : rsi >= hi ? "high" : "mid";
                    if (!zone.equals("mid") && !zone.equals(zones.get(coin))) alarm(coin, zone, rsi, lo, hi);
                    zones.put(coin, zone);
                    sb.append(String.format(Locale.US, "%s %.1f", coin, rsi));
                } catch (Exception e) {
                    sb.append(coin).append(" 오류");
                }
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (!running) return;
            String text = sb.length() == 0 ? "코인을 입력하세요" : sb.toString();
            sp.edit().putString("status", "RSI  " + text + "\n마지막 확인 " + clock.format(new Date())).apply();
            nm.notify(ID_WATCH, watchNotification(text));
            try {
                Thread.sleep(30000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** 와일더 방식 RSI (진행 중인 봉 포함) */
    static double rsi(double[] c, int n) throws Exception {
        if (c.length < n + 1) throw new Exception("데이터 부족");
        double g = 0, l = 0;
        for (int i = 1; i <= n; i++) {
            double d = c[i] - c[i - 1];
            if (d > 0) g += d;
            else l -= d;
        }
        g /= n;
        l /= n;
        for (int i = n + 1; i < c.length; i++) {
            double d = c[i] - c[i - 1];
            g = (g * (n - 1) + Math.max(d, 0)) / n;
            l = (l * (n - 1) + Math.max(-d, 0)) / n;
        }
        return l == 0 ? 100 : 100 - 100 / (1 + g / l);
    }

    private double[] fetchCloses(String ex, String tf, String coin) throws Exception {
        if ("upbit".equals(ex)) {
            String path = "D".equals(tf) ? "days" : "minutes/" + tf;
            JSONArray a = new JSONArray(get("https://api.upbit.com/v1/candles/" + path + "?market=KRW-" + coin + "&count=200"));
            int n = a.length();
            double[] c = new double[n];
            for (int i = 0; i < n; i++) c[n - 1 - i] = a.getJSONObject(i).getDouble("trade_price");
            return c;
        }
        String iv;
        switch (tf) {
            case "1": iv = "1m"; break;
            case "5": iv = "5m"; break;
            case "15": iv = "15m"; break;
            case "30": iv = "30m"; break;
            case "240": iv = "4h"; break;
            case "D": iv = "1d"; break;
            default: iv = "1h";
        }
        String q = "/api/v3/klines?symbol=" + coin + "USDT&interval=" + iv + "&limit=300";
        String body;
        try {
            body = get("https://data-api.binance.vision" + q);
        } catch (Exception e) {
            body = get("https://api.binance.com" + q);
        }
        JSONArray a = new JSONArray(body);
        double[] c = new double[a.length()];
        for (int i = 0; i < c.length; i++) c[i] = a.getJSONArray(i).getDouble(4);
        return c;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Accept", "application/json");
        try {
            if (conn.getResponseCode() != 200) throw new IOException("HTTP " + conn.getResponseCode());
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
            in.close();
            return out.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    /* ---------------- 알림 · 알람 ---------------- */

    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent serviceAction(String action, int requestCode) {
        return PendingIntent.getService(this, requestCode, new Intent(this, RsiService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification watchNotification(String text) {
        return new Notification.Builder(this, CH_WATCH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("RSI 감시 중")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp())
                .addAction(new Notification.Action.Builder((Icon) null, "감시 중지", serviceAction(ACTION_STOP, 1)).build())
                .build();
    }

    private void alarm(String coin, String zone, double rsi, int lo, int hi) {
        boolean low = "low".equals(zone);
        String title = coin + (low ? " 과매도" : " 과매수");
        String text = String.format(Locale.US, "RSI %.1f · ", rsi) + (low ? lo + " 미만으로 내려갔습니다" : hi + " 이상으로 올랐습니다");
        PendingIntent silence = serviceAction(ACTION_SILENCE, 2);
        Notification n = new Notification.Builder(this, CH_ALARM)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(openApp())
                .setDeleteIntent(silence)
                .addAction(new Notification.Action.Builder((Icon) null, "알람 끄기", silence).build())
                .build();
        nm.notify(ID_ALARM, n);
        handler.post(new Runnable() {
            @Override
            public void run() {
                ring();
            }
        });
    }

    private void ring() {
        stopSound();
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setDataSource(this, uri);
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception e) {
            player = null;
        }
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 500, 300}, 0));
        } catch (Exception ignored) {
        }
        handler.removeCallbacks(autoSilence);
        handler.postDelayed(autoSilence, 60000);
    }

    private void stopSound() {
        handler.removeCallbacks(autoSilence);
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.cancel();
        } catch (Exception ignored) {
        }
    }
}
