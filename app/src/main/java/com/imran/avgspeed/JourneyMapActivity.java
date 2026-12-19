package com.imran.avgspeed;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.io.File;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shows a journey log on an OpenStreetMap map, coloured by speed against the limit. */
public class JourneyMapActivity extends Activity {

    private static final int GREEN = Color.rgb(0x2E, 0x7D, 0x32);
    private static final int AMBER = Color.rgb(0xEF, 0x6C, 0x00);
    private static final int RED = Color.rgb(0xC6, 0x28, 0x28);
    private static final int GREY = Color.rgb(0x75, 0x75, 0x75);
    private static final float GPX_MAX_ACCURACY_M = 50f;
    private static final long LIVE_REFRESH_MS = 15_000;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable liveRefresh = new Runnable() {
        @Override
        public void run() {
            load(false);
            handler.postDelayed(this, LIVE_REFRESH_MS);
        }
    };

    private MapView map;
    private TextView summaryView;
    private TextView legendView;
    private Spinner picker;
    private final List<String> bases = new ArrayList<>();
    private String shownBase;
    private int loadToken;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Journey map");

        IConfigurationProvider cfg = Configuration.getInstance();
        cfg.load(this, getSharedPreferences("osmdroid", MODE_PRIVATE));
        cfg.setUserAgentValue(getPackageName());
        File base = new File(getCacheDir(), "osmdroid");
        cfg.setOsmdroidBasePath(base);
        cfg.setOsmdroidTileCache(new File(base, "tiles"));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);

        picker = new Spinner(this);
        picker.setPadding(pad, pad / 2, pad, pad / 2);
        col.addView(picker, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        summaryView = new TextView(this);
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        summaryView.setPadding(pad, 0, pad, dp(2));
        col.addView(summaryView);

        legendView = new TextView(this);
        legendView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        legendView.setPadding(pad, 0, pad, dp(6));
        col.addView(legendView);

        map = new MapView(this);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.getController().setZoom(12.0);
        map.getController().setCenter(new GeoPoint(3.139, 101.687));
        col.addView(map, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(col);
        fillPicker();
    }

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        legendView.setText(legend(SpeedTracker.get(this).getLimitKmh()));
        scheduleLive();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(liveRefresh);
        map.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void fillPicker() {
        bases.clear();
        bases.addAll(JourneyLogger.journeyBases(this));
        String active = JourneyLogger.activeBase();
        List<String> labels = new ArrayList<>();
        for (String b : bases) {
            labels.add(b.equals(active) ? "Now (recording)" : label(b));
        }
        if (bases.isEmpty()) {
            labels.add("No journeys yet");
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(adapter);
        picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos < bases.size()) {
                    shownBase = bases.get(pos);
                    load(true);
                    scheduleLive();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        if (bases.isEmpty()) {
            summaryView.setText("Journeys appear here after you drive with tracking on");
        }
    }

    private void scheduleLive() {
        handler.removeCallbacks(liveRefresh);
        if (shownBase != null && shownBase.equals(JourneyLogger.activeBase())) {
            handler.postDelayed(liveRefresh, LIVE_REFRESH_MS);
        }
    }

    /** Reads the journey's CSV in the background, then draws it. */
    private void load(final boolean fit) {
        final String base = shownBase;
        if (base == null) {
            return;
        }
        final int token = ++loadToken;
        final int limit = SpeedTracker.get(this).getLimitKmh();
        final File csv = new File(JourneyLogger.journeyDir(getApplicationContext()),
                base + ".csv");
        if (io.isShutdown()) {
            return;
        }
        io.execute(() -> {
            List<String[]> rows = JourneyLogger.readRows(csv);
            runOnUiThread(() -> {
                if (token == loadToken && !isFinishing()) {
                    draw(rows, limit, fit);
                }
            });
        });
    }

    private void draw(List<String[]> rows, int limit, boolean fit) {
        map.getOverlays().clear();
        if (rows.isEmpty()) {
            summaryView.setText("No GPS points in this journey");
            map.invalidate();
            return;
        }

        JourneyLogger.Accumulator acc = new JourneyLogger.Accumulator();
        List<GeoPoint> all = new ArrayList<>();
        List<GeoPoint> run = new ArrayList<>();
        int runColor = 0;
        int prevSeg = -1;
        String[] prev = null;

        for (String[] r : rows) {
            double lat = d(r[2]);
            double lon = d(r[3]);
            float accuracy = (float) d(r[6]);
            float speed = (float) d(r[5]);
            acc.add(lat, lon, (long) d(r[1]), accuracy, speed);

            int seg = (int) d(r[8]);
            if (seg != prevSeg) {
                if (prev != null && prevSeg > 0) {
                    addSegmentMarker(prev, prevSeg, true);
                }
                if (seg > 0) {
                    addSegmentMarker(r, seg, false);
                }
                prevSeg = seg;
            }
            prev = r;

            if (Float.isNaN(accuracy) || accuracy > GPX_MAX_ACCURACY_M) {
                continue;
            }
            GeoPoint p = new GeoPoint(lat, lon);
            all.add(p);
            int c = colorFor(speed, limit);
            if (c != runColor && !run.isEmpty()) {
                run.add(p);
                addLine(run, runColor);
                run = new ArrayList<>();
            }
            runColor = c;
            run.add(p);
        }
        if (run.size() > 1) {
            addLine(run, runColor);
        }
        if (prev != null && prevSeg > 0) {
            addSegmentMarker(prev, prevSeg, true);
        }

        long durationMs = (long) d(rows.get(rows.size() - 1)[1]) - (long) d(rows.get(0)[1]);
        summaryView.setText(String.format(Locale.US, "%.1f km, %s, top %s km/h",
                acc.distanceM / 1000.0, Readout.duration(durationMs),
                acc.maxSpeedKmh > 0 ? String.valueOf(Math.round(acc.maxSpeedKmh)) : "--"));

        map.invalidate();
        if (fit && !all.isEmpty()) {
            fitTo(all);
        }
    }

    private void addLine(List<GeoPoint> pts, int color) {
        Polyline line = new Polyline();
        line.setPoints(pts);
        line.getOutlinePaint().setColor(color);
        line.getOutlinePaint().setStrokeWidth(dp(5));
        line.setInfoWindow(null);
        map.getOverlays().add(line);
    }

    private void addSegmentMarker(String[] r, int seg, boolean end) {
        Marker m = new Marker(map);
        m.setPosition(new GeoPoint(d(r[2]), d(r[3])));
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        if (end) {
            m.setTitle("Segment " + seg + " end");
            m.setSnippet((r[11].isEmpty() ? "--" : Math.round(d(r[11]))) + " km/h, "
                    + String.format(Locale.US, "%.1f km", d(r[9])) + ", "
                    + Readout.duration((long) d(r[10]) * 1000));
        } else {
            m.setTitle("Segment " + seg + " start");
        }
        map.getOverlays().add(m);
    }

    private void fitTo(final List<GeoPoint> pts) {
        final Runnable fit = () -> {
            if (pts.size() == 1) {
                map.getController().setZoom(16.0);
                map.getController().setCenter(pts.get(0));
            } else {
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts), false, dp(40));
            }
        };
        if (map.getWidth() > 0 && map.getHeight() > 0) {
            fit.run();
        } else {
            map.addOnFirstLayoutListener((v, left, top, right, bottom) -> fit.run());
        }
    }

    private static int colorFor(float speedKmh, int limit) {
        if (Float.isNaN(speedKmh)) {
            return GREY;
        }
        if (speedKmh > limit) {
            return RED;
        }
        if (speedKmh > limit - SpeedTracker.WARN_MARGIN_KMH) {
            return AMBER;
        }
        return GREEN;
    }

    private static CharSequence legend(int limit) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        appendColored(sb, "Under " + (limit - (int) SpeedTracker.WARN_MARGIN_KMH), GREEN);
        sb.append("   ");
        appendColored(sb, "Near", AMBER);
        sb.append("   ");
        appendColored(sb, "Over " + limit, RED);
        return sb;
    }

    private static void appendColored(SpannableStringBuilder sb, String text, int color) {
        int start = sb.length();
        sb.append("\u25A0 ").append(text);
        sb.setSpan(new ForegroundColorSpan(color), start, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** "AvgSpeed_2026-12-19_081203" becomes "19 Dec 2026 08:12". */
    private static String label(String base) {
        try {
            String stamp = base.substring(base.indexOf('_') + 1);
            return new SimpleDateFormat("d MMM yyyy HH:mm", Locale.US).format(
                    new SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).parse(stamp));
        } catch (ParseException | RuntimeException e) {
            return base;
        }
    }

    private static double d(String s) {
        try {
            return s.isEmpty() ? Double.NaN : Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }
}
