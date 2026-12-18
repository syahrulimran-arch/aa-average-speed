package com.imran.avgspeed;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import java.util.HashSet;
import java.util.Set;

/**
 * Measures one point-to-point segment: GPS distance travelled divided by the total
 * time since Start, including any time stopped, the same way a toll-to-toll average
 * speed check works. Every method runs on the main thread.
 */
public final class SpeedTracker implements LocationListener {

    public enum Status { IDLE, MEASURING, OK, NEAR, OVER }

    /** Limits offered by the Limit button, in km/h. */
    public static final int[] LIMITS = {60, 70, 80, 90, 100, 110};
    /** Amber when the average is within this many km/h of the limit. */
    public static final double WARN_MARGIN_KMH = 3.0;

    /** Fixes less accurate than this are not used for distance. */
    private static final float MAX_ACCURACY_M = 25f;
    /** Jumps faster than this (252 km/h) are treated as GPS glitches. */
    private static final double MAX_PLAUSIBLE_MPS = 70.0;
    /** Below this speed, tiny moves are treated as GPS drift while standing still. */
    private static final float STILL_MPS = 1.5f;
    private static final long FIX_STALE_MS = 6_000;
    private static final long MIN_ELAPSED_FOR_AVG_MS = 10_000;
    private static final double MIN_DISTANCE_FOR_AVG_M = 200;
    /** After the car disconnects, tracking stops by itself after this long. */
    private static final long AUTO_STOP_AFTER_CAR_MS = 120_000;

    private static final String PREFS = "avgspeed";
    private static final String KEY_LIMIT = "limit_kmh";

    private static SpeedTracker sInstance;

    public static synchronized SpeedTracker get(@NonNull Context context) {
        if (sInstance == null) {
            sInstance = new SpeedTracker(context.getApplicationContext());
        }
        return sInstance;
    }

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> holders = new HashSet<>();
    private final Runnable autoStop = new Runnable() {
        @Override
        public void run() {
            stopAll(app);
        }
    };

    private boolean listening;
    private boolean serviceRunning;
    private JourneyLogger journey;
    private int segmentNumber;

    private boolean running;
    private boolean hasResult;
    private long startMs;
    private long frozenElapsedMs;
    private double distanceM;
    private Location lastFix;

    private float speedMps = Float.NaN;
    private float accuracyM = Float.NaN;
    private long lastFixAtMs;

