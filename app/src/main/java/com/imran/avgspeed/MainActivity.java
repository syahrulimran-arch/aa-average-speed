package com.imran.avgspeed;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Phone screen: permission, live readout, and Start, Stop and Limit buttons. */
public class MainActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, 1000);
        }
    };

    private SpeedTracker tracker;
    private TextView avgView;
    private TextView statusView;
    private TextView detailView;
    private TextView hintView;
    private Button startButton;
    private Button stopButton;
    private Button limitButton;
    private TextView journeyView;
    private Button shareButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tracker = SpeedTracker.get(this);
        setContentView(buildUi());
        List<String> need = new ArrayList<>();
        if (!tracker.hasPermission()) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(
                Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            // Android 9 only: needed to save journey files in Downloads.
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), 1);
        }
        if (tracker.journey() == null) {
            JourneyLogger.recoverAsync(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        tracker.acquire("phone");
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        tracker.release("phone");
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        tracker.onPermissionChanged();
        render();
    }

    private void render() {
        Readout r = Readout.of(tracker);
        avgView.setText(Readout.speed(tracker.averageKmh()) + " km/h");
        statusView.setText(r.statusLine);
        statusView.setTextColor(colorFor(r.status));

        StringBuilder d = new StringBuilder();
        d.append(r.nowLine);
        float acc = tracker.accuracyM();
        if (!Float.isNaN(acc)) {
            d.append("  (GPS \u00b1").append(Math.round(acc)).append(" m)");
        }
        d.append('\n').append(r.distLine).append(", ").append(r.noteLine.toLowerCase());
        if (!r.bufferLine.isEmpty()) {
            d.append('\n').append(r.bufferLine)
                    .append(" against ").append(tracker.getLimitKmh()).append(" km/h");
        }
        detailView.setText(d.toString());

        startButton.setText(tracker.isRunning() ? "Reset (new segment)" : "Start segment");
        startButton.setEnabled(tracker.hasPermission());
        stopButton.setText(tracker.isServiceRunning() ? "Stop tracking"
                : "Start journey log only");
        stopButton.setEnabled(tracker.hasPermission());
        limitButton.setText("Limit " + tracker.getLimitKmh() + " km/h (tap to change)");

        StringBuilder j = new StringBuilder();
        JourneyLogger journey = tracker.journey();
        if (journey != null) {
            j.append("Journey log: recording since ")
                    .append(new SimpleDateFormat("HH:mm", Locale.US)
                            .format(new Date(journey.startedAtMs())))
                    .append(", ").append(Readout.km(journey.distanceM()))
                    .append(", ").append(journey.points()).append(" GPS points");
        } else {
            j.append("Journey log: off. It starts when you open Avg Speed on the car screen, "
                    + "or when you tap Start.");
        }
        String last = JourneyLogger.lastSummary(this);
        if (last != null) {
            j.append("\nLast journey: ").append(last).append(JourneyLogger.lastExported(this)
                    ? ". Saved in Downloads/AvgSpeed as GPX and CSV."
                    : ". Saved in the app only. Use Share to send it.");
        }
        journeyView.setText(j.toString());
        shareButton.setEnabled(!JourneyLogger.lastFiles(this).isEmpty());

        if (!tracker.hasPermission()) {
            hintView.setText("Allow location access so the app can measure your speed. "
                    + "If you said no, allow it in Settings, Apps, Avg Speed, Permissions.");
        } else {
            hintView.setText("How to use: tap Start (here or on the car screen) as you pass "
                    + "the entry toll plaza. The average is GPS distance divided by the total "
                    + "time since Start, including stops, like the toll-to-toll check. Tap "
                    + "Reset at the next entry plaza. Tap Stop when you finish driving.\n\n"
                    + "Tip: tap Start here once before you drive off. Android then keeps "
                    + "counting even while Waze or Google Maps is on the car screen.\n\n"
                    + "Every journey is logged from when tracking starts until it stops "
                    + "(Stop, or 2 minutes after Android Auto disconnects). The GPX file "
                    + "opens in Google Earth or Google My Maps. The CSV opens in Excel, with "
                    + "one row per second: time, position, speed, accuracy and the segment "
                    + "average at that moment.\n\n"
                    + "GPS distance can read slightly short, so treat amber as a warning "
                    + "and keep a margin below the limit.");
        }
    }

    private static int colorFor(SpeedTracker.Status status) {
        switch (status) {
            case OVER:
                return Color.rgb(0xC6, 0x28, 0x28);
            case NEAR:
                return Color.rgb(0xEF, 0x6C, 0x00);
            case OK:
                return Color.rgb(0x2E, 0x7D, 0x32);
            default:
                return Color.DKGRAY;
        }
    }

    private ScrollView buildUi() {
        int pad = dp(20);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);

        TextView title = text("Average speed this segment", 16, false);
        col.addView(title);

        avgView = text("-- km/h", 56, true);
        col.addView(avgView);

        statusView = text("", 20, true);
        col.addView(statusView);

        detailView = text("", 16, false);
        detailView.setPadding(0, dp(12), 0, dp(12));
        col.addView(detailView);

        startButton = button("Start segment");
        startButton.setOnClickListener(v -> {
            tracker.startSegment(this);
            render();
        });
        col.addView(startButton);

        stopButton = button("Stop tracking");
        stopButton.setOnClickListener(v -> {
            if (tracker.isServiceRunning()) {
                tracker.stopAll(this);
            } else {
                tracker.startService(this);
            }
            render();
        });
        col.addView(stopButton);

        limitButton = button("Limit 110 km/h");
        limitButton.setOnClickListener(v -> {
            tracker.cycleLimit();
            render();
        });
        col.addView(limitButton);

        journeyView = text("", 15, false);
        journeyView.setPadding(0, dp(16), 0, 0);
        col.addView(journeyView);

        shareButton = button("Share last journey (GPX and CSV)");
        shareButton.setOnClickListener(v -> shareLastJourney());
        col.addView(shareButton);

        hintView = text("", 14, false);
        hintView.setPadding(0, dp(16), 0, 0);
        col.addView(hintView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private void shareLastJourney() {
        List<File> files = JourneyLogger.lastFiles(this);
        if (files.isEmpty()) {
            return;
        }
        ArrayList<Uri> uris = new ArrayList<>();
        try {
            for (File f : files) {
                uris.add(FileProvider.getUriForFile(this, getPackageName() + ".files", f));
            }
        } catch (IllegalArgumentException e) {
            Toast.makeText(this, "Could not share the journey files", Toast.LENGTH_LONG).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE);
        send.setType("*/*");
        send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        ClipData clip = ClipData.newRawUri(null, uris.get(0));
        for (int i = 1; i < uris.size(); i++) {
            clip.addItem(new ClipData.Item(uris.get(i)));
        }
        send.setClipData(clip);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(send, "Share journey"));
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.START);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }
}
