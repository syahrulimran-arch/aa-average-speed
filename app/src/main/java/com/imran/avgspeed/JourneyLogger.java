package com.imran.avgspeed;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Records every GPS fix of a journey (from when tracking starts until it stops) to a CSV
 * file in the app's own storage, one line per fix, flushed as it goes so a crash loses
 * nothing. When the journey ends it also writes a GPX track, and copies both files to
 * Downloads/AvgSpeed so they show up in the phone's file manager.
 */
final class JourneyLogger {

    static final String DIR = "journeys";
    static final String EXPORT_FOLDER = "AvgSpeed";

    private static final String HEADER = "time_local,epoch_ms,lat,lon,alt_m,speed_kmh,"
            + "accuracy_m,bearing_deg,segment,seg_km,seg_time_s,seg_avg_kmh";
    private static final String EXPORTED_SUFFIX = ".exported";
    /** Fixes less accurate than this are left out of the GPX track (they stay in the CSV). */
    private static final float GPX_MAX_ACCURACY_M = 50f;

    private static final String PREFS = "journeys";
    private static final String KEY_LAST_BASE = "last_base";
    private static final String KEY_LAST_SUMMARY = "last_summary";
    private static final String KEY_LAST_EXPORTED = "last_exported";

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile String activeBase;

    private final Context app;
    private final String base;
    private final long startedAtMs;
    private final Accumulator live = new Accumulator();
    private Writer out;

    private JourneyLogger(Context app, String base, Writer out) {
        this.app = app;
        this.base = base;
        this.out = out;
        this.startedAtMs = System.currentTimeMillis();
    }

    // ---- recording ---------------------------------------------------------