    private SpeedTracker(Context app) {
        this.app = app;
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- permission and GPS listening -------------------------------------

    public boolean hasPermission() {
        return ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Something on screen (car, phone or service) wants GPS. */
    public void acquire(@NonNull String who) {
        holders.add(who);
        updateListening();
    }

    public void release(@NonNull String who) {
        holders.remove(who);
        updateListening();
    }

    public void onPermissionChanged() {
        updateListening();
    }

    public boolean isListening() {
        return listening;
    }

    private void updateListening() {
        boolean want = !holders.isEmpty() && hasPermission();
        LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            listening = false;
            return;
        }
        if (want && !listening) {
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this,
                        Looper.getMainLooper());
                listening = true;
            } catch (SecurityException | IllegalArgumentException e) {
                listening = false;
            }
        } else if (!want && listening) {
            try {
                lm.removeUpdates(this);
            } catch (SecurityException ignored) {
                // Nothing to undo.
            }
            listening = false;
        }
    }

    // ---- segment control ---------------------------------------------------

    /** Starts a new segment now, or restarts it if one is running. */
    public void startSegment(@NonNull Context context) {
        segmentNumber++;
        running = true;
        hasResult = true;
        startMs = SystemClock.elapsedRealtime();
        frozenElapsedMs = 0;
        distanceM = 0;
        lastFix = null;
        main.removeCallbacks(autoStop);
        startService(context);
    }

    /** Ends the segment (keeping its result on screen) and turns GPS tracking off. */
    public void stopAll(@NonNull Context context) {
        if (running) {
            frozenElapsedMs = SystemClock.elapsedRealtime() - startMs;
            running = false;
        }
        main.removeCallbacks(autoStop);
        try {
            context.stopService(new Intent(context, TrackerService.class));
        } catch (RuntimeException ignored) {
            // Service was not running.
        }
    }

    /** Keeps GPS running in the background (screen off, other apps in front). */
    public void startService(@NonNull Context context) {
        if (serviceRunning || !hasPermission()) {
            return;
        }
        try {
            ContextCompat.startForegroundService(context,
                    new Intent(context, TrackerService.class));
        } catch (RuntimeException e) {
            // Android refused a background start. Tracking still works while a
            // screen of this app is open; the screens say so.
        }
    }

    void setServiceRunning(boolean value) {
        serviceRunning = value;
    }

    /** Starts recording every GPS fix to a journey log. Called by the tracking service. */
    void beginJourney(@NonNull Context context) {
        endJourney();
        segmentNumber = running ? 1 : 0;
        JourneyLogger.recoverAsync(context);
        journey = JourneyLogger.begin(context);
    }

    /** Closes the journey log; its GPX and CSV are then saved in the background. */
    void endJourney() {
        if (journey != null) {
            journey.finish();
            journey = null;
        }
    }

    /** The journey being recorded, or null. */
    JourneyLogger journey() {
        return journey;
    }

    /** Number of the running average speed segment within the journey, or 0 if none. */
    public int currentSegment() {
        return running ? segmentNumber : 0;
    }

    public boolean isServiceRunning() {
        return serviceRunning;
    }

    public void onCarConnected() {
        main.removeCallbacks(autoStop);
    }

    public void onCarDisconnected() {
        main.removeCallbacks(autoStop);
        if (running || serviceRunning) {
            main.postDelayed(autoStop, AUTO_STOP_AFTER_CAR_MS);
        }
    }

    public int getLimitKmh() {
        int saved = prefs.getInt(KEY_LIMIT, 110);
        for (int l : LIMITS) {
            if (l == saved) {
                return saved;
            }
        }
        return 110;
    }

    public void cycleLimit() {
        int current = getLimitKmh();
        int next = LIMITS[0];
        for (int i = 0; i < LIMITS.length; i++) {
            if (LIMITS[i] == current) {
                next = LIMITS[(i + 1) % LIMITS.length];
                break;
            }
        }
        prefs.edit().putInt(KEY_LIMIT, next).apply();
    }

    // ---- readings ----------------------------------------------------------

    public boolean isRunning() {
        return running;
    }

    public boolean hasResult() {
        return hasResult;
    }

    public long elapsedMs() {
        return running ? SystemClock.elapsedRealtime() - startMs : frozenElapsedMs;
    }

    public double distanceM() {
        return distanceM;
    }

    /** Segment average in km/h, or NaN until there is enough data. */
    public double averageKmh() {
        long elapsed = elapsedMs();
        if (elapsed < MIN_ELAPSED_FOR_AVG_MS || distanceM < MIN_DISTANCE_FOR_AVG_M) {
            return Double.NaN;
        }
        return distanceM / (elapsed / 1000.0) * 3.6;
    }

    /**
     * Time in hand compared with driving the distance so far at exactly the limit.
     * Positive means legal so far; negative means the average is above the limit.
     */
    public long bufferMs() {
        double minMs = distanceM / (getLimitKmh() / 3.6) * 1000.0;
        return Math.round(elapsedMs() - minMs);
    }

    public boolean hasFix() {
        return lastFixAtMs > 0 && SystemClock.elapsedRealtime() - lastFixAtMs < FIX_STALE_MS;
    }

    /** Current GPS speed in km/h, or NaN without a recent fix. */
    public double speedKmh() {
        return hasFix() && !Float.isNaN(speedMps) ? speedMps * 3.6 : Double.NaN;
    }

    public float accuracyM() {
        return hasFix() ? accuracyM : Float.NaN;
    }

    public Status status() {
        if (!hasResult) {
            return Status.IDLE;
        }
        double avg = averageKmh();
        if (Double.isNaN(avg)) {
            return Status.MEASURING;
        }
        int limit = getLimitKmh();
        if (avg > limit) {
            return Status.OVER;
        }
        if (avg > limit - WARN_MARGIN_KMH) {
            return Status.NEAR;
        }
        return Status.OK;
    }

    // ---- LocationListener --------------------------------------------------

    @Override
    public void onLocationChanged(@NonNull Location loc) {
        lastFixAtMs = SystemClock.elapsedRealtime();
        accuracyM = loc.hasAccuracy() ? loc.getAccuracy() : Float.NaN;
        speedMps = loc.hasSpeed() ? loc.getSpeed() : Float.NaN;

        if (running) {
            addToSegment(loc);
        }
        if (journey != null) {
            journey.log(loc, this);
        }
    }

    private void addToSegment(@NonNull Location loc) {
        if (!loc.hasAccuracy() || loc.getAccuracy() > MAX_ACCURACY_M) {
            return;
        }
        if (lastFix == null) {
            lastFix = loc;
            return;
        }
        float d = lastFix.distanceTo(loc);
        double dt = (loc.getElapsedRealtimeNanos() - lastFix.getElapsedRealtimeNanos()) / 1e9;
        if (dt <= 0) {
            return;
        }
        boolean still = loc.hasSpeed() && loc.getSpeed() < STILL_MPS;
        if (still && d < Math.max(5f, loc.getAccuracy())) {
            // Drift while standing still. Keep the old anchor so slow creeping
            // in a jam still adds up once it is clearly real movement.
            return;
        }
        if (d / dt > MAX_PLAUSIBLE_MPS) {
            // GPS jump. Ignore this fix; the next good one measures from the anchor.
            return;
        }
        distanceM += d;
        lastFix = loc;
    }

    // Android 9 and 10 do not have default versions of these, so they must exist.
    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public void onProviderEnabled(@NonNull String provider) {
    }

    @Override
    public void onProviderDisabled(@NonNull String provider) {
    }
}
