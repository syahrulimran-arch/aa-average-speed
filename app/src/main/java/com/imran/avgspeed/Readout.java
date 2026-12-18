package com.imran.avgspeed;

import java.util.Locale;

/** The words both screens show, built from the tracker's current state. */
final class Readout {

    final SpeedTracker.Status status;
    final String avgLine;
    final String statusLine;
    final String nowLine;
    final String bufferLine;
    final String distLine;
    final String noteLine;

    private Readout(SpeedTracker.Status status, String avgLine, String statusLine,
                    String nowLine, String bufferLine, String distLine, String noteLine) {
        this.status = status;
        this.avgLine = avgLine;
        this.statusLine = statusLine;
        this.nowLine = nowLine;
        this.bufferLine = bufferLine;
        this.distLine = distLine;
        this.noteLine = noteLine;
    }

    static Readout of(SpeedTracker t) {
        SpeedTracker.Status status = t.status();
        int limit = t.getLimitKmh();
        double avg = t.averageKmh();

        String avgLine = "Average " + speed(avg) + " km/h";

        String statusLine;
        switch (status) {
            case IDLE:
                statusLine = "Tap Start at the entry toll plaza";
                break;
            case MEASURING:
                statusLine = "Measuring, limit " + limit;
                break;
            case OVER:
                statusLine = "Above " + limit + " average, slow down";
                break;
            case NEAR:
                statusLine = "Close to " + limit + ", ease off";
                break;
            default:
                statusLine = "OK, under " + limit + " average";
                break;
        }

        String nowLine;
        if (!t.hasPermission()) {
            nowLine = "Location not allowed";
        } else if (t.hasFix()) {
            nowLine = "Now " + speed(t.speedKmh()) + " km/h";
        } else if (t.isListening()) {
            nowLine = "Waiting for GPS";
        } else {
            nowLine = "GPS off";
        }

        String bufferLine = "";
        if (!Double.isNaN(avg)) {
            bufferLine = "Time buffer " + signedDuration(t.bufferMs());
        }

        String distLine = km(t.distanceM()) + " in " + duration(t.elapsedMs());

        String noteLine;
        if (t.isRunning() && !t.isServiceRunning()) {
            noteLine = "Counting only while this screen is open";
        } else if (t.isRunning()) {
            noteLine = "Since Start";
        } else if (t.isServiceRunning()) {
            noteLine = "Journey log on";
        } else if (t.hasResult()) {
            noteLine = "Stopped";
        } else {
            noteLine = "Not running";
        }

        return new Readout(status, avgLine, statusLine, nowLine, bufferLine, distLine,
                noteLine);
    }

    static String speed(double kmh) {
        return Double.isNaN(kmh) ? "--" : String.valueOf(Math.round(kmh));
    }

    static String km(double metres) {
        return String.format(Locale.US, "%.1f km", metres / 1000.0);
    }

    static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        }
        return String.format(Locale.US, "%d:%02d", m, sec);
    }

    static String signedDuration(long ms) {
        return (ms < 0 ? "-" : "+") + duration(Math.abs(ms));
    }
}
