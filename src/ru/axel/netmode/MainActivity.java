package ru.axel.netmode;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import rikka.shizuku.Shizuku;

/**
 * Per-SIM network type switcher for vivo/Android. Uses a Shizuku user service
 * (shell UID) to run `cmd phone set-allowed-network-types-for-users`.
 */
public class MainActivity extends Activity {

    private static final int REQ_CODE = 100;

    private static final class Mode {
        final String name;
        final String mask;
        final String[] types;
        final boolean risky;

        Mode(String name, String mask, String[] types, boolean risky) {
            this.name = name;
            this.mask = mask;
            this.types = types;
            this.risky = risky;
        }

        boolean matches(Set<String> actual) {
            return actual != null && actual.equals(new HashSet<String>(Arrays.asList(types)));
        }
    }

    private static final String[] T_2G = {"GSM"};
    private static final String[] T_3G = {"UMTS", "HSDPA", "HSUPA", "HSPA", "HSPAP"};
    private static final String[] T_4G = {"LTE", "LTE_CA"};

    private static final Mode[] MODES = new Mode[]{
            new Mode("5G/4G/3G/2G (авто)", "11011101001110000111",
                    new String[]{"GPRS", "EDGE", "UMTS", "HSDPA", "HSUPA", "HSPA", "LTE",
                            "HSPA+", "GSM", "TD_SCDMA", "LTE_CA", "NR"}, false),
            new Mode("4G/3G/2G (авто)", "1001101001110000111",
                    new String[]{"GPRS", "EDGE", "UMTS", "HSDPA", "HSUPA", "HSPA", "LTE",
                            "HSPA+", "GSM", "LTE_CA"}, false),
            new Mode("4G/3G", "1000101001110000100",
                    new String[]{"UMTS", "HSDPA", "HSUPA", "HSPA", "HSPA+", "LTE", "LTE_CA"}, false),
            new Mode("4G/2G", "1001001000000000000",
                    new String[]{"GSM", "LTE", "LTE_CA"}, false),
            new Mode("Только 4G (LTE)", "1000001000000000000",
                    new String[]{"LTE", "LTE_CA"}, false),
            new Mode("5G + 4G", "11000001000000000000",
                    new String[]{"LTE", "LTE_CA", "NR"}, false),
            new Mode("Только 3G", "100001110000100",
                    new String[]{"UMTS", "HSDPA", "HSUPA", "HSPA", "HSPA+"}, false),
            new Mode("3G + 2G", "1100001110000100",
                    new String[]{"GSM", "UMTS", "HSDPA", "HSUPA", "HSPA", "HSPA+"}, false),
            new Mode("Только 2G", "1000000000000000",
                    new String[]{"GSM"}, true),
            new Mode("Только 5G", "10000000000000000000",
                    new String[]{"NR"}, true),
    };

    private TextView statusView;
    private TextView logView;
    private Button grantButton;
    private LinearLayout simsBox;
    private final TextView[] currents = new TextView[2];
    private final Set<String>[] currentSets = new Set[2];