    @Nullable
    static JourneyLogger begin(@NonNull Context context) {
        Context app = context.getApplicationContext();
        File dir = journeyDir(app);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return null;
        }
        String base = "AvgSpeed_" + new SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US)
                .format(new Date());
        try {
            Writer w = new BufferedWriter(new FileWriter(new File(dir, base + ".csv"), true));
            w.write(HEADER);
            w.write('\n');
            w.flush();
            activeBase = base;
            return new JourneyLogger(app, base, w);
        } catch (IOException e) {
            return null;
        }
    }

    /** Called for every GPS fix while the journey is recorded. Main thread. */
    void log(@NonNull Location loc, @NonNull SpeedTracker t) {
        if (out == null) {
            return;
        }
        float speedKmh = loc.hasSpeed() ? loc.getSpeed() * 3.6f : Float.NaN;
        float acc = loc.hasAccuracy() ? loc.getAccuracy() : Float.NaN;
        live.add(loc.getLatitude(), loc.getLongitude(), loc.getTime(), acc, speedKmh);

        int seg = t.currentSegment();
        StringBuilder sb = new StringBuilder(160);
        sb.append(localTime(loc.getTime())).append(',')
                .append(loc.getTime()).append(',')
                .append(String.format(Locale.US, "%.7f,%.7f", loc.getLatitude(),
                        loc.getLongitude())).append(',')
                .append(loc.hasAltitude() ? fmt1(loc.getAltitude()) : "").append(',')
                .append(Float.isNaN(speedKmh) ? "" : fmt1(speedKmh)).append(',')
                .append(Float.isNaN(acc) ? "" : fmt1(acc)).append(',')
                .append(loc.hasBearing() ? fmt1(loc.getBearing()) : "").append(',')
                .append(seg).append(',');
        if (seg > 0) {
            double avg = t.averageKmh();
            sb.append(String.format(Locale.US, "%.3f", t.distanceM() / 1000.0)).append(',')
                    .append(t.elapsedMs() / 1000).append(',')
                    .append(Double.isNaN(avg) ? "" : fmt1(avg));
        } else {
            sb.append(",,");
        }
        sb.append('\n');
        try {
            out.write(sb.toString());
            out.flush();
        } catch (IOException e) {
            closeQuietly();
        }
    }

    /** Ends the journey: closes the CSV, then builds the GPX and exports in the background. */
    void finish() {
        closeQuietly();
        final File csv = new File(journeyDir(app), base + ".csv");
        activeBase = null;
        IO.execute(() -> finalizeJourney(app, csv));
    }

    int points() {
        return live.points;
    }

    double distanceM() {
        return live.distanceM;
    }

    long startedAtMs() {
        return startedAtMs;
    }

    private void closeQuietly() {
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
                // Already closed.
            }
            out = null;
        }
    }

    // ---- finishing, recovery and export -------------------------------------

    /** Finishes journeys left open by a crash or a killed process. */
    static void recoverAsync(@NonNull Context context) {
        final Context app = context.getApplicationContext();
        IO.execute(() -> {
            File[] files = journeyDir(app).listFiles();
            if (files == null) {
                return;
            }
            for (File f : files) {
                String name = f.getName();
                if (!name.endsWith(".csv")) {
                    continue;
                }
                String base = name.substring(0, name.length() - 4);
                if (base.equals(activeBase)) {
                    continue;
                }
                if (!new File(f.getParentFile(), base + EXPORTED_SUFFIX).exists()) {
                    finalizeJourney(app, f);
                }
            }
        });
    }

    private static void finalizeJourney(Context app, File csv) {
        String name = csv.getName();
        String base = name.substring(0, name.length() - 4);
        File dir = csv.getParentFile();
        File gpx = new File(dir, base + ".gpx");
        List<String[]> rows = readRows(csv);
        if (rows.isEmpty()) {
            // No GPS fix was recorded. Keep the empty file, but do not export it.
            touch(new File(dir, base + EXPORTED_SUFFIX));
            return;
        }
        Accumulator acc = new Accumulator();
        for (String[] r : rows) {
            acc.add(d(r[2]), d(r[3]), l(r[1]), f(r[6]), f(r[5]));
        }
        long durationMs = l(rows.get(rows.size() - 1)[1]) - l(rows.get(0)[1]);
        String summary = String.format(Locale.US, "%.1f km, %s, top %s km/h",
                acc.distanceM / 1000.0, Readout.duration(durationMs),
                acc.maxSpeedKmh > 0 ? String.valueOf(Math.round(acc.maxSpeedKmh)) : "--");
        try {
            writeGpx(gpx, base, rows, summary);
        } catch (IOException e) {
            return;
        }
        boolean exported = export(app, csv, "text/csv") & export(app, gpx, "application/gpx+xml");
        if (exported) {
            touch(new File(dir, base + EXPORTED_SUFFIX));
        }
        String when = new SimpleDateFormat("d MMM HH:mm", Locale.US).format(
                new Date(l(rows.get(0)[1])));
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_LAST_BASE, base)
                .putString(KEY_LAST_SUMMARY, when + ", " + summary)
                .putBoolean(KEY_LAST_EXPORTED, exported)
                .apply();
    }

    static List<String[]> readRows(File csv) {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(csv))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("time_local")) {
                    continue;
                }
                String[] p = line.split(",", -1);
                if (p.length >= 12 && !Double.isNaN(d(p[2])) && !Double.isNaN(d(p[3]))) {
                    rows.add(p);
                }
            }
        } catch (IOException ignored) {
            // Return what was read.
        }
        return rows;
    }

    /**
     * One track for the journey, a new track segment at every Start or Reset, and a
     * waypoint at the start and end of each average speed segment.
     */
    private static void writeGpx(File gpx, String base, List<String[]> rows, String summary)
            throws IOException {
        StringBuilder wpts = new StringBuilder();
        StringBuilder trk = new StringBuilder();
        int prevSeg = -1;
        String[] prev = null;
        boolean segOpen = false;
        for (String[] r : rows) {
            int seg = (int) l(r[8]);
            if (seg != prevSeg) {
                if (prev != null && prevSeg > 0) {
                    wpts.append(segmentEnd(prev, prevSeg));
                }
                if (seg > 0) {
                    wpts.append(waypoint(r, "Segment " + seg + " start", null));
                }
                if (segOpen) {
                    trk.append("    </trkseg>\n");
                }
                trk.append("    <trkseg>\n");
                segOpen = true;
                prevSeg = seg;
            }
            float acc = f(r[6]);
            if (!Float.isNaN(acc) && acc <= GPX_MAX_ACCURACY_M) {
                trk.append("      <trkpt lat=\"").append(r[2]).append("\" lon=\"").append(r[3])
                        .append("\">");
                if (!r[4].isEmpty()) {
                    trk.append("<ele>").append(r[4]).append("</ele>");
                }
                trk.append("<time>").append(utcTime(l(r[1]))).append("</time></trkpt>\n");
            }
            prev = r;
        }
        if (prev != null && prevSeg > 0) {
            wpts.append(segmentEnd(prev, prevSeg));
        }
        if (segOpen) {
            trk.append("    </trkseg>\n");
        }

        try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(gpx),
                StandardCharsets.UTF_8))) {
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            w.write("<gpx version=\"1.1\" creator=\"Avg Speed\" "
                    + "xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
            w.write("  <metadata><name>" + base + "</name><time>" + utcTime(l(rows.get(0)[1]))
                    + "</time></metadata>\n");
            w.write(wpts.toString());
            w.write("  <trk>\n    <name>" + base + "</name>\n    <desc>" + summary
                    + "</desc>\n");
            w.write(trk.toString());
            w.write("  </trk>\n</gpx>\n");
        }
    }

    private static String segmentEnd(String[] r, int seg) {
        String desc = "Average " + (r[11].isEmpty() ? "--" : Math.round(d(r[11])))
                + " km/h over " + String.format(Locale.US, "%.1f", d(r[9])) + " km in "
                + Readout.duration(l(r[10]) * 1000);
        return waypoint(r, "Segment " + seg + " end", desc);
    }

    private static String waypoint(String[] r, String name, @Nullable String desc) {
        return "  <wpt lat=\"" + r[2] + "\" lon=\"" + r[3] + "\"><time>" + utcTime(l(r[1]))
                + "</time><name>" + name + "</name>"
                + (desc == null ? "" : "<desc>" + desc + "</desc>") + "</wpt>\n";
    }

    /** Copies a finished file to Downloads/AvgSpeed. Returns false if that is not possible. */
    private static boolean export(Context app, File file, String mime) {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = app.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, file.getName());
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + EXPORT_FOLDER);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri;
            try {
                uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            } catch (RuntimeException e) {
                return false;
            }
            if (uri == null) {
                return false;
            }
            try (OutputStream os = cr.openOutputStream(uri);
                 InputStream is = new FileInputStream(file)) {
                if (os == null) {
                    return false;
                }
                copy(is, os);
            } catch (IOException | RuntimeException e) {
                return false;
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            try {
                cr.update(uri, done, null, null);
            } catch (RuntimeException e) {
                return false;
            }
            return true;
        }
        // Android 9: plain file in the public Downloads folder, if storage access was allowed.
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        File outDir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), EXPORT_FOLDER);
        if (!outDir.isDirectory() && !outDir.mkdirs()) {
            return false;
        }
        try (InputStream is = new FileInputStream(file);
             OutputStream os = new FileOutputStream(new File(outDir, file.getName()))) {
            copy(is, os);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    // ---- last journey, for the phone screen ---------------------------------

    @Nullable
    static String lastSummary(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_SUMMARY, null);
    }

    static boolean lastExported(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_LAST_EXPORTED, false);
    }

    /** The last finished journey's files that exist (GPX first), for sharing. */
    static List<File> lastFiles(Context context) {
        List<File> files = new ArrayList<>();
        String base = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_BASE, null);
        if (base == null) {
            return files;
        }
        File dir = journeyDir(context.getApplicationContext());
        for (String ext : new String[]{".gpx", ".csv"}) {
            File f = new File(dir, base + ext);
            if (f.isFile()) {
                files.add(f);
            }
        }
        return files;
    }

    /** Name of the journey being recorded, or null. */
    @Nullable
    static String activeBase() {
        return activeBase;
    }

    /** All journeys kept in the app, newest first (names sort by date and time). */
    static List<String> journeyBases(Context context) {
        List<String> out = new ArrayList<>();
        File[] files = journeyDir(context.getApplicationContext()).listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.endsWith(".csv") && f.length() > HEADER.length() + 1) {
                    out.add(n.substring(0, n.length() - 4));
                }
            }
        }
        java.util.Collections.sort(out, java.util.Collections.reverseOrder());
        return out;
    }

    static File journeyDir(Context app) {
        return new File(app.getFilesDir(), DIR);
    }

    // ---- helpers ------------------------------------------------------------

    /** Distance and top speed from fixes, with the same GPS filters as the segment average. */
    static final class Accumulator {
        double distanceM;
        float maxSpeedKmh;
        int points;
        private double lastLat = Double.NaN;
        private double lastLon;
        private long lastMs;

        void add(double lat, double lon, long ms, float accuracy, float speedKmh) {
            points++;
            if (Float.isNaN(accuracy) || accuracy > 25f) {
                return;
            }
            if (!Float.isNaN(speedKmh) && speedKmh > maxSpeedKmh) {
                maxSpeedKmh = speedKmh;
            }
            if (Double.isNaN(lastLat)) {
                lastLat = lat;
                lastLon = lon;
                lastMs = ms;
                return;
            }
            float[] res = new float[1];
            Location.distanceBetween(lastLat, lastLon, lat, lon, res);
            double dt = (ms - lastMs) / 1000.0;
            if (dt <= 0) {
                return;
            }
            boolean still = !Float.isNaN(speedKmh) && speedKmh < 5.4f;
            if (still && res[0] < Math.max(5f, accuracy)) {
                return;
            }
            if (res[0] / dt > 70.0) {
                return;
            }
            distanceM += res[0];
            lastLat = lat;
            lastLon = lon;
            lastMs = ms;
        }
    }

    private static void copy(InputStream is, OutputStream os) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = is.read(buf)) > 0) {
            os.write(buf, 0, n);
        }
    }

    private static void touch(File f) {
        try {
            new FileOutputStream(f).close();
        } catch (IOException ignored) {
            // Recovery will simply try again next time.
        }
    }

    private static String localTime(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(ms));
    }

    private static String utcTime(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static String fmt1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static double d(String s) {
        try {
            return s.isEmpty() ? Double.NaN : Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static float f(String s) {
        return (float) d(s);
    }

    private static long l(String s) {
        try {
            return s.isEmpty() ? 0 : Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
