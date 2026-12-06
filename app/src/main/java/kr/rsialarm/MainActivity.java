package kr.rsialarm;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String[] EX_LABEL = {"바이낸스 (USDT)", "업비트 (원화)"};
    private static final String[] EX_VALUE = {"binance", "upbit"};
    private static final String[] TF_LABEL = {"1분", "5분", "15분", "30분", "1시간", "4시간", "일봉"};
    private static final String[] TF_VALUE = {"1", "5", "15", "30", "60", "240", "D"};

    private SharedPreferences sp;
    private LinearLayout root;
    private EditText coins, period, lo, hi;
    private Spinner ex, tf;
    private Button toggle;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("cfg", MODE_PRIVATE);

        int pad = dp(18);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("RSI 알람");
        title.setTextSize(26);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(18);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);

        toggle = new Button(this);
        toggle.setTextSize(18);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onToggle();
            }
        });
        root.addView(toggle);

        label("코인 (쉼표로 구분, 예: BTC,XRP,ETH)");
        coins = edit(sp.getString("coins", "BTC,XRP"), false);
        label("시세 기준");
        ex = spinner(EX_LABEL, indexOf(EX_VALUE, sp.getString("ex", "binance")));
        label("봉 주기");
        tf = spinner(TF_LABEL, indexOf(TF_VALUE, sp.getString("tf", "60")));
        label("RSI 기간");
        period = edit(String.valueOf(sp.getInt("period", 14)), true);
        label("하한 (이 값 미만이면 알람)");
        lo = edit(String.valueOf(sp.getInt("lo", 30)), true);
        label("상한 (이 값 이상이면 알람)");
        hi = edit(String.valueOf(sp.getInt("hi", 70)), true);

        Button test = new Button(this);
        test.setText("알람 소리 테스트");
        test.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(MainActivity.this, RsiService.class).setAction(RsiService.ACTION_TEST));
            }
        });
        root.addView(test);

        Button battery = new Button(this);
        battery.setText("배터리 최적화 해제 (화면 꺼져도 감시)");
        battery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "설정 > 애플리케이션 > RSI 알람 > 배터리에서 '제한 없음'을 선택하세요", Toast.LENGTH_LONG).show();
                }
            }
        });
        root.addView(battery);

        TextView note = new TextView(this);
        note.setText("설정을 바꾸면 다음 확인(최대 30초 뒤)부터 적용됩니다.\n알람은 휴대폰의 '알람' 음량으로 울립니다.");
        note.setPadding(0, dp(12), 0, 0);
        root.addView(note);
    }

    @Override
    protected void onResume() {
        super.onResume();
        sp.registerOnSharedPreferenceChangeListener(this);
        refresh();
    }

    @Override
    protected void onPause() {
        saveConfig();
        sp.unregisterOnSharedPreferenceChangeListener(this);
        super.onPause();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        refresh();
    }

    private void refresh() {
        boolean running = sp.getBoolean("running", false);
        toggle.setText(running ? "■ 감시 중지" : "▶ 감시 시작");
        status.setText(running ? sp.getString("status", "") : "감시가 꺼져 있습니다");
    }

    private void onToggle() {
        saveConfig();
        if (sp.getBoolean("running", false)) {
            startService(new Intent(this, RsiService.class).setAction(RsiService.ACTION_STOP));
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        startForegroundService(new Intent(this, RsiService.class));
    }

    private void saveConfig() {
        sp.edit()
                .putString("coins", coins.getText().toString().trim())
                .putString("ex", EX_VALUE[ex.getSelectedItemPosition()])
                .putString("tf", TF_VALUE[tf.getSelectedItemPosition()])
                .putInt("period", number(period, 14, 2, 50))
                .putInt("lo", number(lo, 30, 1, 99))
                .putInt("hi", number(hi, 70, 1, 99))
                .apply();
    }

    /* ---------------- 화면 구성 도우미 ---------------- */

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setPadding(0, dp(14), 0, 0);
        root.addView(t);
    }

    private EditText edit(String value, boolean numeric) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setSingleLine(true);
        e.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        root.addView(e);
        return e;
    }

    private Spinner spinner(String[] items, int selected) {
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, items));
        s.setSelection(selected);
        root.addView(s);
        return s;
    }

    private static int indexOf(String[] values, String v) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(v)) return i;
        return 0;
    }

    private static int number(EditText e, int fallback, int min, int max) {
        try {
            int v = Integer.parseInt(e.getText().toString().trim());
            return v < min || v > max ? fallback : v;
        } catch (Exception ex) {
            return fallback;
        }
    }
}