    private INetMode service;
    private boolean bound;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = INetMode.Stub.asInterface(binder);
            bound = true;
            updateAccessUi();
            setStatus("Shizuku: доступ есть, сервис подключён");
            refresh();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            bound = false;
            updateAccessUi();
            setStatus("Shizuku: сервис отключился — нажмите кнопку доступа");
        }
    };

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindService();
                } else {
                    updateAccessUi();
                    setStatus("Shizuku: доступ не выдан — нажмите кнопку и разрешите в Shizuku");
                }
            };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = this::ensureAccess;
    private final Shizuku.OnBinderDeadListener binderDeadListener = this::ensureAccess;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        getWindow().setStatusBarColor(Color.parseColor("#1E2A36"));

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionListener);

        ensureAccess();
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(Color.parseColor("#1E2A36"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Режим сети по SIM");
        title.setTextSize(22);
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setTextColor(Color.parseColor("#B8C4D0"));
        statusView.setPadding(0, dp(8), 0, dp(16));
        root.addView(statusView);

        grantButton = new Button(this);
        grantButton.setText("Проверка доступа Shizuku");
        grantButton.setOnClickListener(v -> onAccessButton());
        root.addView(grantButton);

        Button refresh = new Button(this);
        refresh.setText("Обновить состояние");
        refresh.setOnClickListener(v -> refresh());
        root.addView(refresh);

        simsBox = new LinearLayout(this);
        simsBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(simsBox);

        for (int slot = 0; slot < 2; slot++) {
            simsBox.addView(buildSimBlock(slot));
        }

        TextView note = new TextView(this);
        note.setTextSize(12);
        note.setTextColor(Color.parseColor("#FFB74D"));
        note.setPadding(0, dp(16), 0, 0);
        note.setText("⚠️ Режимы «Только 5G» и «Только 2G» могут оставить SIM без связи. "
                + "Возврат — кнопка «Авто 5G» или «Другие режимы…».");
        root.addView(note);

        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setTextColor(Color.GRAY);
        logView.setPadding(0, dp(16), 0, 0);
        root.addView(logView);

        return scroll;
    }

    private View buildSimBlock(final int slot) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(24), 0, dp(8));

        TextView header = new TextView(this);
        header.setText("SIM " + (slot + 1));
        header.setTextSize(18);
        header.setTextColor(Color.WHITE);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(header);

        currents[slot] = new TextView(this);
        currents[slot].setText("текущий режим: …");
        currents[slot].setTextColor(Color.parseColor("#B8C4D0"));
        currents[slot].setPadding(0, dp(8), 0, dp(8));
        box.addView(currents[slot]);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(modeButton("Только LTE", slot, MODES[4]));
        row.addView(modeButton("Авто 4G", slot, MODES[1]));
        row.addView(modeButton("Авто 5G", slot, MODES[0]));
        box.addView(row);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button other = new Button(this);
        other.setText("Другие режимы…");
        other.setOnClickListener(v -> showModesDialog(slot));
        row2.addView(other);
        box.addView(row2);

        return box;
    }

    private Button modeButton(String text, final int slot, final Mode mode) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(v -> applyMode(slot, mode));
        return b;
    }

    private void showModesDialog(final int slot) {
        final Set<String> actual = currentSets[slot];
        String[] names = new String[MODES.length];
        for (int i = 0; i < MODES.length; i++) {
            Mode m = MODES[i];
            String suffix = m.risky ? "  ⚠️" : "";
            if (m.matches(actual)) {
                suffix += "   (сейчас)";
            }
            names[i] = m.name + suffix;
        }
        new AlertDialog.Builder(this)
                .setTitle("Режим для SIM " + (slot + 1))
                .setItems(names, (dialog, which) -> applyMode(slot, MODES[which]))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void ensureAccess() {
        updateAccessUi();
        if (!Shizuku.pingBinder()) {
            setStatus("Shizuku не запущен — нажмите «Запустить Shizuku»");
            return;
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            if (!bound) {
                bindService();
            }
            setStatus("Shizuku: доступ есть");
        } else {
            setStatus("Shizuku: нужно разрешение — нажмите кнопку ниже");
            Shizuku.requestPermission(REQ_CODE);
        }
    }

    private void onAccessButton() {
        if (!Shizuku.pingBinder()) {
            openShizuku();
            return;
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            setStatus("Shizuku: запрашиваю разрешение…");
            Shizuku.requestPermission(REQ_CODE);
            return;
        }
        if (!bound) {
            bindService();
        } else {
            refresh();
        }
    }

    private void updateAccessUi() {
        if (grantButton == null) {
            return;
        }
        if (!Shizuku.pingBinder()) {
            grantButton.setText("Запустить Shizuku");
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            grantButton.setText("Разрешить доступ Shizuku");
        } else if (bound) {
            grantButton.setText("Доступ Shizuku: есть (проверить)");
        } else {
            grantButton.setText("Подключить сервис Shizuku");
        }
    }

    private void bindService() {
        if (bound) {
            return;
        }
        try {
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(getPackageName(), NetModeService.class.getName()))
                    .daemon(false)
                    .processNameSuffix("svc")
                    .debuggable(false)
                    .version(1);
            Shizuku.bindUserService(args, connection);
            setStatus("Shizuku: подключаю сервис…");
        } catch (Throwable t) {
            setStatus("Ошибка подключения: " + t);
        }
    }

    private void applyMode(final int slot, final Mode mode) {
        if (!bound || service == null) {
            setStatus("Нет доступа Shizuku — нажмите кнопку доступа выше");
            ensureAccess();
            return;
        }
        setStatus("Применяю «" + mode.name + "» на SIM " + (slot + 1) + "…");
        runInBackground(() -> {
            try {
                String out = service.run("cmd phone set-allowed-network-types-for-users -s "
                        + slot + " " + mode.mask);
                appendLog("SIM " + (slot + 1) + " → " + mode.name + ": " + out.trim());
                refreshNow();
                setStatus("Готово: SIM " + (slot + 1) + " — " + mode.name);
            } catch (Throwable t) {
                appendLog("Ошибка: " + t);
                setStatus("Ошибка: " + t);
            }
        });
    }

    private void refresh() {
        if (!bound || service == null) {
            setStatus("Нет доступа Shizuku — нажмите кнопку доступа выше");
            ensureAccess();
            return;
        }
        runInBackground(this::refreshNow);
    }

    private void refreshNow() {
        for (int slot = 0; slot < 2; slot++) {
            try {
                String out = service.run("cmd phone get-allowed-network-types-for-users -s " + slot);
                String first = out.trim();
                int nl = first.indexOf('\n');
                if (nl >= 0) {
                    first = first.substring(0, nl);
                }
                Set<String> set = parseTypes(first);
                final int s = slot;
                final String label = friendly(first, set);
                currentSets[slot] = set;
                runOnUiThread(() -> currents[s].setText("текущий режим: " + label));
            } catch (Throwable t) {
                appendLog("Чтение SIM " + (slot + 1) + ": " + t);
            }
        }
    }

    private static Set<String> parseTypes(String raw) {
        Set<String> set = new HashSet<String>();
        for (String part : raw.split("\\|")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                set.add(s);
            }
        }
        return set;
    }

    private String friendly(String raw, Set<String> set) {
        for (Mode m : MODES) {
            if (m.matches(set)) {
                return m.name;
            }
        }
        return raw.replace('|', ' ');
    }

    private void runInBackground(Runnable r) {
        new Thread(r).start();
    }

    private void setStatus(String text) {
        runOnUiThread(() -> statusView.setText(text));
    }

    private void appendLog(String text) {
        runOnUiThread(() -> logView.setText(text + "\n" + logView.getText()));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void openShizuku() {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setComponent(new ComponentName("moe.shizuku.privileged.api",
                    "moe.shizuku.manager.MainActivity"));
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        if (bound) {
            try {
                Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                        new ComponentName(getPackageName(), NetModeService.class.getName()))
                        .daemon(false)
                        .processNameSuffix("svc")
                        .debuggable(false)
                        .version(1);
                Shizuku.unbindUserService(args, connection, true);
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }
}
