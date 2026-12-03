package ru.axel.netmode;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.telephony.SubscriptionManager;

import rikka.shizuku.Shizuku;

/** Quick settings tile: tap toggles LTE-only / auto for the default data SIM. */
public class NetModeTileService extends TileService {

    private static final String LTE_ONLY = "1000001000000000000";
    private static final String AUTO_5G = "11011101001110000111";
    private static final String PREFS = "netmode";
    private static final String KEY_LTE = "lte";

    private INetMode service;
    private boolean bound;
    private boolean pendingToggle;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = INetMode.Stub.asInterface(binder);
            bound = true;
            new Thread(NetModeTileService.this::work).start();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            service = null;
        }
    };

    private Shizuku.UserServiceArgs args() {
        return new Shizuku.UserServiceArgs(
                new ComponentName(getPackageName(), NetModeService.class.getName()))
                .daemon(false)
                .processNameSuffix("svc")
                .debuggable(false)
                .version(1);
    }

    private int slot() {
        try {
            int subId = SubscriptionManager.getDefaultDataSubscriptionId();
            int slot = SubscriptionManager.getSlotIndex(subId);
            return slot >= 0 ? slot : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private void connect(boolean toggle) {
        pendingToggle = toggle;
        if (!Shizuku.pingBinder()
                || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            openApp();
            return;
        }
        if (bound && service != null) {
            new Thread(this::work).start();
            return;
        }
        try {
            Shizuku.bindUserService(args(), connection);
        } catch (Throwable t) {
            openApp();
        }
    }

    private void work() {
        try {
            String current = service.run(
                    "cmd phone get-allowed-network-types-for-users -s " + slot()).trim();
            boolean lte = isLteOnly(current);
            if (pendingToggle) {
                String target = lte ? AUTO_5G : LTE_ONLY;
                service.run("cmd phone set-allowed-network-types-for-users -s " + slot() + " " + target);
                lte = !lte;
                pendingToggle = false;
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_LTE, lte).apply();
            applyTile(lte);
        } catch (Throwable ignored) {
        } finally {
            unbind();
        }
    }

    private static boolean isLteOnly(String value) {
        String v = value.replace('|', ' ');
        return v.contains("LTE")
                && !v.contains("GSM")
                && !v.contains("WCDMA")
                && !v.contains("UMTS")
                && !v.contains("NR")
                && !v.contains("TD_SCDMA");
    }

    private void applyTile(boolean lte) {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        tile.setState(lte ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(lte ? "LTE" : "Авто");
        try {
            tile.setSubtitle(lte ? "Только LTE" : "Авто");
        } catch (Throwable ignored) {
        }
        try {
            int id = getResources().getIdentifier("ic_tile", "drawable", getPackageName());
            if (id != 0) {
                tile.setIcon(android.graphics.drawable.Icon.createWithResource(this, id));
            }
        } catch (Throwable ignored) {
        }
        tile.updateTile();
    }

    private void unbind() {
        if (!bound) {
            return;
        }
        bound = false;
        service = null;
        try {
            Shizuku.unbindUserService(args(), connection, true);
        } catch (Throwable ignored) {
        }
    }

    private void openApp() {
        Intent intent = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent,
                        PendingIntent.FLAG_IMMUTABLE));
            } else {
                startActivityAndCollapse(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onStartListening() {
        boolean lte = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_LTE, false);
        applyTile(lte);
        connect(false);
    }

    @Override
    public void onClick() {
        connect(true);
    }

    @Override
    public void onDestroy() {
        unbind();
        super.onDestroy();
    }
}
