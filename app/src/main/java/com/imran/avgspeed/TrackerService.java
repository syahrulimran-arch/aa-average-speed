package com.imran.avgspeed;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

/**
 * Foreground service that keeps GPS running while the phone is locked or Waze is in front.
 * While it runs, every fix is also written to the journey log.
 */
public class TrackerService extends Service {

    public static final String ACTION_STOP = "com.imran.avgspeed.STOP";

    private static final String CHANNEL_ID = "tracking";
    private static final int NOTIFICATION_ID = 42;
    private static final long NOTIFICATION_REFRESH_MS = 5_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            updateNotification();
            handler.postDelayed(this, NOTIFICATION_REFRESH_MS);
        }
    };

    private SpeedTracker tracker;
    private boolean foreground;

    @Override
    public void onCreate() {
        super.onCreate();
        tracker = SpeedTracker.get(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "Average speed tracking", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            tracker.stopAll(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!foreground) {
            try {
                int type = Build.VERSION.SDK_INT >= 29
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0;
                ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type);
                foreground = true;
            } catch (RuntimeException e) {
                tracker.setServiceRunning(false);
                stopSelf();
                return START_NOT_STICKY;
            }
            tracker.setServiceRunning(true);
            tracker.beginJourney(this);
            tracker.acquire("service");
            handler.postDelayed(refresh, NOTIFICATION_REFRESH_MS);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(refresh);
        if (foreground) {
            tracker.release("service");
            tracker.endJourney();
            foreground = false;
        }
        tracker.setServiceRunning(false);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void updateNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && foreground) {
            try {
                nm.notify(NOTIFICATION_ID, buildNotification());
            } catch (RuntimeException ignored) {
                // Notifications blocked; tracking carries on.
            }
        }
    }

    private Notification buildNotification() {
        Readout r = Readout.of(tracker);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, TrackerService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        JourneyLogger j = tracker.journey();
        String title = tracker.isRunning() ? r.avgLine : "Avg Speed is logging this journey";
        String text = tracker.isRunning()
                ? r.distLine + ", " + r.statusLine
                : (j != null ? Readout.km(j.distanceM()) + " so far. " : "")
                        + "Tap Start on the car screen at the entry toll plaza";
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_speed)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .build();
    }
}
